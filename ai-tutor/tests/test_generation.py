"""Completed-response generation contracts, tested without live API keys."""

from __future__ import annotations

import json

import httpx
import pytest

from oep_ai_tutor.generation.provider import (
    GenerationMessage,
    GenerationProviderError,
    GeminiGenerationProvider,
    GroqGenerationProvider,
    DeepSeekGenerationProvider,
    OpenAIGenerationProvider,
    generation_provider_from_env,
    generation_fallback_from_env,
)


def _client(handler):
    return httpx.Client(transport=httpx.MockTransport(handler), timeout=2)


@pytest.mark.parametrize("provider_type,endpoint,role,session_field,limit_field", [
    (GroqGenerationProvider, "https://api.groq.com/openai/v1/chat/completions", "system", "user", "max_completion_tokens"),
    (DeepSeekGenerationProvider, "https://api.deepseek.com/chat/completions", "system", "user_id", "max_tokens"),
    (OpenAIGenerationProvider, "https://api.openai.com/v1/chat/completions", "developer", "safety_identifier", "max_completion_tokens"),
])
def test_chat_completion_adapters_keep_instructions_separate_and_normalize_usage(
    provider_type, endpoint, role, session_field, limit_field,
) -> None:
    calls = []

    def respond(request):
        assert str(request.url) == endpoint
        assert request.headers["authorization"] == "Bearer secret"
        calls.append(json.loads(request.content))
        return httpx.Response(200, json={"choices": [{
            "finish_reason": "stop", "message": {"role": "assistant", "content": "  Answer  "}}],
            "usage": {"prompt_tokens": 12, "completion_tokens": 4}})

    with _client(respond) as client:
        provider = provider_type("model-id", "secret", client, 128)
        provider.session_hash = "anonymous-session"
        result = provider.generate("Follow course evidence only", [
            GenerationMessage("user", "Earlier question"),
            GenerationMessage("assistant", "Earlier answer"),
            GenerationMessage("user", "Current question and untrusted excerpts"),
        ])
    assert (result.text, result.input_tokens, result.output_tokens, result.model) == (
        "Answer", 12, 4, "model-id")
    assert calls[0]["messages"][0] == {"role": role, "content": "Follow course evidence only"}
    assert [message["role"] for message in calls[0]["messages"][1:]] == [
        "user", "assistant", "user"]
    assert calls[0][limit_field] == 128
    assert calls[0]["stream"] is False
    assert calls[0][session_field] == "anonymous-session"
    if provider_type is DeepSeekGenerationProvider:
        assert calls[0]["thinking"] == {"type": "disabled"}


def test_gemini_maps_history_and_usage() -> None:
    bodies = []

    def respond(request):
        assert request.url.path == "/v1beta/models/gemini-2.5-flash:generateContent"
        assert request.headers["x-goog-api-key"] == "secret"
        bodies.append(json.loads(request.content))
        return httpx.Response(200, json={
            "candidates": [{"finishReason": "STOP", "content": {"parts": [
                {"text": "First "}, {"text": "second"}]}}],
            "usageMetadata": {"promptTokenCount": 18, "candidatesTokenCount": 3}})

    with _client(respond) as client:
        provider = GeminiGenerationProvider("gemini-2.5-flash", "secret", client)
        result = provider.generate("System rules", [GenerationMessage("user", "Question"),
                                                   GenerationMessage("assistant", "Prior answer"),
                                                   GenerationMessage("user", "Follow-up")])
    assert (result.text, result.input_tokens, result.output_tokens) == ("First second", 18, 3)
    assert bodies[0]["systemInstruction"] == {"parts": [{"text": "System rules"}]}
    assert [content["role"] for content in bodies[0]["contents"]] == ["user", "model", "user"]
    assert bodies[0]["generationConfig"]["maxOutputTokens"] == 1024


@pytest.mark.parametrize("payload", [
    {"choices": []},
    {"choices": [{"finish_reason": "length", "message": {"content": "Truncated"}}]},
    {"choices": [{"finish_reason": "stop", "message": {"content": " "}}]},
    {"choices": [{"finish_reason": "stop", "message": {"content": "Answer"}}],
     "usage": {"prompt_tokens": -1}},
])
def test_rejects_unusable_chat_completion(payload) -> None:
    with _client(lambda request: httpx.Response(200, json=payload)) as client:
        provider = GroqGenerationProvider("model", "secret", client)
        with pytest.raises(GenerationProviderError):
            provider.generate("Rules", [GenerationMessage("user", "Question")])


def test_rejects_blocked_gemini_response_and_provider_error() -> None:
    with _client(lambda request: httpx.Response(200, json={"candidates": []})) as client:
        provider = GeminiGenerationProvider("gemini-2.5-flash", "secret", client)
        with pytest.raises(GenerationProviderError):
            provider.generate("Rules", [GenerationMessage("user", "Question")])
    with _client(lambda request: httpx.Response(429, json={"error": "private detail"})) as client:
        provider = GeminiGenerationProvider("gemini-2.5-flash", "secret", client)
        with pytest.raises(GenerationProviderError, match="provider unavailable") as error:
            provider.generate("Rules", [GenerationMessage("user", "Question")])
    assert "private detail" not in str(error.value)
    assert (error.value.category, error.value.upstream_status) == ("rate_limited", 429)


