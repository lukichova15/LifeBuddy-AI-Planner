"""Детермінований редактор плану — ЛР6, варіант Б. Застосовує операції EditOp до готового розкладу.

Принцип мінімальних змін: усе, чого команда не стосується, «пришпилюється» на своєму місці (стає fixed для
планувальника). Рухається лише ціль команди і ті гнучкі справи, які їй заважають, — їх ставить на нове місце
той самий планувальник, що будує день (зі своїми правилами перерв, скорочень і overflow).

Захисні правила:
- фіксовану справу (пари, робота) рухає лише команда, яка явно називає саме її;
- якщо ціль потрапляє на чужу фіксовану справу — команда відхиляється, план не змінюється;
- дорога, яка прилягає до справи («Дорога: …» перед і «Дорога додому» після), рухається і видаляється разом з нею;
- «Вільний час» перераховується заново.
"""
import re
from dataclasses import dataclass, field

from app.domain.context import ContextReport
from app.domain.edit import EditOp
from app.domain.models import ExtractedTask, ScheduledTask, to_hhmm, to_minutes
from app.services.context_service import ContextService
from app.services.scheduler import build_schedule

PART_RE = re.compile(r"\s\(\d+/\d+\)$")
TRAVEL_TO = "Дорога: "
TRAVEL_BACK = "Дорога додому"
PRIORITY_BY_CATEGORY = {"food": 1, "hygiene": 1, "rest": 1, "commute": 1, "sleep": 1, "leisure": 3}
WORD_RE = re.compile(r"[\w'’]+")
DEFAULT_ADD_MIN = 30


class EditRejected(Exception):
    """Операцію неможливо виконати; message — пояснення для користувача."""


def base_title(title: str) -> str:
    return PART_RE.sub("", title)


@dataclass
class _Group:
    """Одна логічна справа: її частини і дорога, що до неї прилягає."""
    title: str
    parts: list[ScheduledTask]
    pre: ScheduledTask | None = None
    post: ScheduledTask | None = None

    @property
    def slots(self) -> list[ScheduledTask]:
        return [s for s in (self.pre, *self.parts, self.post) if s is not None]

    @property
    def kind(self) -> str:
        return self.parts[0].type

    @property
    def start(self) -> int:
        return _start(self.slots[0])

    @property
    def end(self) -> int:
        return _end(self.slots[-1])

    @property
    def core_minutes(self) -> int:
        return sum(_end(p) - _start(p) for p in self.parts)

    @property
    def travel(self) -> tuple[int, int]:
        to = _end(self.pre) - _start(self.pre) if self.pre else 0
        back = _end(self.post) - _start(self.post) if self.post else 0
        return to, back

    @property
    def place(self) -> str | None:
        return self.pre.title[len(TRAVEL_TO):] if self.pre else None


def _start(t: ScheduledTask) -> int:
    return to_minutes(t.start)


def _end(t: ScheduledTask) -> int:
    s, e = to_minutes(t.start), to_minutes(t.end)
    return e if e > s else e + 24 * 60


def _is_travel(t: ScheduledTask) -> bool:
    return t.category == "commute" and (t.title.startswith(TRAVEL_TO) or t.title == TRAVEL_BACK)


def group_plan(tasks: list[ScheduledTask]) -> list[_Group]:
    """Розбиває розклад на логічні справи. «Вільний час» відкидається."""
    items = sorted((t for t in tasks if t.category != "free"), key=lambda t: (_start(t), _end(t)))
    groups: dict[str, _Group] = {}
    travel: list[ScheduledTask] = []
    for t in items:
        if _is_travel(t):
            travel.append(t)
            continue
        key = base_title(t.title)
        groups.setdefault(key, _Group(key, [])).parts.append(t)
    for t in travel:
        attached = False
        for g in groups.values():
            if len(g.parts) != 1:
                continue
            if t.title.startswith(TRAVEL_TO) and g.pre is None and _end(t) == _start(g.parts[0]):
                g.pre, attached = t, True
                break
            if t.title == TRAVEL_BACK and g.post is None and _start(t) == _end(g.parts[0]):
                g.post, attached = t, True
                break
        if not attached:  # дорога, яку користувач описав сам, — звичайна справа
            groups.setdefault(t.title, _Group(t.title, [t]))
    return sorted(groups.values(), key=lambda g: g.start)


