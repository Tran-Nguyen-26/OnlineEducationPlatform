"""Groq single-attempt adapter (4.4.2). Offline/mock only.

No real SDK client is created here. Live entry point is deliberately blocked
until authorization and reservation/accounting are integrated in 4.4.3–4.4.4.
Never log request content, DTOs, response bodies or original provider exceptions.
"""
from __future__ import annotations

from copy import deepcopy
from dataclasses import dataclass, field, asdict
import hashlib
import math
import re
from time import monotonic
from typing import Any

from .prompt_builder import PromptPackage, estimate_prompt_tokens, json_text, validate_output
from .schemas import DTO, PROFILES, strict_response_format

MODEL = 'openai/gpt-oss-120b'
RATE_HEADERS = frozenset({'retry-after', 'x-request-id', 'x-groq-request-id',
    'x-ratelimit-limit-requests', 'x-ratelimit-limit-tokens',
    'x-ratelimit-remaining-requests', 'x-ratelimit-remaining-tokens',
    'x-ratelimit-reset-requests', 'x-ratelimit-reset-tokens'})


class ClientConfigurationError(ValueError):
    pass


class LiveGenerationBlocked(RuntimeError):
    pass


def _check(condition: bool, message: str) -> None:
    if not condition:
        raise ClientConfigurationError(message)


def _get(obj: Any, name: str, default=None):
    return obj.get(name, default) if isinstance(obj, dict) else getattr(obj, name, default)


def _safe_id(value):
    return value if isinstance(value, str) and re.fullmatch(r'[A-Za-z0-9_.:-]{1,200}', value) else None


def _headers(raw) -> dict[str, str]:
    """Only documented quota/ID headers; never arbitrary headers or bodies."""
    if raw is None:
        return {}
    out = {}
    for key, val in raw.items():
        key = str(key).lower()
        if key not in RATE_HEADERS or not isinstance(val, str):
            continue
        if key in {'x-request-id', 'x-groq-request-id'}:
            if _safe_id(val):
                out[key] = val
        elif len(val) <= 80 and re.fullmatch(r'[0-9]+(?:\.[0-9]+)?(?:(?:ms|s|m|h|d)[0-9]+(?:\.[0-9]+)?)*(?:ms|s|m|h|d)?', val):
            out[key] = val
    return out


def _count(value):
    return value if type(value) is int and value >= 0 else None


@dataclass(frozen=True)
class TokenUsage:
    prompt_tokens: int
    completion_tokens: int
    total_tokens: int
    reasoning_tokens: int | None = None
    cached_prompt_tokens: int | None = None


def read_usage(usage) -> TokenUsage | None:
    """Unknown/inconsistent usage stays unknown, never zero. Details are subsets."""
    p, c, t = (_count(_get(usage, k)) for k in ('prompt_tokens','completion_tokens','total_tokens'))
    if p is None or c is None or t is None or t != p + c or t == 0:
        return None
    r = _count(_get(_get(usage, 'completion_tokens_details'), 'reasoning_tokens'))
    cached = _count(_get(_get(usage, 'prompt_tokens_details'), 'cached_tokens'))
    if (r is not None and r > c) or (cached is not None and cached > p):
        return None
    return TokenUsage(p, c, t, r, cached)


@dataclass(frozen=True)
class AttemptMetadata:
    slot_id: str
    request_sha256: str
    provider_request_sha256: str
    model: str
    estimated_prompt_tokens: int
    max_completion_tokens: int
    elapsed_seconds: float
    status_code: int | None
    request_id: str | None
    completion_id: str | None
    finish_reason: str | None
    headers: dict[str, str] = field(repr=False)
    usage: TokenUsage | None = None
    mode: str = 'mock'

    def summary(self) -> dict:
        result = asdict(self)
        result['usage_known'] = self.usage is not None
        result['live_api_calls'] = int(self.mode == 'live')
        return result


@dataclass(frozen=True)
class GenerationResult:
    dto: DTO = field(repr=False)
    metadata: AttemptMetadata

    def summary(self) -> dict:
        return {'status':'dto_validated', **self.metadata.summary(), 'requires_human_review':True}


class AttemptFailure(RuntimeError):
    """Safe error message + metadata, never the original SDK exception/body."""
    def __init__(self, kind: str, retryable: bool, metadata: AttemptMetadata):
        self.kind = kind
        self.retryable = retryable
        self.metadata = metadata
        super().__init__(f'Generation attempt failed: {kind}')

    def summary(self):
        return {'status':'failed', 'error_kind':self.kind, 'retryable':self.retryable, **self.metadata.summary()}


@dataclass(frozen=True)
class _ErrorInfo:
    kind: str
    retryable: bool
    status_code: int | None
    headers: dict[str, str] = field(repr=False)


