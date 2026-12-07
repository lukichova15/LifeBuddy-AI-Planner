"""Детермінований планувальник: розставляє задачі у вільні слоти, додає перерви і нічого не викидає.

Алгоритм:
1. Фіксовані задачі ставляться на свій час.
2. Гнучкі розставляються за пріоритетом (1 — базові потреби, 2 — навчання й побут, 3 — решта),
   у межах пріоритету — у порядку з повідомлення. Кожна займає найраніший вільний слот,
   що не раніше earliest і закінчується не пізніше deadline.
3. Залежності: справа з after ставиться лише після вказаної (вечеря — після приготування).
4. Якщо щось не вмістилося — скорочуємо лише ті справи, що претендують на той самий проміжок часу,
   спершу найменш важливі (75% → 50% → мінімум) і пробуємо знову. Мінімум — 15 хв, для відпочинку — 30 хв:
   відпочинок, який користувач просив, не урізається до символічного.
5. Справи, які можна ділити (побут, навчання, хобі), ставляться частинами від 15 хв у вільні проміжки:
   легкі — щоб заповнити дірки (15 хв зараз, решта пізніше), розумова праця — лише якщо цілою не влазить.
6. Кожен вільний проміжок від 10 хв, що лишився, стає «Вільним часом» — весь активний день розписаний.
7. Якщо не вміщається навіть так — справа ставиться після кінця дня з позначкою overflow,
   а аналізатор попереджає, що вона заходить на час сну. Вирішує користувач, а не алгоритм.

Контроль втоми: розумова праця (high) впритул понад 2 години → перед наступною ставиться перерва 20 хв.
Будь-яка інша діяльність або вільний проміжок >= 15 хв серію переривають.
"""
from dataclasses import dataclass, field

from app.domain.models import ExtractedTask, ScheduledTask, to_hhmm, to_minutes

MAX_HEAVY_STREAK = 120
LOW_ENERGY_HEAVY_STREAK = 60
REST_MIN = 20
IDLE_RESETS_STREAK = 15
MIN_COMPRESSED = 15
MIN_BY_CATEGORY = {"rest": 30}
NEXT_FACTOR = {1.0: 0.75, 0.75: 0.5, 0.5: 0.0}  # 0.0 = до мінімуму
MEALS = ("вечер", "снідан", "обід")
SPLITTABLE = {"chores", "study", "work", "leisure", "other"}
MIN_CHUNK = 15
MAX_CHUNKS = 3
MIN_FREE_GAP = 10


@dataclass
class ScheduleResult:
    tasks: list[ScheduledTask] = field(default_factory=list)
    rests_added: int = 0


@dataclass
class _Slot:
    start: int
    end: int
    load: str
    kind: str  # fixed | flexible | rest
    title: str
    category: str = "other"
    original: int | None = None
    overflow: bool = False
    group: int | None = None  # індекс справи; кілька слотів з одним group — частини розділеної справи

    @property
    def breaks_streak(self) -> bool:
        return self.load != "high" or self.kind == "rest"


def _overlaps(placed: list[_Slot], a: int, b: int) -> bool:
    return any(s.start < b and a < s.end for s in placed)


def _chain_before(placed: list[_Slot], cur: int) -> int:
    total = 0
    while True:
        prev = max((s for s in placed if s.end <= cur), key=lambda s: (s.end, -s.start), default=None)
        if prev is None or cur - prev.end >= IDLE_RESETS_STREAK or prev.breaks_streak:
            return total
        total += prev.end - prev.start
        cur = prev.start


def _chain_after(placed: list[_Slot], cur: int) -> int:
    total = 0
    while True:
        nxt = min((s for s in placed if s.start >= cur), key=lambda s: (s.start, -s.end), default=None)
        if nxt is None or nxt.start - cur >= IDLE_RESETS_STREAK or nxt.breaks_streak:
            return total
        total += nxt.end - nxt.start
        cur = nxt.end


