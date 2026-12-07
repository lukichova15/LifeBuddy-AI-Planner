import os

os.environ["AI_PROVIDER"] = "mock"  # тести не ходять у мережу

import pytest
from fastapi.testclient import TestClient

from app.domain.errors import AIServiceError
from app.main import app
from app.domain.models import ExtractedTask, to_minutes
from app.api.dependencies import get_extractor
from app.infrastructure.providers.gemini import parse_ai_response
from app.services.scheduler import build_schedule

client = TestClient(app, raise_server_exceptions=False)
REAL_DAY = ("Підйом 7:30, сніданок, душ, домашні справи, збори на роботу, 20 хв дорога на роботу, "
            "9:00 - 10:30 англійська, робота  10:30-19:00, обід 12:30 - 13:00, онлайн пара 16:25-17:45, "
            "20 хв дорога додому + зайти в продуктовий, приготувати вечерю поїсти, відпочити зробити лабораторну, "
            "домашні справи, книга, підготовка до сну 23:30 лягти спати")
VALID = {"message": "Завтра пари з 9 до 14. Купити продукти, прибрати кімнату і підготуватись до контрольної"}


@pytest.fixture(autouse=True)
def clear_overrides():
    yield
    app.dependency_overrides.clear()


def test_health():
    r = client.get("/health")
    assert r.status_code == 200 and r.json()["status"] == "ok"


def test_valid_plan():
    r = client.post("/api/plan", json=VALID)
    assert r.status_code == 200
    body = r.json()
    titles = [t["title"] for t in body["tasks"]]
    assert {"Пари", "Купити продукти", "Прибрати кімнату", "Підготуватись до контрольної"} <= set(titles)
    assert body["provider"] == "mock" and body["unscheduled"] == []


@pytest.mark.parametrize("payload, fragment", [
    ({"message": "   "}, "порожнім"),
    ({}, "обов'язковим"),
    ({"message": "x", "day_start": "20:00", "day_end": "08:00"}, "раніше"),
    ({"message": "x", "day_start": "8 ранку"}, "ГГ:ХХ"),
    ({"message": 123}, "рядком"),
    ({"message": "x", "fatigue_level": 0}, "від 1 до 5"),
    ({"message": "x", "fatigue_level": 6}, "від 1 до 5"),
    ({"message": "x", "fatigue_level": "abc"}, "Некоректне значення"),
])
def test_validation_errors(payload, fragment):
    r = client.post("/api/plan", json=payload)
    assert r.status_code == 422
    assert r.json()["code"] == "validation_error"
    assert fragment in r.json()["error"]


def test_broken_json_body():
    r = client.post("/api/plan", content="{not json", headers={"Content-Type": "application/json"})
    assert r.status_code == 422 and r.json()["code"] == "validation_error"


def test_ai_failure_is_controlled():
    class Failing:
        name = "failing"

        async def extract(self, req):
            raise AIServiceError("secret internal details")

    app.dependency_overrides[get_extractor] = lambda: Failing()
    r = client.post("/api/plan", json=VALID)
    assert r.status_code == 503
    assert "secret" not in r.text


def test_invalid_ai_json_raises_controlled_error():
    with pytest.raises(AIServiceError):
        parse_ai_response("це не JSON")


def test_no_tasks_found():
    r = client.post("/api/plan", json={"message": "мені сьогодні сумно"})
    assert r.status_code == 200
    assert r.json()["tasks"] == [] and "Не вдалося" in r.json()["advice"]


def test_scheduler_adds_rest_after_long_heavy_block():
    tasks = [
        ExtractedTask(title="Пари", duration_min=1, type="fixed", load="high", fixed_start="09:00", fixed_end="14:00"),
        ExtractedTask(title="Підготовка", duration_min=120, type="flexible", load="high", priority=1),
    ]
    res = build_schedule(tasks, "08:00", "22:00")
    # пари → перерва 14:00–14:20 → підготовка; решта — вільний час
    assert [(t.title, t.start) for t in res.tasks if t.category != "free"] == [
        ("Пари", "09:00"), ("Відпочинок", "14:00"), ("Підготовка", "14:20")]


