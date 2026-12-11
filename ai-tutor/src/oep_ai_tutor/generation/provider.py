"""Provider-neutral completed and streaming text generation for grounded chat turns."""

from __future__ import annotations

from dataclasses import dataclass, field
import json
import os
import re
from typing import Iterator, Literal, Protocol

import httpx

from oep_ai_tutor.generation.http import DeadlineClient, provider_post


class GenerationProviderError(RuntimeError):
    """A provider did not return a complete, usable answer."""

    def __init__(self, message: str, *, category: str = "invalid_response",
                 upstream_status: int | None = None):
        super().__init__(message)
        self.category = category
        self.upstream_status = upstream_status


@dataclass(frozen=True)
class GenerationMessage:
    role: Literal["user", "assistant"]
    content: str

    def __post_init__(self) -> None:
        if self.role not in ("user", "assistant") or not self.content.strip():
            raise ValueError("Generation messages require a user/assistant role and content")


@dataclass(frozen=True)
class GenerationResult:
    text: str
    input_tokens: int | None
    output_tokens: int | None
    model: str


@dataclass(frozen=True)
class GenerationStreamChunk:
    text: str
    done: bool = False
    input_tokens: int | None = None
    output_tokens: int | None = None
    model: str = ""


class GenerationProvider(Protocol):
    model: str

    def generate(
        self,
        instructions: str,
        messages: list[GenerationMessage],
        timeout_seconds: float | None = None,
    ) -> GenerationResult: ...

    def generate_stream(
        self,
        system_prompt: str,
        messages: list[GenerationMessage],
        timeout_seconds: float | None = None,
    ) -> Iterator[GenerationStreamChunk]: ...

    def stream(self, instructions: str, messages: list[GenerationMessage]) -> Iterator[str]: ...


class _UnavailableProvider:
    """Keep the ordered fallback usable when the primary key is absent."""

    def __init__(self, model: str):
        self.model = model

    def generate(self, instructions: str, messages: list[GenerationMessage]) -> GenerationResult:
        raise GenerationProviderError("Generation provider is not configured", category="authentication")

    def stream(self, instructions: str, messages: list[GenerationMessage]) -> Iterator[str]:
        raise GenerationProviderError("Generation provider is not configured", category="authentication")
        yield ""  # pragma: no cover


def _usage(value: object) -> int | None:
    if value is None:
        return None
    if isinstance(value, bool) or not isinstance(value, int) or value < 0:
        raise GenerationProviderError("Invalid provider usage")
    return value


def _validate_prompt(instructions: str, messages: list[GenerationMessage]) -> None:
    if not isinstance(instructions, str) or not instructions.strip() or not messages:
        raise ValueError("Generation requires instructions and messages")
    if any(not isinstance(message, GenerationMessage) for message in messages):
        raise ValueError("Generation messages are invalid")
    if messages[-1].role != "user":
        raise ValueError("Last generation message must be from the user")


def _stream_events(response: httpx.Response) -> Iterator[dict | str]:
    """Parse provider data-only SSE frames, including a final unterminated frame."""
    data: list[str] = []
    size = 0
    for line in response.iter_lines():
        if not line:
            if data:
                raw = "\n".join(data)
                yield "[DONE]" if raw == "[DONE]" else json.loads(raw)
                data, size = [], 0
            continue
        if line.startswith("data:"):
            part = line[5:].lstrip()
            size += len(part)
            if size > 1_000_000:
                raise GenerationProviderError("Generation stream frame is too large")
            data.append(part)
    if data:
        raw = "\n".join(data)
        yield "[DONE]" if raw == "[DONE]" else json.loads(raw)