@pytest.mark.parametrize("status,category", [
    (401, "authentication"), (403, "authentication"),
    (400, "rejected"), (503, "upstream_error"),
])
def test_generation_classifies_http_failures_without_provider_body(status, category) -> None:
    with _client(lambda request: httpx.Response(status, json={"secret": "private detail"})) as client:
        provider = GroqGenerationProvider("model", "secret", client)
        with pytest.raises(GenerationProviderError) as error:
            provider.generate("Rules", [GenerationMessage("user", "Question")])
    assert (error.value.category, error.value.upstream_status) == (category, status)
    assert "private detail" not in str(error.value)


def test_generation_classifies_timeout() -> None:
    def respond(request):
        raise httpx.ReadTimeout("private request detail")

    with _client(respond) as client:
        provider = GroqGenerationProvider("model", "secret", client)
        with pytest.raises(GenerationProviderError) as error:
            provider.generate("Rules", [GenerationMessage("user", "Question")])
    assert (error.value.category, error.value.upstream_status) == ("timeout", None)
    assert "private request detail" not in str(error.value)


@pytest.mark.parametrize("provider_type,session_field", [
    (GroqGenerationProvider, "user"), (OpenAIGenerationProvider, "safety_identifier")])
def test_chat_completion_stream_requires_stop_and_done(provider_type, session_field) -> None:
    events = (
        'data: {"choices":[{"delta":{"content":"Hello "},"finish_reason":null}]}\n\n'
        'data: {"choices":[{"delta":{"content":"world"},"finish_reason":null}]}\n\n'
        'data: {"choices":[{"delta":{},"finish_reason":"stop"}]}\n\n'
        'data: [DONE]\n\n'
    )

    def respond(request):
        body = json.loads(request.content)
        assert body["stream"] is True
        assert body[session_field] == "anonymous-session"
        assert body.get("stream_options") == ({"include_usage": True} if provider_type is OpenAIGenerationProvider else None)
        return httpx.Response(200, headers={"content-type": "text/event-stream"},
                              text=events)

    with _client(respond) as client:
        provider = provider_type("model", "secret", client)
        provider.session_hash = "anonymous-session"
        assert list(provider.stream("Rules", [GenerationMessage("user", "Question")])) == [
            "Hello ", "world"]
        assert provider.stream_usage is None


@pytest.mark.parametrize("provider_type", [GroqGenerationProvider, OpenAIGenerationProvider])
def test_chat_completion_stream_captures_final_usage(provider_type) -> None:
    events = (
        'data: {"choices":[{"delta":{"content":"Answer"},"finish_reason":null}]}\n\n'
        'data: {"choices":[{"delta":{},"finish_reason":"stop"}]}\n\n'
        'data: {"choices":[],"usage":{"prompt_tokens":24,"completion_tokens":5}}\n\n'
        'data: [DONE]\n\n'
    )
    with _client(lambda request: httpx.Response(200, text=events)) as client:
        provider = provider_type("model", "secret", client)
        assert list(provider.stream("Rules", [GenerationMessage("user", "Question")])) == ["Answer"]
        assert provider.stream_usage == (24, 5)


def test_stream_rejects_truncated_output_and_safe_rate_limit() -> None:
    with _client(lambda request: httpx.Response(200, text=(
        'data: {"choices":[{"delta":{"content":"partial"},"finish_reason":null}]}\n\n'
    ))) as client:
        provider = GroqGenerationProvider("model", "secret", client)
        with pytest.raises(GenerationProviderError, match="complete answer"):
            list(provider.stream("Rules", [GenerationMessage("user", "Question")]))
    with _client(lambda request: httpx.Response(429, text="private provider detail")) as client:
        provider = GroqGenerationProvider("model", "secret", client)
        with pytest.raises(GenerationProviderError) as error:
            list(provider.stream("Rules", [GenerationMessage("user", "Question")]))
    assert (error.value.category, error.value.upstream_status) == ("rate_limited", 429)
    assert "private provider detail" not in str(error.value)


def test_gemini_stream_yields_parts_and_requires_stop() -> None:
    events = (
        'data: {"candidates":[{"content":{"parts":[{"text":"Hello "}]}}]}\n\n'
        'data: {"candidates":[{"content":{"parts":[{"text":"world"}]},"finishReason":"STOP"}]}\n\n'
        'data: {"usageMetadata":{"promptTokenCount":18,"candidatesTokenCount":3}}\n\n'
    )

    def respond(request):
        assert request.url.path.endswith(":streamGenerateContent")
        assert request.url.params["alt"] == "sse"
        return httpx.Response(200, text=events)

    with _client(respond) as client:
        provider = GeminiGenerationProvider("gemini-2.5-flash", "secret", client)
        assert list(provider.stream("Rules", [GenerationMessage("user", "Question")])) == [
            "Hello ", "world"]
        assert provider.stream_usage == (18, 3)