def classify_error(exc: Exception, retry_statuses: frozenset[int], retry_transport: bool) -> _ErrorInfo:
    """SDK APIStatusError has status_code/response; timeout subclasses APIConnectionError.

    Class names are checked along the MRO to permit SDK-shaped offline doubles
    without importing an SDK. Unknown exceptions fail closed (never auto-retry).
    """
    status = _get(exc, 'status_code')
    headers = _headers(_get(_get(exc, 'response'), 'headers'))
    if type(status) is int and 400 <= status <= 599:
        kind = {400:'invalid_request', 401:'authentication', 403:'permission',
                404:'not_found', 408:'request_timeout', 422:'invalid_request', 429:'rate_limit'}.get(status)
        if kind is None:
            kind = 'server_error' if status >= 500 else 'http_error'
        return _ErrorInfo(kind, status in retry_statuses and status not in {400,401,403,404,422}, status, headers)
    names = {cls.__name__ for cls in type(exc).__mro__}
    if isinstance(exc, TimeoutError) or 'APITimeoutError' in names:
        return _ErrorInfo('transport_timeout', retry_transport, None, headers)
    if isinstance(exc, ConnectionError) or 'APIConnectionError' in names:
        return _ErrorInfo('connection_error', retry_transport, None, headers)
    return _ErrorInfo('unexpected_provider_error', False, None, headers)