@dataclass
class _HttpGenerationProvider:
    model: str
    api_key: str
    client: httpx.Client
    max_output_tokens: int = 1024
    session_hash: str | None = None
    stream_usage: tuple[int | None, int | None] | None = field(default=None, init=False)

    def __post_init__(self) -> None:
        if not self.model or not self.api_key or self.max_output_tokens <= 0:
            raise ValueError("Generation model, API key and positive output limit are required")

    def _post(self, url: str, body: dict, *, headers: dict[str, str],
              timeout_seconds: float | None = None) -> dict:
        try:
            if timeout_seconds is not None:
                response = self.client.post(url, json=body, headers=headers, timeout=timeout_seconds)
            else:
                response = provider_post(self.client, url, body=body, headers=headers)
            response.raise_for_status()
            payload = response.json()
        except httpx.HTTPStatusError as exc:
            status = exc.response.status_code
            category = ("rate_limited" if status == 429 else
                        "authentication" if status in (401, 403) else
                        "upstream_error" if status >= 500 else "rejected")
            raise GenerationProviderError(
                "Generation provider unavailable", category=category,
                upstream_status=status) from exc
        except httpx.TimeoutException as exc:
            raise GenerationProviderError(
                "Generation provider unavailable", category="timeout") from exc
        except httpx.HTTPError as exc:
            raise GenerationProviderError(
                "Generation provider unavailable", category="network") from exc
        except ValueError as exc:
            raise GenerationProviderError(
                "Generation provider returned invalid JSON", category="invalid_response") from exc
        if not isinstance(payload, dict):
            raise GenerationProviderError("Malformed generation response")
        return payload

    def _stream(self, url: str, body: dict, *, headers: dict[str, str]) -> Iterator[dict | str]:
        try:
            with self.client.stream("POST", url, json=body, headers=headers) as response:
                response.raise_for_status()
                for event in _stream_events(response):
                    if isinstance(self.client, DeadlineClient):
                        self.client.remaining()
                    yield event
        except httpx.HTTPStatusError as exc:
            status = exc.response.status_code
            category = ("rate_limited" if status == 429 else
                        "authentication" if status in (401, 403) else
                        "upstream_error" if status >= 500 else "rejected")
            raise GenerationProviderError(
                "Generation provider unavailable", category=category,
                upstream_status=status) from exc
        except httpx.TimeoutException as exc:
            raise GenerationProviderError(
                "Generation provider unavailable", category="timeout") from exc
        except httpx.HTTPError as exc:
            raise GenerationProviderError(
                "Generation provider unavailable", category="network") from exc
        except (ValueError, UnicodeError) as exc:
            raise GenerationProviderError("Malformed generation stream") from exc


