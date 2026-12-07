"""Оцінка ЛР7: контрольний набір AI (tests/eval/lab7_cases.json).

Запуск з папки backend:
    python -m scripts.eval_lab7                     # mock (без мережі)
    python -m scripts.eval_lab7 --provider gemini   # реальний Gemini, ключ у .env, пауза 5 с між запитами

Частина 1 — 10 команд правки плану з набору ЛР6 (6 типових, 2 граничних, 2 некоректних).
Частина 2 — 5 прикладів попередньої функції «текст → план» (без context, тобто як до ЛР6).
Некоректні приклади (очікувана відмова) не входять до метрики правильності.
Gemini викликається напряму, без резервного mock: оцінюється саме модель.
Звіт: docs/lab7/eval_ai_<provider>.md
"""
import argparse
import asyncio
import inspect
import json
import sys
import time
from pathlib import Path

from app.domain.errors import AIServiceError
from app.domain.models import PlanInput, to_minutes
from app.services.plan_service import PlanService
from scripts.eval_edit import build_parser as build_edit_parser
from scripts.eval_edit import evaluate as evaluate_edit
from scripts.eval_edit import load_dataset as load_edit_dataset

CASES = Path(__file__).resolve().parent.parent / "tests" / "eval" / "lab7_cases.json"
INVALID = "некоректний"


def build_extractor(provider: str):
    if provider == "mock":
        from app.infrastructure.providers.mock import MockExtractor
        return MockExtractor()
    from app.core.config import get_settings
    from app.infrastructure.providers.gemini import GeminiExtractor
    s = get_settings()
    return GeminiExtractor(s.gemini_api_key, s.gemini_model, s.ai_timeout_seconds)


def check_plan(case: dict, tasks, warnings) -> list[str]:
    """Повертає список невідповідностей критерію (порожній — приклад пройдено)."""
    problems = []
    titles = [t.title.lower() for t in tasks]
    if case.get("expect_no_tasks"):
        return [f"очікувалась відмова, а є {len(tasks)} справ"] if tasks else []
    if not tasks:
        return ["план порожній"]
    for key in case.get("expect_titles", []):
        if not any(key in t for t in titles):
            problems.append(f"немає справи «{key}»")
    for key, start in case.get("expect_fixed", {}).items():
        found = [t for t in tasks if key in t.title.lower()]
        if found and found[0].start != start:
            problems.append(f"«{key}» о {found[0].start}, а не {start}")
    spans = sorted((to_minutes(t.start), to_minutes(t.end), t.title) for t in tasks
                   if t.category != "free" and not t.overflow)
    for (_, b1, t1), (a2, _, t2) in zip(spans, spans[1:]):
        if b1 > a2:
            problems.append(f"перетин «{t1}» і «{t2}»")
    if case.get("expect_warning") and not warnings:
        problems.append("немає попередження про перевантаження")
    return problems


async def evaluate_plans(extractor, cases: list[dict], delay: float, retry_wait: float) -> list[dict]:
    service, rows = PlanService(extractor), []
    for n, case in enumerate(cases):
        if delay and n:
            await asyncio.sleep(delay)
        data = PlanInput(message=case["message"], fallback_day_start="07:00", fallback_day_end="23:00")
        started = time.perf_counter()
        error, tasks, warnings = None, [], []
        try:
            try:
                result = await service.create_plan(data)
            except AIServiceError:
                if not retry_wait:
                    raise
                await asyncio.sleep(retry_wait)
                result = await service.create_plan(data)
            tasks, warnings = result.tasks, result.warnings
        except Exception as e:  # оцінка не падає на одному прикладі
            error = type(e).__name__
        ms = int((time.perf_counter() - started) * 1000)
        problems = [f"збій: {error}"] if error else check_plan(case, tasks, warnings)
        rows.append({"id": case["id"], "kind": case["kind"], "input": case["message"],
                     "expected": _expected_text(case),
                     "actual": "; ".join(f"{t.start} {t.title}" for t in tasks if t.category != "free") or "0 справ",
                     "ok": not problems, "problems": problems, "ms": ms})
    return rows


def _expected_text(case: dict) -> str:
    if case.get("expect_no_tasks"):
        return "відмова: 0 справ і підказка"
    parts = ["справи: " + ", ".join(case.get("expect_titles", []))]
    parts += [f"{k} о {v}" for k, v in case.get("expect_fixed", {}).items()]
    if case.get("expect_warning"):
        parts.append("є попередження")
    return "; ".join(parts) + "; без перетинів"


def _expected_ops(expected: list[dict]) -> str:
    if not expected:
        return "відмова: 0 операцій, план не змінено"
    return "; ".join(", ".join(f"{k}={v}" for k, v in e.items()) for e in expected)