def _place(task: ExtractedTask, original: int, placed: list[_Slot], day_start: int, day_end: int,
           not_before: int = 0, max_heavy_streak: int = MAX_HEAVY_STREAK, rest_min: int = REST_MIN) -> bool:
    duration = task.duration_min
    lo = max(day_start, not_before, to_minutes(task.earliest) if task.earliest else day_start)
    hi = min(day_end, to_minutes(task.deadline) if task.deadline else day_end)
    if lo + duration > hi:
        return False

    heavy = task.load == "high"
    candidates = sorted({lo} | {s.end for s in placed if lo <= s.end <= hi})
    for c in candidates:
        start, with_rest = c, False
        if heavy:
            before = _chain_before(placed, c)
            if before > 0 and before + duration > max_heavy_streak:
                start, with_rest = c + rest_min, True
        end = start + duration
        if end > hi or _overlaps(placed, c, end):
            continue
        if heavy:
            before = 0 if with_rest else _chain_before(placed, start)
            after = _chain_after(placed, end)
            if after > 0 and before + duration + after > max_heavy_streak:
                continue
        if with_rest:
            placed.append(_Slot(c, c + rest_min, "low", "rest", "Відпочинок", "rest"))
        placed.append(_Slot(start, end, task.load, "flexible", task.title, task.category, original))
        return True
    return False


def _min_duration(task: ExtractedTask) -> int:
    # ЛР6: дорогу, вбудовану в справу, не скорочуємо — скорочується лише сама справа
    overhead = task.travel_overhead_min
    return min(task.duration_min, overhead + MIN_BY_CATEGORY.get(task.category, MIN_COMPRESSED))


def _scaled(task: ExtractedTask, factor: float) -> int:
    if factor >= 1:
        return task.duration_min
    overhead = task.travel_overhead_min
    core = task.duration_min - overhead
    return min(task.duration_min, max(_min_duration(task), overhead + int(round(core * factor / 5)) * 5))


def _with_duration(task: ExtractedTask, duration: int) -> ExtractedTask:
    return task if duration == task.duration_min else task.model_copy(update={"duration_min": duration})


def _infer_dependencies(tasks: list[ExtractedTask]) -> list[ExtractedTask]:
    """Підстраховка, якщо AI не вказав after: прийом їжі — після приготування тієї ж їжі."""
    cooking = [t for t in tasks if "готу" in t.title.lower()]
    result = []
    for t in tasks:
        low = t.title.lower()
        if t.after is None and t.category == "food" and "готу" not in low:
            meal = next((m for m in MEALS if m in low), None)
            match = next((c for c in cooking if meal and meal in c.title.lower()), None)
            if match is None and "поїсти" in low and len(cooking) == 1:
                match = cooking[0]
            if match is not None:
                t = t.model_copy(update={"after": match.title})
        result.append(t)
    return result


LUNCH_EARLIEST = "11:30"


def _meal_windows(tasks: list[ExtractedTask]) -> list[ExtractedTask]:
    """ЛР6: обід без заданого часу — не раніше 11:30 (раніше гнучкий обід міг стати о 7:00)."""
    result = []
    for t in tasks:
        if t.type == "flexible" and t.category == "food" and "обід" in t.title.lower() and not t.earliest:
            t = t.model_copy(update={"earliest": LUNCH_EARLIEST})
        result.append(t)
    return result


def _order(flexible: list[ExtractedTask]) -> list[ExtractedTask]:
    """За пріоритетом, але справа, від якої залежить інша, отримує її пріоритет і йде раніше."""
    by_title = {t.title.lower(): t for t in flexible}
    priority = {id(t): t.priority for t in flexible}
    for t in flexible:
        target = by_title.get((t.after or "").lower())
        if target is not None and target is not t:
            priority[id(target)] = min(priority[id(target)], priority[id(t)])
    ordered = sorted(flexible, key=lambda t: priority[id(t)])  # стабільно: порядок з повідомлення
    for _ in range(len(ordered)):
        moved = False
        for i, t in enumerate(ordered):
            target = by_title.get((t.after or "").lower())
            if target is not None and target is not t and ordered.index(target) > i:
                ordered.remove(target)
                ordered.insert(i, target)
                moved = True
                break
        if not moved:
            break
    return ordered


