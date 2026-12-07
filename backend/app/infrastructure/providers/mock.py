"""MockExtractor — реалізація TaskExtractor на правилах: працює без ключа та інтернету.

Використовується як основний провайдер у mock-режимі (демо, тести) і як резервний у FallbackExtractor,
коли Gemini недоступний. ЛР6: додано правила для місця справи (location) і справ надворі (outdoor)."""
import re

from app.domain.context import VENUE_TYPES, venue_for
from app.domain.models import ExtractedTask, ExtractionQuery, ExtractionResult

TIME_RANGE = re.compile(
    r"(?:з\s*)?(\d{1,2})(?:[:.](\d{2}))?\s*(?:до|-|–)\s*(\d{1,2})(?:[:.](\d{2}))?", re.IGNORECASE
)
# крапка/кома розділяє речення, якщо після неї пробіл або вона не між цифрами (9.30 — це час)
SPLIT = re.compile(
    r"[;\n!?]|[.,](?=\s|$)|(?<!\d)[.,](?!\d)|\s+(?=(?:(?:а|і)\s+потім|потім|після\s+цього|далі)\b)|\s+(?:і|й|та|а також)\s+",
    re.IGNORECASE,
)
FILLER = re.compile(
    r"^(?:(?:завтра|сьогодні|треба|потрібно|необхідно|маю|мені|ще|також|а|у мене|в мене)\s+)+",
    re.IGNORECASE,
)
SEQUENCE_CONNECTOR = re.compile(
    r"^(?:(?:а|і)\s+потім|потім|після\s+цього|далі)\b[\s,:-]*",
    re.IGNORECASE,
)
# «відпочити зробити лабораторну» — дві справи без коми: розрізаємо перед другим дієсловом
NEXT_VERB = re.compile(
    r"(?<=ти)\s+(?=(?:зробити|приготувати|прибрати|почитати|купити|помити|погуляти|відпочити|подзвонити|вивчити|підготувати)\b)",
    re.IGNORECASE,
)
INFINITIVE = re.compile(r"\w+(?:ти|тись|тися)\b", re.IGNORECASE)

MINUTES = re.compile(r"(\d{1,3})\s*хв", re.IGNORECASE)
SINGLE_TIME = re.compile(r"(\d{1,2})[:.](\d{2})")

# (ключові фрагменти, хвилини, навантаження, пріоритет, earliest, категорія). Перше збігання перемагає.
RULES = [
    # приготування — це побут, а не прийом їжі (має стояти перед «вечер»)
    (("приготу", "готувати"), 35, "medium", 2, None, "chores"),
    # 1 — базові потреби (і відпочинок — LifeBuddy про боротьбу з вигоранням)
    (("вечер",), 35, "low", 1, "18:00", "food"),
    (("поїсти", "снідан", "обід", "їжа"), 15, "low", 1, None, "food"),
    (("дорог",), 20, "low", 1, None, "commute"),
    (("душ", "збори", "зібрат", "до сну"), 15, "low", 1, None, "hygiene"),
    (("відпоч",), 45, "low", 1, None, "rest"),
    # 2 — навчання, робота, побут
    (("англ", "урок", "пара", "пари"), 90, "high", 2, None, "study"),
    (("контрольн", "екзамен", "іспит", "лаб", "курсов", "підготув", "вчити", "вивчи", "навча", "реферат"), 90, "high", 2, None, "study"),
    (("робот", "зустріч"), 60, "high", 2, None, "work"),
    (("прибра", "прати", "помити", "приготу", "готувати", "посуд", "домашн"), 40, "medium", 2, None, "chores"),
    (("купити", "магазин", "продукт", "аптек", "пошт"), 30, "low", 2, None, "chores"),
    # 3 — можна перенести
    (("трену", "спорт", "зал", "біг", "пробіж"), 60, "medium", 3, None, "leisure"),
    (("почитати", "читати", "книг", "подзвонити", "прогулян", "погуляти"), 30, "low", 3, None, "leisure"),
]
# ЛР6: місце — після прийменника: назва з великої літери, адреса («вул. …») або типове місце.
PLACE_NOUNS = (r"університет\w*|універ\w*|офіс\w*|корпус\w*|бібліотек\w*|бібліотец\w*|кав'ярн\w*|"
               r"кафе|парк\w*|ТРЦ|лікарн\w*|поліклінік\w*|спортзал\w*")