def test_scheduler_compresses_instead_of_dropping():
    tasks = [
        ExtractedTask(title="Курсова", duration_min=300, type="flexible", load="high", priority=2),
        ExtractedTask(title="Читати", duration_min=60, type="flexible", load="low", priority=3),
    ]
    res = build_schedule(tasks, "18:00", "22:00")
    by_title = {t.title: t for t in res.tasks}
    assert {"Курсова", "Читати"} <= set(by_title)  # нічого не викинуто
    assert by_title["Читати"].compressed  # спершу скорочується найменш важливе
    assert not any(t.overflow for t in res.tasks)


def test_scheduler_overflow_when_impossible():
    tasks = [ExtractedTask(title=f"Справа {i}", duration_min=60, type="flexible", load="low", priority=1)
             for i in range(6)]
    res = build_schedule(tasks, "20:00", "21:00")  # 6 справ навіть по 15 хв не влізуть у годину
    assert len([t for t in res.tasks if t.title.startswith("Справа")]) == 6
    assert any(t.overflow for t in res.tasks)


def test_real_day_keeps_basic_needs():
    body = client.post("/api/plan", json={"message": REAL_DAY}).json()
    assert (body["day_start"], body["day_end"]) == ("07:30", "23:30")
    starts = {t["title"]: t["start"] for t in body["tasks"]}
    assert starts["Дорога додому + зайти в продуктовий"] == "19:00"
    assert starts["Приготувати вечерю поїсти"] >= "18:00"
    assert body["unscheduled"] == []


def test_scheduler_respects_earliest():
    tasks = [
        ExtractedTask(title="Вечеря", duration_min=40, type="flexible", load="low", priority=1, earliest="18:00"),
        ExtractedTask(title="Прибрати", duration_min=45, type="flexible", load="medium", priority=2),
    ]
    res = build_schedule(tasks, "08:00", "22:00")
    starts = {t.title: t.start for t in res.tasks if t.category != "free"}
    assert starts == {"Прибрати": "08:00", "Вечеря": "18:00"}


def test_explicit_day_bounds_override_message():
    body = client.post("/api/plan", json={"message": REAL_DAY, "day_start": "06:00", "day_end": "23:00"}).json()
    assert (body["day_start"], body["day_end"]) == ("06:00", "23:00")


def test_real_day_everything_is_placed():
    body = client.post("/api/plan", json={"message": REAL_DAY}).json()
    titles = [t["title"] for t in body["tasks"]]
    chores = [t for t in titles if t.startswith("Домашні справи")]
    assert chores and all("(" in t for t in chores) or chores == ["Домашні справи"]  # одна справа, можливо частинами
    for title in ("Відпочити", "Зробити лабораторну", "Підготовка до сну"):
        assert title in titles
    assert any(t.startswith("Книга") for t in titles)
    starts = {t["title"]: t["start"] for t in body["tasks"]}
    assert starts["Збори на роботу"] < "08:40"
    assert body["energy"] and 0 <= min(p["level"] for p in body["energy"]) <= 100


def _task(title, start, end, load="low", category="other", type_="flexible"):
    return {"title": title, "start": start, "end": end, "type": type_, "load": load, "category": category}


def test_analyze_warns_about_food_rest_and_sleep():
    tasks = [_task("Робота", "08:00", "20:00", "high", "work", "fixed"),
             _task("Лабораторна", "20:00", "23:30", "high", "study")]
    body = client.post("/api/analyze", json={"day_start": "07:00", "day_end": "23:00", "tasks": tasks}).json()
    texts = " ".join(w["text"] for w in body["warnings"])
    assert "їжі" in texts and "відпочинок" in texts and "сну" in texts
    assert body["warnings"][0]["level"] == "critical"
    assert min(p["level"] for p in body["energy"]) < 30  # прогноз помічає виснаження


