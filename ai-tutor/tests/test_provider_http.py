"""Chat provider calls share a deadline and avoid amplifying rate limits."""

from __future__ import annotations

import time

import httpx
import pytest

from oep_ai_tutor.generation.http import DeadlineClient, provider_post


def test_transient_failure_retries_once_within_deadline(monkeypatch) -> None:
    calls = 0
    monkeypatch.setattr("oep_ai_tutor.generation.http.time.sleep", lambda _: None)

    def respond(request):
        nonlocal calls
        calls += 1
        return httpx.Response(503 if calls == 1 else 200, json={})

    with DeadlineClient(deadline=time.monotonic() + 5,
                        transport=httpx.MockTransport(respond)) as client:
        response = provider_post(client, "https://example.test/embedding",
                                 body={}, headers={})
    assert response.status_code == 200
    assert calls == 2


def test_rate_limit_does_not_retry(monkeypatch) -> None:
    calls = 0
    monkeypatch.setattr("oep_ai_tutor.generation.http.time.sleep", lambda _: None)

    def respond(request):
        nonlocal calls
        calls += 1
        return httpx.Response(429, headers={"Retry-After": "60"})

    with DeadlineClient(deadline=time.monotonic() + 5,
                        transport=httpx.MockTransport(respond)) as client:
        response = provider_post(client, "https://example.test/generation",
                                 body={}, headers={})
    assert response.status_code == 429
    assert calls == 1


def test_expired_deadline_prevents_network_call() -> None:
    with DeadlineClient(deadline=time.monotonic() - 1,
                        transport=httpx.MockTransport(
                            lambda request: pytest.fail("Network call after deadline"))) as client:
        with pytest.raises(httpx.TimeoutException):
            client.get("https://example.test/source")
        with pytest.raises(httpx.TimeoutException):
            with client.stream("POST", "https://example.test/generation"):
                pytest.fail("Stream opened after deadline")


def test_provider_budget_caps_total_stage_and_restores_request_deadline() -> None:
    with DeadlineClient(deadline=time.monotonic() + 2) as client:
        request_deadline = client.deadline
        with pytest.raises(httpx.ReadTimeout):
            with client.budget(0.01):
                time.sleep(0.03)
                client.remaining()
        assert client.deadline == request_deadline


def test_non_chat_client_does_not_retry() -> None:
    calls = 0

    def respond(request):
        nonlocal calls
        calls += 1
        return httpx.Response(503)

    with httpx.Client(transport=httpx.MockTransport(respond)) as client:
        assert provider_post(client, "https://example.test/index",
                             body={}, headers={}).status_code == 503
    assert calls == 1