class _ChatCompletionProvider(_HttpGenerationProvider):
    endpoint: str
    instruction_role: str
    session_field: str = "user"
    completion_limit_field: str = "max_completion_tokens"

    def _body(self, instructions: str, messages: list[GenerationMessage], *, stream: bool) -> dict:
        return {"model": self.model, "stream": stream,
                self.completion_limit_field: self.max_output_tokens,
                **({self.session_field: self.session_hash} if self.session_hash else {}),
                "messages": [{"role": self.instruction_role, "content": instructions}]
                + [{"role": item.role, "content": item.content} for item in messages]}

    def stream(self, instructions: str, messages: list[GenerationMessage]) -> Iterator[str]:
        _validate_prompt(instructions, messages)
        self.stream_usage = None
        body = self._body(instructions, messages, stream=True)
        if isinstance(self, OpenAIGenerationProvider):
            body["stream_options"] = {"include_usage": True}
        text_seen = False
        stopped = False
        done = False
        for event in self._stream(self.endpoint, body,
                                  headers={"Authorization": f"Bearer {self.api_key}"}):
            if event == "[DONE]":
                done = True
                break
            if isinstance(event, dict) and event.get("choices") == []:
                usage = event.get("usage")
                if not isinstance(usage, dict) or not stopped:
                    raise GenerationProviderError("Malformed generation stream")
                self.stream_usage = (_usage(usage.get("prompt_tokens")),
                                     _usage(usage.get("completion_tokens")))
                continue
            if not isinstance(event, dict) or not isinstance(event.get("choices"), list) or len(event["choices"]) != 1:
                raise GenerationProviderError("Malformed generation stream")
            choice = event["choices"][0]
            if not isinstance(choice, dict):
                raise GenerationProviderError("Malformed generation stream")
            finish = choice.get("finish_reason")
            if finish is not None:
                if finish != "stop":
                    raise GenerationProviderError("Generation did not produce a complete answer")
                stopped = True
            usage = event.get("usage")
            if isinstance(usage, dict) and stopped:
                self.stream_usage = (_usage(usage.get("prompt_tokens")),
                                     _usage(usage.get("completion_tokens")))
            delta = choice.get("delta")
            content = delta.get("content") if isinstance(delta, dict) else None
            if content is not None:
                if not isinstance(content, str):
                    raise GenerationProviderError("Malformed generation stream")
                if content:
                    text_seen = True
                    yield content
        if not (text_seen and stopped and done):
            raise GenerationProviderError("Generation did not produce a complete answer")

    def _request_body(self, instructions: str, messages: list[GenerationMessage], *, stream: bool) -> dict:
        body: dict = {
            "model": self.model,
            "stream": stream,
            "max_completion_tokens": self.max_output_tokens,
            "messages": [{"role": self.instruction_role, "content": instructions}]
            + [{"role": message.role, "content": message.content} for message in messages],
        }
        if stream:
            body["stream_options"] = {"include_usage": True}
        return body

    def generate(
        self,
        instructions: str,
        messages: list[GenerationMessage],
        timeout_seconds: float | None = None,
    ) -> GenerationResult:
        _validate_prompt(instructions, messages)
        payload = self._post(
            self.endpoint,
            self._body(instructions, messages, stream=False),
            headers={"Authorization": f"Bearer {self.api_key}"},
            timeout_seconds=timeout_seconds,
        )
        choices = payload.get("choices")
        if not isinstance(choices, list) or len(choices) != 1 or not isinstance(choices[0], dict):
            raise GenerationProviderError("Malformed generation response")
        choice = choices[0]
        message = choice.get("message")
        text = message.get("content") if isinstance(message, dict) else None
        if choice.get("finish_reason") != "stop" or not isinstance(text, str) or not text.strip():
            raise GenerationProviderError("Generation did not produce a complete answer")
        usage = payload.get("usage")
        if usage is not None and not isinstance(usage, dict):
            raise GenerationProviderError("Invalid provider usage")
        usage = usage or {}
        return GenerationResult(text.strip(), _usage(usage.get("prompt_tokens")),
                                _usage(usage.get("completion_tokens")), self.model)

    def generate_stream(
        self,
        system_prompt: str,
        messages: list[GenerationMessage],
        timeout_seconds: float | None = None,
    ) -> Iterator[GenerationStreamChunk]:
        _validate_prompt(system_prompt, messages)
        kwargs: dict = {
            "json": self._request_body(system_prompt, messages, stream=True),
            "headers": {"Authorization": f"Bearer {self.api_key}"},
        }
        if timeout_seconds is not None:
            kwargs["timeout"] = timeout_seconds
        input_tokens: int | None = None
        output_tokens: int | None = None
        total_chars = 0
        try:
            with self.client.stream("POST", self.endpoint, **kwargs) as response:
                response.raise_for_status()
                for raw_line in response.iter_lines():
                    line = raw_line.strip()
                    if not line or line.startswith(":") or not line.startswith("data:"):
                        continue
                    data_str = line[5:].strip()
                    if data_str == "[DONE]":
                        break
                    chunk_payload = json.loads(data_str)
                    if not isinstance(chunk_payload, dict):
                        raise GenerationProviderError("Malformed generation stream chunk")
                    usage = chunk_payload.get("usage")
                    if usage is None and isinstance(chunk_payload.get("x_groq"), dict):
                        usage = chunk_payload["x_groq"].get("usage")
                    if usage is not None:
                        if not isinstance(usage, dict):
                            raise GenerationProviderError("Invalid provider usage")
                        if usage.get("prompt_tokens") is not None:
                            input_tokens = _usage(usage.get("prompt_tokens"))
                        if usage.get("completion_tokens") is not None:
                            output_tokens = _usage(usage.get("completion_tokens"))
                    choices = chunk_payload.get("choices")
                    if not isinstance(choices, list) or not choices:
                        continue
                    choice = choices[0]
                    if not isinstance(choice, dict):
                        raise GenerationProviderError("Malformed generation stream chunk")
                    finish_reason = choice.get("finish_reason")
                    if finish_reason is not None and finish_reason != "stop":
                        raise GenerationProviderError("Generation did not produce a complete answer")
                    delta = choice.get("delta")
                    if isinstance(delta, dict):
                        text = delta.get("content")
                        if isinstance(text, str) and text:
                            total_chars += len(text)
                            yield GenerationStreamChunk(text=text, done=False, model=self.model)
        except GenerationProviderError:
            raise
        except (httpx.HTTPError, ValueError) as exc:
            raise GenerationProviderError("Generation provider unavailable or returned invalid stream") from exc
        if total_chars == 0:
            raise GenerationProviderError("Generation did not produce a complete answer")
        yield GenerationStreamChunk(
            text="",
            done=True,
            input_tokens=input_tokens,
            output_tokens=output_tokens,
            model=self.model,
        )


