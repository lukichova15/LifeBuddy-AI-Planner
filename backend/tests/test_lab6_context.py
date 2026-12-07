"""ЛР6, варіант А: контекст плану — місця справ, час дороги, погода, уточнення. Без мережі (фейки)."""
import asyncio
import os

os.environ["AI_PROVIDER"] = "mock"

import httpx
import pytest
from fastapi.testclient import TestClient

from app.api.dependencies import get_context_service, get_extractor
from app.domain.context import DayWeather, GeoPoint, PlanContextInput
from app.domain.errors import MapsUnavailableError
from app.domain.models import ExtractedTask, ExtractionResult, PlanInput, to_minutes
from app.infrastructure.maps.estimate import EstimatedRouter, FallbackRouter
from app.infrastructure.maps.nominatim import NominatimGeocoder
from app.infrastructure.maps.osrm import OsrmRouter
from app.infrastructure.providers.mock import MockExtractor
from app.main import app
from app.services.context_service import ContextService
from app.services.plan_service import PlanService
from tests.fakes import GYM, HOME, SHOP_A, SHOP_B, UNI, FakeExtractor, FakeGeocoder, FakeRouter, FakeWeather

client = TestClient(app, raise_server_exceptions=False)
CTX = PlanContextInput(home="вул. Тестова 1", city="Львів", transport="walk")
PLACES = {"вул. тестова 1": [HOME], "корпус": [UNI], "fitness centre": [GYM], "сільпо": [SHOP_A, SHOP_B],
          "supermarket": [SHOP_B, SHOP_A]}
RAIN = DayWeather("2026-12-08", "Дощ", 4, 80)
HEAT = DayWeather("2026-07-08", "Ясно", 31, 0)


def T(title, minutes=60, **kw):
    kw.setdefault("type", "flexible")
    kw.setdefault("load", "medium")
    return ExtractedTask(title=title, duration_min=minutes, **kw)


def plan(tasks, ctx=CTX, geocoder=None, router=None, weather=None, start="08:00", end="23:00", message="тест"):
    service = PlanService(FakeExtractor(ExtractionResult(tasks=tasks, wake_time=start, sleep_time=end)),
                          context_service=ContextService(geocoder or FakeGeocoder(PLACES), router or FakeRouter(),
                                                         weather))
    return asyncio.run(service.create_plan(PlanInput(message=message, context=ctx)))


def by_title(result, title):
    return next(t for t in result.tasks if t.title == title)


def assert_no_overlaps(tasks):
    spans = sorted((to_minutes(t.start), to_minutes(t.end)) for t in tasks if not t.overflow)
    for (a1, b1), (a2, b2) in zip(spans, spans[1:]):
        assert b1 <= a2, f"перетин {a1}-{b1} і {a2}-{b2}"


# ---------- дорога ----------

def test_travel_is_added_around_located_flexible_task():
    r = plan([T("Спортзал", 60, category="leisure", location="Спортзал")])
    i = next(i for i, t in enumerate(r.tasks) if t.title == "Спортзал")
    to, gym, back = r.tasks[i - 1], r.tasks[i], r.tasks[i + 1]
    assert to.title == "Дорога: Спортзал" and to.category == "commute" and to.end == gym.start
    assert back.title == "Дорога додому" and back.start == gym.end
    assert to_minutes(gym.end) - to_minutes(gym.start) == 60  # сама справа не скорочена
    assert to_minutes(to.end) - to_minutes(to.start) == r.context.trips[0].minutes
    assert_no_overlaps(r.tasks)


def test_fixed_task_keeps_its_time_and_travel_goes_before_and_after():
    r = plan([T("Пари", 0, type="fixed", load="high", category="study", fixed_start="09:30", fixed_end="12:00",
                location="Корпус")])
    pary = by_title(r, "Пари")
    assert (pary.start, pary.end, pary.type) == ("09:30", "12:00", "fixed")
    to = by_title(r, "Дорога: Корпус")
    assert to.end == "09:30" and to.type == "fixed"
    assert any("виходь о" in w.text for w in r.warnings)


def test_task_without_location_and_request_without_context_are_unchanged():
    tasks = [T("Прибрати кімнату", 40, category="chores")]
    with_ctx = plan(tasks)
    service = PlanService(FakeExtractor(ExtractionResult(tasks=tasks, wake_time="08:00", sleep_time="23:00")),
                          context_service=ContextService(FakeGeocoder(PLACES), FakeRouter(), None))
    without = asyncio.run(service.create_plan(PlanInput(message="тест")))
    assert [t.model_dump() for t in with_ctx.tasks] == [t.model_dump() for t in without.tasks]
    assert without.context is None