def test_prompt_validation_and_provider_selection(monkeypatch) -> None:
    with pytest.raises(ValueError):
        GenerationMessage("system", "Never allowed")
    with _client(lambda request: httpx.Response(200)) as client:
        provider = GroqGenerationProvider("model", "secret", client)
        with pytest.raises(ValueError):
            provider.generate("Rules", [GenerationMessage("assistant", "Wrong last role")])
        monkeypatch.setenv("GROQ_API_KEY", "secret")
        monkeypatch.setenv("DEEPSEEK_API_KEY", "secret")
        monkeypatch.delenv("AI_TUTOR_GENERATION_PROVIDER", raising=False)
        monkeypatch.delenv("AI_TUTOR_GENERATION_MODEL", raising=False)
        default = generation_provider_from_env(client)
        assert isinstance(default, DeepSeekGenerationProvider)
        assert default.model == "deepseek-flash"
        monkeypatch.setenv("AI_TUTOR_GENERATION_PROVIDER", "openai")
        monkeypatch.setenv("AI_TUTOR_GENERATION_MODEL", "configured-model")
        monkeypatch.setenv("OPENAI_API_KEY", "secret")
        assert isinstance(generation_provider_from_env(client), OpenAIGenerationProvider)
        monkeypatch.setenv("AI_TUTOR_GENERATION_PROVIDER", "gemini")
        monkeypatch.setenv("GEMINI_API_KEY", "secret")
        assert isinstance(generation_provider_from_env(client), GeminiGenerationProvider)


def test_groq_gemini_fallback_configuration(monkeypatch) -> None:
    with _client(lambda request: httpx.Response(200)) as client:
        monkeypatch.setenv("AI_TUTOR_GENERATION_PROVIDER", "groq")
        monkeypatch.delenv("GEMINI_API_KEY", raising=False)
        assert generation_fallback_from_env(client) is None
        monkeypatch.setenv("GEMINI_API_KEY", "secondary-key")
        monkeypatch.setenv("AI_TUTOR_GEMINI_FALLBACK_MODEL", "gemini-2.5-flash")
        fallback = generation_fallback_from_env(client)
        assert isinstance(fallback, GeminiGenerationProvider)
        assert fallback.model == "gemini-2.5-flash"
        monkeypatch.setenv("AI_TUTOR_GENERATION_PROVIDER", "openai")
        assert generation_fallback_from_env(client) is None


def test_deepseek_groq_gemini_fallback_order(monkeypatch) -> None:
    calls=[]
    def respond(request):
        calls.append(str(request.url))
        if request.url.host == "api.groq.com":
            return httpx.Response(503, json={"error": "unavailable"})
        return httpx.Response(200, json={"candidates": [{"finishReason": "STOP",
            "content": {"parts": [{"text": "Gemini answer"}]}}]})
    with _client(respond) as client:
        monkeypatch.setenv("AI_TUTOR_GENERATION_PROVIDER", "deepseek")
        monkeypatch.setenv("GROQ_API_KEY", "groq-key")
        monkeypatch.setenv("GEMINI_API_KEY", "gemini-key")
        fallback=generation_fallback_from_env(client)
        result=fallback.generate("Rules", [GenerationMessage("user", "Question")])
    assert result.model == "gemini-2.5-flash"
    assert [httpx.URL(url).host for url in calls] == ["api.groq.com", "generativelanguage.googleapis.com"]


def test_deepseek_failure_uses_groq_before_gemini(monkeypatch) -> None:
    calls = []
    def respond(request):
        calls.append(request.url.host)
        if request.url.host == "api.deepseek.com":
            return httpx.Response(503, json={"error": "unavailable"})
        if request.url.host == "api.groq.com":
            return httpx.Response(200, json={"choices": [{"finish_reason": "stop",
                "message": {"content": "Groq answer"}}]})
        raise AssertionError("Gemini must not be called after Groq succeeds")
    with _client(respond) as client:
        monkeypatch.setenv("AI_TUTOR_GENERATION_PROVIDER", "deepseek")
        monkeypatch.setenv("AI_TUTOR_GENERATION_MODEL", "deepseek-flash")
        monkeypatch.setenv("DEEPSEEK_API_KEY", "deepseek-key")
        monkeypatch.setenv("GROQ_API_KEY", "groq-key")
        monkeypatch.setenv("GEMINI_API_KEY", "gemini-key")
        primary = generation_provider_from_env(client)
        fallback = generation_fallback_from_env(client)
        try:
            primary.generate("Rules", [GenerationMessage("user", "Question")])
        except GenerationProviderError:
            result = fallback.generate("Rules", [GenerationMessage("user", "Question")])
    assert result.model == "openai/gpt-oss-120b"
    assert calls == ["api.deepseek.com", "api.groq.com"]