def test_analyze_detects_overlaps_after_edit():
    tasks = [_task("Вечеря", "19:00", "19:40", category="food"),
             _task("Прибирання", "19:30", "20:10", "medium", "chores"),
             _task("Відпочинок", "21:00", "22:00", category="rest")]
    body = client.post("/api/analyze", json={"day_start": "07:00", "day_end": "23:00", "tasks": tasks}).json()
    assert any("Перетинаються" in w["text"] for w in body["warnings"])


def test_analyze_validation():
    r = client.post("/api/analyze", json={"day_start": "7 ранку", "day_end": "23:00", "tasks": []})
    assert r.status_code == 422


def test_weather_ok(monkeypatch):
    from app.schemas.weather import WeatherDay, WeatherResponse
    import app.api.routes.weather as weather_router

    async def fake(city):
        return WeatherResponse(city="Київ", current_temp=3.5, description="Хмарно",
                               days=[WeatherDay(date="2026-11-28", t_min=1, t_max=4, rain_probability=70,
                                                description="Дощ")], tip="Візьми парасолю")
    monkeypatch.setattr(weather_router, "get_weather", fake)
    r = client.get("/api/weather", params={"city": "Київ"})
    assert r.status_code == 200 and r.json()["days"][0]["rain_probability"] == 70


def test_weather_service_error_is_controlled(monkeypatch):
    from app.domain.errors import ExternalServiceError
    import app.api.routes.weather as weather_router

    async def broken(city):
        raise ExternalServiceError("Сервіс погоди тимчасово недоступний.")
    monkeypatch.setattr(weather_router, "get_weather", broken)
    r = client.get("/api/weather", params={"city": "Київ"})
    assert r.status_code == 503 and r.json()["code"] == "external_unavailable"


def test_weather_tip_rules():
    from app.schemas.weather import WeatherDay
    from app.services.weather import _tip
    assert "парасолю" in _tip(WeatherDay(date="d", t_min=5, t_max=10, rain_probability=80, description=""))
    assert "тепліше" in _tip(WeatherDay(date="d", t_min=-8, t_max=-2, rain_probability=0, description=""))


def test_meal_goes_after_cooking_and_rest_is_not_squeezed():
    tasks = [
        ExtractedTask(title="Вечеря", duration_min=20, type="flexible", load="low", category="food",
                      priority=1, earliest="19:00"),
        ExtractedTask(title="Відпочити", duration_min=45, type="flexible", load="low", category="rest",
                      priority=1, earliest="19:00"),
        ExtractedTask(title="Приготувати вечерю", duration_min=35, type="flexible", load="medium",
                      category="chores", priority=2, earliest="19:00"),
        ExtractedTask(title="Лабораторна", duration_min=120, type="flexible", load="high",
                      category="study", priority=2, earliest="19:00"),
    ]
    res = build_schedule(tasks, "07:00", "22:00")
    by = {t.title: t for t in res.tasks}
    assert by["Вечеря"].start >= by["Приготувати вечерю"].end
    rest_len = to_minutes(by["Відпочити"].end) - to_minutes(by["Відпочити"].start)
    assert rest_len >= 30


def test_morning_squeeze_does_not_touch_evening():
    tasks = [
        ExtractedTask(title="Сніданок", duration_min=30, type="flexible", load="low", category="food",
                      priority=1, earliest="07:00", deadline="07:30"),
        ExtractedTask(title="Душ", duration_min=20, type="flexible", load="low", category="hygiene",
                      priority=1, earliest="07:00", deadline="07:30"),
        ExtractedTask(title="Відпочити", duration_min=45, type="flexible", load="low", category="rest",
                      priority=1, earliest="19:00"),
    ]
    res = build_schedule(tasks, "07:00", "23:00")
    by = {t.title: t for t in res.tasks}
    assert not by["Відпочити"].compressed  # вранці тісно, але вечірній відпочинок не чіпаємо
    assert by["Сніданок"].compressed or by["Душ"].compressed


