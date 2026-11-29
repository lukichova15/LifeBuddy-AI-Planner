"""POST /api/plan — текст → AI → планувальник → розклад з порадами.
POST /api/analyze — повторний аналіз плану після ручного редагування."""
import time
from typing import Protocol

from fastapi import APIRouter, Depends

from app.config import get_settings
from app.models import (AnalyzeRequest, AnalyzeResponse, ErrorResponse, ExtractionResult, PlanRequest,
                        PlanResponse, to_minutes)
from app.services.ai_extractor import GeminiExtractor
from app.services.analysis import analyze
from app.services.mock_extractor import MockExtractor
from app.services.scheduler import build_schedule

router = APIRouter(prefix="/api", tags=["plan"])

DEFAULT_DAY_START = "07:00"
DEFAULT_DAY_END = "23:00"


class Extractor(Protocol):
    name: str

    async def extract(self, req: PlanRequest) -> ExtractionResult: ...


_extractor: Extractor | None = None


def get_extractor() -> Extractor:
    global _extractor
    if _extractor is None:
        s = get_settings()
        if s.ai_provider == "gemini":
            _extractor = GeminiExtractor(s.gemini_api_key, s.gemini_model, s.ai_timeout_seconds)
        else:
            _extractor = MockExtractor()
    return _extractor


def _resolve_day(req: PlanRequest, extraction: ExtractionResult) -> tuple[str, str]:
    """Межі дня: задані примусово → згадані в повідомленні → з налаштувань застосунку → 07:00–23:00."""
    start = req.day_start or extraction.wake_time or req.fallback_day_start or DEFAULT_DAY_START
    end = req.day_end or extraction.sleep_time or req.fallback_day_end or DEFAULT_DAY_END
    if to_minutes(start) >= to_minutes(end):
        end = "23:59" if req.day_end is None else end  # напр. сон після півночі
    if to_minutes(start) >= to_minutes(end):
        start, end = DEFAULT_DAY_START, DEFAULT_DAY_END
    return start, end


def _drop_unrequested(tasks: list, message: str) -> list:
    """Захист від вигаданих справ: AI схильний додавати «підготовку до сну», коли бачить час сну."""
    text = message.lower()
    return [t for t in tasks if not ("до сну" in t.title.lower() and "до сну" not in text)]


def _dedupe(tasks: list) -> list:
    """AI іноді повторює справу, згадану двічі, — лишаємо перше входження."""
    seen, unique = set(), []
    for t in tasks:
        key = " ".join(t.title.lower().split())
        if key not in seen:
            seen.add(key)
            unique.append(t)
    return unique


@router.post(
    "/plan",
    response_model=PlanResponse,
    responses={422: {"model": ErrorResponse}, 503: {"model": ErrorResponse}},
    summary="Скласти план дня з повідомлення",
)
async def create_plan(req: PlanRequest, extractor: Extractor = Depends(get_extractor)) -> PlanResponse:
    started = time.perf_counter()
    extraction = await extractor.extract(req)
    day_start, day_end = _resolve_day(req, extraction)
    tasks = _dedupe(_drop_unrequested(extraction.tasks, req.message))
    if tasks:
        scheduled = build_schedule(tasks, day_start, day_end, fatigue_level=req.fatigue_level).tasks
        warnings, energy = analyze(scheduled, day_start, day_end, fatigue_level=req.fatigue_level)
    else:  # справ не знайдено — не малюємо день із самого «вільного часу»
        scheduled, warnings, energy = [], [], []

    if not scheduled:
        advice = ("Не вдалося знайти в повідомленні конкретних справ. "
                  "Опишіть, що потрібно зробити, наприклад: «купити продукти, прибрати кімнату».")
    else:
        advice = extraction.advice.strip() or "План готовий. Не забувай про відпочинок!"

    return PlanResponse(
        day_start=day_start,
        day_end=day_end,
        tasks=scheduled,
        warnings=warnings,
        energy=energy,
        advice=advice,
        provider=extractor.name,
        processing_ms=int((time.perf_counter() - started) * 1000),
    )


@router.post(
    "/analyze",
    response_model=AnalyzeResponse,
    responses={422: {"model": ErrorResponse}},
    summary="Перерахувати поради і прогноз енергії для зміненого плану",
)
def analyze_plan(req: AnalyzeRequest) -> AnalyzeResponse:
    warnings, energy = analyze(req.tasks, req.day_start, req.day_end, fatigue_level=req.fatigue_level)
    return AnalyzeResponse(warnings=warnings, energy=energy)