class GroqGenerationProvider(_ChatCompletionProvider):
    endpoint = "https://api.groq.com/openai/v1/chat/completions"
    instruction_role = "system"


class DeepSeekGenerationProvider(_ChatCompletionProvider):
    endpoint = "https://api.deepseek.com/chat/completions"
    instruction_role = "system"
    session_field = "user_id"
    completion_limit_field = "max_tokens"

    def _body(self, instructions: str, messages: list[GenerationMessage], *, stream: bool) -> dict:
        body = super()._body(instructions, messages, stream=stream)
        body["thinking"] = {"type": "disabled"}
        return body


class OpenAIGenerationProvider(_ChatCompletionProvider):
    endpoint = "https://api.openai.com/v1/chat/completions"
    instruction_role = "developer"
    session_field = "safety_identifier"


class GeminiGenerationProvider(_HttpGenerationProvider):
    def __post_init__(self) -> None:
        super().__post_init__()
        if re.fullmatch(r"[A-Za-z0-9._-]+", self.model) is None:
            raise ValueError("Invalid Gemini generation model name")

    def _request_body(self, instructions: str, messages: list[GenerationMessage]) -> dict:
        return {
            "systemInstruction": {"parts": [{"text": instructions}]},
            "contents": [
                {
                    "role": "model" if message.role == "assistant" else "user",
                    "parts": [{"text": message.content}],
                }
                for message in messages
            ],
            "generationConfig": {"maxOutputTokens": self.max_output_tokens},
        }

    def stream(self, instructions: str, messages: list[GenerationMessage]) -> Iterator[str]:
        _validate_prompt(instructions, messages)
        self.stream_usage = None
        body = self._request_body(instructions, messages)
        text_seen = False
        stopped = False
        for event in self._stream(
            f"https://generativelanguage.googleapis.com/v1beta/models/{self.model}:streamGenerateContent?alt=sse",
            body, headers={"x-goog-api-key": self.api_key},
        ):
            if not isinstance(event, dict):
                raise GenerationProviderError("Malformed generation stream")
            usage = event.get("usageMetadata")
            if usage is not None:
                if not isinstance(usage, dict):
                    raise GenerationProviderError("Invalid provider usage")
                self.stream_usage = (_usage(usage.get("promptTokenCount")),
                                     _usage(usage.get("candidatesTokenCount")))
            if event.get("candidates") in (None, []):
                if usage is not None and stopped:
                    continue
                raise GenerationProviderError("Malformed generation stream")
            if not isinstance(event.get("candidates"), list) or len(event["candidates"]) != 1:
                raise GenerationProviderError("Malformed generation stream")
            candidate = event["candidates"][0]
            if not isinstance(candidate, dict):
                raise GenerationProviderError("Malformed generation stream")
            finish = candidate.get("finishReason")
            if finish is not None:
                if finish != "STOP":
                    raise GenerationProviderError("Generation did not produce a complete answer")
                stopped = True
            content = candidate.get("content")
            parts = content.get("parts", []) if isinstance(content, dict) else []
            if not isinstance(parts, list) or any(
                not isinstance(part, dict) or not isinstance(part.get("text"), str)
                for part in parts
            ):
                raise GenerationProviderError("Malformed generation stream")
            delta = "".join(part["text"] for part in parts)
            if delta:
                text_seen = True
                yield delta
        if not (text_seen and stopped):
            raise GenerationProviderError("Generation did not produce a complete answer")

    def generate(
        self,
        instructions: str,
        messages: list[GenerationMessage],
        timeout_seconds: float | None = None,
    ) -> GenerationResult:
        _validate_prompt(instructions, messages)
        payload = self._post(
            f"https://generativelanguage.googleapis.com/v1beta/models/{self.model}:generateContent",
            self._request_body(instructions, messages),
            headers={"x-goog-api-key": self.api_key},
            timeout_seconds=timeout_seconds,
        )
        candidates = payload.get("candidates")
        if not isinstance(candidates, list) or len(candidates) != 1 or not isinstance(candidates[0], dict):
            raise GenerationProviderError("Malformed generation response")
        candidate = candidates[0]
        content = candidate.get("content")
        parts = content.get("parts") if isinstance(content, dict) else None
        if candidate.get("finishReason") != "STOP" or not isinstance(parts, list):
            raise GenerationProviderError("Generation did not produce a complete answer")
        if any(not isinstance(part, dict) or not isinstance(part.get("text"), str) for part in parts):
            raise GenerationProviderError("Malformed generation response")
        text = "".join(part["text"] for part in parts).strip()
        if not text:
            raise GenerationProviderError("Generation did not produce a complete answer")
        usage = payload.get("usageMetadata")
        if usage is not None and not isinstance(usage, dict):
            raise GenerationProviderError("Invalid provider usage")
        usage = usage or {}
        return GenerationResult(text, _usage(usage.get("promptTokenCount")),
                                _usage(usage.get("candidatesTokenCount")), self.model)

    def generate_stream(
        self,
        system_prompt: str,
        messages: list[GenerationMessage],
        timeout_seconds: float | None = None,
    ) -> Iterator[GenerationStreamChunk]:
        _validate_prompt(system_prompt, messages)
        url = (
            f"https://generativelanguage.googleapis.com/v1beta/models/{self.model}"
            ":streamGenerateContent?alt=sse"
        )
        kwargs: dict = {
            "json": self._request_body(system_prompt, messages),
            "headers": {"x-goog-api-key": self.api_key},
        }
        if timeout_seconds is not None:
            kwargs["timeout"] = timeout_seconds
        input_tokens: int | None = None
        output_tokens: int | None = None
        total_chars = 0
        try:
            with self.client.stream("POST", url, **kwargs) as response:
                response.raise_for_status()
                for raw_line in response.iter_lines():
                    line = raw_line.strip()
                    if not line or line.startswith(":") or not line.startswith("data:"):
                        continue
                    data_str = line[5:].strip()
                    if data_str == "[DONE]":
                        break
                    payload = json.loads(data_str)
                    if not isinstance(payload, dict):
                        raise GenerationProviderError("Malformed generation stream chunk")
                    usage = payload.get("usageMetadata")
                    if usage is not None:
                        if not isinstance(usage, dict):
                            raise GenerationProviderError("Invalid provider usage")
                        if usage.get("promptTokenCount") is not None:
                            input_tokens = _usage(usage.get("promptTokenCount"))
                        if usage.get("candidatesTokenCount") is not None:
                            output_tokens = _usage(usage.get("candidatesTokenCount"))
                    candidates = payload.get("candidates")
                    if not isinstance(candidates, list) or not candidates:
                        continue
                    candidate = candidates[0]
                    if not isinstance(candidate, dict):
                        raise GenerationProviderError("Malformed generation stream chunk")
                    finish_reason = candidate.get("finishReason")
                    if finish_reason is not None and finish_reason != "STOP":
                        raise GenerationProviderError("Generation did not produce a complete answer")
                    content = candidate.get("content")
                    parts = content.get("parts") if isinstance(content, dict) else None
                    if isinstance(parts, list):
                        chunk_parts: list[str] = []
                        for part in parts:
                            if not isinstance(part, dict) or not isinstance(part.get("text"), str):
                                raise GenerationProviderError("Malformed generation stream chunk")
                            chunk_parts.append(part["text"])
                        chunk_text = "".join(chunk_parts)
                        if chunk_text:
                            total_chars += len(chunk_text)
                            yield GenerationStreamChunk(text=chunk_text, done=False, model=self.model)
        except GenerationProviderError:
            raise
        except (httpx.HTTPError, ValueError) as exc:
            raise GenerationProviderError("Generation provider unavailable or returned invalid stream") from exc
        if total_chars == 0:
            raise GenerationProviderError("Generation did not produce a complete answer")
        yield GenerationStreamChunk(
            text="",
            done=True,
            input_tokens=input_tokens,
            output_tokens=output_tokens,
            model=self.model,
        )


