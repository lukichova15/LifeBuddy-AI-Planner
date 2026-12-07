"""Оцінка ЛР6, варіант Б: розбір команд правки (20 контрольних прикладів, tests/eval/edit_commands.json).

Запуск з папки backend:
    python -m scripts.eval_edit                 # mock (без мережі)
    python -m scripts.eval_edit --provider gemini   # потрібен GEMINI_API_KEY у .env

Метрики:
- точність розбору: команда вважається правильною, якщо операції, їхні цілі й ключові поля збігаються з очікуваними;
- інваріанти після застосування: немає перетинів, фіксовані справи, яких команда не стосується, на своєму місці.
Звіт пишеться в docs/lab6/eval_edit_<provider>.md (шлях можна змінити --out).
"""
import argparse
import asyncio
import json
import sys
import time
from pathlib import Path

from app.domain.edit import EditOp, EditQuery
from app.domain.models import ScheduledTask, to_minutes
from app.services.plan_editor import EditRejected, apply_op, group_plan, resolve_target

DATASET = Path(__file__).resolve().parent.parent / "tests" / "eval" / "edit_commands.json"
TOLERANCE_MIN = 60


def load_dataset(path: Path = DATASET) -> dict:
    data = json.loads(path.read_text(encoding="utf-8"))
    data["plan"] = [ScheduledTask(**t) for t in data["plan"]]
    return data


def _resolved(name: str | None, titles: list[str]) -> str | None:
    if not name:
        return None
    try:
        return resolve_target(name, titles)
    except EditRejected:
        return f"? {name}"


def op_matches(op: EditOp, expected: dict, titles: list[str]) -> bool:
    if op.op != expected["op"]:
        return False
    if "target" in expected and _resolved(op.target, titles) != expected["target"]:
        return False
    if "after" in expected and _resolved(op.after, titles) != expected["after"]:
        return False
    if "title" in expected and expected["title"] not in (op.title or "").lower():
        return False
    for key in ("start", "duration_min", "delta_min"):
        if key in expected and getattr(op, key) != expected[key]:
            return False
    for key in ("earliest", "deadline"):
        if key in expected:
            value = getattr(op, key)
            if value is None or abs(to_minutes(value) - to_minutes(expected[key])) > TOLERANCE_MIN:
                return False
    return True


def check_invariants(before: list[ScheduledTask], after: list[ScheduledTask], ops: list[EditOp],
                     titles: list[str]) -> list[str]:
    problems = []
    spans = sorted((to_minutes(t.start), to_minutes(t.end), t.title) for t in after
                   if t.category != "free" and not t.overflow)
    for (a1, b1, t1), (a2, b2, t2) in zip(spans, spans[1:]):
        if b1 > a2:
            problems.append(f"перетин «{t1}» і «{t2}»")
    touched = {_resolved(o.target, titles) for o in ops if o.target}
    for g in group_plan(before):
        if g.kind == "fixed" and g.title not in touched:
            now = [t for t in after if t.title == g.parts[0].title]
            if not now or (now[0].start, now[0].end) != (g.parts[0].start, g.parts[0].end):
                problems.append(f"зрушено фіксовану «{g.title}»")
    return problems


async def evaluate(parser, data: dict) -> list[dict]:
    plan, rows = data["plan"], []
    titles = [g.title for g in group_plan(plan)]
    for case in data["cases"]:
        started = time.perf_counter()
        error = None
        try:
            parsed = await parser.parse(EditQuery(case["command"], titles, data["day_start"], data["day_end"]))
            ops = parsed.ops if parsed.understood else []
        except Exception as e:  # оцінка не повинна падати на одній команді
            ops, error = [], f"{type(e).__name__}"
        ms = int((time.perf_counter() - started) * 1000)
        expected = case["expected"]
        parse_ok = error is None and len(ops) == len(expected) and all(
            op_matches(o, e, titles) for o, e in zip(ops, expected))

        tasks, outcome, problems = plan, "без змін", []
        try:
            for op in ops:
                tasks, _ = apply_op(tasks, op, data["day_start"], data["day_end"])
            if ops:
                outcome = "застосовано"
        except EditRejected as e:
            tasks, outcome = plan, f"відхилено: {e}"
        problems = check_invariants(plan, tasks, ops, titles)
        rows.append({"id": case["id"], "command": case["command"], "ops": [o.model_dump(exclude_none=True,
                     exclude_defaults=True) for o in ops], "parse_ok": parse_ok, "outcome": outcome,
                     "problems": problems, "error": error, "ms": ms})
    return rows


def summary(rows: list[dict]) -> dict:
    n = len(rows)
    ok = sum(r["parse_ok"] for r in rows)
    bad = sum(bool(r["problems"]) for r in rows)
    return {"total": n, "parse_ok": ok, "accuracy": ok / n if n else 0.0, "invariant_violations": bad}


def to_markdown(provider: str, rows: list[dict]) -> str:
    s = summary(rows)
    lines = [f"# Оцінка розбору команд — провайдер `{provider}`", "",
             f"Точність розбору: **{s['parse_ok']}/{s['total']} ({s['accuracy']:.0%})**. "
             f"Порушень інваріантів: **{s['invariant_violations']}**.", "",
             "| ID | Команда | Операції | Розбір | Результат | Інваріанти | мс |",
             "|---|---|---|---|---|---|---|"]
    for r in rows:
        ops = "; ".join(", ".join(f"{k}={v}" for k, v in o.items()) for o in r["ops"]) or (r["error"] or "—")
        lines.append(f"| {r['id']} | {r['command']} | {ops} | {'✅' if r['parse_ok'] else '❌'} | {r['outcome']} | "
                     f"{'; '.join(r['problems']) or 'ok'} | {r['ms']} |")
    return "\n".join(lines) + "\n"


def build_parser(provider: str):
    if provider == "mock":
        from app.infrastructure.providers.edit_mock import MockEditParser
        return MockEditParser()
    from app.core.config import get_settings
    from app.infrastructure.providers.gemini import GeminiEditParser
    s = get_settings()
    return GeminiEditParser(s.gemini_api_key, s.gemini_model, s.ai_timeout_seconds)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--provider", choices=["mock", "gemini"], default="mock")
    ap.add_argument("--out", default=None)
    args = ap.parse_args()
    rows = asyncio.run(evaluate(build_parser(args.provider), load_dataset()))
    md = to_markdown(args.provider, rows)
    out = Path(args.out) if args.out else Path(__file__).resolve().parents[2] / "docs" / "lab6" / f"eval_edit_{args.provider}.md"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(md, encoding="utf-8")
    print(md)
    print(f"Звіт збережено: {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
