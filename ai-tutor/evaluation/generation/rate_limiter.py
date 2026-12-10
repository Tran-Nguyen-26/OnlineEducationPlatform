"""Offline, persistent reservation ledger for Groq and DeepSeek.

No SDK calls or sleeping here. A future retry coordinator must reserve before
EVERY attempt and settle afterwards. This module does not unlock live mode.
"""
from __future__ import annotations

from contextlib import contextmanager
from dataclasses import asdict, dataclass
from decimal import Decimal, InvalidOperation, ROUND_CEILING, ROUND_FLOOR
from datetime import date
import hashlib
import json
import math
import os
from pathlib import Path
import re
import tempfile
import time
from typing import Callable
from uuid import uuid4

from .llm_client import AttemptMetadata, MODEL
from .prompt_builder import PromptPackage, estimate_prompt_tokens

WINDOWS = {'rpm': 60, 'rpd': 86400, 'tpm': 60, 'tpd': 86400,
           'itpm': 60, 'otpm': 60}
CORE = ('rpm', 'rpd', 'tpm', 'tpd')
RUN_ID = re.compile(r'[A-Za-z0-9_.-]{1,100}')
HASH = re.compile(r'[0-9a-f]{64}')
DURATION = re.compile(r'(\d+(?:\.\d+)?)(ms|s|m|h|d)')


class RateLimiterError(RuntimeError):
    pass


class ConfigurationError(RateLimiterError):
    pass


class LedgerError(RateLimiterError):
    pass


@dataclass(frozen=True)
class Decision:
    action: str  # allowed / wait / pause / run_exhausted / impossible
    reasons: tuple[str, ...] = ()
    resume_at: float | None = None  # UTC Unix seconds, earliest local eligibility
    wait_seconds: float | None = None

    @property
    def allowed(self):
        return self.action == 'allowed'


class RateLimitBlocked(RateLimiterError):
    def __init__(self, decision: Decision):
        self.decision = decision
        super().__init__(f'{decision.action}: {", ".join(decision.reasons)}')


def _json(value):
    return json.dumps(value, sort_keys=True, separators=(',', ':'), allow_nan=False)


def _digest(value):
    return hashlib.sha256(_json(value).encode('utf-8')).hexdigest()


def _positive(value):
    return type(value) is int and value > 0


def _nonnegative(value):
    return type(value) is int and value >= 0


def _number(value):
    return type(value) in (int, float) and math.isfinite(value) and value >= 0


def _decimal(value):
    if type(value) not in (int, float, str):
        raise ConfigurationError('Invalid numeric configuration')
    try:
        result = Decimal(str(value))
    except InvalidOperation:
        raise ConfigurationError('Invalid numeric configuration') from None
    if not result.is_finite() or result <= 0:
        raise ConfigurationError('Expected positive finite numeric configuration')
    return result


def _require(ok, message):
    if not ok:
        raise ConfigurationError(message)


