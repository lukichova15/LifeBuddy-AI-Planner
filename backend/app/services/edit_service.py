"""EditService — ЛР6, варіант Б: «правки плану через чат» («перенеси спортзал на ранок»).

Порядок: парсер (Gemini / mock) → операції EditOp → детермінований редактор (plan_editor) → аналізатор.
Атомарність: якщо хоч одну операцію виконати неможливо, план повертається без змін з поясненням.
Сервіс не знає ні про FastAPI, ні про Gemini SDK (EditParser приходить ззовні).
"""
import time
from collections.abc import Callable
from dataclasses import dataclass, field

from app.domain.edit import EditOp, EditQuery
from app.domain.interfaces import EditParser
from app.domain.models import EnergyPoint, PlanWarning, ScheduledTask
from app.services.analysis import analyze
from app.services.plan_editor import EditRejected, apply_op, group_plan

FALLBACK_NOTE = "AI зараз недоступний, тому команду розібрав резервний алгоритм."


@dataclass(frozen=True)
class EditInput:
    command: str
    day_start: str
    day_end: str
    tasks: list[ScheduledTask]
    fatigue_level: int | None = None


@dataclass
class EditResult:
    applied: bool
    message: str
    tasks: list[ScheduledTask]
    warnings: list[PlanWarning]
    energy: list[EnergyPoint]
    provider: str
    processing_ms: int
    changes: list[str] = field(default_factory=list)
    ops: list[EditOp] = field(default_factory=list)
    fallback_used: bool = False


class EditService:
    def __init__(self, parser: EditParser, clock: Callable[[], float] = time.perf_counter):
        self._parser = parser
        self._clock = clock

    async def edit(self, data: EditInput) -> EditResult:
        started = self._clock()
        titles = [g.title for g in group_plan(data.tasks)]
        parsed = await self._parser.parse(EditQuery(data.command, titles, data.day_start, data.day_end))
        provider = parsed.provider or self._parser.name

        tasks, changes, applied, message = data.tasks, [], False, parsed.reply
        if parsed.understood and parsed.ops:
            try:
                current = data.tasks
                for op in parsed.ops:
                    current, change = apply_op(current, op, data.day_start, data.day_end, data.fatigue_level)
                    changes.append(change)
                tasks, applied = current, True
                message = " ".join(changes)
            except EditRejected as e:
                message = f"{e} План не змінено."
        elif not message:
            message = "Не зрозуміла, що змінити в плані. Спробуй, наприклад: «перенеси спортзал на 18:00»."
        if parsed.fallback_used:
            message = f"{FALLBACK_NOTE} {message}"

        warnings, energy = analyze(tasks, data.day_start, data.day_end, fatigue_level=data.fatigue_level)
        return EditResult(applied=applied, message=message.strip(), tasks=tasks, warnings=warnings, energy=energy,
                          provider=provider, processing_ms=int((self._clock() - started) * 1000),
                          changes=changes, ops=parsed.ops if applied else [], fallback_used=parsed.fallback_used)
