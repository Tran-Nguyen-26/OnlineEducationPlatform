"""Bounded offline retry orchestration for the evaluation generation pipeline.

Every attempt, including retries, is durably reserved and settled. No live
client creation, candidate regeneration, approval, or checkpoint packaging.
"""
from __future__ import annotations

from dataclasses import dataclass, field, asdict
import math
import random
import time
from typing import Callable

from .llm_client import AttemptFailure, AttemptMetadata, GenerationResult, GroqClient, MODEL
from .prompt_builder import PromptPackage
from .rate_limiter import Decision, RateLimitBlocked, RateLimiter, RatePolicy

TRANSIENT_HTTP = frozenset({408, 429, 500, 502, 503, 504})
TRANSIENT_TRANSPORT = frozenset({'transport_timeout', 'connection_error'})
CANDIDATE_ERRORS = frozenset({'invalid_dto', 'truncated', 'refused', 'empty_or_invalid_content'})


class RetryConfigurationError(ValueError):
    pass


def _require(condition, message):
    if not condition:
        raise RetryConfigurationError(message)


def _number(value):
    return type(value) in (int, float) and math.isfinite(value) and value >= 0


@dataclass(frozen=True)
class RetryPolicy:
    max_attempts: int
    retry_http_statuses: frozenset[int]
    retry_transport_errors: bool
    base_delay_seconds: float
    max_backoff_seconds: float
    max_inline_wait_seconds: float

    @classmethod
    def from_config(cls, config: dict, *, mode='mock') -> RetryPolicy:
        try:
            r = config['rate_limit']['retry']; rate = config['rate_limit']
            _require(config['status'] == 'approved_for_implementation', 'Configuration not approved')
            _require(mode in {'mock','live'} and config['privacy']['live_generation_enabled'] is (mode == 'live'), 'Retry policy mode mismatch')
            if mode == 'live':
                _require(config['privacy'].get('external_processing_approved') is True, 'Live approval required')
            _require((config['provider']['name'], config['provider']['model']) in
                     {('groq', MODEL), ('deepseek', 'deepseek-flash')}, 'Unexpected provider/model')
            _require(type(config['provider']['sdk_max_retries']) is int and config['provider']['sdk_max_retries'] == 0, 'SDK retries must be disabled')
            for key in ('respect_retry_after', 'pause_on_long_wait'):
                _require(r[key] is True, f'Required retry control disabled: {key}')
            _require(r['retry_invalid_request'] is False and r['jitter'] == 'full', 'Unsafe retry policy')
            n = r['max_attempts_including_initial']; statuses = r['retry_http_statuses']
            _require(type(n) is int and 1 <= n <= 32, 'Attempt cap must be an integer in [1, 32]')
            _require(isinstance(statuses, list) and all(type(x) is int and x in TRANSIENT_HTTP for x in statuses), 'Unsupported retry status')
            _require(len(statuses) == len(set(statuses)), 'Duplicate retry status')
            _require(type(r['retry_transport_errors']) is bool, 'Invalid transport retry setting')
            base, cap, wait = r['base_delay_seconds'], r['max_backoff_seconds'], rate['max_inline_wait_seconds']
            _require(all(_number(x) and x > 0 for x in (base, cap, wait)) and base <= cap, 'Invalid delay limits')
            return cls(n, frozenset(statuses), r['retry_transport_errors'], float(base), float(cap), float(wait))
        except (KeyError, TypeError, AttributeError):
            raise RetryConfigurationError('Missing or invalid retry configuration') from None

    def can_retry(self, failure: AttemptFailure) -> bool:
        if failure.retryable is not True:
            return False
        if failure.metadata.status_code in self.retry_http_statuses:
            return True
        return (failure.metadata.status_code is None and self.retry_transport_errors
                and failure.kind in TRANSIENT_TRANSPORT)

    def backoff_ceiling(self, attempt_number: int) -> float:
        _require(type(attempt_number) is int and 1 <= attempt_number <= self.max_attempts, 'Invalid attempt number')
        return min(self.max_backoff_seconds, self.base_delay_seconds * 2 ** (attempt_number - 1))

    def retry_delay(self, failure: AttemptFailure, attempt_number: int,
                    *, random_fraction: Callable[[], float] = random.random) -> float:
        """Full jitter plus provider minimum; server wait is never capped locally.

        Groq documents numeric seconds for Retry-After on HTTP 429. A missing
        or malformed header uses bounded local backoff (minimum 1s for 429,
        unless the configured backoff ceiling itself is smaller).
        """
        if not self.can_retry(failure):
            return 0.0
        ceiling = self.backoff_ceiling(attempt_number)
        fraction = random_fraction()
        _require(_number(fraction) and fraction <= 1, 'Invalid jitter sample')
        delay = ceiling * fraction
        if failure.metadata.status_code == 429:
            raw = failure.metadata.headers.get('retry-after')
            server_delay = None
            if isinstance(raw, str):
                # Same numeric-seconds convention as the existing ledger.
                from .rate_limiter import parse_reset_seconds
                if raw and all(c in '0123456789.' for c in raw):
                    server_delay = parse_reset_seconds(raw)
            if server_delay is None:
                delay = max(delay, min(1.0, ceiling))
            else:
                delay = max(delay, server_delay)
        return delay


