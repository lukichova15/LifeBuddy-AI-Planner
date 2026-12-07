"""ЛР6, варіант Б: правки плану через чат — парсер (mock), детермінований редактор, сервіс, API, оцінка."""
import asyncio
import os

os.environ["AI_PROVIDER"] = "mock"

import pytest
from fastapi.testclient import TestClient

from app.api.dependencies import get_edit_parser
from app.domain.edit import EditOp, EditParseResult, EditQuery
from app.domain.errors import AIInvalidResponseError, AITimeoutError
from app.domain.models import ScheduledTask, to_minutes
from app.infrastructure.providers.edit_mock import MockEditParser
from app.infrastructure.providers.fallback import FallbackEditParser
from app.infrastructure.providers.gemini import parse_edit_response
from app.main import app
from app.services.edit_service import EditInput, EditService
from app.services.plan_editor import EditRejected, apply_op, group_plan, resolve_target
from scripts.eval_edit import evaluate, load_dataset, summary

client = TestClient(app, raise_server_exceptions=False)
DATA = load_dataset()
PLAN: list[ScheduledTask] = DATA["plan"]
DS, DE = DATA["day_start"], DATA["day_end"]


def find(tasks, title):
    return next(t for t in tasks if t.title == title)


def no_overlaps(tasks):
    spans = sorted((to_minutes(t.start), to_minutes(t.end)) for t in tasks if not t.overflow)
    return all(b1 <= a2 for (_, b1), (a2, _) in zip(spans, spans[1:]))


class FakeEditParser:
    def __init__(self, result=None, error=None, name="fake"):
        self.name = name
        self._result = result
        self._error = error

    async def parse(self, query):
        if self._error:
            raise self._error
        return self._result


# ---------- mock-парсер ----------

@pytest.mark.parametrize("command,expected", [
    ("перенеси спортзал на 18:00", {"op": "move", "target": "спортзал", "start": "18:00"}),
    ("видали книгу", {"op": "delete", "target": "книгу"}),
    ("скороти прибирання до 20 хв", {"op": "resize", "target": "прибирання", "duration_min": 20}),
    ("подовж обід на пів години", {"op": "resize", "target": "обід", "delta_min": 30}),
    ("постав лабораторну на 7 вечора", {"op": "move", "target": "лабораторну", "start": "19:00"}),
    ("перенеси зал на вечір", {"op": "move", "target": "зал", "earliest": "17:00"}),
    ("прибери прибирання з плану", {"op": "delete", "target": "прибирання"}),
])
def test_mock_parser(command, expected):
    r = asyncio.run(MockEditParser().parse(EditQuery(command, [], DS, DE)))
    assert r.understood
    assert r.ops[0].model_dump(exclude_none=True, exclude_defaults=True) | {"op": r.ops[0].op} == expected


def test_mock_parser_not_understood_gives_hint():
    r = asyncio.run(MockEditParser().parse(EditQuery("хочу морозиво", [], DS, DE)))
    assert not r.understood and r.ops == [] and "перенеси" in r.reply


# ---------- пошук цілі ----------

@pytest.mark.parametrize("query,expected", [
    ("лаба", "Лабораторна"), ("зал", "Спортзал"), ("прибирання", "Прибрати кімнату"), ("книгу", "Почитати книгу"),
    ("Вечеря", "Вечеря"),
])
def test_resolve_target(query, expected):
    assert resolve_target(query, [g.title for g in group_plan(PLAN)]) == expected


def test_resolve_target_unknown():
    with pytest.raises(EditRejected):
        resolve_target("басейн", [g.title for g in group_plan(PLAN)])


def test_travel_is_grouped_with_its_task():
    g = next(g for g in group_plan(PLAN) if g.title == "Спортзал")
    assert g.pre.title == "Дорога: Спортзал" and g.post.title == "Дорога додому" and g.travel == (30, 30)
    assert "Дорога додому" not in [g.title for g in group_plan(PLAN)]


# ---------- редактор ----------

def test_move_to_exact_time_moves_travel_too_and_displaces_flexible():
    tasks, msg = apply_op(PLAN, EditOp(op="move", target="Спортзал", start="19:30"), DS, DE)
    gym = find(tasks, "Спортзал")
    assert (gym.start, gym.end, gym.type) == ("19:30", "20:30", "flexible")
    assert find(tasks, "Дорога: Спортзал").end == "19:30"
    assert "Почитати книгу" in msg  # заважала — зсунута, і користувач про це знає
    assert no_overlaps(tasks)


