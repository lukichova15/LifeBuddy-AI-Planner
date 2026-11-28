"""POST /api/plan — основний сценарій: текст → AI → планувальник → розклад."""
import time
from typing import Protocol

from fastapi import APIRouter, Depends

from app.config import get_settings
from app.models import ErrorResponse, ExtractionResult, PlanRequest, PlanResponse, to_minutes
from app.services.ai_extractor import GeminiExtractor
from app.services.mock_extractor import MockExtractor
from app.services.scheduler import build_schedule

router = APIRouter(prefix="/api", tags=["plan"])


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


DEFAULT_DAY_START = "07:00"
DEFAULT_DAY_END = "23:00"


def _resolve_day(req: PlanRequest, extraction: ExtractionResult) -> tuple[str, str]:
    """Межі дня: явно задані в запиті → згадані в повідомленні (підйом/сон) → типові 07:00–23:00."""
    start = req.day_start or extraction.wake_time or DEFAULT_DAY_START
    end = req.day_end or extraction.sleep_time or DEFAULT_DAY_END
    if to_minutes(start) >= to_minutes(end):
        # напр. «лягти о 00:30» — сон після півночі; MVP планує в межах однієї доби
        end = "23:59" if req.day_end is None else end
    if to_minutes(start) >= to_minutes(end):
        start, end = DEFAULT_DAY_START, DEFAULT_DAY_END
    return start, end


def _dedupe(tasks: list) -> list:
    """AI іноді повторює справу, згадану двічі, — лишаємо перше входження."""
    seen, unique = set(), []
    for t in tasks:
        key = " ".join(t.title.lower().split())
        if key not in seen:
            seen.add(key)
            unique.append(t)
    return unique


def _compose_advice(ai_advice: str, rests: int, unscheduled: list[str], has_tasks: bool) -> str:
    if not has_tasks:
        return ("Не вдалося знайти в повідомленні конкретних справ. "
                "Опишіть, що потрібно зробити, наприклад: «купити продукти, прибрати кімнату».")
    parts = [ai_advice.strip()] if ai_advice.strip() else []
    if rests:
        parts.append(f"Додано перерв: {rests}, щоб не працювати понад 2 години поспіль.")
    if unscheduled:
        parts.append("Не вмістилося в день: " + ", ".join(unscheduled) + ". Варто перенести на інший день.")
    return " ".join(parts) or "План готовий. Не забувайте про відпочинок!"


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
    extraction.tasks = _dedupe(extraction.tasks)
    schedule = build_schedule(extraction.tasks, day_start, day_end)
    return PlanResponse(
        day_start=day_start,
        day_end=day_end,
        tasks=schedule.tasks,
        unscheduled=schedule.unscheduled,
        advice=_compose_advice(extraction.advice, schedule.rests_added, schedule.unscheduled, bool(extraction.tasks)),
        provider=extractor.name,
        processing_ms=int((time.perf_counter() - started) * 1000),
    )