def test_travel_is_not_compressed_when_day_is_full():
    tasks = [T("Пари", 0, type="fixed", load="high", category="study", fixed_start="09:00", fixed_end="20:00"),
             T("Спортзал", 120, category="leisure", location="Спортзал", priority=3),
             T("Прибрати кімнату", 120, category="chores")]
    r = plan(tasks, start="08:00", end="22:00")
    to = by_title(r, "Дорога: Спортзал")
    assert to_minutes(to.end) - to_minutes(to.start) == r.context.trips[0].minutes
    gym = by_title(r, "Спортзал")
    if gym.compressed:
        assert gym.original_duration == 120


def test_chain_takes_nearest_without_asking_and_gives_tip():
    r = plan([T("Зайти в Сільпо", 20, category="chores", location="Сільпо")])
    assert not r.context.clarifications
    assert r.context.trips[0].address == SHOP_A.label  # найближче до дому
    assert any("кількох місцях" in tip for tip in r.context.tips)


def test_coordinates_from_places_are_used_without_geocoding():
    geo = FakeGeocoder(PLACES)
    ctx = PlanContextInput(home="вул. Тестова 1", city="Львів", places={"Сільпо": f"{SHOP_B.lat},{SHOP_B.lon}"})
    r = plan([T("Зайти в Сільпо", 20, category="chores", location="Сільпо")], ctx=ctx, geocoder=geo)
    assert "сільпо" not in [c.lower() for c in geo.calls]
    assert r.context.trips[0].minutes > 10  # обрано дальше SHOP_B (~2,4 км), а не найближче SHOP_A


def test_unknown_place_gets_average_travel_and_tip():
    r = plan([T("Зустріч", 60, category="work", location="Неіснуюче місце")])
    assert any("не знайшла" in tip for tip in r.context.tips)
    assert r.context.trips[0].source == "average" and r.context.trips[0].minutes == 20  # пішки
    assert any(t.title == "Дорога: Неіснуюче місце" for t in r.tasks)
    assert any("у середньому" in w.text for w in r.warnings)


def test_no_home_address_tip_and_average():
    r = plan([T("Спортзал", 60, location="Спортзал")], ctx=PlanContextInput(city="Львів", transport="transit"))
    assert any("адресу дому" in tip for tip in r.context.tips)
    assert r.context.trips[0].source == "average" and r.context.trips[0].minutes == 30  # транспорт


def test_maps_down_plan_still_built_with_average_travel():
    r = plan([T("Спортзал", 60, location="Спортзал")], geocoder=FakeGeocoder(PLACES, down=True))
    assert any(t.title == "Спортзал" for t in r.tasks)
    assert any("карт" in w.text for w in r.warnings)
    assert r.context.trips[0].source == "average"


def test_router_down_uses_distance_estimate():
    router = FallbackRouter(FakeRouter(down=True), EstimatedRouter())
    r = plan([T("Спортзал", 60, location="Спортзал")], router=router)
    assert r.context.trips[0].source == "estimate"
    assert any("приблизно" in w.text for w in r.warnings)


def test_long_walk_suggests_transport():
    r = plan([T("Спортзал", 60, location="Спортзал")])  # ~5 км → 50 хв у FakeRouter
    assert any("зручніше громадським" in w.text for w in r.warnings)
    r = plan([T("Спортзал", 60, location="Спортзал")], ctx=PlanContextInput(home="вул. Тестова 1", transport="transit"))
    assert not any("зручніше громадським" in w.text for w in r.warnings)


def test_user_described_commute_disables_auto_travel():
    r = plan([T("Дорога на роботу", 20, category="commute"), T("Спортзал", 60, location="Спортзал")],
             message="20 хв дорога на роботу, спортзал")
    assert not r.context.trips
    assert any("описав сам" in w.text for w in r.warnings)


def test_same_place_as_home_has_no_travel():
    places = dict(PLACES, **{"квартира сусіда": [HOME]})
    r = plan([T("Допомогти сусіду", 30, location="Квартира сусіда")], geocoder=FakeGeocoder(places))
    assert not r.context.trips


# ---------- погода ----------

def test_rain_also_extends_average_travel():
    r = plan([T("Зустріч", 60, location="Неіснуюче місце")], weather=FakeWeather(RAIN))
    assert r.context.trips[0].minutes == 25  # 20 × 1,2 → округлено вгору до 5