def test_fixed_task_is_never_overwritten():
    with pytest.raises(EditRejected, match="Пари"):
        apply_op(PLAN, EditOp(op="move", target="Лабораторна", start="10:00"), DS, DE)


def test_fixed_task_moves_only_when_named():
    tasks, _ = apply_op(PLAN, EditOp(op="move", target="Пари", start="10:00"), DS, DE)
    pary = find(tasks, "Пари")
    assert (pary.start, pary.end, pary.type) == ("10:00", "13:00", "fixed")
    assert no_overlaps(tasks)


def test_untouched_tasks_keep_place_and_type():
    tasks, _ = apply_op(PLAN, EditOp(op="delete", target="Почитати книгу"), DS, DE)
    for t in PLAN:
        if t.title != "Почитати книгу":
            same = [x for x in tasks if x.title == t.title and x.start == t.start]
            assert same and same[0].type == t.type and same[0].end == t.end
    assert all(t.title != "Почитати книгу" for t in tasks)


def test_delete_removes_attached_travel():
    tasks, _ = apply_op(PLAN, EditOp(op="delete", target="Спортзал"), DS, DE)
    assert not any(t.title in ("Спортзал", "Дорога: Спортзал") for t in tasks)
    assert sum(t.title == "Дорога додому" for t in tasks) == 1  # лишилася тільки дорога з пар


def test_resize_absolute_and_delta():
    tasks, msg = apply_op(PLAN, EditOp(op="resize", target="Прибрати кімнату", duration_min=20), DS, DE)
    t = find(tasks, "Прибрати кімнату")
    assert (t.start, t.end) == ("17:30", "17:50") and "скорочено" in msg
    tasks, _ = apply_op(PLAN, EditOp(op="resize", target="Обід", delta_min=30), DS, DE)
    assert find(tasks, "Обід").end == "13:40"
    assert find(tasks, "Лабораторна").start != "13:30" or find(tasks, "Обід").end <= "13:30"
    assert no_overlaps(tasks)


def test_move_after_other_task():
    tasks, _ = apply_op(PLAN, EditOp(op="move", target="Обід", after="Спортзал"), DS, DE)
    assert to_minutes(find(tasks, "Обід").start) >= to_minutes("17:30")


def test_move_into_window_without_room_is_rejected():
    with pytest.raises(EditRejected, match="немає місця"):
        apply_op(PLAN, EditOp(op="move", target="Спортзал", deadline="12:00"), DS, DE)


def test_add_task_at_time_and_free_slot():
    tasks, msg = apply_op(PLAN, EditOp(op="add", title="Дзвінок мамі", duration_min=15, start="21:00"), DS, DE)
    assert (find(tasks, "Дзвінок мамі").start, find(tasks, "Дзвінок мамі").end) == ("21:00", "21:15")
    tasks, _ = apply_op(PLAN, EditOp(op="add", title="Медитація", duration_min=10, category="rest"), DS, DE)
    assert find(tasks, "Медитація") and no_overlaps(tasks)


def test_add_duplicate_is_rejected():
    with pytest.raises(EditRejected):
        apply_op(PLAN, EditOp(op="add", title="Вечеря", duration_min=30), DS, DE)


def test_free_time_is_recomputed():
    tasks, _ = apply_op(PLAN, EditOp(op="delete", target="Почитати книгу"), DS, DE)
    free = [t for t in tasks if t.category == "free"]
    assert any(t.start <= "20:00" and t.end >= "20:30" for t in free)


# ---------- сервіс ----------

def run_edit(parser, command="x", tasks=PLAN):
    return asyncio.run(EditService(parser).edit(EditInput(command, DS, DE, tasks)))


def test_service_is_atomic_when_second_op_fails():
    ops = [EditOp(op="delete", target="Почитати книгу"), EditOp(op="move", target="Лабораторна", start="10:00")]
    r = run_edit(FakeEditParser(EditParseResult(ops=ops)))
    assert not r.applied and r.tasks == PLAN and "План не змінено" in r.message


def test_service_not_understood_returns_plan_unchanged():
    r = run_edit(FakeEditParser(EditParseResult(ops=[], understood=False, reply="Що саме змінити?")))
    assert not r.applied and r.tasks == PLAN and r.message == "Що саме змінити?" and r.warnings is not None