async def run(provider: str, delay: float, retry: float) -> tuple[list[dict], list[dict]]:
    cfg = json.loads(CASES.read_text(encoding="utf-8"))
    data = load_edit_dataset()
    by_id = {c["id"]: c for c in data["cases"]}
    kinds = {c["id"]: c["kind"] for c in cfg["edit"]}
    data["cases"] = [by_id[c["id"]] for c in cfg["edit"]]
    edit_rows = await _evaluate_edit_compat(build_edit_parser(provider), data, delay, retry)
    for r in edit_rows:
        r["kind"] = kinds[r["id"]]
        r["expected"] = _expected_ops(by_id[r["id"]]["expected"])
        r["ok"] = r["parse_ok"] and not r["problems"]
    plan_rows = await evaluate_plans(build_extractor(provider), cfg["plan"], delay, retry)
    return edit_rows, plan_rows


async def _evaluate_edit_compat(parser, data: dict, delay: float, retry: float) -> list[dict]:
    """Сумісно з різними версіями scripts.eval_edit.evaluate (з параметрами delay/retry_wait і без них):
    команди оцінюються по одній, пауза між ними — тут."""
    params = inspect.signature(evaluate_edit).parameters
    kwargs = {"retry_wait": retry} if "retry_wait" in params else {}
    rows = []
    for n, case in enumerate(data["cases"]):
        if delay and n:
            await asyncio.sleep(delay)
        rows += await evaluate_edit(parser, {**data, "cases": [case]}, **kwargs)
    return rows


def _score(rows: list[dict]) -> str:
    valid = [r for r in rows if r["kind"] != INVALID]
    invalid = [r for r in rows if r["kind"] == INVALID]
    return (f"правильність на коректних входах **{sum(r['ok'] for r in valid)}/{len(valid)}**, "
            f"коректна відмова на некоректних **{sum(r['ok'] for r in invalid)}/{len(invalid)}**")


def to_markdown(provider: str, model: str, edit_rows: list[dict], plan_rows: list[dict]) -> str:
    lines = [f"# ЛР7 — оцінка AI, провайдер `{provider}`", "",
             f"Модель: `{model}`. Час — повний час обробки одного прикладу (AI + детермінована частина).", "",
             "## 1. Правки плану через чат (функція ЛР6), 10 прикладів", "",
             f"Підсумок: {_score(edit_rows)}.", "",
             "| ID | Тип | Вхід | Очікувано | Фактично | Інваріанти | мс | Висновок |",
             "|---|---|---|---|---|---|---|---|"]
    for r in edit_rows:
        ops = "; ".join(", ".join(f"{k}={v}" for k, v in o.items()) for o in r["ops"]) or (r["error"] or "0 операцій")
        lines.append(f"| {r['id']} | {r['kind']} | {r['command']} | {r['expected']} | {ops} → {r['outcome']} | "
                     f"{'; '.join(r['problems']) or 'ok'} | {r['ms']} | {'✅' if r['ok'] else '❌'} |")
    lines += ["", "## 2. Попередня функція «текст → план» (повтор, 5 прикладів)", "",
              f"Підсумок: {_score(plan_rows)}.", "",
              "| ID | Тип | Вхід | Критерій | Фактично | мс | Висновок |",
              "|---|---|---|---|---|---|---|"]
    for r in plan_rows:
        verdict = "✅" if r["ok"] else "❌ " + "; ".join(r["problems"])
        lines.append(f"| {r['id']} | {r['kind']} | {r['input']} | {r['expected']} | {r['actual']} | {r['ms']} | {verdict} |")
    lines += ["", "Результат на 15 прикладах характеризує лише ці приклади і не є гарантією точності на інших фразах."]
    return "\n".join(lines) + "\n"


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--provider", choices=["mock", "gemini"], default="mock")
    ap.add_argument("--delay", type=float, default=None, help="пауза між запитами, с (gemini: 5)")
    ap.add_argument("--out", default=None)
    args = ap.parse_args()
    delay = args.delay if args.delay is not None else (5.0 if args.provider == "gemini" else 0.0)
    retry = 40.0 if args.provider == "gemini" else 0.0
    model = "правила (MockExtractor / MockEditParser)"
    if args.provider == "gemini":
        from app.core.config import get_settings
        model = get_settings().gemini_model
    edit_rows, plan_rows = asyncio.run(run(args.provider, delay, retry))
    md = to_markdown(args.provider, model, edit_rows, plan_rows)
    out = Path(args.out) if args.out else Path(__file__).resolve().parents[2] / "docs" / "lab7" / f"eval_ai_{args.provider}.md"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(md, encoding="utf-8")
    print(md)
    print(f"Звіт збережено: {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
