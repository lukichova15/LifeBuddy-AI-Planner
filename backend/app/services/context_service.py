"""ContextService — ЛР6, варіант А: «план знає, де ти і яка погода» (Context Aggregation зі схеми ЛР1).

Працює навколо детермінованого планувальника, не змінюючи його правил:
  prepare()  — ДО планувальника: шукає місця справ на карті, рахує дорогу туди й назад і вбудовує її
               в справу (fixed — розширює вікно, flexible — подовжує тривалість); погода зсуває справи надворі;
  finalize() — ПІСЛЯ планувальника: розрізає справу з вбудованою дорогою на «Дорога: …» + справа + «Дорога додому».
Так дорога завжди прилягає до своєї справи, не скорочується і не розривається іншими справами.

Сервіс не знає про Nominatim, OSRM чи Open-Meteo — лише інтерфейси Geocoder, RouteProvider, WeatherProvider.
Жоден збій карт чи погоди не ламає план: план будується без цієї частини контексту, а користувач бачить пояснення.
"""
from app.domain.context import (AREA_KINDS, TRANSPORT_UK, venue_for, Clarification, ClarificationOption, ContextReport, GeoPoint,
                                PlanContextInput, Trip, distance_km, parse_coords)
from app.domain.errors import ExternalServiceError, MapsUnavailableError
from app.domain.interfaces import Geocoder, RouteProvider, WeatherProvider
from app.domain.models import ExtractedTask, ScheduledTask, to_hhmm, to_minutes

HOME_KEY = "дім"  # ключ у context.places для уточненої адреси дому
SAME_PLACE_KM = 0.15  # ближче — вважаємо, що справа вдома, дороги немає
DISTINCT_KM = 0.3  # кандидати геокодера ближчі за це — одне й те саме місце
RAIN_FACTOR = 1.2
HOT_EARLIEST = "17:00"
MAX_OPTIONS = 3
LONG_WALK_MIN = 45
# Середній час дороги в один бік по місту, коли точного місця немає (не знайдено, немає адреси дому, карти недоступні)
SEARCH_RADII_KM = (3.0, 8.0)  # заклад шукаємо спершу поруч, потім ширше
AVERAGE_TRAVEL_MIN = {"walk": 20, "bike": 15, "car": 20, "transit": 30}


def _fmt(minutes: int) -> str:
    h, m = divmod(minutes, 60)
    if h and m:
        return f"{h} год {m} хв"
    return f"{h} год" if h else f"{m} хв"