@dataclass(frozen=True)
class AttemptRecord:
    attempt_id: str
    attempt_number: int
    status: str
    metadata: AttemptMetadata = field(repr=False)
    error_kind: str | None = None
    retry_delay_seconds: float = 0.0

    def summary(self) -> dict:
        return {'attempt_id': self.attempt_id, 'attempt_number': self.attempt_number,
                'status': self.status, 'error_kind': self.error_kind,
                'retry_delay_seconds': self.retry_delay_seconds, **self.metadata.summary()}


@dataclass(frozen=True)
class RetryOutcome:
    status: str  # succeeded / paused / retry_exhausted / run_exhausted / impossible / candidate_rejected / fatal
    run_id: str
    request_sha256: str
    total_attempts: int  # exact request/run, including earlier invocations and recovered reservations
    attempts: tuple[AttemptRecord, ...] = ()  # this invocation only
    result: GenerationResult | None = field(default=None, repr=False)
    decision: Decision | None = None
    last_error_kind: str | None = None
    waited_seconds: float = 0.0
    operation_id: str | None = None

    def summary(self) -> dict:
        return {'status': self.status, 'run_id': self.run_id, 'request_sha256': self.request_sha256,
                'operation_id': self.operation_id, 'total_attempts': self.total_attempts, 'attempts_this_invocation': len(self.attempts),
                'attempts': [a.summary() for a in self.attempts],
                'decision': asdict(self.decision) if self.decision else None,
                'last_error_kind': self.last_error_kind, 'waited_seconds': self.waited_seconds,
                'requires_human_review': self.result is not None, 'live_api_calls': sum(a.metadata.mode == 'live' for a in self.attempts)}