def test_service_fallback_note():
    parser = FallbackEditParser(FakeEditParser(error=AITimeoutError("t"), name="gemini"), MockEditParser())
    r = run_edit(parser, "видали книгу")
    assert r.applied and r.provider == "mock" and r.message.startswith("AI зараз недоступний")


def test_service_error_without_fallback_propagates():
    with pytest.raises(AITimeoutError):
        run_edit(FakeEditParser(error=AITimeoutError("t")))


# ---------- відповідь Gemini ----------

def test_gemini_edit_response_parsing_drops_invalid_ops():
    r = parse_edit_response('{"ops":[{"op":"move","target":"Зал","start":"18:00"},{"op":"move"},'
                            '{"op":"resize","target":"Обід"}],"understood":true,"reply":"Готово"}')
    assert [o.op for o in r.ops] == ["move"]


def test_gemini_edit_bad_json_is_controlled_error():
    with pytest.raises(AIInvalidResponseError):
        parse_edit_response("не json")


# ---------- API ----------

def body(command="видали книгу", tasks=None):
    return {"command": command, "day_start": DS, "day_end": DE,
            "tasks": [t.model_dump() for t in (tasks if tasks is not None else PLAN)]}


def test_api_edit_applied():
    r = client.post("/api/plan/edit", json=body("видали книгу і перенеси зал на вечір"))
    data = r.json()
    assert r.status_code == 200 and data["applied"] and len(data["changes"]) == 2
    assert data["provider"] == "mock" and data["energy"]


def test_api_edit_not_understood_is_200_with_hint():
    data = client.post("/api/plan/edit", json=body("хочу морозиво")).json()
    assert data["applied"] is False and data["ops"] == [] and len(data["tasks"]) == len(PLAN)


@pytest.mark.parametrize("payload,fragment", [
    (body(""), "порожньою"),
    (body("x" * 301), "задовга"),
    (body(tasks=[]), "План порожній"),
    ({**body(), "day_start": "25:00"}, "ГГ:ХХ"),
])
def test_api_edit_validation(payload, fragment):
    r = client.post("/api/plan/edit", json=payload)
    assert r.status_code == 422 and fragment in str(r.json())


def test_api_edit_503_when_ai_fails_without_fallback():
    app.dependency_overrides[get_edit_parser] = lambda: FakeEditParser(error=AITimeoutError("t"))
    try:
        r = client.post("/api/plan/edit", json=body())
        assert r.status_code == 503 and r.json()["code"] == "ai_unavailable"
    finally:
        app.dependency_overrides.clear()


# ---------- контрольний набір (критерій приймання для mock) ----------

def test_eval_dataset_mock_meets_acceptance():
    rows = asyncio.run(evaluate(MockEditParser(), load_dataset()))
    s = summary(rows)
    assert s["total"] == 20
    assert s["invariant_violations"] == 0  # жодна команда не ламає план
    assert s["accuracy"] >= 0.80  # критерій для резервного (mock) розбору, див. docs/lab6/spec.md


# ---------- GeminiEditParser з підміненим SDK (як у ЛР5) ----------

def _edit_parser_with(generate, timeout=1.0):
    from app.infrastructure.providers.gemini import GeminiEditParser
    p = GeminiEditParser.__new__(GeminiEditParser)
    p._client = type("C", (), {"aio": type("A", (), {"models": type("M", (), {"generate_content": staticmethod(generate)})()})()})()
    p._model, p._timeout = "test-model", timeout
    return p


def test_gemini_edit_parser_sends_titles_and_maps_errors():
    async def good(**kwargs):
        assert "- Спортзал" in kwargs["contents"] and "перенеси зал" in kwargs["contents"]
        return type("R", (), {"text": '{"ops":[{"op":"move","target":"Спортзал","start":"18:00"}],'
                                      '"understood":true,"reply":"Переніс"}'})()

    async def slow(**_):
        await asyncio.sleep(1)

    async def broken(**_):
        raise ConnectionError("down")

    q = EditQuery("перенеси зал на 18:00", ["Спортзал", "Обід"], DS, DE)
    r = asyncio.run(_edit_parser_with(good).parse(q))
    assert r.ops[0].target == "Спортзал" and r.provider is None
    from app.domain.errors import AIUnavailableError
    with pytest.raises(AITimeoutError):
        asyncio.run(_edit_parser_with(slow, timeout=0.01).parse(q))
    with pytest.raises(AIUnavailableError):
        asyncio.run(_edit_parser_with(broken).parse(q))