def test_rain_adds_20_percent_to_travel():
    dry = plan([T("Спортзал", 60, location="Спортзал")])
    wet = plan([T("Спортзал", 60, location="Спортзал")], weather=FakeWeather(RAIN))
    assert wet.context.trips[0].minutes > dry.context.trips[0].minutes
    assert any("20%" in w.text for w in wet.warnings)


def test_heat_moves_outdoor_task_to_evening():
    r = plan([T("Пробіжка", 40, category="leisure", outdoor=True)], weather=FakeWeather(HEAT))
    assert to_minutes(by_title(r, "Пробіжка").start) >= to_minutes("17:00")
    assert any("Спека" in w.text for w in r.warnings)


def test_rain_warns_about_outdoor_task():
    r = plan([T("Пробіжка", 40, category="leisure", outdoor=True)], weather=FakeWeather(RAIN))
    assert any("Пробіжка" in w.text and "надворі" in w.text for w in r.warnings)


def test_weather_failure_does_not_break_plan():
    r = plan([T("Пробіжка", 40, outdoor=True)], weather=FakeWeather(error=True))
    assert r.tasks and any("Погоду не вдалося" in w.text for w in r.warnings)


# ---------- AI: mock витягує місце ----------

@pytest.mark.parametrize("message,title,location", [
    ("спортзал на Сихові 60 хв", "Спортзал", "спортзал"),
    ("зайти в Сільпо", "Зайти в Сільпо", "Сільпо"),
    ("Пари 9:00-10:30 в корпусі на Бандери 12", "Пари", "корпусі на Бандери 12"),
    ("прибрати кімнату", "Прибрати кімнату", None),
    ("20 хв дорога на роботу", "20 хв дорога на роботу", None),
])
def test_mock_extracts_location(message, title, location):
    from app.domain.models import ExtractionQuery
    r = asyncio.run(MockExtractor().extract(ExtractionQuery(message)))
    task = r.tasks[0]
    assert task.location == location


def test_location_normalization():
    assert T("A", location="  вдома ").location is None
    assert T("A", location="Сільпо   на  Наукової").location == "Сільпо на Наукової"
    assert T("A", location=123).location is None


# ---------- адаптери карт (httpx.MockTransport замість мережі) ----------

def test_nominatim_parses_and_sorts_by_distance():
    def handler(request):
        assert "LifeBuddy" in request.headers["user-agent"]
        assert "Львів" in request.url.params["q"]
        return httpx.Response(200, json=[
            {"lat": str(SHOP_B.lat), "lon": str(SHOP_B.lon), "display_name": "Сільпо, вул. Б, Львів, Україна"},
            {"lat": str(SHOP_A.lat), "lon": str(SHOP_A.lon), "display_name": "Сільпо, вул. А, Львів, Україна"},
        ])
    geo = NominatimGeocoder("https://nominatim.test", "LifeBuddy-test", transport=httpx.MockTransport(handler))
    points = asyncio.run(geo.search("Сільпо", HOME, "Львів"))
    assert points[0].label == "Сільпо, вул. А, Львів"


@pytest.mark.parametrize("response", [httpx.Response(503), httpx.Response(200, text="not json")])
def test_nominatim_failure_is_maps_unavailable(response):
    geo = NominatimGeocoder("https://nominatim.test", "ua", transport=httpx.MockTransport(lambda r: response))
    with pytest.raises(MapsUnavailableError):
        asyncio.run(geo.search("Сільпо"))


def test_nominatim_timeout_is_maps_unavailable():
    def handler(request):
        raise httpx.ConnectTimeout("timeout", request=request)
    geo = NominatimGeocoder("https://nominatim.test", "ua", transport=httpx.MockTransport(handler))
    with pytest.raises(MapsUnavailableError):
        asyncio.run(geo.search("Сільпо"))


@pytest.mark.parametrize("transport,profile,expected", [
    ("walk", "foot", 20), ("bike", "bike", 20), ("car", "car", 25), ("transit", "car", 40),
])
def test_osrm_profiles_and_transport_adjustments(transport, profile, expected):
    def handler(request):
        assert f"/routed-{profile}/route/v1/driving/" in request.url.path
        return httpx.Response(200, json={"code": "Ok", "routes": [{"duration": 1200}]})  # 20 хв
    router = OsrmRouter("https://osrm.test", "ua", transport=httpx.MockTransport(handler))
    est = asyncio.run(router.travel(HOME, GYM, transport))
    assert est.minutes == expected and est.source == "osrm"


def test_osrm_no_route_is_maps_unavailable():
    handler = httpx.MockTransport(lambda r: httpx.Response(200, json={"code": "NoRoute", "routes": []}))
    with pytest.raises(MapsUnavailableError):
        asyncio.run(OsrmRouter("https://osrm.test", "ua", transport=handler).travel(HOME, GYM, "walk"))


