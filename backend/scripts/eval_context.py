"""Оцінка ЛР6, варіант А: та сама версія AI (mock), план ДО (без context) і ПІСЛЯ (з context).

Запуск з папки backend:
    python -m scripts.eval_context            # офлайн: синтетичні координати + оцінка часу за відстанню
    python -m scripts.eval_context --live     # Nominatim + OSRM (потрібен інтернет); погода — синтетична

Частина 1 — регресія: 5 прикладів ЛР4 (tests/golden) з context і без: справ без місця контекст не змінює.
Частина 2 — 5 прикладів з місцями (tests/eval/context_cases.json): що додав контекст.
Критерії (docs/lab6/spec.md): 0 перетинів; кожна справа зі знайденим місцем має дорогу впритул з обох боків;
фіксовані справи на своєму часі; час дороги — порівняти вручну з Google Maps (колонка в звіті).
"""
import argparse
import asyncio
import json
import sys
from pathlib import Path

from app.core.config import get_settings
from app.domain.context import DayWeather, GeoPoint, PlanContextInput, distance_km
from app.domain.models import PlanInput, to_minutes
from app.infrastructure.maps.estimate import EstimatedRouter, FallbackRouter
from app.infrastructure.maps.nominatim import NominatimGeocoder
from app.infrastructure.maps.osrm import OsrmRouter
from app.infrastructure.providers.mock import MockExtractor
from app.services.context_service import ContextService
from app.services.plan_service import PlanService

ROOT = Path(__file__).resolve().parent.parent
GOLDEN = ROOT / "tests" / "golden" / "plan_responses.json"
CASES = ROOT / "tests" / "eval" / "context_cases.json"
WEATHER = {"hot": DayWeather("2026-07-15", "Ясно", 31, 0), "rain": DayWeather("2026-12-08", "Дощ", 5, 80)}


class TableGeocoder:
    def __init__(self, places: dict):
        self._places = {k: [GeoPoint(*p) for p in v] for k, v in places.items()}

    async def search(self, query, near=None, city=None, radius_km=None):
        found = list(self._places.get(query.lower(), []))
        if near is not None and radius_km is not None:
            found = [p for p in found if distance_km(near, p) <= radius_km]
        return found


class StaticWeather:
    def __init__(self, day):
        self._day = day

    async def day(self, city, date):
        return self._day


def build_context(data: dict, weather_key: str | None, live: bool) -> ContextService:
    weather = StaticWeather(WEATHER.get(weather_key)) if weather_key else None
    if live:
        s = get_settings()
        geo = NominatimGeocoder(s.nominatim_url, s.maps_user_agent, s.maps_timeout_seconds)
        router = FallbackRouter(OsrmRouter(s.osrm_url, s.maps_user_agent, s.maps_timeout_seconds), EstimatedRouter())
        return ContextService(geo, router, weather)
    return ContextService(TableGeocoder(data["places"]), EstimatedRouter(), weather)


def overlaps(tasks) -> int:
    spans = sorted((to_minutes(t.start), to_minutes(t.end)) for t in tasks if not t.overflow)
    return sum(1 for (_, b1), (a2, _) in zip(spans, spans[1:]) if b1 > a2)


def travel_adjacent(result) -> bool:
    """Кожна справа з дорогою має «Дорога: …» одразу перед і «Дорога додому» одразу після."""
    if result.context is None:
        return True
    names = {tr.task for tr in result.context.trips}
    tasks = result.tasks
    for i, t in enumerate(tasks):
        if t.title in names:
            if i == 0 or i + 1 >= len(tasks):
                return False
            if not (tasks[i - 1].title.startswith("Дорога: ") and tasks[i - 1].end == t.start
                    and tasks[i + 1].title == "Дорога додому" and tasks[i + 1].start == t.end):
                return False
    return True


