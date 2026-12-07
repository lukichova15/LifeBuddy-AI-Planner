"""Regression-тест ЛР5: відповіді POST /api/plan, записані ДО рефакторингу (tests/golden/plan_responses.json).

Еталон знято з коду після ЛР4 у mock-режимі. Після рефакторингу відповідь має збігатися повністю,
крім processing_ms (час обробки змінюється від запуску до запуску).
"""
import json
import os
from pathlib import Path

os.environ["AI_PROVIDER"] = "mock"  # тести не ходять у мережу

import pytest
from fastapi.testclient import TestClient

from app.main import app

GOLDEN = json.loads((Path(__file__).parent / "golden" / "plan_responses.json").read_text(encoding="utf-8"))
client = TestClient(app, raise_server_exceptions=False)


@pytest.mark.parametrize("case", sorted(GOLDEN))
def test_plan_response_matches_pre_refactoring_golden(case):
    expected = GOLDEN[case]
    r = client.post("/api/plan", json=expected["request"])
    body = r.json()
    body.pop("processing_ms", None)
    assert r.status_code == expected["status"]
    assert body == expected["response"]
