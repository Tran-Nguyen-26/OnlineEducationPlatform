"""Process-local circuit breaker for transient generation-provider failures."""

from __future__ import annotations

from contextlib import contextmanager
from dataclasses import dataclass
from threading import Lock
import time
from typing import Iterator

import httpx

from oep_ai_tutor.generation.provider import GenerationProviderError


TRANSIENT = frozenset({"rate_limited", "upstream_error", "timeout", "network"})


@dataclass
class _State:
    failures: int = 0
    opened_until: float = 0.0
    probing: bool = False


class GenerationCircuit:
    def __init__(self, *, threshold: int = 3, cooldown_seconds: float = 30.0):
        if threshold < 1 or cooldown_seconds <= 0:
            raise ValueError("Invalid generation circuit settings")
        self.threshold = threshold
        self.cooldown_seconds = cooldown_seconds
        self._lock = Lock()
        self._states: dict[str, _State] = {}

    @contextmanager
    def guard(self, provider: object) -> Iterator[None]:
        key = f"{type(provider).__module__}.{type(provider).__qualname__}:{getattr(provider, 'model', '')}"
        with self._lock:
            state = self._states.setdefault(key, _State())
            now = time.monotonic()
            if state.opened_until > now or state.probing:
                raise GenerationProviderError("Generation circuit is open", category="circuit_open")
            probe = state.opened_until > 0
            if probe:
                state.probing = True
        try:
            yield
        except (GenerationProviderError, httpx.TimeoutException) as exc:
            transient = (isinstance(exc, httpx.TimeoutException)
                         or exc.category in TRANSIENT)
            with self._lock:
                state.probing = False
                if transient:
                    state.failures += 1
                    if probe or state.failures >= self.threshold:
                        state.opened_until = time.monotonic() + self.cooldown_seconds
                elif probe:
                    state.opened_until = 0.0
                    state.failures = 0
            raise
        except BaseException:
            with self._lock:
                state.probing = False
            raise
        else:
            with self._lock:
                state.failures = 0
                state.opened_until = 0.0
                state.probing = False


GENERATION_CIRCUIT = GenerationCircuit()
