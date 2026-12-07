"""MockEditParser — розбір команд правки плану на правилах (без мережі). ЛР6, варіант Б.

Розуміє типові формулювання: «видали X», «перенеси X на 18:00 / на ранок / на вечір / після Y»,
«скороти X до 30 хв / на 15 хв», «подовж X на пів години», «додай X на 20 хв о 12:30».
Використовується в mock-режимі і як резерв, коли Gemini недоступний.
"""
import re

from app.domain.edit import EditParseResult, EditQuery
from app.infrastructure.providers.mock import RULES

VERBS = {
    "delete": r"видали|видалити|прибери|скасуй|скасувати|викресли|забери|прибрати\s+з\s+плану",
    "move": r"перенеси|перенести|пересунь|переставь|постав|зсунь|посунь|перемісти",
    "shrink": r"скороти|скоротити|зменш|зменшити|уріж|урізати",
    "grow": r"подовж|подовжити|збільш|збільшити|продовж",
    "add": r"додай|додати|запланую?й|встав|впиши",
}
ANY_VERB = "|".join(VERBS.values())
CLAUSE_SPLIT = re.compile(rf"\s*(?:[,;]|\s(?:і|й|та|а також|а ще|потім))\s+(?=(?:{ANY_VERB})\b)", re.IGNORECASE)
TIME = re.compile(r"(?:^|\s)(?:на|о|об|з|до)\s+(\d{1,2})(?:[:.](\d{2}))?(?:\s*(?:год(?:ину|и)?|ранку|вечора))?(?=\s|$)",
                  re.IGNORECASE)
DURATION = re.compile(r"(?:(\d{1,3})\s*(хв\w*|год\w*|г\b))|(пів\s*години|півгодини)|(годину)", re.IGNORECASE)
WINDOWS = [
    (re.compile(r"\b(?:на\s+)?(?:ранок|зранку|вранці)\b", re.I), None, "12:00"),
    (re.compile(r"\b(?:на\s+)?(?:обід|день|вдень|після\s+обіду)\b", re.I), "12:00", "17:00"),
    (re.compile(r"\b(?:на\s+)?(?:вечір|ввечері|увечері)\b", re.I), "17:00", None),
]
AFTER = re.compile(r"\s+після\s+(.+)$", re.IGNORECASE)
BEFORE_NOT_SUPPORTED = re.compile(r"\s+перед\s+", re.IGNORECASE)
HELP = ("Не зрозуміла, що змінити. Спробуй так: «перенеси спортзал на 18:00», «скороти прибирання до 20 хв», "
        "«видали книгу», «додай дзвінок мамі на 15 хв».")


def _minutes(text: str) -> tuple[int | None, str]:
    m = DURATION.search(text)
    if not m:
        return None, text
    if m[3]:
        value = 30
    elif m[4]:
        value = 60
    else:
        value = int(m[1]) * (60 if m[2].lower().startswith(("год", "г")) else 1)
    rest = (text[: m.start()] + text[m.end():]).strip()
    rest = re.sub(r"\s(?:на|до)$", "", rest)
    return value, rest


def _time(text: str) -> tuple[str | None, str]:
    m = TIME.search(" " + text)
    if not m:
        return None, text
    h, mm = int(m[1]), int(m[2] or 0)
    if "вечора" in m[0].lower() and h < 12:
        h += 12
    if not (0 <= h <= 23 and mm < 60):
        return None, text
    start, end = m.start() - 1, m.end() - 1
    return f"{h:02d}:{mm:02d}", (text[: max(0, start)] + text[end:]).strip()


def _window(text: str) -> tuple[str | None, str | None, str]:
    for rx, earliest, deadline in WINDOWS:
        if m := rx.search(text):
            return earliest, deadline, (text[: m.start()] + text[m.end():]).strip()
    return None, None, text


def _clean_target(text: str) -> str:
    text = re.sub(r"\s+(?:з|із|зі)\s+(?:плану|розкладу|списку)$", "", text.strip(" ,.!?«»\""))
    return re.sub(r"\s+(?:на|до|о)$", "", text).strip()


def _category(title: str) -> tuple[str, str]:
    low = title.lower()
    rule = next((r for r in RULES if any(k in low for k in r[0])), None)
    return (rule[5], rule[2]) if rule else ("other", "medium")


def parse_clause(clause: str) -> dict | None:
    text = clause.strip(" .!?")
    for kind, verbs in VERBS.items():
        m = re.match(rf"^(?:будь\s+ласка,?\s+)?(?:{verbs})\b\s*(.*)$", text, re.IGNORECASE)
        if m:
            rest = m[1].strip()
            break
    else:
        return None
    if kind == "delete":
        return {"op": "delete", "target": _clean_target(rest)} if rest else None
    if kind in ("shrink", "grow"):
        has_do = re.search(r"\sдо\s+\d", " " + rest) is not None
        minutes, target = _minutes(rest)
        if minutes is None or not target:
            return None
        if has_do:
            return {"op": "resize", "target": _clean_target(target), "duration_min": minutes}
        return {"op": "resize", "target": _clean_target(target), "delta_min": -minutes if kind == "shrink" else minutes}
    if kind == "move":
        if BEFORE_NOT_SUPPORTED.search(" " + rest):
            return None
        if a := AFTER.search(rest):
            return {"op": "move", "target": _clean_target(rest[: a.start()]), "after": _clean_target(a[1])}
        start, target = _time(rest)
        if start:
            return {"op": "move", "target": _clean_target(target), "start": start}
        earliest, deadline, target = _window(rest)
        if earliest or deadline:
            return {"op": "move", "target": _clean_target(target), "earliest": earliest, "deadline": deadline}
        return None
    # add
    minutes, rest = _minutes(rest)
    start, rest = _time(rest)
    earliest, deadline, rest = _window(rest)
    title = _clean_target(rest)
    if not title:
        return None
    category, load = _category(title)
    return {"op": "add", "title": title[:1].upper() + title[1:], "duration_min": minutes, "start": start,
            "earliest": earliest, "deadline": deadline, "category": category, "load": load}


class MockEditParser:
    name = "mock"

    async def parse(self, query: EditQuery) -> EditParseResult:
        clauses = [c for c in CLAUSE_SPLIT.split(query.command.strip()) if c and c.strip()]
        ops = [op for op in map(parse_clause, clauses) if op]
        result = EditParseResult(ops=ops)
        if not result.ops:
            return EditParseResult(ops=[], understood=False, reply=HELP)
        return result
