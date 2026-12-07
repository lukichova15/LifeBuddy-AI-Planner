"""ЛР5: тести нової архітектури сценарію POST /api/plan.

Жоден тест не звертається до мережі, Gemini SDK не викликається: провайдер підміняється FakeExtractor
через конструктор PlanService або через FastAPI dependency_overrides.
"""
import asyncio
import json
import os
from pathlib import Path

os.environ["AI_PROVIDER"] = "mock"  # тести не ходять у мережу

import pytest
from fastapi.testclient import TestClient

from app.api.dependencies import get_extractor
from app.api.error_handlers import map_domain_error
from app.core.config import Settings
from app.domain.errors import (AIInvalidResponseError, AINotConfiguredError, AITimeoutError,
                               AIUnavailableError, CityNotFoundError, ExternalServiceError)
from app.domain.models import ExtractionQuery, PlanInput
from app.infrastructure.providers.factory import build_extractor
from app.infrastructure.providers.fallback import FallbackExtractor
from app.infrastructure.providers.gemini import GeminiExtractor, parse_ai_response
from app.infrastructure.providers.mock import MockExtractor
from app.main import app
from app.services.plan_service import FALLBACK_WARNING, NO_TASKS_ADVICE, PlanService
from tests.fakes import FakeClock, FakeExtractor, failing, sample_result

client = TestClient(app, raise_server_exceptions=False)
GOLDEN = json.loads((Path(__file__).parent / "golden" / "plan_responses.json").read_text(encoding="utf-8"))


@pytest.fixture(autouse=True)
def clear_overrides():
    yield
    app.dependency_overrides.clear()


def run(coro):
    return asyncio.run(coro)


# ---------- PlanService без FastAPI і без мережі ----------

def test_service_builds_plan_with_fake_provider():
    fake = FakeExtractor()
    result = run(PlanService(fake, clock=FakeClock()).create_plan(PlanInput(message="пари, обід, лабораторна")))

    titles = [t.title for t in result.tasks]
    assert {"Пари", "Обід", "Лабораторна"} <= set(titles)
    assert (result.day_start, result.day_end) == ("08:00", "23:00")  # з відповіді провайдера
    assert result.provider == "fake" and result.fallback_used is False
    assert result.advice == "Не забудь відпочити після пар."
    assert result.processing_ms == 250  # годинник підмінено — результат детермінований


def test_service_passes_domain_query_to_provider_not_http_schema():
    fake = FakeExtractor()
    run(PlanService(fake).create_plan(PlanInput(message="текст", day_start="09:00", day_end="21:00",
                                                fallback_day_start="06:00", fatigue_level=2)))
    assert fake.calls == [ExtractionQuery(message="текст", day_start="09:00", day_end="21:00")]


def test_service_explicit_bounds_and_fatigue_level_are_applied():
    tired = run(PlanService(FakeExtractor()).create_plan(
        PlanInput(message="x", day_start="09:00", day_end="20:00", fatigue_level=1)))
    assert (tired.day_start, tired.day_end) == ("09:00", "20:00")
    assert any("1/5" in w.text for w in tired.warnings)


def test_service_with_empty_extraction_returns_no_tasks_advice():
    from app.domain.models import ExtractionResult
    result = run(PlanService(FakeExtractor(result=ExtractionResult())).create_plan(PlanInput(message="сумно")))
    assert result.tasks == [] and result.warnings == [] and result.advice == NO_TASKS_ADVICE


def test_service_does_not_swallow_provider_error():
    with pytest.raises(AITimeoutError):
        run(PlanService(failing(AITimeoutError("slow"))).create_plan(PlanInput(message="x")))


@pytest.mark.parametrize("provider", [MockExtractor(), FakeExtractor()], ids=["mock", "fake"])
def test_implementations_are_interchangeable(provider):
    result = run(PlanService(provider).create_plan(PlanInput(message="Пари з 9 до 12, обід, зробити лабораторну")))
    assert any(t.title == "Пари" for t in result.tasks)
    assert result.provider == provider.name


# ---------- Помилки: технічна → доменна категорія → HTTP ----------

@pytest.mark.parametrize("error", [
    AINotConfiguredError("GEMINI_API_KEY is not set"),
    AITimeoutError("no answer in 25s"),
    AIUnavailableError("AI request failed: ConnectError"),
    AIInvalidResponseError("invalid AI response"),
])
def test_every_ai_error_category_becomes_controlled_503(error):
    app.dependency_overrides[get_extractor] = lambda: failing(error)
    r = client.post("/api/plan", json={"message": "купити продукти"})
    assert r.status_code == 503
    assert r.json() == {"error": "AI-сервіс тимчасово недоступний. Спробуйте ще раз.", "code": "ai_unavailable"}
    assert error.detail not in r.text  # технічні деталі не виходять за межі сервера


def test_domain_error_mapping_table():
    assert map_domain_error(CityNotFoundError("Місто не знайдено."))[::2] == (404, "not_found")
    assert map_domain_error(ExternalServiceError("Погода недоступна."))[::2] == (503, "external_unavailable")
    assert map_domain_error(AIInvalidResponseError("x"))[::2] == (503, "ai_unavailable")


def test_unexpected_exception_is_500_without_details():
    app.dependency_overrides[get_extractor] = lambda: failing(RuntimeError("bug with secret token"))
    r = client.post("/api/plan", json={"message": "купити продукти"})
    assert r.status_code == 500 and r.json()["code"] == "internal_error"
    assert "secret" not in r.text


# ---------- RealProvider (Gemini) без мережі: підмінений клієнт SDK ----------

class _FakeModels:
    def __init__(self, behaviour):
        self._behaviour = behaviour

    async def generate_content(self, **kwargs):
        return await self._behaviour(**kwargs)