def test_whole_active_day_is_covered_and_gaps_used():
    body = client.post("/api/plan", json={"message": REAL_DAY}).json()
    tasks = body["tasks"]
    starts = {t["title"]: t["start"] for t in tasks}
    assert starts.get("Домашні справи (1/2)") == "08:15"  # ранкова дірка використана
    # від підйому до сну немає непокритих проміжків довших за 10 хв
    covered = [False] * (24 * 60)
    for t in tasks:
        if not t["overflow"]:
            for m in range(to_minutes(t["start"]), to_minutes(t["end"])):
                covered[m] = True
    day = covered[to_minutes(body["day_start"]):to_minutes(body["day_end"])]
    longest_gap = max((len(g) for g in "".join("1" if c else "0" for c in day).split("1")), default=0)
    assert longest_gap < 10


def test_splitting_light_task_into_gaps():
    tasks = [
        ExtractedTask(title="Пари", duration_min=1, type="fixed", load="high", category="study",
                      fixed_start="08:30", fixed_end="12:00"),
        ExtractedTask(title="Прибирання", duration_min=50, type="flexible", load="medium",
                      category="chores", priority=2),
    ]
    res = build_schedule(tasks, "08:00", "13:00")
    parts = [t for t in res.tasks if t.title.startswith("Прибирання")]
    assert [p.title for p in parts] == ["Прибирання (1/2)", "Прибирання (2/2)"]
    assert parts[0].start == "08:00" and parts[1].start == "12:00"
    assert not any(p.compressed for p in parts)


def test_compression_gives_time_back_when_free_time_exists():
    """Регресія з оцінки AI (приклад 2): курсова не має лишатися 15 хв при годині вільного часу."""
    tasks = [
        ExtractedTask(title="Пари", duration_min=1, type="fixed", load="high", category="study",
                      fixed_start="08:30", fixed_end="15:00"),
        ExtractedTask(title="Робота", duration_min=1, type="fixed", load="high", category="work",
                      fixed_start="16:00", fixed_end="21:00"),
        ExtractedTask(title="Курсова робота", duration_min=180, type="flexible", load="high", category="study", priority=2),
        ExtractedTask(title="Лабораторна робота", duration_min=90, type="flexible", load="high", category="study", priority=2),
        ExtractedTask(title="Прибирання", duration_min=40, type="flexible", load="medium", category="chores", priority=2),
        ExtractedTask(title="Спортзал", duration_min=60, type="flexible", load="medium", category="leisure", priority=3),
    ]
    res = build_schedule(tasks, "07:30", "23:00")
    compressed = [t for t in res.tasks if t.compressed]
    long_free = [t for t in res.tasks if t.category == "free"
                 and to_minutes(t.end) - to_minutes(t.start) >= 30]
    assert not (compressed and long_free)  # або нічого не скорочено, або вільного часу вже немає
    def total(name):
        return sum(to_minutes(t.end) - to_minutes(t.start) for t in res.tasks if t.title.startswith(name))
    assert total("Курсова") > 15
    assert total("Курсова") >= total("Спортзал")  # важливіше отримує час першим


