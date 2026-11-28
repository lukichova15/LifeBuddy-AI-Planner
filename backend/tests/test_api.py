import os

os.environ["AI_PROVIDER"] = "mock"  # тести не ходять у мережу

import pytest
from fastapi.testclient import TestClient

from app.errors import AIServiceError
from app.main import app
from app.models import ExtractedTask
from app.routers.plan import get_extractor
from app.services.ai_extractor import parse_ai_response
from app.services.scheduler import build_schedule

client = TestClient(app, raise_server_exceptions=False)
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
])
def test_validation_errors(payload, fragment):
    r = client.post("/api/plan", json=payload)
    assert r.status_code == 422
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
    # 08:00–09:00 вільно → пари → перерва 14:00–14:20 → підготовка
    assert [(t.title, t.start) for t in res.tasks] == [
        ("Пари", "09:00"), ("Відпочинок", "14:00"), ("Підготовка", "14:20")]


def test_scheduler_overflow_goes_to_unscheduled():
    tasks = [
        ExtractedTask(title="Курсова", duration_min=600, type="flexible", load="high", priority=1),
        ExtractedTask(title="Читати", duration_min=30, type="flexible", load="low", priority=3),
    ]
    res = build_schedule(tasks, "18:00", "22:00")
    assert res.unscheduled == ["Курсова"]
    assert [t.title for t in res.tasks] == ["Читати"]


REAL_DAY = ("Підйом 7:30, сніданок, душ, домашні справи, збори на роботу, 20 хв дорога на роботу, "
            "9:00 - 10:30 англійська, робота  10:30-19:00, обід 12:30 - 13:00, онлайн пара 16:25-17:45, "
            "20 хв дорога додому + зайти в продуктовий, приготувати вечерю поїсти, відпочити зробити лабораторну, "
            "домашні справи, книга, підготовка до сну 23:30 лягти спати")


def test_real_day_keeps_basic_needs():
    body = client.post("/api/plan", json={"message": REAL_DAY}).json()
    assert (body["day_start"], body["day_end"]) == ("07:30", "23:30")  # з повідомлення, а не 08–22
    starts = {t["title"]: t["start"] for t in body["tasks"]}
    assert starts["Дорога додому + зайти в продуктовий"] == "19:00"  # одразу після роботи
    assert starts["Приготувати вечерю поїсти"] >= "18:00"
    for basic in ("Сніданок", "Дорога на роботу", "Приготувати вечерю поїсти", "Підготовка до сну"):
        assert basic not in body["unscheduled"]


def test_scheduler_respects_earliest():
    tasks = [
        ExtractedTask(title="Вечеря", duration_min=40, type="flexible", load="low", priority=1, earliest="18:00"),
        ExtractedTask(title="Прибрати", duration_min=45, type="flexible", load="medium", priority=2),
    ]
    res = build_schedule(tasks, "08:00", "22:00")
    starts = {t.title: t.start for t in res.tasks}
    assert starts == {"Прибрати": "08:00", "Вечеря": "18:00"}


def test_explicit_day_bounds_override_message():
    body = client.post("/api/plan", json={"message": REAL_DAY, "day_start": "06:00", "day_end": "23:00"}).json()
    assert (body["day_start"], body["day_end"]) == ("06:00", "23:00")


def test_real_day_lab_beats_book():
    body = client.post("/api/plan", json={"message": REAL_DAY}).json()
    titles = [t["title"] for t in body["tasks"]]
    assert titles.count("Домашні справи") == 1
    assert "Відпочити" in titles  # відпочинок — базова потреба
    assert "Зробити лабораторну" in titles and body["unscheduled"] == ["Книга"]
    starts = {t["title"]: t["start"] for t in body["tasks"]}
    assert starts["Збори на роботу"] < "08:40"  # до виходу з дому, а не ввечері