# ---------- пошук цілі команди ----------

def _words(text: str) -> list[str]:
    return [w.lower() for w in WORD_RE.findall(text)]


def _same_stem(a: str, b: str) -> bool:
    """Українські форми слова: «лаба»/«лабораторна», «прибирання»/«прибрати», «зал»/«залу»."""
    common = 0
    for x, y in zip(a, b):
        if x != y:
            break
        common += 1
    return common >= 3 and common >= min(4, len(a) - 1, len(b) - 1)


def _score(query: str, title: str) -> int:
    q, t = query.lower().strip(), title.lower()
    if q == t:
        return 100
    if q and (q in t or t in q):
        return 80
    qw, tw = _words(query), _words(title)
    stems = sum(1 for a in qw if len(a) >= 3 and any(_same_stem(a, b) for b in tw))
    return 40 * stems // max(1, len(qw)) if stems else 0


def resolve_target(query: str, titles: list[str]) -> str:
    scored = sorted(((_score(query, t), t) for t in titles), reverse=True)
    if not scored or scored[0][0] < 20:
        raise EditRejected(f"Не знайшла в плані справу «{query}».")
    if len(scored) > 1 and scored[1][0] == scored[0][0] and scored[0][0] < 100:
        raise EditRejected(f"«{query}» підходить до кількох справ: «{scored[0][1]}» і «{scored[1][1]}». Уточни, яку.")
    return scored[0][1]


# ---------- побудова задач для планувальника ----------

def _priority(category: str) -> int:
    return PRIORITY_BY_CATEGORY.get(category, 2)


def _pinned(g: _Group) -> list[ExtractedTask]:
    return [ExtractedTask(title=s.title, duration_min=_end(s) - _start(s), type="fixed", load=s.load,
                          category=s.category, priority=_priority(s.category),
                          fixed_start=s.start, fixed_end=to_hhmm(_end(s))) for s in g.slots]


def _block(title: str, core: int, to: int, back: int, load: str, category: str, **window) -> ExtractedTask:
    """Справа разом з дорогою як один блок; дорогу потім розріже ContextService.finalize."""
    return ExtractedTask(title=title, duration_min=core + to + back, type="flexible", load=load, category=category,
                         priority=_priority(category), travel_overhead_min=to + back, **window)


def _fixed_block(title: str, start: int, core: int, to: int, back: int, load: str, category: str) -> ExtractedTask:
    a, b = start - to, start + core + back
    if a < 0 or b > 24 * 60 - 1:
        raise EditRejected("Цей час виходить за межі доби.")
    return ExtractedTask(title=title, duration_min=b - a, type="fixed", load=load, category=category,
                         priority=_priority(category), fixed_start=to_hhmm(a), fixed_end=to_hhmm(b),
                         travel_overhead_min=to + back)


def _flexible(g: _Group, near: bool = True) -> ExtractedTask:
    """Справа, яку довелося зсунути: спершу пробуємо поставити її якомога ближче після старого місця."""
    to, back = g.travel
    p = g.parts[0]
    window = {"earliest": to_hhmm(g.start)} if near else {}
    return _block(g.title, g.core_minutes, to, back, p.load, p.category, **window)


def _with_displaced(pinned: list[_Group], first: list[ExtractedTask], displaced: list[_Group], bundles: dict,
                    flex: set, day_start: str, day_end: str, fatigue: int | None) -> list[ScheduledTask]:
    """Ставить ціль і зсунуті справи; якщо зсунута справа не влазить після старого місця — будь-де в дні."""
    bundles = dict(bundles)
    for g in displaced:
        if g.pre or g.post:
            bundles[g.title] = (*g.travel, g.place)
    flex = flex | {g.title for g in displaced}
    result = _schedule(_Edit(pinned, [*first, *(_flexible(g) for g in displaced)], bundles, flex),
                       day_start, day_end, fatigue)
    if any(_overflowed(result, g.title) for g in displaced):
        result = _schedule(_Edit(pinned, [*first, *(_flexible(g, near=False) for g in displaced)], bundles, flex),
                           day_start, day_end, fatigue)
    return result