@dataclass(frozen=True)
class RatePolicy:
    limits: dict[str, int]
    safety_fraction: str
    margin: str
    max_prompt_tokens: int
    max_completion_tokens: int
    max_inline_wait_seconds: int
    max_run_attempts: int
    max_run_estimated_tokens: int
    max_run_cost_nanos: int
    input_price: str
    output_price: str
    limit_source: str
    verified_at: str | None
    max_concurrency: int

    @classmethod
    def from_config(cls, config: dict, *, use_reference_limits: bool = False, mode: str = 'mock'):
        """Reference limits require explicit mock opt-in. Never authorize live.

        This project's four core limits must be supplied in verified mode;
        optional separate token limits may be null if confirmed inapplicable.
        """
        try:
            r = config['rate_limit']; p = config['provider']; g = config['generation']
            _require(config['status'] == 'approved_for_implementation', 'Configuration is not approved')
            _require((p['name'], p['model']) in {('groq', MODEL), ('deepseek', 'deepseek-flash')}, 'Unexpected provider/model')
            _require(mode in {'mock','live'} and config['privacy']['live_generation_enabled'] is (mode == 'live'), 'Rate policy mode mismatch')
            if mode == 'live':
                _require(not use_reference_limits and config['privacy'].get('external_processing_approved') is True, 'Verified live limits and approval required')
            for key in ('require_verified_account_limits', 'reserve_estimated_prompt_plus_max_completion',
                        'respect_response_headers', 'persist_usage_across_resume', 'stop_when_daily_budget_exhausted'):
                _require(r[key] is True, f'Required control disabled: {key}')
            concurrency = r['max_concurrency']
            _require(type(concurrency) is int and concurrency > 0 and
                     (concurrency == 1 if p['name'] == 'groq' else concurrency <= r.get('deepseek_concurrency_limit', 0)),
                     'Invalid provider concurrency cap')
            _require(type(p['sdk_max_retries']) is int and p['sdk_max_retries'] == 0, 'Disable SDK retries')
            fraction = _decimal(r['safety_fraction']); margin = _decimal(r['token_estimation_margin'])
            _require(fraction <= 1 and margin >= 1, 'Invalid safety fraction or estimation margin')
            if p['name'] == 'deepseek':
                _require(not use_reference_limits, 'Groq reference limits cannot authorize DeepSeek')
                _require(r.get('deepseek_concurrency_limit') == 2500 and
                         isinstance(r.get('deepseek_limits_checked_at'), str),
                         'Verify the published DeepSeek concurrency limit')
                account = {k: r['local_caps'].get(k) for k in WINDOWS}
                source, verified = 'deepseek_local_caps', r['deepseek_limits_checked_at']
            elif use_reference_limits:
                account = {k: r['public_free_plan_reference'].get(k) for k in WINDOWS}
                source, verified = 'mock_reference', None
            else:
                account = r['account_limits']; verified = r['account_limits_verified_at']
                _require(isinstance(verified, str), 'Account limit verification date required')
                try:
                    if re.fullmatch(r'\d{4}-\d{2}-\d{2}', verified) is None:
                        raise ValueError('Invalid date format')
                    date.fromisoformat(verified)
                except ValueError:
                    raise ConfigurationError('Use ISO account limit verification date (YYYY-MM-DD)') from None
                source = 'verified_live' if mode == 'live' else 'verified_mock'
            _require(all(k in account for k in WINDOWS), 'Missing limit keys')
            caps = r['local_caps']; limits = {}
            for k in WINDOWS:
                val = account[k]; cap = caps.get(k)
                if k in CORE:
                    _require(_positive(val) and _positive(cap), f'Core limit/cap must be positive: {k}')
                elif val is None:
                    _require(cap is None, f'Optional local cap without verified limit: {k}')
                    continue
                _require(_positive(val) and (cap is None or _positive(cap)), f'Invalid limit/cap: {k}')
                safe = (val if p['name'] == 'deepseek' else
                        int((Decimal(val)*fraction).to_integral_value(rounding=ROUND_FLOOR)))
                _require(safe > 0, f'Effective limit is zero: {k}')
                limits[k] = min(safe, cap) if cap is not None else safe
            fields = (p['max_prompt_tokens_estimate'], p['max_completion_tokens'], r['max_inline_wait_seconds'],
                      g['max_provider_attempts_per_run'], g['max_estimated_tokens_per_run'])
            _require(all(_positive(x) for x in fields), 'Invalid request/run budget')
            price = g['price_reference_usd_per_million_tokens']
            cost = int((_decimal(g['max_cost_usd_per_run'])*10**9).to_integral_value(rounding=ROUND_FLOOR))
            _require(cost > 0, 'Run cost budget too small')
            return cls(limits, str(fraction), str(margin), *fields, cost,
                       str(_decimal(price['input'])), str(_decimal(price['output'])), source, verified, concurrency)
        except (KeyError, TypeError, AttributeError):
            raise ConfigurationError('Missing or invalid limiter configuration') from None

    def cost_nanos(self, prompt, completion):
        # USD per million tokens -> integer nano-USD; round upward.
        return int(((Decimal(self.input_price)*prompt + Decimal(self.output_price)*completion)*1000)
                   .to_integral_value(rounding=ROUND_CEILING))


