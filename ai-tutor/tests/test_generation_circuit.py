from __future__ import annotations

import httpx
import pytest

from oep_ai_tutor.generation.provider import GenerationProviderError
from oep_ai_tutor.generation.circuit import GenerationCircuit


class Provider:
    model = "unit-model"


def test_circuit_opens_after_three_transient_failures_and_recovers(monkeypatch) -> None:
    now = [100.0]
    monkeypatch.setattr("oep_ai_tutor.generation.circuit.time.monotonic", lambda: now[0])
    circuit = GenerationCircuit(threshold=3, cooldown_seconds=30)
    provider = Provider()
    for _ in range(2):
        with pytest.raises(GenerationProviderError):
            with circuit.guard(provider):
                raise GenerationProviderError("rate limit", category="rate_limited")
    with pytest.raises(httpx.ReadTimeout):
        with circuit.guard(provider):
            raise httpx.ReadTimeout("timeout")
    with pytest.raises(GenerationProviderError) as open_error:
        with circuit.guard(provider):
            pytest.fail("Open circuit called provider")
    assert open_error.value.category == "circuit_open"

    now[0] += 31
    with circuit.guard(provider):
        with pytest.raises(GenerationProviderError) as busy:
            with circuit.guard(provider):
                pytest.fail("Second half-open probe called provider")
        assert busy.value.category == "circuit_open"
    with circuit.guard(provider):
        pass


def test_rejection_does_not_open_transient_circuit() -> None:
    circuit = GenerationCircuit(threshold=1)
    provider = Provider()
    with pytest.raises(GenerationProviderError):
        with circuit.guard(provider):
            raise GenerationProviderError("bad request", category="rejected")
    with circuit.guard(provider):
        pass
