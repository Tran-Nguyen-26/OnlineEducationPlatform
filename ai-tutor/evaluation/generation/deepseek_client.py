"""DeepSeek Responses adapter for the separate dataset generation run.

The default constructor is offline. A live caller must explicitly supply an
authorized HTTP client after its plan, clearance and rate reservation checks.
"""
from __future__ import annotations

from copy import deepcopy
import hashlib
from time import monotonic

import httpx

from .llm_client import (AttemptFailure, AttemptMetadata, ClientConfigurationError,
                         GenerationResult, GroqClient, LiveGenerationBlocked,
                         TokenUsage, _check, _count, _headers, _safe_id)
from .prompt_builder import PromptPackage, estimate_prompt_tokens, json_text, validate_output

MODEL = 'deepseek-flash'
ENDPOINT = 'https://api.deepseek.com/responses'


class DeepSeekClient(GroqClient):
    """Use the existing DTO validation and attempt metadata contract."""

    def __init__(self, config: dict):
        p = config.get('provider', {})
        _check(p.get('name') == 'deepseek' and p.get('model') == MODEL and
               p.get('endpoint') == 'responses' and p.get('api_key_env') == 'DEEPSEEK_API_KEY',
               'Unsupported DeepSeek provider configuration')
        _check(p.get('reasoning_effort') == 'none', 'Dataset generation requires non-thinking mode')
        # Reuse the common prompt, privacy and retry validation without changing
        # the historical Groq smoke adapter or its checkpoints.
        proxy = deepcopy(config)
        proxy['provider'].update(name='groq', model='openai/gpt-oss-120b',
                                 endpoint='chat_completions', api_key_env='GROQ_API_KEY',
                                 reasoning_effort='medium')
        super().__init__(proxy)
        self._config = deepcopy(config)
        self._proxy_config = proxy
        self._http: httpx.Client | None = None

    @classmethod
    def for_mock(cls, config: dict, transport: httpx.MockTransport):
        if not isinstance(transport, httpx.MockTransport):
            raise ClientConfigurationError('MockTransport required for offline DeepSeek tests')
        client = cls(config)
        client._http = httpx.Client(transport=transport)
        client._api_key = 'offline-test-key'
        return client

    @classmethod
    def for_live(cls, config: dict):
        raise LiveGenerationBlocked('Live DeepSeek requests require an authorized checkpoint and reservation')

    def build_request(self, package: PromptPackage) -> dict:
        original = self._config
        try:
            self._config = self._proxy_config
            super().build_request(package)
        finally:
            self._config = original
        schema = package.response_format['json_schema']
        p = original['provider']
        return {'model': MODEL, 'instructions': package.messages[0]['content'],
                'input': [{'role': 'user', 'content': package.messages[1]['content']}],
                'text': {'format': {'type': 'json_schema', 'name': schema['name'],
                                    'schema': deepcopy(schema['schema'])}},
                'reasoning': {'effort': 'none'}, 'tools': [], 'store': False,
                'stream': False, 'temperature': p['temperature'],
                'max_output_tokens': p['max_completion_tokens'],
                # Internal reservation field; removed before HTTP dispatch.
                'max_completion_tokens': p['max_completion_tokens']}

    def generate(self, package: PromptPackage) -> GenerationResult:
        if self._http is None:
            raise LiveGenerationBlocked('Live DeepSeek requests require an authorized checkpoint and reservation')
        request = self.build_request(package)
        start = monotonic()
        request_hash = hashlib.sha256(json_text(request).encode('utf-8')).hexdigest()
        status = None; headers = {}; usage = None; completion_id = None; finish = None

        def metadata():
            return AttemptMetadata(package.slot_id, package.request_sha256, request_hash, MODEL,
                max(package.estimated_prompt_tokens, estimate_prompt_tokens(package.messages, package.response_format)),
                request['max_completion_tokens'], max(0.0, monotonic()-start), status,
                headers.get('x-request-id'), completion_id, finish, headers.copy(), usage, self.mode)

        body = {k: v for k, v in request.items() if k != 'max_completion_tokens'}
        try:
            response = self._http.post(ENDPOINT, json=body,
                headers={'Authorization': f'Bearer {self._api_key}'},
                timeout=self._config['provider']['timeout_seconds'])
            status = response.status_code
            headers = _headers(response.headers)
            if status >= 400:
                kind = ('rate_limit' if status == 429 else 'authentication' if status == 401
                        else 'permission' if status == 403 else 'server_error' if status >= 500
                        else 'invalid_request')
                raise AttemptFailure(kind, status in self._retry_statuses, metadata())
            payload = response.json()
        except AttemptFailure:
            raise
        except (httpx.TimeoutException, httpx.TransportError) as exc:
            kind = 'transport_timeout' if isinstance(exc, httpx.TimeoutException) else 'connection_error'
            raise AttemptFailure(kind, self._retry_transport, metadata()) from None
        except ValueError:
            raise AttemptFailure('invalid_response', False, metadata()) from None
        if not isinstance(payload, dict):
            raise AttemptFailure('invalid_response', False, metadata())
        completion_id = _safe_id(payload.get('id'))
        u = payload.get('usage')
        if isinstance(u, dict):
            inp, out, total = (_count(u.get(k)) for k in ('input_tokens', 'output_tokens', 'total_tokens'))
            if inp is not None and out is not None and total == inp + out:
                usage = TokenUsage(inp, out, total)
        if payload.get('model') != MODEL:
            raise AttemptFailure('model_mismatch', False, metadata())
        if payload.get('status') != 'completed':
            raise AttemptFailure('truncated' if payload.get('status') == 'incomplete' else 'unexpected_finish', False, metadata())
        output = payload.get('output')
        messages = [item for item in output if isinstance(item, dict) and item.get('type') == 'message'] if isinstance(output, list) else []
        if len(messages) != 1 or messages[0].get('status') not in (None, 'completed'):
            raise AttemptFailure('invalid_choices', False, metadata())
        content = messages[0].get('content')
        texts = [item.get('text') for item in content if isinstance(item, dict) and item.get('type') == 'output_text'] if isinstance(content, list) else []
        if len(texts) != 1 or not isinstance(texts[0], str) or not texts[0].strip():
            raise AttemptFailure('empty_or_invalid_content', False, metadata())
        finish = 'stop'
        try:
            dto = validate_output(package, texts[0])
        except (ValueError, TypeError, KeyError):
            raise AttemptFailure('invalid_dto', False, metadata()) from None
        return GenerationResult(dto, metadata())