@dataclass(frozen=True)
class Reservation:
    attempt_id: str
    run_id: str
    request_sha256: str
    estimated_prompt_tokens: int
    reserved_prompt_tokens: int
    reserved_completion_tokens: int
    reserved_cost_nanos: int
    created_at: float
    operation_id: str | None = None  # optional M4.4.6 logical candidate identity

    @property
    def total_tokens(self):
        return self.reserved_prompt_tokens + self.reserved_completion_tokens


def parse_reset_seconds(value: str | None) -> float | None:
    """Groq duration examples: 2m59.56s, 7.66s; also accept bare seconds."""
    if not isinstance(value, str) or len(value) > 80:
        return None
    if re.fullmatch(r'\d+(?:\.\d+)?', value):
        result = float(value)
        return result if math.isfinite(result) else None
    parts = list(DURATION.finditer(value))
    if not parts or ''.join(p.group() for p in parts) != value:
        return None
    units = {'d': 86400, 'h': 3600, 'm': 60, 's': 1, 'ms': .001}
    order = [units[p[2]] for p in parts]
    if any(a <= b for a, b in zip(order, order[1:])):
        return None
    result = sum(float(p[1])*units[p[2]] for p in parts)
    return result if math.isfinite(result) else None


def _header_int(value):
    return int(value) if isinstance(value, str) and re.fullmatch(r'\d{1,18}', value) else None


def _retry_after(value):
    if not isinstance(value, str) or not re.fullmatch(r'\d+(?:\.\d+)?', value):
        return None
    return parse_reset_seconds(value)


def _atomic(path: Path, state: dict):
    envelope = {'payload': state, 'sha256': _digest(state)}
    fd, name = tempfile.mkstemp(dir=path.parent, prefix=f'.{path.name}.', suffix='.tmp')
    try:
        with os.fdopen(fd, 'w', encoding='utf-8') as f:
            f.write(_json(envelope) + '\n'); f.flush(); os.fsync(f.fileno())
        os.replace(name, path)
        # POSIX directory fsync where supported; Windows has atomic replace,
        # but directory durability on sudden power loss is filesystem dependent.
        if os.name == 'posix':
            dfd = os.open(path.parent, os.O_RDONLY)
            try:
                os.fsync(dfd)
            finally:
                os.close(dfd)
    finally:
        if os.path.exists(name):
            os.unlink(name)


