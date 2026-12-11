"""Resilience primitives: bounded LLM timeout, thread-safe circuit breaker, and fallback."""

from __future__ import annotations

from hashlib import sha256
import hmac
import os
import threading
import time
from typing import Callable, Literal
from uuid import UUID

from oep_ai_tutor.search.retrieval import Evidence


CircuitState = Literal["CLOSED", "OPEN", "HALF_OPEN"]


def llm_timeout_seconds() -> float:
    """Return configured LLM call timeout clamped strictly to [15.0, 20.0] seconds."""
    raw = os.environ.get("AI_TUTOR_LLM_TIMEOUT_SECONDS", "18.0")
    try:
        value = float(raw)
    except (TypeError, ValueError):
        value = 18.0
    return max(15.0, min(20.0, value))


class LlmCircuitBreaker:
    """Thread-safe 3-state circuit breaker for upstream LLM generation calls."""

    def __init__(self, *, failure_threshold: int = 5,
                 recovery_timeout_seconds: float = 30.0,
                 clock: Callable[[], float] = time.monotonic) -> None:
        if failure_threshold < 1 or recovery_timeout_seconds <= 0:
            raise ValueError("Circuit breaker requires positive threshold and recovery timeout")
        self.failure_threshold = failure_threshold
        self.recovery_timeout_seconds = recovery_timeout_seconds
        self._clock = clock
        self._lock = threading.Lock()
        self._state: CircuitState = "CLOSED"
        self._consecutive_failures = 0
        self._opened_at: float | None = None
        self._probe_in_flight = False

    @property
    def state(self) -> CircuitState:
        with self._lock:
            self._maybe_transition_to_half_open()
            return self._state

    @property
    def consecutive_failures(self) -> int:
        with self._lock:
            return self._consecutive_failures

    def _maybe_transition_to_half_open(self) -> None:
        if self._state == "OPEN" and self._opened_at is not None:
            if self._clock() - self._opened_at >= self.recovery_timeout_seconds:
                self._state = "HALF_OPEN"
                self._probe_in_flight = False

    def allow_request(self) -> bool:
        with self._lock:
            self._maybe_transition_to_half_open()
            if self._state == "CLOSED":
                return True
            if self._state == "OPEN":
                return False
            # HALF_OPEN: admit a single probe request while holding off concurrent stampedes.
            if self._probe_in_flight:
                return False
            self._probe_in_flight = True
            return True

    def record_success(self) -> None:
        with self._lock:
            self._state = "CLOSED"
            self._consecutive_failures = 0
            self._opened_at = None
            self._probe_in_flight = False

    def record_failure(self) -> None:
        with self._lock:
            if self._state == "HALF_OPEN":
                self._state = "OPEN"
                self._opened_at = self._clock()
                self._consecutive_failures = self.failure_threshold
                self._probe_in_flight = False
                return
            self._consecutive_failures += 1
            if self._consecutive_failures >= self.failure_threshold:
                self._state = "OPEN"
                self._opened_at = self._clock()

    def reset(self) -> None:
        with self._lock:
            self._state = "CLOSED"
            self._consecutive_failures = 0
            self._opened_at = None
            self._probe_in_flight = False


default_circuit_breaker = LlmCircuitBreaker()


def compute_ephemeral_session_hash(secret: str, user_id: UUID, conversation_id: UUID) -> str:
    """Derive a non-reversible HMAC-SHA256 correlation digest without exposing raw PII."""
    key = (secret or "ephemeral-fallback-key").encode("utf-8")
    payload = f"{user_id}:{conversation_id}".encode("utf-8")
    return hmac.new(key, payload, sha256).hexdigest()


def _format_location(item: Evidence) -> str:
    parts: list[str] = []
    if item.page_number is not None:
        parts.append(f"trang {item.page_number}")
    if item.start_seconds is not None:
        mins, secs = divmod(max(0, item.start_seconds), 60)
        if item.end_seconds is not None:
            em, es = divmod(max(0, item.end_seconds), 60)
            parts.append(f"{mins:02d}:{secs:02d}\u2013{em:02d}:{es:02d}")
        else:
            parts.append(f"{mins:02d}:{secs:02d}")
    if item.heading and not (item.start_seconds is not None and "\u2013" in item.heading):
        parts.append(item.heading)
    if item.json_path:
        parts.append(item.json_path)
    return ", ".join(parts) if parts else "tài liệu khóa học"


def build_retrieval_fallback(question: str, evidence: list[Evidence]) -> tuple[str, list[Evidence]]:
    """Build deterministic Vietnamese fallback response from Top-3 verified chunks."""
    top3 = list(evidence[:3])
    if not top3:
        raise ValueError("Retrieval fallback requires at least one verified evidence chunk")
    lines = [
        "Hệ thống trợ lý AI đang tạm thời quá tải, nên mình gửi bạn các đoạn trích dẫn xác thực "
        "liên quan nhất trong tài liệu khóa học để bạn tự đối chiếu:"
    ]
    for index, item in enumerate(top3, start=1):
        location = _format_location(item)
        snippet = " ".join(item.text.split())[:350]
        lines.append(f"- [{index}] {item.source_title} ({location}): \"{snippet}\"")
    lines.append(
        "Gợi ý Socratic: Dựa vào các trích dẫn trên, bạn hãy thử xác định khái niệm cốt lõi "
        "nào liên quan trực tiếp đến câu hỏi của bạn và bước suy luận tiếp theo là gì?"
    )
    return "\n".join(lines), top3
