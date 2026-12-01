"""The operations endpoint exports counts without user or source content."""

from __future__ import annotations

import pytest
from fastapi.testclient import TestClient

from oep_ai_tutor import metrics
from oep_ai_tutor.app import create_app


def test_render_prometheus_snapshot_uses_bounded_labels(
        monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(metrics, "collect", lambda *_: {
        "index_jobs": [{"status": "FAILED", "error_code": 'BAD"}\nsecret', "count": 2}],
        "recent_chat_requests": [{"status": "COMPLETED", "count": 3}],
        "rabbit_pending": 4, "rabbit_dead_letter": 1,
    })
    result = metrics.render("db", "rabbit")
    assert 'oep_ai_index_jobs{status="FAILED",error_code="OTHER"} 2' in result
    assert 'oep_ai_recent_chat_requests{status="COMPLETED"} 3' in result
    assert "oep_ai_rabbit_pending 4\n" in result
    assert "oep_ai_rabbit_dead_letter 1\n" in result
    assert "secret" not in result


def test_metrics_route_returns_503_without_dependencies(
        monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AI_TUTOR_SERVICE_JWT_SECRET", "x" * 32)
    monkeypatch.delenv("AI_TUTOR_DATABASE_URL", raising=False)
    monkeypatch.delenv("AI_TUTOR_RABBITMQ_URL", raising=False)
    with TestClient(create_app()) as client:
        response = client.get("/metrics")
    assert response.status_code == 503
    assert response.json()["detail"] == "AI Tutor metrics unavailable"