def test_ai_overload_case_with_sleep_prep_gives_coursework_real_time():
    """Регресія з повторної перевірки: як повертав Gemini, разом із підготовкою до сну о 22:20."""
    tasks = [
        ExtractedTask(title="Пари", duration_min=1, type="fixed", load="high", category="study",
                      fixed_start="08:30", fixed_end="15:00"),
        ExtractedTask(title="Робота", duration_min=1, type="fixed", load="high", category="work",
                      fixed_start="16:00", fixed_end="21:00"),
        ExtractedTask(title="Підготовка до сну", duration_min=20, type="flexible", load="low",
                      category="hygiene", priority=1, earliest="22:20", deadline="23:00"),
        ExtractedTask(title="Курсова робота", duration_min=180, type="flexible", load="high", category="study", priority=2),
        ExtractedTask(title="Прибирання", duration_min=40, type="flexible", load="medium", category="chores", priority=2),
        ExtractedTask(title="Лабораторна робота", duration_min=90, type="flexible", load="high", category="study", priority=2),
        ExtractedTask(title="Спортзал", duration_min=60, type="flexible", load="medium", category="leisure", priority=3),
    ]
    res = build_schedule(tasks, "07:30", "23:00")
    def total(name):
        return sum(to_minutes(t.end) - to_minutes(t.start) for t in res.tasks if t.title.startswith(name))
    assert total("Курсова") >= 45
    assert total("Спортзал") <= total("Курсова")


def test_unrequested_sleep_prep_is_dropped():
    from app.services.plan_service import drop_unrequested as _drop_unrequested
    t = ExtractedTask(title="Підготовка до сну", duration_min=20, type="flexible", load="low")
    assert _drop_unrequested([t], "пари, робота, 23:00 сон") == []
    assert _drop_unrequested([t], "книга, підготовка до сну 23:30") == [t]


def test_lunch_inside_work_is_not_mental_work():
    tasks = [_task("Робота", "10:00", "19:00", "high", "work", "fixed"),
             _task("Обід", "13:00", "14:00", "low", "food", "fixed"),
             _task("Лабораторна", "20:00", "21:30", "high", "study"),
             _task("Вечеря", "19:30", "20:00", "low", "food")]
    body = client.post("/api/analyze", json={"day_start": "07:30", "day_end": "23:30", "tasks": tasks}).json()
    texts = " ".join(w["text"] for w in body["warnings"])
    assert "9 год 30 хв" in texts  # 8 год роботи без обіду + 1,5 год лабораторної


@pytest.mark.parametrize("level", [None, 1, 2, 3, 4, 5])
def test_fatigue_level_accepted_in_plan_and_analyze(level):
    plan_payload = {**VALID, **({"fatigue_level": level} if level is not None else {})}
    r_plan = client.post("/api/plan", json=plan_payload)
    assert r_plan.status_code == 200

    analyze_payload = {
        "day_start": "07:00",
        "day_end": "23:00",
        "tasks": [_task("Справа", "09:00", "10:00")],
        **({"fatigue_level": level} if level is not None else {}),
    }
    r_analyze = client.post("/api/analyze", json=analyze_payload)
    assert r_analyze.status_code == 200


@pytest.mark.parametrize("bad_level, fragment", [
    (0, "від 1 до 5"),
    (6, "від 1 до 5"),
    ("abc", "Некоректне значення"),
])
def test_analyze_rejects_invalid_fatigue_level(bad_level, fragment):
    r = client.post("/api/analyze", json={
        "day_start": "07:00",
        "day_end": "23:00",
        "tasks": [],
        "fatigue_level": bad_level,
    })
    assert r.status_code == 422
    assert r.json()["code"] == "validation_error"
    assert fragment in r.json()["error"]


@pytest.mark.parametrize("level", [1, 2])
def test_scheduler_adds_more_breaks_when_fatigue_is_low(level):
    tasks = [
        ExtractedTask(title="Лекція", duration_min=60, type="flexible", load="high", category="study", priority=2),
        ExtractedTask(title="Лабораторна", duration_min=60, type="flexible", load="high", category="study", priority=2),
    ]
    tired = build_schedule(tasks, "09:00", "15:00", fatigue_level=level)
    rested = build_schedule(tasks, "09:00", "15:00", fatigue_level=4)
    assert tired.rests_added == 1
    assert rested.rests_added == 0
    assert [(t.title, t.start) for t in tired.tasks if t.category != "free"] == [
        ("Лекція", "09:00"), ("Відпочинок", "10:00"), ("Лабораторна", "10:20")
    ]