def generation_provider_from_env(client: httpx.Client) -> GenerationProvider:
    name = os.environ.get("AI_TUTOR_GENERATION_PROVIDER", "deepseek").lower()
    constructors = {"deepseek": (DeepSeekGenerationProvider, "DEEPSEEK_API_KEY"),
                    "groq": (GroqGenerationProvider, "GROQ_API_KEY"),
                    "openai": (OpenAIGenerationProvider, "OPENAI_API_KEY"),
                    "gemini": (GeminiGenerationProvider, "GEMINI_API_KEY")}
    if name not in constructors:
        raise ValueError("Unsupported generation provider")
    defaults = {"deepseek": "deepseek-flash", "groq": "openai/gpt-oss-120b",
                "gemini": "gemini-2.5-flash", "openai": ""}
    model = os.environ.get("AI_TUTOR_GENERATION_MODEL", defaults[name])
    output_limit = int(os.environ.get("AI_TUTOR_MAX_OUTPUT_TOKENS", "1024"))
    constructor, key_name = constructors[name]
    key = os.environ.get(key_name, "").strip()
    if not key and name == "deepseek":
        return _UnavailableProvider(model)
    return constructor(model, key, client, output_limit)


def generation_fallback_from_env(client: httpx.Client) -> GenerationProvider | None:
    """Ordered fallback: DeepSeek -> Groq -> Gemini, or Groq -> Gemini."""
    name = os.environ.get("AI_TUTOR_GENERATION_PROVIDER", "deepseek").lower()
    if name not in {"deepseek", "groq"}:
        return None
    output_limit = int(os.environ.get("AI_TUTOR_MAX_OUTPUT_TOKENS", "1024"))
    providers: list[GenerationProvider] = []
    if name == "deepseek" and (key := os.environ.get("GROQ_API_KEY", "").strip()):
        providers.append(GroqGenerationProvider(
            os.environ.get("AI_TUTOR_GROQ_FALLBACK_MODEL", "openai/gpt-oss-120b"),
            key, client, output_limit))
    if key := os.environ.get("GEMINI_API_KEY", "").strip():
        providers.append(GeminiGenerationProvider(
            os.environ.get("AI_TUTOR_GEMINI_FALLBACK_MODEL", "gemini-2.5-flash"),
            key, client, output_limit))
    if not providers:
        return None
    return providers[0] if len(providers) == 1 else _SequentialFallback(providers)