def _free_gaps(placed: list[_Slot], lo: int, hi: int) -> list[tuple[int, int]]:
    busy = sorted((max(s.start, lo), min(s.end, hi)) for s in placed if s.end > lo and s.start < hi)
    gaps, cur = [], lo
    for a, b in busy:
        if a > cur:
            gaps.append((cur, a))
        cur = max(cur, b)
    if cur < hi:
        gaps.append((cur, hi))
    return gaps


def _place_split(task: ExtractedTask, placed: list[_Slot], day_start: int, day_end: int, not_before: int,
                 max_heavy_streak: int = MAX_HEAVY_STREAK, rest_min: int = REST_MIN) -> bool:
    """Ставить справу частинами (від 15 хв, до 3 частин) у вільні проміжки її вікна, від найранішого."""
    lo = max(day_start, not_before, to_minutes(task.earliest) if task.earliest else day_start)
    hi = min(day_end, to_minutes(task.deadline) if task.deadline else day_end)
    snapshot = len(placed)
    remaining, parts = task.duration_min, 0
    for a, b in _free_gaps(placed, lo, hi):
        if remaining <= 0:
            break
        length = b - a
        if length >= remaining:
            chunk = remaining
        elif parts >= MAX_CHUNKS - 1:
            continue  # остання дозволена частина мусить вміститися повністю
        else:
            chunk = length if remaining - length >= MIN_CHUNK else remaining - MIN_CHUNK
            if chunk < MIN_CHUNK:
                continue
        part = task.model_copy(update={"duration_min": chunk, "earliest": to_hhmm(a), "deadline": to_hhmm(b)})
        if _place(part, task.duration_min, placed, day_start, day_end,
                  max_heavy_streak=max_heavy_streak, rest_min=rest_min):
            remaining -= chunk
            parts += 1
    if remaining > 0:
        del placed[snapshot:]  # не вийшло — відкочуємо всі частини
        return False
    return True


def _attempt(fixed: list[_Slot], flexible: list[ExtractedTask], durations: list[int],
             start: int, end: int, max_heavy_streak: int = MAX_HEAVY_STREAK,
             rest_min: int = REST_MIN) -> tuple[list[_Slot], list[int]]:
    placed = [_Slot(s.start, s.end, s.load, s.kind, s.title, s.category) for s in fixed]
    ends: dict[str, int] = {}
    failed = []
    for i, task in enumerate(flexible):
        shrunk = _with_duration(task, durations[i])
        not_before = ends.get((task.after or "").lower(), 0)
        before = len(placed)
        splittable = task.category in SPLITTABLE and task.travel_overhead_min == 0  # ЛР6: справу з дорогою не ділимо
        if splittable and task.load != "high":
            ok = _place_split(shrunk, placed, start, end, not_before,
                              max_heavy_streak=max_heavy_streak, rest_min=rest_min)  # легкі справи заповнюють дірки
        else:
            ok = _place(shrunk, task.duration_min, placed, start, end, not_before,
                        max_heavy_streak=max_heavy_streak, rest_min=rest_min)
            if not ok and splittable:
                ok = _place_split(shrunk, placed, start, end, not_before,
                                  max_heavy_streak=max_heavy_streak, rest_min=rest_min)  # розумова праця — лише якщо цілою не влізла
        if ok:
            for slot in placed[before:]:
                if slot.kind == "flexible":
                    slot.group = i
                    slot.original = task.duration_min
            ends[task.title.lower()] = max(s.end for s in placed[before:])
        else:
            failed.append(i)
    return placed, failed


def _window(task: ExtractedTask, start: int, end: int) -> tuple[int, int]:
    lo = to_minutes(task.earliest) if task.earliest else start
    hi = to_minutes(task.deadline) if task.deadline else end
    return lo, hi


def _fatigue_thresholds(fatigue_level: int | None) -> tuple[int, int]:
    """Пороги безперервної розумової праці та довжини автоперерви для заданого рівня стану (1–5)."""
    if fatigue_level is not None and fatigue_level <= 2:
        return LOW_ENERGY_HEAVY_STREAK, REST_MIN
    return MAX_HEAVY_STREAK, REST_MIN


