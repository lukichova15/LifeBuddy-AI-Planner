"""PlanService — прикладний сценарій «скласти план дня з повідомлення».

Порядок: провайдер AI витягує справи → правила очищення (вигадані й повторені справи) →
межі дня → детермінований планувальник → аналізатор → порада.
Сервіс отримує TaskExtractor ззовні (constructor injection) і не знає ні про FastAPI, ні про Gemini SDK.
Помилки провайдера (AIServiceError) не перехоплює: їх перетворює на HTTP api/error_handlers.py.
"""
import time
from collections.abc import Callable

from app.domain.interfaces import TaskExtractor
from app.domain.models import (EnergyPoint, ExtractedTask, ExtractionResult, PlanInput, PlanResult, PlanWarning,
                               ScheduledTask, to_minutes)
from app.services.analysis import analyze
from app.services.context_service import ContextService
from app.services.scheduler import build_schedule

DEFAULT_DAY_START = "07:00"
DEFAULT_DAY_END = "23:00"
NO_TASKS_ADVICE = ("Не вдалося знайти в повідомленні конкретних справ. "
                   "Опишіть, що потрібно зробити, наприклад: «купити продукти, прибрати кімнату».")
DEFAULT_ADVICE = "План готовий. Не забувай про відпочинок!"
FALLBACK_WARNING = ("AI зараз недоступний, тому план склав резервний алгоритм. Він розуміє лише типові "
                    "формулювання — перевір, чи нічого не загубилось, або спробуй ще раз пізніше.")


def resolve_day(req: PlanInput, extraction: ExtractionResult) -> tuple[str, str]:
    """Межі дня: задані примусово → згадані в повідомленні → з налаштувань застосунку → 07:00–23:00."""
    start = req.day_start or extraction.wake_time or req.fallback_day_start or DEFAULT_DAY_START
    end = req.day_end or extraction.sleep_time or req.fallback_day_end or DEFAULT_DAY_END
    if to_minutes(start) >= to_minutes(end):
        end = "23:59" if req.day_end is None else end  # напр. сон після півночі
    if to_minutes(start) >= to_minutes(end):
        start, end = DEFAULT_DAY_START, DEFAULT_DAY_END
    return start, end


def drop_unrequested(tasks: list[ExtractedTask], message: str) -> list[ExtractedTask]:
    """Захист від вигаданих справ: AI схильний додавати «підготовку до сну», коли бачить час сну."""
    text = message.lower()
    return [t for t in tasks if not ("до сну" in t.title.lower() and "до сну" not in text)]


TRAVEL_WORDS = ("дорог", "доїх", "доїзд", "їхати", "їду", "поїзд", "маршрутк", "автобус", "метро", "трамва", "тролейбус",
                "пішки", "добират", "commute")


def drop_invented_commute(tasks: list[ExtractedTask], message: str) -> list[ExtractedTask]:
    """ЛР6: з контекстом дорогу рахує backend. Якщо користувач про дорогу не писав, а AI її додав —
    прибираємо, інакше спрацює правило «дорогу описано вручну» і справжня дорога не порахується."""
    text = message.lower()
    if any(w in text for w in TRAVEL_WORDS):
        return tasks
    return [t for t in tasks if t.category != "commute"]


def dedupe(tasks: list[ExtractedTask]) -> list[ExtractedTask]:
    """AI іноді повторює справу, згадану двічі, — лишаємо перше входження."""
    seen, unique = set(), []
    for t in tasks:
        key = " ".join(t.title.lower().split())
        if key not in seen:
            seen.add(key)
            unique.append(t)
    return unique


class PlanService:
    def __init__(self, extractor: TaskExtractor, clock: Callable[[], float] = time.perf_counter,
                 context_service: ContextService | None = None):
        self._extractor = extractor
        self._clock = clock
        self._context = context_service  # ЛР6: використовується лише якщо в запиті є context

    async def create_plan(self, data: PlanInput) -> PlanResult:
        started = self._clock()
        extraction = await self._extractor.extract(data.to_query())
        day_start, day_end = resolve_day(data, extraction)
        tasks = dedupe(drop_unrequested(extraction.tasks, data.message))

        report = None
        if data.context is not None and self._context is not None and tasks:
            tasks = drop_invented_commute(tasks, data.message)
            tasks, report = await self._context.prepare(tasks, data.context, day_start, day_end)

        scheduled: list[ScheduledTask]
        warnings: list[PlanWarning]
        energy: list[EnergyPoint]
        if tasks:
            scheduled = build_schedule(tasks, day_start, day_end, fatigue_level=data.fatigue_level).tasks
            if report is not None:
                scheduled = self._context.finalize(scheduled, report)
            warnings, energy = analyze(scheduled, day_start, day_end, fatigue_level=data.fatigue_level)
        else:  # справ не знайдено — не малюємо день із самого «вільного часу»
            scheduled, warnings, energy = [], [], []

        if report is not None:  # пояснення змін від контексту — після критичних, перед іншими порадами
            extra = [PlanWarning(level="info", text=t) for t in report.adjustments]
            critical = [w for w in warnings if w.level == "critical"]
            warnings = critical + extra + [w for w in warnings if w.level != "critical"]

        if extraction.fallback_used:  # позначка для UI через наявне поле warnings — без зміни контракту
            warnings = [PlanWarning(level="warning", text=FALLBACK_WARNING), *warnings]

        advice = (extraction.advice.strip() or DEFAULT_ADVICE) if scheduled else NO_TASKS_ADVICE
        return PlanResult(
            day_start=day_start,
            day_end=day_end,
            tasks=scheduled,
            warnings=warnings,
            energy=energy,
            advice=advice,
            provider=extraction.provider or self._extractor.name,
            processing_ms=int((self._clock() - started) * 1000),
            fallback_used=extraction.fallback_used,
            context=report,
        )


class AnalysisService:
    """Повторний аналіз плану після ручних правок. Без AI і без мережі — тому без залежностей."""

    def analyze(self, tasks: list[ScheduledTask], day_start: str, day_end: str,
                fatigue_level: int | None = None) -> tuple[list[PlanWarning], list[EnergyPoint]]:
        return analyze(tasks, day_start, day_end, fatigue_level=fatigue_level)