def test_estimated_router_is_monotonic_by_transport():
    walk = asyncio.run(EstimatedRouter().travel(HOME, GYM, "walk")).minutes
    bike = asyncio.run(EstimatedRouter().travel(HOME, GYM, "bike")).minutes
    assert walk > bike >= 5


# ---------- API ----------

@pytest.fixture
def api_context():
    app.dependency_overrides[get_context_service] = lambda: ContextService(FakeGeocoder(PLACES), FakeRouter(),
                                                                           FakeWeather(RAIN))
    yield
    app.dependency_overrides.clear()


def test_api_plan_with_context_returns_context_block(api_context):
    r = client.post("/api/plan", json={
        "message": "Підйом 8:00. Пари 9:30-12:00 в корпус, спортзал на Спортзал 60 хв, обід, 23:00 лягти спати",
        "context": {"home": "вул. Тестова 1", "city": "Львів", "transport": "walk", "date": "2026-12-08"}})
    body = r.json()
    assert r.status_code == 200
    assert body["context"]["weather"]["description"] == "Дощ"
    assert body["context"]["travel_total_min"] > 0
    assert any(t["category"] == "commute" for t in body["tasks"])


def test_api_plan_without_context_has_no_context_key(api_context):
    body = client.post("/api/plan", json={"message": "прибрати кімнату"}).json()
    assert "context" not in body


@pytest.mark.parametrize("ctx,fragment", [
    ({"transport": "plane"}, "transport"),
    ({"date": "08.12.2026"}, "РРРР-ММ-ДД"),
    ({"date": "2026-02-30"}, "Некоректна дата"),
    ({"places": {"Сільпо": "десь"}}, "широта"),
    ({"home": "x" * 201}, "home"),
])
def test_api_context_validation(api_context, ctx, fragment):
    r = client.post("/api/plan", json={"message": "прибрати кімнату", "context": ctx})
    assert r.status_code == 422
    assert fragment in str(r.json())


def test_health_reports_maps_provider():
    assert client.get("/health").json()["maps_provider"] in ("osm", "estimate", "off")



# ---------- дефект: AI вигадав «Дорогу на навчання» → дорога до спортзалу не рахувалась ----------

def test_ai_invented_commute_is_dropped_when_user_did_not_mention_travel():
    tasks = [T("Дорога на навчання", 60, type="fixed", load="low", category="commute",
               fixed_start="08:00", fixed_end="09:00"),
             T("Пари", 0, type="fixed", load="high", category="study", fixed_start="09:00", fixed_end="12:00",
               location="Корпус"),
             T("Спортзал", 60, category="leisure", location="Спортзал")]
    service = PlanService(FakeExtractor(ExtractionResult(tasks=tasks, wake_time="07:00", sleep_time="23:00")),
                          context_service=ContextService(FakeGeocoder(PLACES), FakeRouter(), None))
    r = asyncio.run(service.create_plan(PlanInput(
        message="Пари 9:00-12:00 в корпусі, спортзал на Сихові 60 хв", context=CTX)))
    assert not any(t.title == "Дорога на навчання" for t in r.tasks)
    assert {tr.task for tr in r.context.trips} == {"Пари", "Спортзал"}
    assert any(t.title == "Дорога: Спортзал" for t in r.tasks)


def test_user_written_commute_is_kept():
    tasks = [T("Дорога на роботу", 20, category="commute"), T("Спортзал", 60, location="Спортзал")]
    service = PlanService(FakeExtractor(ExtractionResult(tasks=tasks, wake_time="07:00", sleep_time="23:00")),
                          context_service=ContextService(FakeGeocoder(PLACES), FakeRouter(), None))
    r = asyncio.run(service.create_plan(PlanInput(message="20 хв дорога на роботу, спортзал", context=CTX)))
    assert any(t.title == "Дорога на роботу" for t in r.tasks)
    assert not r.context.trips



# ---------- поза домом без конкретного місця → середній час ----------

def test_away_task_without_home_gets_average_travel_without_geocoding():
    geo = FakeGeocoder(PLACES)
    r = plan([T("Купити продукти", 30, category="chores", away=True)], geocoder=geo,
             ctx=PlanContextInput(transport="car"))  # без адреси дому
    trip = r.context.trips[0]
    assert (trip.place, trip.source, trip.minutes) == ("поза домом", "average", 20)
    assert any(t.title == "Дорога: місце справи" for t in r.tasks)
    assert geo.calls == []