@dataclass
class _Edit:
    """Проміжний стан одного кроку: що пришпилено, що ставити заново, яка дорога в яких блоках."""
    pinned: list[_Group]
    placed: list[ExtractedTask]
    bundles: dict[str, tuple[int, int, str]] = field(default_factory=dict)
    flex_titles: set[str] = field(default_factory=set)  # справи, що в плані мають лишитися type=flexible


def _schedule(edit: _Edit, day_start: str, day_end: str, fatigue: int | None) -> list[ScheduledTask]:
    extracted = [t for g in edit.pinned for t in _pinned(g)] + edit.placed
    result = build_schedule(extracted, day_start, day_end, fatigue_level=fatigue).tasks
    result = ContextService.finalize(result, ContextReport(bundles=edit.bundles))
    originals = {(s.title, s.start): s for g in edit.pinned for s in g.slots}
    out = []
    for t in result:
        src = originals.get((t.title, t.start))
        if src is not None:  # пришпилена справа: повертаємо її тип і позначку скорочення
            t = t.model_copy(update={"type": src.type, "compressed": src.compressed,
                                     "original_duration": src.original_duration})
        elif base_title(t.title) in edit.flex_titles and t.type == "fixed":
            t = t.model_copy(update={"type": "flexible"})
        out.append(t)
    for i, t in enumerate(out):  # нова дорога має той самий тип, що й справа, до якої вона прилягає
        if _is_travel(t) and (t.title, t.start) not in originals:
            j = i + 1 if t.title.startswith(TRAVEL_TO) else i - 1
            if 0 <= j < len(out) and out[j].type != t.type:
                out[i] = t.model_copy(update={"type": out[j].type})
    return out


def _overflowed(tasks: list[ScheduledTask], title: str) -> bool:
    return any(t.overflow and base_title(t.title) == title for t in tasks)


def _conflicts(groups: list[_Group], a: int, b: int, skip: str) -> list[_Group]:
    return [g for g in groups if g.title != skip and g.start < b and a < g.end]


def apply_op(tasks: list[ScheduledTask], op: EditOp, day_start: str, day_end: str,
             fatigue: int | None = None) -> tuple[list[ScheduledTask], str]:
    """Застосовує одну операцію. Повертає новий розклад і пояснення; EditRejected — план не змінено."""
    result, message = _apply_op(tasks, op, day_start, day_end, fatigue)
    before = {g.title: g.parts[0].start for g in group_plan(tasks)}
    after = {g.title: g.parts[0].start for g in group_plan(result)}
    target = op.title if op.op == "add" else None
    moved = [f"«{t}» → {after[t]}" for t in before
             if t in after and after[t] != before[t] and t != target and f"«{t}»" not in message]
    if moved:
        message += " Щоб звільнити місце, зсунуто: " + ", ".join(moved) + "."
    return result, message


