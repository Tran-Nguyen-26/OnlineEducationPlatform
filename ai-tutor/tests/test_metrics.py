"""The operations endpoint exports counts without user or source content."""

from __future__ import annotations

import pytest
from fastapi.testclient import TestClient

from oep_ai_tutor import metrics
from oep_ai_tutor.app import create_app


def test_render_prometheus_snapshot_uses_bounded_labels(
        monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("AI_TUTOR_SPEND_MODEL", raising=False)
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


def test_optional_spend_metrics_are_content_free(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AI_TUTOR_SPEND_MODEL", "model-a")
    monkeypatch.setenv("AI_TUTOR_SPEND_INPUT_USD_PER_MILLION", "1")
    monkeypatch.setenv("AI_TUTOR_SPEND_OUTPUT_USD_PER_MILLION", "2")
    monkeypatch.setenv("AI_TUTOR_SPEND_DAILY_BUDGET_USD", "1")
    monkeypatch.setattr(metrics, "collect", lambda *_: {
        "index_jobs": [], "recent_chat_requests": [],
        "rabbit_pending": 0, "rabbit_dead_letter": 0,
    })
    monkeypatch.setattr(metrics, "collect_usage", lambda *args, **kwargs: {
        "window_days": 1, "model_filter": "model-a", "models": [{
            "assistant_turns": 2, "usage_samples": 2,
            "generation_usd_for_samples": 1.25,
        }],
    })
    body = metrics.render("db", "rabbit")
    assert "oep_ai_generation_spend_usd 1.25\n" in body
    assert "oep_ai_generation_budget_usd 1.0\n" in body
    assert "oep_ai_generation_usage_coverage 1.0\n" in body
    assert "model-a" not in body


def test_partial_spend_config_skips_spend_without_crashing_scrape(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AI_TUTOR_SPEND_MODEL", "model-a")
    monkeypatch.delenv("AI_TUTOR_SPEND_INPUT_USD_PER_MILLION", raising=False)
    monkeypatch.setattr(metrics, "collect", lambda *_: {
        "index_jobs": [], "recent_chat_requests": [],
        "rabbit_pending": 0, "rabbit_dead_letter": 0,
    })
    body = metrics.render("db", "rabbit")
    assert "oep_ai_generation_spend_usd" not in body


def test_metrics_route_returns_503_without_dependencies(
        monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AI_TUTOR_SERVICE_JWT_SECRET", "x" * 32)
    monkeypatch.delenv("AI_TUTOR_DATABASE_URL", raising=False)
    monkeypatch.delenv("AI_TUTOR_RABBITMQ_URL", raising=False)
    with TestClient(create_app()) as client:
        response = client.get("/metrics")
    assert response.status_code == 503
    assert response.json()["detail"] == "AI Tutor metrics unavailable"