class RateLimiter:
    """One ledger per organization/model and mode, shared across run IDs.

    Explicit create/open prevents silently replacing an existing ledger.
    An exclusive lockfile serializes transactions; pending attempts count toward
    the configured provider concurrency cap. Stale locks require
    operator inspection. No live authorization is provided by this class.
    """
    def __init__(self, config, path, *, use_reference_limits=False, mode='mock', clock: Callable[[], float] = time.time):
        self.mode = mode
        self.policy = RatePolicy.from_config(config, use_reference_limits=use_reference_limits, mode=mode)
        self.model = config['provider']['model']
        self.path = Path(path).resolve()
        self.lock_path = self.path.with_name(self.path.name + '.lock')
        self._policy_hash = _digest(asdict(self.policy))
        self._clock = clock

    @classmethod
    def create(cls, config, path, **kwargs):
        self = cls(config, path, **kwargs)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        with self._lock():
            if self.path.exists():
                raise LedgerError('Ledger already exists; use open')
            now = self._now()
            _atomic(self.path, {'version': 1, 'policy_sha256': self._policy_hash, 'mode': self.mode,
                               'last_time': now, 'attempts': [], 'headers': {},
                               'not_before': 0, 'halt_reason': None})
        return self

    @classmethod
    def open(cls, config, path, **kwargs):
        self = cls(config, path, **kwargs)
        with self._lock():
            self._read()
        return self

    @contextmanager
    def _lock(self):
        try:
            fd = os.open(self.lock_path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
        except OSError:
            raise LedgerError('Cannot acquire ledger lock; inspect active/stale writer') from None
        try:
            with os.fdopen(fd, 'w') as f:
                f.write(str(os.getpid()))
            yield
        finally:
            self.lock_path.unlink()

    def _now(self):
        now = self._clock()
        if not _number(now):
            raise LedgerError('Invalid clock')
        return float(now)

    def _read(self):
        try:
            envelope = json.loads(self.path.read_text(encoding='utf-8'))
            state = envelope['payload']
            if envelope['sha256'] != _digest(state):
                raise LedgerError('Ledger checksum mismatch')
            if (state['version'] != 1 or state['mode'] != self.mode or state['policy_sha256'] != self._policy_hash
                or _digest(asdict(self.policy)) != self._policy_hash):
                raise LedgerError('Incompatible ledger policy/version/mode; do not reset quota')
            if not _number(state['last_time']) or not _number(state['not_before']):
                raise LedgerError('Invalid ledger timestamp')
            if not isinstance(state['attempts'], list) or not isinstance(state['headers'], dict):
                raise LedgerError('Invalid ledger structure')
            if self._now() < state['last_time']:
                raise LedgerError('Clock moved backwards; inspect before continuing')
            return state
        except (OSError, ValueError, TypeError, KeyError, OverflowError):
            raise LedgerError('Missing/corrupt ledger; never recreate to bypass quota') from None

    def _save(self, state, now):
        if now < state['last_time']:
            raise LedgerError('Clock moved backwards during transaction')
        state['last_time'] = now
        _atomic(self.path, state)

    def _reservation(self, run_id, request_sha256, estimate, now, operation_id=None):
        if not isinstance(run_id, str) or not RUN_ID.fullmatch(run_id):
            raise ConfigurationError('Invalid run ID')
        if not isinstance(request_sha256, str) or not HASH.fullmatch(request_sha256):
            raise ConfigurationError('Invalid request hash')
        if operation_id is not None and (not isinstance(operation_id, str) or not re.fullmatch(r'[A-Za-z0-9_.-]{1,160}', operation_id)):
            raise ConfigurationError('Invalid operation ID')
        if not _positive(estimate) or estimate > self.policy.max_prompt_tokens:
            raise ConfigurationError('Prompt estimate exceeds configured bounds')
        prompt = int((Decimal(estimate)*Decimal(self.policy.margin)).to_integral_value(rounding=ROUND_CEILING))
        completion = self.policy.max_completion_tokens
        return Reservation(uuid4().hex, run_id, request_sha256, estimate, prompt, completion,
                           self.policy.cost_nanos(prompt, completion), now, operation_id)

    @staticmethod
    def _units(key, prompt, completion):
        if key in ('rpm', 'rpd'):
            return 1
        if key == 'itpm':
            return prompt
        if key == 'otpm':
            return completion
        return prompt + completion

    def _decision(self, state, r, now):
        if state['halt_reason']:
            return Decision('pause', (state['halt_reason'],))
        attempts = state['attempts']
        if sum(a['status'] == 'pending' for a in attempts) >= self.policy.max_concurrency:
            return Decision('pause', ('inflight_attempt',))
        run = [a for a in attempts if a['reservation']['run_id'] == r.run_id]
        estimated = sum(a['reservation']['reserved_prompt_tokens'] + a['reservation']['reserved_completion_tokens'] for a in run)
        cost = sum(a['accounted_cost_nanos'] for a in run)
        reasons = []
        if len(run) + 1 > self.policy.max_run_attempts:
            reasons.append('run_attempts')
        if estimated + r.total_tokens > self.policy.max_run_estimated_tokens:
            reasons.append('run_estimated_tokens')
        if cost + r.reserved_cost_nanos > self.policy.max_run_cost_nanos:
            reasons.append('run_cost')
        if reasons:
            return Decision('run_exhausted', tuple(reasons))
        waits = []
        for k, limit in self.policy.limits.items():
            needed = self._units(k, r.reserved_prompt_tokens, r.reserved_completion_tokens)
            if needed > limit:
                return Decision('impossible', (k,))
            # Charge each attempt through a full window after settlement. This
            # is conservative for long requests and uncertain transport errors.
            active = sorted((a['accounted_at'] + WINDOWS[k], self._units(k, a['accounted_prompt'], a['accounted_completion']))
                            for a in attempts if a['accounted_at'] + WINDOWS[k] > now)
            used = sum(n for _, n in active)
            if used + needed > limit:
                for expiry, n in active:
                    used -= n
                    if used + needed <= limit:
                        waits.append((k, expiry)); break
            h = state['headers'].get(k)
            if h and h['expires_at'] > now and needed > h['remaining']:
                waits.append((f'provider_{k}', h['expires_at']))
        if state['not_before'] > now:
            waits.append(('retry_after', state['not_before']))
        if not waits:
            return Decision('allowed')
        expiry = max(t for _, t in waits); seconds = expiry - now
        reasons = tuple(sorted(set(k for k, _ in waits)))
        daily = any(k in ('rpd', 'tpd', 'provider_rpd') for k in reasons)
        return Decision('pause' if daily or seconds > self.policy.max_inline_wait_seconds else 'wait',
                        reasons, expiry, seconds)

    def check(self, run_id, *, request_sha256, estimated_prompt_tokens):
        with self._lock():
            s = self._read(); now = self._now()
            r = self._reservation(run_id, request_sha256, estimated_prompt_tokens, now)
            return self._decision(s, r, now)

    def reserve_package(self, run_id: str, package: PromptPackage, *, max_attempts_for_request: int | None = None,
                        operation_id: str | None = None):
        """Match 4.4.2's effective estimate; run client.build_request first."""
        if not _positive(package.estimated_prompt_tokens):
            raise ConfigurationError('Invalid package estimate')
        estimate = max(package.estimated_prompt_tokens,
                       estimate_prompt_tokens(package.messages, package.response_format))
        return self.reserve(run_id, request_sha256=package.request_sha256,
                            estimated_prompt_tokens=estimate, max_attempts_for_request=max_attempts_for_request,
                            operation_id=operation_id)

    def request_attempt_count(self, run_id: str, request_sha256: str, *, operation_id: str | None = None) -> int:
        """Count exact request/run; when supplied, scope to one immutable logical operation.

        Legacy callers without operation_id retain the original hash-based count.
        """
        if not isinstance(run_id, str) or not RUN_ID.fullmatch(run_id):
            raise ConfigurationError('Invalid run ID')
        if not isinstance(request_sha256, str) or not HASH.fullmatch(request_sha256):
            raise ConfigurationError('Invalid request hash')
        with self._lock():
            s = self._read()
            return self._request_attempt_count(s, run_id, request_sha256, operation_id)

    @staticmethod
    def _request_attempt_count(state, run_id, request_sha256, operation_id=None):
        rows = [a['reservation'] for a in state['attempts'] if a['reservation']['run_id'] == run_id]
        if operation_id is not None:
            if not isinstance(operation_id, str) or not re.fullmatch(r'[A-Za-z0-9_.-]{1,160}', operation_id):
                raise ConfigurationError('Invalid operation ID')
            rows = [r for r in rows if r.get('operation_id') == operation_id]
            if any(r['request_sha256'] != request_sha256 for r in rows):
                raise LedgerError('Operation ID already bound to a different request')
        return sum(r['request_sha256'] == request_sha256 for r in rows)

    def reserve(self, run_id, *, request_sha256, estimated_prompt_tokens, max_attempts_for_request: int | None = None,
                operation_id: str | None = None):
        """Atomic check + durable reservation; call BEFORE any provider attempt."""
        with self._lock():
            s = self._read(); now = self._now()
            r = self._reservation(run_id, request_sha256, estimated_prompt_tokens, now, operation_id)
            count = self._request_attempt_count(s, run_id, request_sha256, operation_id)
            decision = self._decision(s, r, now)
            if max_attempts_for_request is not None:
                if not _positive(max_attempts_for_request):
                    raise ConfigurationError('Invalid per-request attempt cap')
                if not s['halt_reason'] and count >= max_attempts_for_request:
                    raise RateLimitBlocked(Decision('run_exhausted', ('request_attempts',)))
            if not decision.allowed:
                raise RateLimitBlocked(decision)
            s['attempts'].append({'reservation': asdict(r), 'status': 'pending', 'accounted_at': now,
                                  'accounted_prompt': r.reserved_prompt_tokens,
                                  'accounted_completion': r.reserved_completion_tokens,
                                  'accounted_cost_nanos': r.reserved_cost_nanos, 'usage_known': False})
            # Do not refund provider header headroom based on local usage;
            # headers are an additional conservative ceiling, not a local counter.
            for k, h in list(s['headers'].items()):
                if h['expires_at'] <= now:
                    del s['headers'][k]
                else:
                    h['remaining'] = max(0, h['remaining'] - self._units(k, r.reserved_prompt_tokens, r.reserved_completion_tokens))
            self._save(s, now)
            return r

    def _observe_headers(self, state, metadata, now):
        headers = metadata.headers
        for key, suffix in [('rpd', 'requests'), ('tpm', 'tokens')]:
            limit = _header_int(headers.get(f'x-ratelimit-limit-{suffix}'))
            if limit is not None and int(Decimal(limit)*Decimal(self.policy.safety_fraction)) < self.policy.limits[key]:
                state['halt_reason'] = f'provider_limit_below_policy_{key}'
            remaining = _header_int(headers.get(f'x-ratelimit-remaining-{suffix}'))
            if remaining is None:
                continue
            reset = parse_reset_seconds(headers.get(f'x-ratelimit-reset-{suffix}'))
            # Missing/invalid reset: keep lower budget for a full local window.
            expiry = now + (max(reset, 1.0) if reset is not None else WINDOWS[key])
            old = state['headers'].get(key)
            if old and old['expires_at'] > now:
                remaining = min(remaining, old['remaining'])
                expiry = max(expiry, old['expires_at'])
            state['headers'][key] = {'remaining': remaining, 'expires_at': expiry}
        if metadata.status_code == 429:
            retry = _retry_after(headers.get('retry-after'))
            if retry is not None:
                state['not_before'] = max(state['not_before'], now + retry)

    def settle(self, reservation: Reservation, metadata: AttemptMetadata, *, retry_delay_seconds: float = 0):
        """Settle success OR AttemptFailure.metadata, including invalid DTOs.

        No usage means retain full reservation. Never count reasoning twice.
        Mismatched metadata leaves pending state untouched for inspection.
        Optional retry delay is persisted atomically with accounting. Existing
        not_before/retry_after semantics also cover coordinator backoff.
        """
        if not _number(retry_delay_seconds):
            raise ConfigurationError('Invalid retry delay')
        with self._lock():
            s = self._read(); now = self._now()
            a = next((a for a in s['attempts'] if a['reservation']['attempt_id'] == reservation.attempt_id), None)
            if a is None or a['status'] != 'pending' or {
                    'operation_id': None, **a['reservation']} != asdict(reservation):
                raise LedgerError('Unknown, modified or already settled reservation')
            if (not isinstance(metadata, AttemptMetadata) or metadata.mode != self.mode or metadata.model != self.model or
                metadata.request_sha256 != reservation.request_sha256 or
                metadata.estimated_prompt_tokens != reservation.estimated_prompt_tokens or
                metadata.max_completion_tokens != reservation.reserved_completion_tokens or
                not isinstance(metadata.headers, dict)):
                raise LedgerError('Attempt metadata does not match reservation')
            u = metadata.usage
            known = (u is not None and all(_nonnegative(v) for v in (u.prompt_tokens,u.completion_tokens,u.total_tokens))
                     and u.total_tokens == u.prompt_tokens + u.completion_tokens and u.total_tokens > 0)
            if known:
                a['accounted_prompt'] = u.prompt_tokens; a['accounted_completion'] = u.completion_tokens
                a['accounted_cost_nanos'] = self.policy.cost_nanos(u.prompt_tokens, u.completion_tokens)
                if u.prompt_tokens > reservation.reserved_prompt_tokens or u.completion_tokens > reservation.reserved_completion_tokens:
                    s['halt_reason'] = 'usage_exceeded_reservation'
            a.update(status='settled', accounted_at=now, usage_known=known,
                     status_code=metadata.status_code,
                     reasoning_tokens=u.reasoning_tokens if known else None,
                     cached_prompt_tokens=u.cached_prompt_tokens if known else None)
            self._observe_headers(s, metadata, now)
            if retry_delay_seconds:
                earliest = now + retry_delay_seconds
                if not _number(earliest):
                    raise ConfigurationError('Invalid earliest retry time')
                s['not_before'] = max(s['not_before'], earliest)
            self._save(s, now)

    def recover_pending(self, *, confirm_no_request_in_flight: bool, attempt_id: str | None = None):
        """Explicit operator recovery after crash; preserve full charge.

        Caller must first verify the previous worker/request has stopped.
        No automatic time-based release of a pending attempt.
        """
        if confirm_no_request_in_flight is not True:
            raise LedgerError('Confirm old worker/request stopped before recovery')
        with self._lock():
            s = self._read(); now = self._now()
            pending = [a for a in s['attempts'] if a['status'] == 'pending']
            selected = [a for a in pending if a['reservation']['attempt_id'] == attempt_id] if attempt_id else pending
            if len(selected) != 1:
                raise LedgerError('Identify exactly one pending attempt')
            selected[0].update(status='recovered_unknown', accounted_at=now)
            self._save(s, now)

    def attempt_index(self) -> tuple[dict, ...]:
        """One consistent metadata-only snapshot for checkpoint reconciliation.

        Contains no raw prompt, usage details or response text. Do not mutate
        the underlying ledger; returned dictionaries are detached copies.
        """
        with self._lock():
            s = self._read()
            return tuple({'run_id': a['reservation']['run_id'],
                          'request_sha256': a['reservation']['request_sha256'],
                          'operation_id': a['reservation'].get('operation_id'),
                          'attempt_id': a['reservation']['attempt_id'],
                          'status': a['status']} for a in s['attempts'])

    def summary(self, run_id: str):
        """Safe accounting metadata only, never source content or credentials."""
        with self._lock():
            s = self._read(); now = self._now()
            run = [a for a in s['attempts'] if a['reservation']['run_id'] == run_id]
            known = [a for a in run if a['usage_known']]
            used = {k: sum(self._units(k, a['accounted_prompt'], a['accounted_completion'])
                           for a in s['attempts'] if a['status'] == 'pending' or a['accounted_at'] + WINDOWS[k] > now)
                    for k in self.policy.limits}
            return {'mode': self.mode, 'limit_source': self.policy.limit_source, 'effective_limits': dict(self.policy.limits),
                    'window_usage': used, 'run_attempts': len(run),
                    'run_estimated_tokens': sum(a['reservation']['reserved_prompt_tokens']+a['reservation']['reserved_completion_tokens'] for a in run),
                    'run_accounted_tokens': sum(a['accounted_prompt']+a['accounted_completion'] for a in run),
                    'run_known_tokens': sum(a['accounted_prompt']+a['accounted_completion'] for a in known),
                    'run_unknown_attempts': len(run)-len(known),
                    'run_accounted_cost_nanos': sum(a['accounted_cost_nanos'] for a in run),
                    'pending': sum(a['status']=='pending' for a in s['attempts']),
                    'halt_reason': s['halt_reason'], 'not_before': s['not_before'], 'live_api_calls': 0 if self.mode == 'mock' else None, 'live_attempt_reservations': len(run) if self.mode == 'live' else 0}