def build_schedule(extracted: list[ExtractedTask], day_start: str, day_end: str,
                   fatigue_level: int | None = None) -> ScheduleResult:
    max_heavy_streak, rest_min = _fatigue_thresholds(fatigue_level)
    start, end = to_minutes(day_start), to_minutes(day_end)
    fixed = [
        _Slot(to_minutes(t.fixed_start), to_minutes(t.fixed_end), t.load, "fixed", t.title, t.category)
        for t in extracted if t.type == "fixed"
    ]
    flexible = _order(_infer_dependencies(_meal_windows([t for t in extracted if t.type == "flexible"])))
    factors = [1.0] * len(flexible)

    def durations() -> list[int]:
        return [_scaled(t, f) for t, f in zip(flexible, factors)]

    placed, failed = _attempt(fixed, flexible, durations(), start, end, max_heavy_streak, rest_min)

    # Скорочуємо лише справи, що претендують на той самий проміжок, що й невлізлі, — найменш важливі першими
    for _ in range(4 * len(flexible) + 1):
        if not failed:
            break
        failed_windows = [_window(flexible[i], start, end) for i in failed]
        candidates = [
            i for i, t in enumerate(flexible)
            if factors[i] > 0 and _min_duration(t) < t.duration_min
            and any(lo < _window(t, start, end)[1] and _window(t, start, end)[0] < hi for lo, hi in failed_windows)
        ]
        if not candidates:
            break
        least_important = max(flexible[i].priority for i in candidates)
        for i in candidates:
            if flexible[i].priority == least_important:
                factors[i] = NEXT_FACTOR[factors[i]]
        placed, failed = _attempt(fixed, flexible, durations(), start, end, max_heavy_streak, rest_min)

    # Скорочення могло звільнити більше часу, ніж треба: повертаємо по 15 хв, поки все вміщається.
    # Спершу важливіші справи (по колу, щоб курсова й лабораторна росли разом), потім менш важливі.
    current = durations()
    if not failed and any(d < t.duration_min for d, t in zip(current, flexible)):
        for priority in sorted({t.priority for t in flexible}):
            grew = True
            while grew:
                grew = False
                for i, t in enumerate(flexible):
                    if t.priority != priority or current[i] >= t.duration_min:
                        continue
                    trial = current.copy()
                    trial[i] = min(t.duration_min, current[i] + 15)
                    trial_placed, trial_failed = _attempt(fixed, flexible, trial, start, end,
                                                          max_heavy_streak, rest_min)
                    if not trial_failed:
                        current, placed, grew = trial, trial_placed, True

    # Не вмістилося навіть після скорочення — ставимо після кінця дня, рішення за користувачем
    cursor = max([end] + [s.end for s in placed])
    for i in failed:
        task = _with_duration(flexible[i], current[i] if not failed else durations()[i])
        placed.append(_Slot(cursor, cursor + task.duration_min, task.load, "flexible", task.title,
                            task.category, flexible[i].duration_min, overflow=True, group=i))
        cursor += task.duration_min

    # Решта активного часу — вільний час: відпочити або зробити щось наперед
    for a, b in _free_gaps(placed, start, end):
        if b - a >= MIN_FREE_GAP:
            placed.append(_Slot(a, b, "low", "rest", "Вільний час", "free"))

    placed.sort(key=lambda s: (s.start, s.end))
    parts: dict[int, list[_Slot]] = {}
    for s in placed:
        if s.group is not None:
            parts.setdefault(s.group, []).append(s)

    result = ScheduleResult()
    for s in placed:
        title, original = s.title, s.original
        siblings = parts.get(s.group, [s]) if s.group is not None else [s]
        if len(siblings) > 1:
            title = f"{s.title} ({siblings.index(s) + 1}/{len(siblings)})"
            total = sum(x.end - x.start for x in siblings)
            compressed = original is not None and total < original
        else:
            compressed = original is not None and (s.end - s.start) < original
        result.tasks.append(ScheduledTask(
            title=title, start=to_hhmm(s.start), end=to_hhmm(s.end), type=s.kind, load=s.load,
            category=s.category, compressed=compressed,
            original_duration=original if compressed else None, overflow=s.overflow,
        ))
    result.rests_added = sum(1 for s in placed if s.kind == "rest" and s.category != "free")
    return result