@pytest.mark.parametrize("level", [3, 4, 5])
def test_scheduler_normal_fatigue_matches_default(level):
    tasks = [
        ExtractedTask(title="Лекція", duration_min=60, type="flexible", load="high", category="study", priority=2),
        ExtractedTask(title="Лабораторна", duration_min=60, type="flexible", load="high", category="study", priority=2),
    ]
    default_res = build_schedule(tasks, "09:00", "15:00")
    leveled_res = build_schedule(tasks, "09:00", "15:00", fatigue_level=level)
    assert leveled_res.tasks == default_res.tasks
    assert leveled_res.rests_added == default_res.rests_added


def test_plan_endpoint_passes_fatigue_level_to_scheduler():
    from app.domain.models import ExtractionResult

    class StubExtractor:
        name = "stub"

        async def extract(self, req):
            return ExtractionResult(tasks=[
                ExtractedTask(title="Курсова", duration_min=60, type="flexible", load="high", category="study"),
                ExtractedTask(title="Лабораторна", duration_min=60, type="flexible", load="high", category="study"),
            ])

    app.dependency_overrides[get_extractor] = lambda: StubExtractor()
    tired = client.post("/api/plan", json={"message": "курсова і лабораторна", "fatigue_level": 2}).json()
    default = client.post("/api/plan", json={"message": "курсова і лабораторна"}).json()

    assert any(t["title"] == "Відпочинок" for t in tired["tasks"])
    assert not any(t["title"] == "Відпочинок" for t in default["tasks"])


@pytest.mark.parametrize("level", [1, 2])
def test_analyze_low_fatigue_lowers_energy_and_adds_advice(level):
    tasks = [
        _task("Сніданок", "08:00", "08:30", category="food"),
        _task("Лабораторна", "09:00", "13:30", "high", "study"),
        _task("Відпочинок", "14:00", "15:00", category="rest"),
    ]
    tired = client.post("/api/analyze", json={
        "day_start": "07:00", "day_end": "23:00", "tasks": tasks, "fatigue_level": level,
    }).json()
    normal = client.post("/api/analyze", json={
        "day_start": "07:00", "day_end": "23:00", "tasks": tasks, "fatigue_level": 4,
    }).json()
    default = client.post("/api/analyze", json={
        "day_start": "07:00", "day_end": "23:00", "tasks": tasks,
    }).json()

    assert tired["energy"][0]["level"] < normal["energy"][0]["level"]
    assert min(p["level"] for p in tired["energy"]) < min(p["level"] for p in normal["energy"])
    assert normal["energy"] == default["energy"]
    assert normal["warnings"] == default["warnings"]
    assert any("сил" in w["text"].lower() or "втом" in w["text"].lower() for w in tired["warnings"])


def test_plan_endpoint_passes_fatigue_level_to_analyzer():
    from app.domain.models import ExtractionResult

    class StubExtractor:
        name = "stub"

        async def extract(self, req):
            return ExtractionResult(tasks=[
                ExtractedTask(title="Сніданок", duration_min=30, type="flexible", load="low", category="food"),
                ExtractedTask(title="Курсова", duration_min=180, type="flexible", load="high", category="study"),
                ExtractedTask(title="Відпочинок", duration_min=30, type="flexible", load="low", category="rest"),
            ])

    app.dependency_overrides[get_extractor] = lambda: StubExtractor()
    tired = client.post("/api/plan", json={"message": "сніданок, курсова, відпочинок", "fatigue_level": 1}).json()
    default = client.post("/api/plan", json={"message": "сніданок, курсова, відпочинок"}).json()

    assert tired["energy"][0]["level"] < default["energy"][0]["level"]
    assert any("1/5" in w["text"] for w in tired["warnings"])