class GroqClient:
    """Build requests and perform exactly one mocked SDK attempt.

    `for_mock` is a test seam, accepting an SDK-shaped test double only. It is
    not an authorization mechanism. Do not pass a real network-capable client.
    `for_live` remains an unconditional stop even if YAML flags are enabled.
    """
    def __init__(self, config: dict):
        self._config = deepcopy(config)
        self._sdk = None
        self.mode = 'mock'
        try:
            p = self._config['provider']; privacy = self._config['privacy']
            s = p['structured_output']; retry = self._config['rate_limit']['retry']
            _check(self._config['status'] == 'approved_for_implementation', 'Configuration not approved')
            _check(p['name'] == 'groq' and p['model'] == MODEL and p['endpoint'] == 'chat_completions', 'Unsupported provider/model/endpoint')
            _check(p['api_key_env'] == 'GROQ_API_KEY', 'Unexpected credential environment variable')
            _check(s['type'] == 'json_schema' and s['strict'] is True and s['schema_kind'] == 'generation_dto' and s['allow_json_mode_fallback'] is False, 'Strict generation DTO required')
            _check(p['stream'] is False and p['tools_enabled'] is False, 'Streaming/tools forbidden')
            _check(type(p['sdk_max_retries']) is int and p['sdk_max_retries'] == 0, 'SDK retries must be disabled')
            _check(p['reasoning_effort'] in {'low','medium','high'}, 'Invalid GPT-OSS reasoning effort')
            _check(type(p['temperature']) in {int,float} and math.isfinite(p['temperature']) and 0 <= p['temperature'] <= 2, 'Invalid temperature')
            for k in ('max_prompt_tokens_estimate','max_completion_tokens','timeout_seconds'):
                _check(type(p[k]) is int and p[k] > 0, 'Invalid provider budget or timeout')
            _check(type(self._config['generation']['candidates_per_request']) is int and self._config['generation']['candidates_per_request'] == 1, 'Exactly one candidate per request required')
            for k in ('send_private_fixture_source','allow_full_corpus_upload','allow_batch_api','log_raw_prompts','log_raw_responses'):
                _check(privacy[k] is False, 'Unsafe privacy configuration')
            for k in ('require_document_level_external_processing_clearance','require_provider_data_controls_review','send_minimal_source_spans_only','private_outputs_only'):
                _check(privacy[k] is True, 'Required privacy control disabled')
            _check(type(retry['retry_transport_errors']) is bool and retry['retry_invalid_request'] is False, 'Unsafe retry configuration')
            _check(isinstance(retry['retry_http_statuses'],list) and all(type(x) is int and x in {408,429,500,502,503,504} for x in retry['retry_http_statuses']), 'Unsupported retry status')
            self._retry_statuses = frozenset(retry['retry_http_statuses'])
            self._retry_transport = retry['retry_transport_errors']
        except (KeyError, TypeError):
            raise ClientConfigurationError('Missing or invalid client configuration') from None

    @classmethod
    def for_live(cls, config: dict):
        # Do not read keys, instantiate SDK, or open a network connection.
        raise LiveGenerationBlocked('Live requests disabled until clearance and rate limiter integration')

    @classmethod
    def for_mock(cls, config: dict, sdk_double):
        client = cls(config)
        # unittest.mock doubles only; optional real SDK contract test uses a
        # MockTransport behind a Mock wrapper, never a network-capable SDK.
        from unittest.mock import Mock
        if not isinstance(sdk_double, Mock):
            raise ClientConfigurationError('Only unittest.mock SDK doubles allowed in 4.4.2')
        client._sdk = sdk_double
        return client

    def build_request(self, package: PromptPackage) -> dict:
        p = self._config['provider']
        _check(package.profile in PROFILES, 'Unknown profile')
        _check((package.answerability, package.expected_behavior) == PROFILES[package.profile][1:], 'Profile metadata mismatch')
        _check(package.response_format == strict_response_format(package.profile), 'Unexpected response schema')
        _check(isinstance(package.messages,list) and len(package.messages)==2 and all(isinstance(m,dict) and set(m)=={'role','content'} and isinstance(m['content'],str) and bool(m['content'].strip()) for m in package.messages), 'Invalid prompt messages')
        _check([m['role'] for m in package.messages] == ['system','user'], 'Unexpected message roles')
        actual_hash = hashlib.sha256(json_text({'messages':package.messages,'response_format':package.response_format}).encode('utf-8')).hexdigest()
        _check(package.request_sha256 == actual_hash, 'Prompt package changed after rendering')
        _check(type(package.estimated_prompt_tokens) is int and 0 < package.estimated_prompt_tokens <= p['max_prompt_tokens_estimate'], 'Prompt estimate outside configured budget')
        _check(estimate_prompt_tokens(package.messages,package.response_format) <= p['max_prompt_tokens_estimate'], 'Recomputed prompt estimate exceeds budget')
        return {'model':MODEL, 'messages':deepcopy(package.messages), 'response_format':deepcopy(package.response_format),
                'temperature':p['temperature'], 'reasoning_effort':p['reasoning_effort'], 'include_reasoning':False,
                'max_completion_tokens':p['max_completion_tokens'], 'stream':False, 'n':1, 'timeout':p['timeout_seconds']}

    def generate(self, package: PromptPackage) -> GenerationResult:
        if self._sdk is None:
            raise LiveGenerationBlocked('Live requests disabled until clearance and rate limiter integration')
        request = self.build_request(package)
        start = monotonic()
        request_hash = hashlib.sha256(json_text(request).encode('utf-8')).hexdigest()
        headers = {}; usage = None; status = None; completion_id = None; finish = None
        def metadata():
            return AttemptMetadata(package.slot_id, package.request_sha256, request_hash, MODEL,
                max(package.estimated_prompt_tokens, estimate_prompt_tokens(package.messages,package.response_format)), request['max_completion_tokens'],
                max(0.0, monotonic()-start), status, headers.get('x-request-id') or headers.get('x-groq-request-id'),
                completion_id, finish, headers.copy(), usage, self.mode)
        failure = None
        try:
            # Explicitly disable SDK retries on each call as well as at setup.
            raw = self._sdk.with_options(max_retries=0).chat.completions.with_raw_response.create(**request)
            headers = _headers(raw.headers)
            status = 200
            completion = raw.parse()
        except Exception as exc:
            failure = classify_error(exc, self._retry_statuses, self._retry_transport)
        if failure is not None:
            # Raise outside except to avoid keeping the raw provider exception
            # as the implicit exception context.
            status = failure.status_code if failure.status_code is not None else status
            headers = {**headers, **failure.headers}
            raise AttemptFailure(failure.kind, failure.retryable, metadata())
        completion_id = _safe_id(_get(completion, 'id'))
        usage = read_usage(_get(completion, 'usage'))
        choices = _get(completion, 'choices')
        if _get(completion, 'model') != MODEL:
            raise AttemptFailure('model_mismatch', False, metadata())
        if not isinstance(choices, list) or len(choices) != 1:
            raise AttemptFailure('invalid_choices', False, metadata())
        choice = choices[0]
        reason = _get(choice, 'finish_reason')
        finish = reason if reason in ('stop','length','content_filter','tool_calls','function_call') else None
        msg = _get(choice, 'message')
        if _get(msg,'refusal') or finish == 'content_filter':
            raise AttemptFailure('refused', False, metadata())
        if finish == 'length':
            raise AttemptFailure('truncated', False, metadata())
        if finish != 'stop' or _get(msg,'tool_calls') or _get(msg,'function_call'):
            raise AttemptFailure('unexpected_finish', False, metadata())
        content = _get(msg, 'content')
        if _get(msg, 'role') != 'assistant' or not isinstance(content,str) or not content.strip():
            raise AttemptFailure('empty_or_invalid_content', False, metadata())
        invalid = False
        try:
            dto = validate_output(package, content)
        except (ValueError, TypeError, KeyError):
            invalid = True
        if invalid:
            raise AttemptFailure('invalid_dto', False, metadata())
        return GenerationResult(dto, metadata())
