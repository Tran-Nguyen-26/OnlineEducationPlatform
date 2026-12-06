"""Shared pytest configuration."""

from __future__ import annotations

import pytest

from oep_ai_tutor.security import AssertionVerifier

# These files exercise replay protection itself, so they must run against the real jti check.
_REPLAY_AWARE_TESTS = {"test_wave0_hardening.py", "test_security.py"}


@pytest.fixture(autouse=True)
def reusable_assertions_in_integration_tests(request, monkeypatch):
    """Service assertions are single-use (jti replay protection, Wave 0d).

    The route-level integration tests deliberately send the same prepared headers several times, which the real check
    would reject from the second call on. Replay rejection has its own dedicated tests; everywhere else the jti claim
    is a no-op so those tests keep checking what they were written for (scope, isolation, versioning, idempotency).
    """
    if request.node.path.name not in _REPLAY_AWARE_TESTS:
        monkeypatch.setattr(AssertionVerifier, "_claim_jti", lambda self, token_id: None)
