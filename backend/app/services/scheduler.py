"""Детермінований планувальник: розставляє задачі у вільні слоти і додає перерви.

Алгоритм:
1. Фіксовані задачі ставляться на свій час.
2. Гнучкі розставляються за пріоритетом (1 — базові потреби, 2 — навчання й побут, 3 — решта),
   у межах пріоритету — у порядку з повідомлення. Кожна задача займає найраніший вільний слот,
   що не раніше earliest і закінчується не пізніше deadline. Тому менш важливі справи
   не можуть «з'їсти» місце, потрібне для важливіших.

Контроль втоми:
- розумова праця (high), що йде впритул (проміжок < 15 хв), утворює «серію навантаження»;
- будь-яка інша діяльність (побут, їжа, дорога) або вільний проміжок >= 15 хв серію переривають —
  зміна виду діяльності теж є відпочинком для мозку;
- якщо важка задача зробить серію довшою за 2 години, перед нею ставиться перерва 20 хв.
"""
from dataclasses import dataclass, field

from app.models import ExtractedTask, ScheduledTask, to_hhmm, to_minutes

MAX_HEAVY_STREAK = 120
REST_MIN = 20
IDLE_RESETS_STREAK = 15


@dataclass
class ScheduleResult:
    tasks: list[ScheduledTask] = field(default_factory=list)
    unscheduled: list[str] = field(default_factory=list)
    rests_added: int = 0


@dataclass
class _Slot:
    start: int
    end: int
    load: str
    kind: str  # fixed | flexible | rest
    title: str

    @property
    def breaks_streak(self) -> bool:
        return self.load != "high" or self.kind == "rest"


def _overlaps(placed: list[_Slot], a: int, b: int) -> bool:
    return any(s.start < b and a < s.end for s in placed)


def _chain_before(placed: list[_Slot], cur: int) -> int:
    """Скільки хвилин важкого навантаження йде впритул перед моментом cur."""
    total = 0
    while True:
        prev = max((s for s in placed if s.end <= cur), key=lambda s: (s.end, -s.start), default=None)
        if prev is None or cur - prev.end >= IDLE_RESETS_STREAK or prev.breaks_streak:
            return total
        total += prev.end - prev.start
        cur = prev.start


def _chain_after(placed: list[_Slot], cur: int) -> int:
    """Скільки хвилин важкого навантаження йде впритул після моменту cur."""
    total = 0
    while True:
        nxt = min((s for s in placed if s.start >= cur), key=lambda s: (s.start, -s.end), default=None)
        if nxt is None or nxt.start - cur >= IDLE_RESETS_STREAK or nxt.breaks_streak:
            return total
        total += nxt.end - nxt.start
        cur = nxt.end


def _place(task: ExtractedTask, placed: list[_Slot], day_start: int, day_end: int) -> bool:
    duration = task.duration_min
    lo = max(day_start, to_minutes(task.earliest) if task.earliest else day_start)
    hi = min(day_end, to_minutes(task.deadline) if task.deadline else day_end)
    if lo + duration > hi:
        return False

    heavy = task.load == "high"
    # кандидати на початок: найраніший допустимий момент і кінець кожної вже поставленої справи
    candidates = sorted({lo} | {s.end for s in placed if lo <= s.end <= hi})
    for c in candidates:
        start, with_rest = c, False
        if heavy:
            before = _chain_before(placed, c)
            if before > 0 and before + duration > MAX_HEAVY_STREAK:
                start, with_rest = c + REST_MIN, True
        end = start + duration
        if end > hi or _overlaps(placed, c, end):
            continue
        if heavy:
            before = 0 if with_rest else _chain_before(placed, start)
            after = _chain_after(placed, end)
            if after > 0 and before + duration + after > MAX_HEAVY_STREAK:
                continue  # поставити сюди — означає працювати понад 2 години без перерви
        if with_rest:
            placed.append(_Slot(c, c + REST_MIN, "low", "rest", "Відпочинок"))
        placed.append(_Slot(start, end, task.load, "flexible", task.title))
        return True
    return False


def build_schedule(extracted: list[ExtractedTask], day_start: str, day_end: str) -> ScheduleResult:
    start, end = to_minutes(day_start), to_minutes(day_end)
    placed: list[_Slot] = [
        _Slot(to_minutes(t.fixed_start), to_minutes(t.fixed_end), t.load, "fixed", t.title)
        for t in extracted if t.type == "fixed"
    ]
    # sorted стабільний: при однаковому пріоритеті зберігається порядок з повідомлення
    flexible = sorted((t for t in extracted if t.type == "flexible"), key=lambda t: t.priority)

    result = ScheduleResult()
    for task in flexible:
        if not _place(task, placed, start, end):
            result.unscheduled.append(task.title)

    placed.sort(key=lambda s: (s.start, s.end))
    result.tasks = [
        ScheduledTask(title=s.title, start=to_hhmm(s.start), end=to_hhmm(s.end), type=s.kind, load=s.load)
        for s in placed
    ]
    result.rests_added = sum(1 for s in placed if s.kind == "rest")
    return result