LOCATION = re.compile(
    r"\s(?:в|у|на|біля)\s+(?P<loc>(?:вул\.?|вулиц\w+|просп\.?|проспект\w*|пл\.?)\s*\S.*"
    r"|[A-ZА-ЯІЇЄҐ][\w'’.-]*.*|(?:" + PLACE_NOUNS + r")(?:\s.*)?)$"
)
AWAY_WORDS = ("купити", "магазин", "продукт", "аптек", "пошт", "лікар", "перукар", "банк")
OUTDOOR_WORDS = ("пробіж", "біг", "прогулян", "погуляти", "велосипед", "футбол", "вигул", "на вулиці")


def _venue_word(fragment: str) -> str:
    """Слово закладу з фрази: «спортзал 60 хв» → «спортзал»."""
    low = fragment.lower()
    for keys, _term, _name in VENUE_TYPES:
        for word in re.findall(r"[\w'’]+", low):
            if any(word.startswith(k) or k in word for k in keys):
                return word
    return "спортзал" if re.search(r"\bзал", low) else fragment.strip()


def _split_location(fragment: str) -> tuple[str | None, str]:
    """«спортзал на Сихові» → («Сихові», «спортзал»). Час і хвилини в назву місця не потрапляють."""
    m = LOCATION.search(fragment)
    if not m:
        return None, fragment
    loc = MINUTES.sub("", SINGLE_TIME.sub("", TIME_RANGE.sub("", m["loc"]))).strip(" ,-–")
    if len(loc) < 2:
        return None, fragment
    rest = fragment[: m.start()].strip()
    if len(rest.split()) <= 1 and INFINITIVE.fullmatch(rest or "-"):
        return loc[:100], fragment  # «зайти в Сільпо»: саме дієслово — погана назва, лишаємо фразу цілою
    return loc[:100], rest


FIXED_TITLES = (("пар", "Пари"), ("робот", "Робота"), ("зустріч", "Зустріч"))


def _min(t: str) -> int:
    h, m = t.split(":")
    return int(h) * 60 + int(m)


def _hhmm(m: int) -> str:
    return f"{m // 60:02d}:{m % 60:02d}"


def _cap(text: str) -> str:
    text = text.strip(" -–")[:60]
    return text[:1].upper() + text[1:]


def _strip_prefix(raw: str) -> tuple[str, bool]:
    text = (raw or "").strip()
    has_sequence = False
    while True:
        if m := SEQUENCE_CONNECTOR.match(text):
            has_sequence = True
            text = text[m.end():].strip()
            continue
        if m := FILLER.match(text):
            text = text[m.end():].strip()
            continue
        break
    return text, has_sequence


def _fixed_task(fragment: str, m: re.Match) -> ExtractedTask | None:
    h1, m1, h2, m2 = int(m[1]), int(m[2] or 0), int(m[3]), int(m[4] or 0)
    if not (0 <= h1 <= 23 and 0 <= h2 <= 23 and m1 < 60 and m2 < 60):
        return None
    low = fragment.lower()
    title = next((t for key, t in FIXED_TITLES if key in low), None)
    if title is None:
        title = _cap(FILLER.sub("", TIME_RANGE.sub("", fragment)).strip()) or "Зайнятий час"
    rule = next((r for r in RULES if any(k in low for k in r[0])), None)
    load, category = (rule[2], rule[5]) if rule else ("medium", "other")
    return ExtractedTask(
        title=title, duration_min=60, type="fixed", load=load, category=category, priority=1,
        fixed_start=f"{h1:02d}:{m1:02d}", fixed_end=f"{h2:02d}:{m2:02d}",
    )