@pytest.mark.parametrize("level", [1, 2])
def test_low_fatigue_has_no_mental_block_over_60_min(level):
    tasks = [
        ExtractedTask(title="Задача 1", duration_min=45, type="flexible", load="high", category="study", priority=2),
        ExtractedTask(title="Задача 2", duration_min=45, type="flexible", load="high", category="study", priority=2),
        ExtractedTask(title="Задача 3", duration_min=60, type="flexible", load="high", category="study", priority=2),
        ExtractedTask(title="Задача 4", duration_min=40, type="flexible", load="high", category="study", priority=2),
    ]
    res = build_schedule(tasks, "08:00", "16:00", fatigue_level=level)

    streak = 0
    prev_end = None
    for t in res.tasks:
        s, e = to_minutes(t.start), to_minutes(t.end)
        if prev_end is not None and s - prev_end >= 15:
            streak = 0
        if t.type == "rest" or t.load != "high":
            streak = 0
        else:
            streak += e - s
            assert streak <= 60
        prev_end = e


def test_real_day_without_fatigue_level_is_unchanged():
    import asyncio
    from app.schemas.plan import PlanRequest
    from app.services.plan_service import dedupe as _dedupe, drop_unrequested as _drop_unrequested, resolve_day as _resolve_day
    from app.services.analysis import analyze
    from app.infrastructure.providers.mock import MockExtractor

    extraction = asyncio.run(MockExtractor().extract(PlanRequest(message=REAL_DAY)))
    day_start, day_end = _resolve_day(PlanRequest(message=REAL_DAY), extraction)
    tasks = _dedupe(_drop_unrequested(extraction.tasks, REAL_DAY))

    res_default = build_schedule(tasks, day_start, day_end)
    warnings_default, energy_default = analyze(res_default.tasks, day_start, day_end)

    for level in (None, 3, 4, 5):
        res_cmp = build_schedule(tasks, day_start, day_end, fatigue_level=level)
        warnings_cmp, energy_cmp = analyze(res_cmp.tasks, day_start, day_end, fatigue_level=level)
        assert res_cmp == res_default
        assert warnings_cmp == warnings_default
        assert energy_cmp == energy_default

    assert (day_start, day_end) == ("07:30", "23:30")
    assert energy_default[0].level == 100
    assert not any("Самооцінка стану" in w.text or "Низький рівень сил" in w.text for w in warnings_default)


@pytest.mark.parametrize("message, expected_title", [
    ("Пари з 14 до 16, потім зустрітись з друзями", "Зустрітись з друзями"),
    ("Пари з 14 до 16, а потім зустрітись з друзями", "Зустрітись з друзями"),
    ("Пари з 14 до 16, і потім зустрітись з друзями", "Зустрітись з друзями"),
    ("Пари з 14 до 16 і потім зустрітись з друзями", "Зустрітись з друзями"),
    ("Пари з 14 до 16, після цього купити продукти", "Купити продукти"),
    ("Пари з 14 до 16, далі прибрати кімнату", "Прибрати кімнату"),
    ("Пари з 14 до 16 потім почитати книгу", "Почитати книгу"),
])
def test_mock_sequence_connectors_stripped_and_scheduled_after_previous(message, expected_title):
    import asyncio
    from app.schemas.plan import PlanRequest
    from app.infrastructure.providers.mock import MockExtractor

    extraction = asyncio.run(MockExtractor().extract(PlanRequest(message=message)))
    follow_up = next(t for t in extraction.tasks if t.title == expected_title)
    assert follow_up.earliest == "16:00"

    body = client.post("/api/plan", json={"message": message}).json()
    tasks = {t["title"]: t for t in body["tasks"]}
    assert expected_title in tasks
    assert not any(
        t["title"].lower().startswith(("потім", "а потім", "і потім", "після цього", "далі"))
        for t in body["tasks"]
    )
    assert tasks[expected_title]["start"] >= "16:00"