class _SequentialFallback:
    """Try later providers only before any answer text becomes visible."""

    def __init__(self, providers: list[GenerationProvider]):
        self.providers = providers
        self.model = providers[0].model
        self.session_hash: str | None = None
        self.stream_usage: tuple[int | None, int | None] | None = None

    def _prepare(self, provider: GenerationProvider) -> None:
        self.model = provider.model
        if hasattr(provider, "session_hash"):
            provider.session_hash = self.session_hash

    def generate(self, instructions: str, messages: list[GenerationMessage]) -> GenerationResult:
        from oep_ai_tutor.generation.circuit import GENERATION_CIRCUIT
        for index, provider in enumerate(self.providers):
            self._prepare(provider)
            try:
                with self._budget(provider):
                    with GENERATION_CIRCUIT.guard(provider):
                        return provider.generate(instructions, messages)
            except (GenerationProviderError, httpx.TimeoutException):
                if index == len(self.providers) - 1:
                    raise
        raise AssertionError("No fallback providers")

    def stream(self, instructions: str, messages: list[GenerationMessage]) -> Iterator[str]:
        from oep_ai_tutor.generation.circuit import GENERATION_CIRCUIT
        self.stream_usage = None
        for index, provider in enumerate(self.providers):
            self._prepare(provider)
            yielded = False
            try:
                with self._budget(provider):
                    with GENERATION_CIRCUIT.guard(provider):
                        for chunk in provider.stream(instructions, messages):
                            yielded = True
                            yield chunk
                        self.stream_usage = getattr(provider, "stream_usage", None)
                        return
            except (GenerationProviderError, httpx.TimeoutException):
                if yielded or index == len(self.providers) - 1:
                    raise
        raise AssertionError("No fallback providers")

    def _budget(self, provider: GenerationProvider):
        from contextlib import nullcontext
        client = getattr(provider, "client", None)
        if isinstance(client, DeadlineClient) and provider is not self.providers[-1]:
            return client.budget(max(0.1, client.remaining() / len(self.providers)))
        return nullcontext()