def _gemini_with(behaviour, timeout=1.0) -> GeminiExtractor:
    g = GeminiExtractor.__new__(GeminiExtractor)  # без справжнього genai.Client і ключа
    g._client = type("C", (), {"aio": type("A", (), {"models": _FakeModels(behaviour)})()})()
    g._model, g._timeout = "test-model", timeout
    return g


def test_gemini_without_key_is_not_configured_error():
    with pytest.raises(AINotConfiguredError):
        GeminiExtractor(api_key="", model="m", timeout=1)


def test_gemini_maps_timeout_sdk_failure_and_bad_json():
    async def slow(**_):
        await asyncio.sleep(1)

    async def broken(**_):
        raise ConnectionError("network down")

    async def garbage(**_):
        return type("R", (), {"text": "не JSON"})()

    q = ExtractionQuery(message="x")
    with pytest.raises(AITimeoutError):
        run(_gemini_with(slow, timeout=0.01).extract(q))
    with pytest.raises(AIUnavailableError):
        run(_gemini_with(broken).extract(q))
    with pytest.raises(AIInvalidResponseError):
        run(_gemini_with(garbage).extract(q))


def test_gemini_success_parses_json_and_ignores_service_fields():
    payload = json.dumps({"tasks": [{"title": "Книга", "duration_min": 30, "type": "flexible", "load": "low",
                                     "category": "leisure", "priority": 3}],
                          "advice": "ok", "provider": "hacked", "fallback_used": True})

    async def good(**kwargs):
        assert kwargs["model"] == "test-model" and "Книга" in kwargs["contents"]
        return type("R", (), {"text": payload})()

    result = run(_gemini_with(good).extract(ExtractionQuery(message="Книга")))
    assert [t.title for t in result.tasks] == ["Книга"]
    assert result.provider is None and result.fallback_used is False
    assert parse_ai_response(payload).provider is None


# ---------- Composition root ----------

def _settings(**kw) -> Settings:
    return Settings(_env_file=None, **kw)


def test_factory_mock_mode():
    assert isinstance(build_extractor(_settings(ai_provider="mock")), MockExtractor)


def test_factory_gemini_without_key_and_without_fallback_fails_like_lab4():
    with pytest.raises(AINotConfiguredError):
        build_extractor(_settings(ai_provider="gemini", gemini_api_key="", ai_fallback_enabled=False))


def test_factory_gemini_without_key_with_fallback_answers_by_mock():
    extractor = build_extractor(_settings(ai_provider="gemini", gemini_api_key="", ai_fallback_enabled=True))
    assert isinstance(extractor, FallbackExtractor) and extractor.name == "gemini"
    result = run(extractor.extract(ExtractionQuery(message="купити продукти")))
    assert result.fallback_used and result.provider == "mock"


# ---------- Контрольне розширення: FallbackExtractor ----------

def test_fallback_not_used_when_primary_works():
    primary = FakeExtractor(name="gemini")
    result = run(FallbackExtractor(primary, MockExtractor()).extract(ExtractionQuery(message="x")))
    assert result == sample_result() and result.fallback_used is False


def test_fallback_used_when_primary_fails():
    result = run(FallbackExtractor(failing(AIUnavailableError("429")), MockExtractor())
                 .extract(ExtractionQuery(message="Купити продукти")))
    assert result.fallback_used and result.provider == "mock"
    assert [t.title for t in result.tasks] == ["Купити продукти"]


def test_fallback_error_propagates_when_both_fail():
    both = FallbackExtractor(failing(AITimeoutError("t")), failing(AIUnavailableError("down"), name="mock"))
    with pytest.raises(AIUnavailableError):
        run(both.extract(ExtractionQuery(message="x")))


def test_fallback_does_not_hide_bugs():
    fb = FakeExtractor(name="mock")
    with pytest.raises(RuntimeError):
        run(FallbackExtractor(failing(RuntimeError("bug")), fb).extract(ExtractionQuery(message="x")))
    assert fb.calls == []  # резерв не викликали


def test_api_fallback_gives_200_with_mock_plan_and_warning():
    """Наскрізно: Gemini «впав» → відповідь як у mock-режимі (еталон до рефакторингу) + попередження."""
    app.dependency_overrides[get_extractor] = lambda: FallbackExtractor(failing(AITimeoutError("t")),
                                                                        MockExtractor())
    golden = GOLDEN["real_day"]
    r = client.post("/api/plan", json=golden["request"])
    body = r.json()

    assert r.status_code == 200 and body["provider"] == "mock"
    assert body["warnings"][0] == {"level": "warning", "text": FALLBACK_WARNING}
    assert body["tasks"] == golden["response"]["tasks"]
    assert body["warnings"][1:] == golden["response"]["warnings"]


def test_api_returns_503_when_primary_and_fallback_fail():
    app.dependency_overrides[get_extractor] = lambda: FallbackExtractor(
        failing(AITimeoutError("t")), failing(AIUnavailableError("down"), name="mock"))
    r = client.post("/api/plan", json={"message": "купити продукти"})
    assert r.status_code == 503 and r.json()["code"] == "ai_unavailable"


def test_health_reports_fallback_mode():
    from app.core.config import get_settings
    app.dependency_overrides[get_settings] = lambda: _settings(ai_provider="gemini", ai_fallback_enabled=True)
    body = client.get("/health").json()
    body.pop("maps_provider", None)  # ЛР6 додала це поле (docs/api-contract.md, «Зміни в ЛР6»)
    assert body == {"status": "ok", "ai_provider": "gemini", "ai_fallback": True}
    app.dependency_overrides[get_settings] = lambda: _settings(ai_provider="mock")
    assert client.get("/health").json()["ai_fallback"] is False