def test_away_task_of_unknown_type_gets_average_and_tip():
    r = plan([T("Зустрітися з другом", 60, category="other", away=True)])
    assert r.context.trips[0].source == "average"
    assert any("допиши, де це" in tip for tip in r.context.tips)


def test_mock_marks_errands_as_away():
    from app.domain.models import ExtractionQuery
    r = asyncio.run(MockExtractor().extract(ExtractionQuery("купити продукти, прибрати кімнату, зайти в Сільпо")))
    flags = {t.title: (t.away, t.location) for t in r.tasks}
    assert flags["Купити продукти"] == (True, None)
    assert flags["Прибрати кімнату"] == (False, None)
    assert flags["Зайти в Сільпо"] == (False, "Сільпо")



# ---------- якість уточнень: район — не питаємо; мережа — найближчий заклад ----------

# ---------- D41: Бадді сам обирає заклад біля району і пише адресу ----------

SYKHIV = GeoPoint(49.790, 24.055, "Сихів, Сихівський район", "boundary")
GYM_SYKHIV = GeoPoint(49.792, 24.058, "Sport Life, вулиця Хуторівка 4", "leisure")
GYM_CENTER = GeoPoint(49.841, 24.031, "Фітнес у центрі", "leisure")


def test_venue_is_chosen_near_area_not_the_district_itself():
    geo = FakeGeocoder(dict(PLACES, **{"сихів": [SYKHIV], "fitness centre": [GYM_CENTER, GYM_SYKHIV]}))
    r = plan([T("Спортзал", 60, category="leisure", location="спортзал", area="Сихів")], geocoder=geo)
    trip = r.context.trips[0]
    assert trip.address == GYM_SYKHIV.label  # біля Сихова, а не найближчий до дому в центрі
    assert any("я обрала спортзал біля «Сихів»" in tip for tip in r.context.tips)
    assert not r.context.clarifications


def test_no_venue_near_area_goes_to_district_with_tip():
    far_gym = GeoPoint(49.95, 23.85, "Фітнес за містом", "leisure")  # далі за 8 км від Сихова
    geo = FakeGeocoder(dict(PLACES, **{"сихів": [SYKHIV], "fitness centre": [far_gym]}))
    r = plan([T("Спортзал", 60, location="спортзал", area="Сихів")], geocoder=geo)
    assert r.context.trips[0].address == SYKHIV.label
    assert any("до району" in tip for tip in r.context.tips)


def test_away_errand_picks_nearest_supermarket():
    r = plan([T("Купити продукти", 30, category="chores", away=True)])
    assert r.context.trips[0].address == SHOP_A.label
    assert any("супермаркет" in tip for tip in r.context.tips)


def test_api_returns_tips_and_address():
    app.dependency_overrides[get_context_service] = lambda: ContextService(FakeGeocoder(PLACES), FakeRouter(), None)
    try:
        body = client.post("/api/plan", json={"message": "зайти в Сільпо",
                                              "context": {"home": "вул. Тестова 1", "city": "Львів"}}).json()
    finally:
        app.dependency_overrides.clear()
    assert body["context"]["trips"][0]["address"] == SHOP_A.label
    assert body["context"]["tips"] and body["context"]["clarifications"] == []


def test_nominatim_searches_near_home_first_then_wider():
    calls = []

    def handler(request):
        calls.append(dict(request.url.params))
        if request.url.params.get("bounded") == "1":
            return httpx.Response(200, json=[])  # поруч нічого — тоді ширше
        return httpx.Response(200, json=[{"lat": "49.80", "lon": "24.05", "display_name": "Сільпо, Далеко",
                                          "category": "shop"}])
    geo = NominatimGeocoder("https://nominatim.test", "ua", transport=httpx.MockTransport(handler))
    geo._throttle._min_interval = 0
    points = asyncio.run(geo.search("Сільпо", HOME, "Львів"))
    assert len(calls) == 2 and calls[0]["bounded"] == "1" and "bounded" not in calls[1]
    assert calls[0]["limit"] == "10"
    assert points[0].kind == "shop"



# ---------- дефект з ручного тестування: обід о 7:00 ----------

def test_flexible_lunch_is_not_scheduled_in_the_morning():
    from app.services.scheduler import build_schedule
    tasks = [T("Обід", 20, category="food", load="low", priority=1), T("Прибрати кімнату", 40, category="chores")]
    lunch = next(t for t in build_schedule(tasks, "07:00", "23:00").tasks if t.title == "Обід")
    assert to_minutes(lunch.start) >= to_minutes("11:30")