def _apply_op(tasks: list[ScheduledTask], op: EditOp, day_start: str, day_end: str,
              fatigue: int | None = None) -> tuple[list[ScheduledTask], str]:
    groups = group_plan(tasks)
    titles = [g.title for g in groups]
    by_title = {g.title: g for g in groups}

    if op.op == "add":
        return _add(groups, op, day_start, day_end, fatigue)

    target = by_title[resolve_target(op.target or "", titles)]
    others = [g for g in groups if g is not target]
    to, back = target.travel
    p = target.parts[0]
    flex = {target.title} if target.kind != "fixed" else set()
    bundles = {target.title: (to, back, target.place)} if (to or back) else {}

    if op.op == "delete":
        edit = _Edit(others, [])
        return _schedule(edit, day_start, day_end, fatigue), f"«{target.title}» видалено з плану."

    if op.op == "resize":
        core = op.duration_min if op.duration_min is not None else target.core_minutes + (op.delta_min or 0)
        core = max(5, min(600, core))
        start = _start(target.parts[0])
        block = _fixed_block(target.title, start, core, to, back, p.load, p.category)
        tasks_out = _place_fixed(others, target, block, bundles, flex, day_start, day_end, fatigue)
        verb = "скорочено" if core < target.core_minutes else "подовжено"
        if core == target.core_minutes:
            return tasks_out, f"«{target.title}» вже триває {core} хв."
        return tasks_out, f"«{target.title}» {verb} до {core} хв."

    # move
    if op.start:
        start = to_minutes(op.start)
        block = _fixed_block(target.title, start, target.core_minutes, to, back, p.load, p.category)
        tasks_out = _place_fixed(others, target, block, bundles, flex, day_start, day_end, fatigue)
        leave = f" Виходь о {to_hhmm(start - to)}." if to else ""
        return tasks_out, (f"«{target.title}» перенесено на {op.start}–"
                           f"{to_hhmm(start + target.core_minutes)}.{leave}")

    earliest = to_minutes(op.earliest) if op.earliest else None
    deadline = to_minutes(op.deadline) if op.deadline else None
    if op.after:
        anchor = by_title[resolve_target(op.after, [t for t in titles if t != target.title])]
        earliest = max(earliest or 0, anchor.end)
    window = {}
    if earliest is not None:
        window["earliest"] = to_hhmm(max(0, earliest - to))
    if deadline is not None:
        window["deadline"] = to_hhmm(min(24 * 60 - 1, deadline + back))
    block = _block(target.title, target.core_minutes, to, back, p.load, p.category, **window)
    flex.add(target.title)
    lo = earliest if earliest is not None else to_minutes(day_start)
    hi = deadline if deadline is not None else to_minutes(day_end)

    edit = _Edit(others, [block], bundles, flex)
    result = _schedule(edit, day_start, day_end, fatigue)
    if _overflowed(result, target.title):  # не влізло у вільне місце — посуваємо гнучкі справи в цьому вікні
        movable = [g for g in _conflicts(others, lo, hi, target.title) if g.kind != "fixed"]
        if movable:
            result = _with_displaced([g for g in others if g not in movable], [block], movable, bundles, flex,
                                     day_start, day_end, fatigue)
        if _overflowed(result, target.title):
            raise EditRejected(f"У цьому проміжку немає місця для «{target.title}», навіть якщо посунути інші справи.")
    moved = next((t for t in result if base_title(t.title) == target.title), None)
    when = f" на {moved.start}" if moved else ""
    return result, f"«{target.title}» перенесено{when}."


def _place_fixed(others: list[_Group], target: _Group, block: ExtractedTask, bundles: dict, flex: set,
                 day_start: str, day_end: str, fatigue: int | None) -> list[ScheduledTask]:
    a, b = to_minutes(block.fixed_start), to_minutes(block.fixed_end)
    conflicts = _conflicts(others, a, b, target.title)
    hard = [g for g in conflicts if g.kind == "fixed"]
    if hard:
        raise EditRejected(f"На цей час уже стоїть «{hard[0].title}» ({hard[0].parts[0].start}). "
                           "Фіксовану справу я не рухаю — скажи, якщо її теж треба перенести.")
    return _with_displaced([g for g in others if g not in conflicts], [block], conflicts, bundles, flex,
                           day_start, day_end, fatigue)


def _add(groups: list[_Group], op: EditOp, day_start: str, day_end: str,
         fatigue: int | None) -> tuple[list[ScheduledTask], str]:
    title = op.title[:1].upper() + op.title[1:]
    if any(g.title.lower() == title.lower() for g in groups):
        raise EditRejected(f"«{title}» вже є в плані. Можу перенести або змінити тривалість.")
    duration = op.duration_min or DEFAULT_ADD_MIN
    if op.start:
        start = to_minutes(op.start)
        block = _fixed_block(title, start, duration, 0, 0, op.load, op.category)
        fake_target = _Group(title, [])
        result = _place_fixed(groups, fake_target, block, {}, {title}, day_start, day_end, fatigue)
        return result, f"Додано «{title}» на {op.start}–{to_hhmm(start + duration)}."
    window = {k: getattr(op, k) for k in ("earliest", "deadline") if getattr(op, k)}
    block = _block(title, duration, 0, 0, op.load, op.category, **window)
    result = _schedule(_Edit(groups, [block], {}, {title}), day_start, day_end, fatigue)
    placed = next((t for t in result if base_title(t.title) == title), None)
    if placed is None or placed.overflow:
        return result, f"Додано «{title}», але вільного місця не вистачило — справа стоїть після часу сну."
    return result, f"Додано «{title}» на {placed.start}."