async def run(live: bool) -> str:
    data = json.loads(CASES.read_text(encoding="utf-8"))
    ctx = PlanContextInput(home=data["home"], city=data["city"], transport=data["transport"])
    lines = [f"# Оцінка контексту плану (варіант А) — режим `{'live (OSM)' if live else 'офлайн'}`", "",
             "AI в обох версіях — mock, щоб різниця була лише від контексту.", "",
             "## Частина 1. Приклади ЛР4 з context і без", "",
             "Без context відповідь збігається з еталоном (tests/test_regression_golden.py). З context змінюються лише "
             "справи поза домом.", "",
             "| Приклад | Справ без context | Справ з context | Що додав контекст |", "|---|---|---|---|"]
    golden = json.loads(GOLDEN.read_text(encoding="utf-8"))
    for name, case in sorted(golden.items()):
        req = case["request"]
        base = dict(message=req["message"], fallback_day_start=req.get("fallback_day_start"),
                    fallback_day_end=req.get("fallback_day_end"), fatigue_level=req.get("fatigue_level"))
        service = PlanService(MockExtractor(), context_service=build_context(data, None, live))
        before = await service.create_plan(PlanInput(**base))
        after = await service.create_plan(PlanInput(**base, context=ctx))
        added = "; ".join(f"дорога до «{tr.task}» ({tr.minutes} хв, {tr.source})" for tr in after.context.trips) \
            if after.context and after.context.trips else "нічого"
        lines.append(f"| {name} | {len(before.tasks)} | {len(after.tasks)} | {added} |")

    lines += ["", "## Частина 2. Приклади з місцями: до і після", "",
              "| ID | Погода | Справ до → після | Дорога, хв | Перетинів | Дорога впритул | Фіксовані на місці | Поради |",
              "|---|---|---|---|---|---|---|---|"]
    trips_rows = []
    details = []
    for case in data["cases"]:
        service = PlanService(MockExtractor(), context_service=build_context(data, case.get("weather"), live))
        before = await service.create_plan(PlanInput(message=case["message"]))
        after = await service.create_plan(PlanInput(message=case["message"], context=ctx))
        fixed_before = {(t.title, t.start, t.end) for t in before.tasks if t.type == "fixed" and t.category != "commute"}
        fixed_after = {(t.title, t.start, t.end) for t in after.tasks if t.type == "fixed" and t.category != "commute"}
        rep = after.context
        clar = str(len(rep.tips))
        lines.append(f"| {case['id']} | {case.get('weather', '—')} | {len(before.tasks)} → {len(after.tasks)} | "
                     f"{rep.travel_total_min} | {overlaps(after.tasks)} | {'✅' if travel_adjacent(after) else '❌'} | "
                     f"{'✅' if fixed_before <= fixed_after else '❌'} | {clar} |")
        for tr in rep.trips:
            trips_rows.append(f"| {case['id']} | {data['home']} → {tr.address or tr.place} | {tr.minutes} | {tr.source} | |")
        details.append(f"### {case['id']}\n\n> {case['message']}\n\n**Після:**\n\n" + "\n".join(
            f"- {t.start}–{t.end} {t.title}" for t in after.tasks if t.category != "free")
            + "\n\n**Пояснення в плані:** " + (" ".join(rep.adjustments) or "—")
            + "\n\n**Поради, що дописати:** " + (" ".join(rep.tips) or "—") + "\n")

    lines += ["", "## Час дороги (пішки) — для ручної перевірки", "",
              "Заповни останню колонку за Google Maps (пішки) і порахуй відхилення.", "",
              "| ID | Маршрут | LifeBuddy, хв | Джерело | Google Maps, хв |", "|---|---|---|---|---|", *trips_rows,
              "", "## Розклади після", "", *details]
    return "\n".join(lines) + "\n"


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--live", action="store_true")
    ap.add_argument("--out", default=None)
    args = ap.parse_args()
    md = asyncio.run(run(args.live))
    out = Path(args.out) if args.out else ROOT.parent / "docs" / "lab6" / f"eval_context_{'live' if args.live else 'offline'}.md"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(md, encoding="utf-8")
    print(md)
    print(f"Звіт збережено: {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
