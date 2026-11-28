"""Аналіз готового плану: попередження про перевантаження і прогноз рівня енергії протягом дня.

Працює і для плану від планувальника, і для плану, який користувач змінив вручну (POST /api/analyze).
Прогноз енергії — проста евристична модель, а не медичний показник:
старт залежить від тривалості сну, розумова праця знижує рівень, відпочинок і їжа — відновлюють.
"""
from app.models import EnergyPoint, PlanWarning, ScheduledTask, to_hhmm, to_minutes

DAY = 24 * 60
LEVEL_ORDER = {"critical": 0, "warning": 1, "info": 2}

# зміна енергії за хвилину для кожного виду діяльності
ENERGY_DELTA = {"rest": 0.30, "food": 0.15, "free": 0.12, "idle": 0.05, "low": -0.02, "medium": -0.06, "high": -0.13}
# якщо одночасно кілька справ (обід під час роботи), рахується найлегша
ACTIVITY_PRIORITY = ["rest", "food", "free", "low", "medium", "high"]


def _interval(task: ScheduledTask, day_start: int) -> tuple[int, int]:
    s = to_minutes(task.start)
    if task.overflow or s < day_start - 120:  # справа після півночі
        s += DAY if s < day_start else 0
    e = to_minutes(task.end)
    while e <= s:
        e += DAY
    return s, e


def _activity(task: ScheduledTask) -> str:
    if task.category == "free":
        return "free"
    if task.type == "rest" or task.category in ("rest", "sleep"):
        return "rest"
    if task.category == "food":
        return "food"
    return task.load


def _fmt_hours(minutes: int) -> str:
    h, m = divmod(minutes, 60)
    return f"{h} год {m} хв" if m else f"{h} год"


def analyze(tasks: list[ScheduledTask], day_start: str, day_end: str) -> tuple[list[PlanWarning], list[EnergyPoint]]:
    ds, de = to_minutes(day_start), to_minutes(day_end)
    items = [(task, *_interval(task, ds)) for task in tasks]
    eff_start = min([ds] + [s for _, s, _ in items])
    eff_end = max([de] + [e for _, _, e in items])
    sleep_min = max(0, DAY - (eff_end - eff_start))
    warnings: list[PlanWarning] = []

    # 1. Справи заходять на час сну
    late = [t.title for t, s, e in items if t.overflow or e > de]
    if late:
        warnings.append(PlanWarning(level="critical", text=(
            f"Справи заходять на час сну (до {to_hhmm(eff_end)}): {', '.join(late)}. "
            "Спробуй перенести щось на інший день або скоротити.")))

    # 2. Сон
    if sleep_min < 6 * 60:
        warnings.append(PlanWarning(level="critical", text=(
            f"На сон лишається лише {_fmt_hours(sleep_min)}. Через таке недосипання завтра буде важко зосередитись.")))
    elif sleep_min < 7 * 60:
        warnings.append(PlanWarning(level="warning", text=(
            f"На сон лишається {_fmt_hours(sleep_min)}. Зазвичай дорослим радять 7–9 годин.")))

    # 3. Їжа
    meals = [t for t, _, _ in items if t.category == "food"]
    if not meals:
        warnings.append(PlanWarning(level="critical", text="У плані немає жодного прийому їжі. Додай хоча б сніданок і вечерю."))
    elif len(meals) == 1 and eff_end - eff_start > 10 * 60:
        warnings.append(PlanWarning(level="warning", text=(
            f"Лише один прийом їжі за {_fmt_hours(eff_end - eff_start)} активного дня. Варто додати перекус.")))

    # 4. Відпочинок
    rest_min = sum(e - s for t, s, e in items if _activity(t) in ("rest", "free"))
    if rest_min < 30:
        warnings.append(PlanWarning(level="warning", text=(
            "Майже немає часу на відпочинок. Навіть 20–30 хвилин без справ допомагають не вигоріти.")))

    # 5. Розумове навантаження: хвилина рахується, лише якщо в цей час немає легшої справи
    #    (обід усередині робочого дня — не розумова праця)
    span = eff_end - eff_start
    lightest = [None] * span
    for t, s, e in items:
        act = _activity(t)
        for m in range(max(s, eff_start) - eff_start, min(e, eff_end) - eff_start):
            if lightest[m] is None or ACTIVITY_PRIORITY.index(act) < ACTIVITY_PRIORITY.index(lightest[m]):
                lightest[m] = act
    high_min = sum(1 for a in lightest if a == "high")
    if high_min >= 10 * 60:
        warnings.append(PlanWarning(level="critical", text=(
            f"Розумової праці {_fmt_hours(high_min)} — це дуже виснажливо. Подумай, що можна перенести.")))
    elif high_min >= 8 * 60:
        warnings.append(PlanWarning(level="warning", text=(
            f"Розумової праці {_fmt_hours(high_min)}. Не забувай про короткі перерви.")))

    # 6. Перетини (після ручного редагування). Фіксовані між собою не рахуємо: обід усередині роботи — норма.
    overlaps = []
    for i, (a, sa, ea) in enumerate(items):
        for b, sb, eb in items[i + 1:]:
            if sa < eb and sb < ea and not (a.type == "fixed" and b.type == "fixed"):
                overlaps.append(f"«{a.title}» і «{b.title}»")
    if overlaps:
        warnings.append(PlanWarning(level="warning", text="Перетинаються в часі: " + "; ".join(overlaps[:3]) + "."))

    # 7. Скорочені справи
    compressed_total: dict[str, list[int]] = {}
    for t, s, e in items:
        if t.compressed and t.original_duration:
            base = t.title.rsplit(" (", 1)[0] if t.title.endswith(")") else t.title
            compressed_total.setdefault(base, [t.original_duration, 0])[1] += e - s
    compressed = [f"{title} ({orig}→{done} хв)" for title, (orig, done) in compressed_total.items()]
    if compressed:
        warnings.append(PlanWarning(level="info", text=(
            "Щоб усе вмістилося, я скоротив: " + ", ".join(compressed) + ". Можеш змінити тривалість вручну.")))

    energy = _energy_forecast(items, eff_start, eff_end, sleep_min)
    low = min(energy, key=lambda p: p.level, default=None)
    if low and low.level < 30:
        warnings.append(PlanWarning(level="warning", text=(
            f"Прогноз: енергія впаде до {low.level}% близько {low.time}. Заплануй перед цим перерву або щось легше.")))

    warnings.sort(key=lambda w: LEVEL_ORDER[w.level])
    return warnings, energy


def _energy_forecast(items, eff_start: int, eff_end: int, sleep_min: int) -> list[EnergyPoint]:
    level = 100 - max(0, 8 * 60 - sleep_min) / 60 * 10  # мінус 10% за кожну годину недосипу до 8 год
    level = max(40.0, min(100.0, level))
    points = []
    for minute in range(eff_start, eff_end + 1):
        if (minute - eff_start) % 30 == 0 or minute == eff_end:
            points.append(EnergyPoint(time=to_hhmm(minute), level=round(level)))
        active = [_activity(t) for t, s, e in items if s <= minute < e]
        kind = min(active, key=ACTIVITY_PRIORITY.index) if active else "idle"
        level = max(0.0, min(100.0, level + ENERGY_DELTA[kind]))
    return points
