"""ЛР7: контракт «немає придатного результату» (D43) і запуск контрольного набору AI на mock."""
import asyncio

from fastapi.testclient import TestClient

from app.main import app
from scripts.eval_lab7 import run

client = TestClient(app)


def test_no_tasks_is_success_with_advice_not_error():
    r = client.post("/api/plan", json={"message": "привіт, як справи?"})
    assert r.status_code == 200
    body = r.json()
    assert body["tasks"] == []
    assert "справ" in body["advice"]


def test_empty_message_is_validation_error_in_ukrainian():
    r = client.post("/api/plan", json={"message": "   "})
    assert r.status_code == 422
    assert r.json()["code"] == "validation_error"
    assert "Traceback" not in r.text


def test_lab7_control_set_runs_on_mock():
    edit_rows, plan_rows = asyncio.run(run("mock", 0.0, 0.0))
    assert len(edit_rows) == 10 and len(plan_rows) == 5
    kinds = [r["kind"] for r in edit_rows]
    assert kinds.count("типовий") == 6 and kinds.count("граничний") == 2 and kinds.count("некоректний") == 2
    # некоректні входи mock чесно відхиляє, а базова функція проходить усі 5 прикладів
    assert all(r["ok"] for r in edit_rows if r["kind"] == "некоректний")
    assert all(r["ok"] for r in plan_rows)