def _round5(x: float) -> int:
    return max(5, int(-(-x // 5) * 5))


class ContextService:
    def __init__(self, geocoder: Geocoder, router: RouteProvider, weather: WeatherProvider | None):
        self._geocoder = geocoder
        self._router = router
        self._weather = weather

    # ---------- до планувальника ----------

    async def prepare(self, tasks: list[ExtractedTask], ctx: PlanContextInput,
                      day_start: str, day_end: str) -> tuple[list[ExtractedTask], ContextReport]:
        report = ContextReport(transport=ctx.transport)
        tasks = list(tasks)
        if ctx.city and self._weather is not None:
            await self._load_weather(ctx, report)
            tasks = self._apply_weather(tasks, report, day_end)
        tasks = await self._apply_travel(tasks, ctx, report)
        return tasks, report

    async def _load_weather(self, ctx: PlanContextInput, report: ContextReport) -> None:
        try:
            report.weather = await self._weather.day(ctx.city, ctx.date)
        except ExternalServiceError:
            report.adjustments.append("Погоду не вдалося отримати — план складено без її урахування.")

    @staticmethod
    def _apply_weather(tasks: list[ExtractedTask], report: ContextReport, day_end: str) -> list[ExtractedTask]:
        w = report.weather
        if w is None:
            return tasks
        result = []
        for t in tasks:
            if t.outdoor and t.type == "flexible":
                if w.hot and not t.earliest and not t.deadline \
                        and to_minutes(day_end) - to_minutes(HOT_EARLIEST) >= t.duration_min:
                    t = t.model_copy(update={"earliest": HOT_EARLIEST})
                    report.adjustments.append(
                        f"Спека до {round(w.t_max)}°C — «{t.title}» поставлено після {HOT_EARLIEST}.")
                elif w.rainy:
                    report.adjustments.append(
                        f"{w.description} ({w.rain_probability}%) — «{t.title}» надворі. "
                        "Можливо, краще замінити на заняття вдома.")
            result.append(t)
        return result

    async def _apply_travel(self, tasks: list[ExtractedTask], ctx: PlanContextInput,
                            report: ContextReport) -> list[ExtractedTask]:
        targets = [t for t in tasks if t.location or t.away]
        if not targets:
            return tasks
        if any(t.category == "commute" for t in tasks):
            report.adjustments.append("Дорогу ти описав сам, тому автоматично я її не додаю.")
            return tasks

        # Бадді сам обирає місце (D41). Немає дому / місця / карт — середній час і порада, що дописати.
        home = await self._resolve_home(ctx, report)
        maps_down = home is False
        home = home or None
        rainy = report.weather is not None and report.weather.rainy
        average = AVERAGE_TRAVEL_MIN[ctx.transport]
        chosen: dict[tuple, tuple[int, str, str] | None] = {}  # ключ місця → (хв в один бік, джерело, адреса); None — вдома
        for t in targets:
            key = ((t.location or "").lower(), (t.area or "").lower(), "" if t.location else t.title.lower())
            if key in chosen:
                continue
            minutes, source, address = average, "average", ""
            if home is not None and not maps_down:
                try:
                    dest, address = await self._resolve_destination(t, ctx, home, report)
                    if dest is not None:
                        if distance_km(home, dest) < SAME_PLACE_KM:
                            chosen[key] = None  # справа вдома — дороги немає
                            continue
                        est = await self._router.travel(home, dest, ctx.transport)
                        minutes, source = est.minutes, est.source
                except MapsUnavailableError:
                    maps_down = True
            if rainy:
                minutes = _round5(minutes * RAIN_FACTOR)
            chosen[key] = (minutes, source, address)

        if maps_down:
            report.adjustments.append("Сервіс карт зараз недоступний — для частини справ закладено середній час дороги.")

        result = []
        for t in tasks:
            key = ((t.location or "").lower(), (t.area or "").lower(), "" if t.location else t.title.lower())
            found = chosen.get(key) if (t.location or t.away) else None
            if found is None:
                result.append(t)
                continue
            m, source, address = found
            label = t.location or (address.split(",")[0] if address else "місце справи")
            result.append(self._bundle(t, m, label, report))
            report.trips.append(Trip(task=t.title, place=t.location or "поза домом", minutes=m, source=source,
                                     address=address))

        if report.trips:
            how = TRANSPORT_UK[ctx.transport]
            notes = []
            if any(tr.source == "estimate" for tr in report.trips):
                notes.append("частково приблизно, за відстанню по прямій")
            if any(tr.source == "average" for tr in report.trips):
                notes.append(f"де немає точного місця — у середньому {average} хв в один бік")
            note = f" ({'; '.join(notes)})" if notes else ""
            n = len(report.trips)
            places = "справи" if n == 1 else "справ"
            report.adjustments.insert(0, f"Додано дорогу {how} до {n} {places} і назад: "
                                         f"разом {_fmt(report.travel_total_min)}{note}.")
            if rainy:
                report.adjustments.append(f"{report.weather.description} — на дорогу закладено на 20% більше часу.")
            for tr in report.trips:
                if ctx.transport == "walk" and tr.minutes > LONG_WALK_MIN:
                    report.adjustments.append(f"Пішки до «{tr.place}» — {_fmt(tr.minutes)} в один бік. "
                                              "Можливо, зручніше громадським транспортом (зміни в налаштуваннях).")
        report.tips = list(dict.fromkeys(report.tips))
        return result

    async def _resolve_home(self, ctx: PlanContextInput, report: ContextReport):
        """GeoPoint; None — дому немає або не знайдено (порада додана); False — сервіс карт недоступний."""
        point = parse_coords(ctx.places.get(HOME_KEY), "Дім") or parse_coords(ctx.home, "Дім")
        if point:
            return point
        if not ctx.home:
            report.tips.append("Вкажи адресу дому в Налаштуваннях — тоді я порахую справжню дорогу, а не середню.")
            return None
        try:
            found = await self._geocoder.search(ctx.home, None, ctx.city)
        except MapsUnavailableError:
            return False
        if not found:
            report.tips.append(f"Не знайшла адресу дому «{ctx.home}» на карті — перевір її в Налаштуваннях "
                               "(напр. «вулиця Городоцька 15»).")
            return None
        return GeoPoint(found[0].lat, found[0].lon, "Дім")

    async def _resolve_destination(self, t: ExtractedTask, ctx: PlanContextInput, home: GeoPoint,
                                   report: ContextReport) -> tuple[GeoPoint | None, str]:
        """Обирає конкретне місце для справи. Повертає (точка, адреса); (None, "") — середній час."""
        saved = next((parse_coords(v, t.location) for k, v in ctx.places.items()
                      if t.location and k.lower() == t.location.lower()), None)
        if saved:  # координати, які клієнт передав сам
            return saved, ""
        # 1. куди «прив'язуватись»: район / вулиця з опису, інакше дім
        anchor, area_point = home, None
        if t.area:
            found = await self._geocoder.search(t.area, home, ctx.city)
            if found:
                anchor = area_point = found[0]
        # 2. що шукати: тип закладу (спортзал → fitness centre) або назву («Sport Life», «Сільпо», адресу)
        venue = venue_for(t.location) if t.location and len(t.location.split()) <= 3 else None
        if not t.location:
            venue = venue_for(t.title)
            if venue is None:
                report.tips.append(f"«{t.title}»: допиши, де це (назву чи адресу) — я порахую точну дорогу "
                                   f"замість середньої.")
                return None, ""
        query = venue[0] if venue else t.location
        candidates: list[GeoPoint] = []
        for radius in SEARCH_RADII_KM:
            candidates = await self._geocoder.search(query, anchor, ctx.city, radius_km=radius)
            if candidates:
                break
        if not candidates and not venue:
            candidates = await self._geocoder.search(query, anchor, ctx.city)  # назва чи адреса — ширше
        what = venue[1] if venue else f"«{t.location}»"
        near = f"біля «{t.area}»" if t.area else "найближче до дому"

        if candidates:
            best = min(candidates, key=lambda p: distance_km(anchor, p))
            address = best.label
            if venue:  # заклад обрав Бадді — підкажемо, як вказати свій
                report.tips.append(f"«{t.title}»: я обрала {what} {near} — {address}. Ходиш в інше місце? "
                                   f"Напиши назву чи адресу, напр. «{t.title.lower()} на вулиці …».")
            elif len(candidates) > 1 and best.kind not in AREA_KINDS:
                report.tips.append(f"«{t.title}»: «{t.location}» є в кількох місцях, я взяла найближче — {address}. "
                                   "Якщо інше — допиши вулицю.")
            return GeoPoint(best.lat, best.lon, address, best.kind), address
        if area_point is not None:
            report.tips.append(f"«{t.title}»: не знайшла {what} {near} — дорогу порахувала до району. "
                               "Допиши назву чи адресу закладу.")
            return area_point, area_point.label
        report.tips.append(f"«{t.title}»: не знайшла «{t.location}» на карті — дорогу заклала в середньому. "
                           "Допиши адресу, напр. «… на вулиці Городоцька 15».")
        return None, ""

    @staticmethod
    def _bundle(t: ExtractedTask, minutes: int, loc: str, report: ContextReport) -> ExtractedTask:
        report.bundles[t.title] = (minutes, minutes, loc)
        if t.type == "fixed":
            start = max(0, to_minutes(t.fixed_start) - minutes)
            end = min(23 * 60 + 59, to_minutes(t.fixed_end) + minutes)
            report.adjustments.append(f"Щоб встигнути на «{t.title}» о {t.fixed_start}, виходь о {to_hhmm(start)}.")
            return t.model_copy(update={"fixed_start": to_hhmm(start), "fixed_end": to_hhmm(end),
                                        "duration_min": end - start, "travel_overhead_min": 2 * minutes})
        update = {"duration_min": t.duration_min + 2 * minutes, "travel_overhead_min": 2 * minutes}
        if t.earliest:
            update["earliest"] = to_hhmm(max(0, to_minutes(t.earliest) - minutes))
        if t.deadline:
            update["deadline"] = to_hhmm(min(23 * 60 + 59, to_minutes(t.deadline) + minutes))
        return t.model_copy(update=update)

    # ---------- після планувальника ----------

    @staticmethod
    def finalize(scheduled: list[ScheduledTask], report: ContextReport) -> list[ScheduledTask]:
        out: list[ScheduledTask] = []
        for s in scheduled:
            bundle = report.bundles.get(s.title) if s.category != "free" else None
            start, end = to_minutes(s.start), to_minutes(s.end)
            if end <= start:
                end += 24 * 60
            if bundle is None or end - start < bundle[0] + bundle[1] + 5:
                out.append(s)
                continue
            to, back, loc = bundle
            original = s.original_duration - to - back if (s.compressed and s.original_duration) else None
            out.append(ScheduledTask(title=f"Дорога: {loc}"[:100], start=to_hhmm(start), end=to_hhmm(start + to),
                                     type=s.type, load="low", category="commute", overflow=s.overflow))
            out.append(s.model_copy(update={"start": to_hhmm(start + to), "end": to_hhmm(end - back),
                                            "original_duration": original, "compressed": original is not None}))
            out.append(ScheduledTask(title="Дорога додому", start=to_hhmm(end - back), end=to_hhmm(end),
                                     type=s.type, load="low", category="commute", overflow=s.overflow))
        return out