class MockExtractor:
    name = "mock"

    async def extract(self, query: ExtractionQuery) -> ExtractionResult:
        tasks: list[ExtractedTask] = []
        wake_time = sleep_time = None
        fragments = []
        for raw in SPLIT.split(query.message):
            fragments.extend(NEXT_VERB.split(raw or ""))
        for raw in fragments:
            fragment, has_sequence = _strip_prefix(raw)
            if len(fragment) < 3:
                continue
            location, fragment = _split_location(fragment)
            low = fragment.lower()
            # «спортзал на Сихові»: заклад — спортзал, Сихів — лише район, біля якого шукати
            area = None
            if location and venue_for(fragment) and not venue_for(location):
                area, location = location, _venue_word(fragment)
            outdoor = any(k in low for k in OUTDOOR_WORDS)
            away = location is None and any(k in low for k in AWAY_WORDS)
            prev_task = tasks[-1] if has_sequence and tasks else None
            if len(fragment) < 3:
                continue

            # «Підйом 7:30» і «23:30 лягти спати» — це межі дня, а не справи
            single = SINGLE_TIME.search(fragment)
            if single and not TIME_RANGE.search(fragment):
                hhmm = f"{int(single[1]):02d}:{single[2]}"
                if "підйом" in low or "прокин" in low:
                    wake_time = hhmm
                    continue
                if "спати" in low or "лягти" in low:
                    sleep_time = hhmm
                    fragment = fragment[: single.start()].strip()  # «підготовка до сну 23:30 …»
                    low = fragment.lower()
                    if len(fragment) < 3:
                        continue

            if (m := TIME_RANGE.search(fragment)) and (task := _fixed_task(fragment, m)):
                tasks.append(task.model_copy(update={"location": location, "area": area, "outdoor": outdoor}))
                continue
            rule = next((r for r in RULES if any(k in low for k in r[0])), None)
            if rule is None and not INFINITIVE.search(fragment):
                continue  # схоже не на справу, а на просто фразу
            minutes, load, priority, earliest, category = rule[1:] if rule else (30, "medium", 2, None, "other")
            after = None
            if prev_task is not None:
                if prev_task.type == "fixed" and prev_task.fixed_end:
                    earliest = max(earliest, prev_task.fixed_end) if earliest else prev_task.fixed_end
                else:
                    after = prev_task.title
            if (mm := MINUTES.search(fragment)):
                minutes = int(mm[1])
            title = _cap(MINUTES.sub("", SINGLE_TIME.sub("", fragment)))
            if any(t.title.lower() == title.lower() for t in tasks):
                continue  # не дублюємо
            tasks.append(ExtractedTask(title=title, duration_min=minutes, type="flexible", load=load,
                                       category=category, priority=priority, earliest=earliest, after=after,
                                       location=location, area=area, outdoor=outdoor, away=away))
        # дорога на роботу — впритул до першої фіксованої справи, додому — одразу після останньої
        fixed = [t for t in tasks if t.type == "fixed"]
        first_fixed = min((t.fixed_start for t in fixed), default=None)
        last_fixed = max((t.fixed_end for t in fixed), default=None)
        leave_home = first_fixed
        for i, t in enumerate(tasks):
            low = t.title.lower()
            if t.type == "flexible" and "дорог" in low and "на робот" in low and first_fixed:
                s = _hhmm(_min(first_fixed) - t.duration_min)
                tasks[i] = t.model_copy(update={"type": "fixed", "fixed_start": s, "fixed_end": first_fixed})
                leave_home = s
            elif t.type == "flexible" and "додому" in low and last_fixed:
                tasks[i] = t.model_copy(update={"type": "fixed", "fixed_start": last_fixed,
                                                "fixed_end": _hhmm(_min(last_fixed) + t.duration_min)})
        fixed_ends = {t.title.lower(): t.fixed_end for t in tasks if t.type == "fixed" and t.fixed_end}
        for t in tasks:
            if t.type == "flexible" and t.after and (end := fixed_ends.get(t.after.lower())):
                t.earliest = max(t.earliest, end) if t.earliest else end
                t.after = None
        for t in tasks:
            low = t.title.lower()
            if t.type != "flexible":
                continue
            if any(k in low for k in ("снідан", "душ", "збори")):
                t.earliest = max(t.earliest, wake_time) if (t.earliest and wake_time) else (t.earliest or wake_time)
                t.deadline = leave_home
            elif "до сну" in low and sleep_time:
                t.earliest, t.deadline = _hhmm(_min(sleep_time) - 40), sleep_time
        return ExtractionResult(tasks=tasks, advice="", wake_time=wake_time, sleep_time=sleep_time)