class RetryCoordinator:
    """One synchronous logical request, using one shared mock rate ledger.

    Retry cap is enforced atomically by run and optional operation ID, bound to the request hash. Legacy callers retain hash-based counts.
    Resume only paused outcomes with the SAME run ID and package. Terminal
    outcomes are not replayable jobs: 4.4.6 owns job/slot checkpointing and
    prevents resubmitting already processed candidates. Unknown exceptions or
    interrupts after reserve leave the pending reservation for manual recovery.
    """
    def __init__(self, config: dict, client: GroqClient, limiter: RateLimiter, *,
                 sleep: Callable[[float], None] = time.sleep,
                 monotonic: Callable[[], float] = time.monotonic,
                 random_fraction: Callable[[], float] = random.random):
        self.policy = RetryPolicy.from_config(config, mode=limiter.mode)
        _require(isinstance(client, GroqClient) and isinstance(limiter, RateLimiter), 'Expected GroqClient and RateLimiter')
        expected = RatePolicy.from_config(config, use_reference_limits=limiter.policy.limit_source == 'mock_reference', mode=limiter.mode)
        _require(client.mode == limiter.mode, 'Client and limiter modes differ')
        _require(expected == limiter.policy, 'Limiter policy differs from coordinator configuration')
        self.client, self.limiter = client, limiter
        self._sleep, self._monotonic, self._random = sleep, monotonic, random_fraction

    def execute(self, run_id: str, package: PromptPackage, *, operation_id: str | None = None) -> RetryOutcome:
        # Preflight before the first reservation; no call or budget consumption.
        request = self.client.build_request(package)
        _require(request['max_completion_tokens'] == self.limiter.policy.max_completion_tokens, 'Client completion cap differs from limiter')
        del request
        records: list[AttemptRecord] = []
        waited = 0.0
        last_error = None

        def outcome(status, *, result=None, decision=None):
            return RetryOutcome(status, run_id, package.request_sha256,
                self.limiter.request_attempt_count(run_id, package.request_sha256, operation_id=operation_id),
                tuple(records), result, decision, last_error, waited, operation_id)

        while True:
            try:
                reservation = self.limiter.reserve_package(run_id, package,
                    max_attempts_for_request=self.policy.max_attempts, operation_id=operation_id)
            except RateLimitBlocked as blocked:
                d = blocked.decision
                if d.action == 'run_exhausted':
                    return outcome('retry_exhausted' if 'request_attempts' in d.reasons else 'run_exhausted', decision=d)
                if d.action == 'impossible':
                    return outcome('impossible', decision=d)
                if d.action != 'wait' or d.wait_seconds is None or not _number(d.wait_seconds) or d.wait_seconds <= 0:
                    return outcome('paused', decision=d)
                # Total inline waiting across this invocation, not per retry.
                if waited + d.wait_seconds > self.policy.max_inline_wait_seconds:
                    return outcome('paused', decision=Decision('pause', (*d.reasons, 'inline_wait_budget'), d.resume_at, d.wait_seconds))
                before = self._monotonic()
                self._sleep(d.wait_seconds)
                elapsed = self._monotonic() - before
                if not _number(elapsed):
                    raise RetryConfigurationError('Invalid monotonic clock')
                waited += max(d.wait_seconds, elapsed)
                if waited > self.policy.max_inline_wait_seconds:
                    return outcome('paused', decision=Decision('pause', ('inline_wait_budget',)))
                continue

            # Count includes the new persisted reservation. A pending attempt
            # prevents another reservation while this one is being processed.
            number = self.limiter.request_attempt_count(run_id, package.request_sha256, operation_id=operation_id)
            try:
                result = self.client.generate(package)
            except AttemptFailure as exc:
                last_error = exc.kind
                transient = self.policy.can_retry(exc)
                # Even the last failed attempt persists provider wait and local
                # cooldown, protecting other jobs sharing the same ledger.
                delay = self.policy.retry_delay(exc, number, random_fraction=self._random) if transient else 0.0
                self.limiter.settle(reservation, exc.metadata, retry_delay_seconds=delay)
                records.append(AttemptRecord(reservation.attempt_id, number, 'failed', exc.metadata, exc.kind, delay))
                if not transient:
                    return outcome('candidate_rejected' if exc.kind in CANDIDATE_ERRORS else 'fatal')
                if number >= self.policy.max_attempts:
                    return outcome('retry_exhausted')
                # No direct sleep here: the ledger combines cooldown, provider
                # headers, minute/day windows, and remaining run budgets.
                continue
            else:
                self.limiter.settle(reservation, result.metadata)
                records.append(AttemptRecord(reservation.attempt_id, number, 'succeeded', result.metadata))
                return outcome('succeeded', result=result)
