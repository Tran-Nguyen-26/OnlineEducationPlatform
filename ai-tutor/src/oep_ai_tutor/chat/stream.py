"""SSE transport for provisional text and one committed, validated chat turn."""

from __future__ import annotations

import json
import logging
import os
import time
from collections.abc import Iterator
from uuid import UUID, uuid4

import httpx
import psycopg
from fastapi import APIRouter, Depends, Header, Request
from fastapi.encoders import jsonable_encoder
from fastapi.responses import StreamingResponse

from oep_ai_tutor.chat.requests import (
    ChatReplay, claim_chat_request, fail_chat_request, finish_chat_request,
    normalized_payload_hash, replay_chat_request,
)
from oep_ai_tutor.chat.db import connect_chat, release_chat_deadline
from oep_ai_tutor.chat.routes import (
    ABSTENTION, CHAT_DEADLINE_SECONDS, INSTRUCTIONS, MIN_COSINE_SIMILARITY,
    SendTurn, _check_saved_citations, _check_sources, _cited_chunks, _history,
    _retrieval_only,
    _looks_like_refusal, _normalize_citation_markers, _prompt,
)
from oep_ai_tutor.chat.conversations import own_conversation
from oep_ai_tutor.search.embeddings import EmbeddingProviderError, embedding_provider_from_env
from oep_ai_tutor.errors import AiTutorError
from oep_ai_tutor.generation.provider import (
    GenerationMessage, GenerationProviderError, generation_provider_from_env,
)
from oep_ai_tutor.generation.circuit import GENERATION_CIRCUIT
from oep_ai_tutor.generation.http import DeadlineClient
from oep_ai_tutor.search.retrieval import has_ready_source, retrieve
from oep_ai_tutor.security import (
    StudentAssertion, ephemeral_session_hash, require_signed_lesson_scope,
    require_student_assertion,
)
from oep_ai_tutor.indexing.source_client import SourceFetchError, SourceUnavailable
from oep_ai_tutor.search.vector_store import vector_store_from_env


router = APIRouter(prefix="/internal/v1/ai/courses/{courseId}", include_in_schema=False)
LOG = logging.getLogger(__name__)


def _frame(event: str, data: dict) -> bytes:
    return ("event: " + event + "\ndata: " + json.dumps(jsonable_encoder(data), ensure_ascii=False,
            separators=(",", ":")) + "\n\n").encode("utf-8")


def _safe_error(exc: Exception, request_id: UUID) -> bytes:
    if isinstance(exc, SourceUnavailable):
        code, message = "AI_INDEX_NOT_READY", "Course materials are no longer available"
    elif isinstance(exc, (EmbeddingProviderError, GenerationProviderError,
                          SourceFetchError, httpx.HTTPError)):
        code, message = "AI_PROVIDER_UNAVAILABLE", "AI provider is unavailable"
    elif isinstance(exc, AiTutorError):
        code, message = exc.code, exc.message
    else:
        code, message = "AI_TUTOR_UNAVAILABLE", "AI Tutor is unavailable"
    return _frame("error", {"code": code, "message": message,
                            "request_id": str(request_id)})


def _turn(request: Request, identity: StudentAssertion, conversation_id: UUID,
          body: SendTurn, key: UUID) -> Iterator[bytes]:
    lesson_ids = require_signed_lesson_scope(identity, body.readable_lesson_ids)
    dsn = request.app.state.database_url
    space_key = request.app.state.embedding_space_key
    if not dsn or not space_key:
        raise AiTutorError("AI_TUTOR_UNAVAILABLE", 503, "AI Tutor is unavailable")
    question = body.message.strip()
    with DeadlineClient(deadline=time.monotonic() + CHAT_DEADLINE_SECONDS,
                        timeout=30.0) as client:
        try:
            embedding = embedding_provider_from_env(client)
            store = vector_store_from_env(
                client=client, environ={**os.environ, "AI_TUTOR_DATABASE_URL": dsn})
        except ValueError as exc:
            raise AiTutorError("AI_TUTOR_UNAVAILABLE", 503,
                               "AI Tutor is unavailable") from exc
        try:
            with connect_chat(dsn, deadline=client.deadline) as connection:
                own_conversation(connection, conversation_id, identity)
                if not has_ready_source(connection, course_id=identity.course_id,
                                        space_key=space_key, dimension=embedding.dimension):
                    raise AiTutorError("AI_INDEX_NOT_READY", 409,
                                       "Course materials are not indexed yet")
                claim = claim_chat_request(
                    connection, identity, conversation_id, key,
                    normalized_payload_hash(
                        question, lesson_ids,
                        lesson_id=body.lesson_id,
                        video_timestamp_seconds=body.video_timestamp_seconds,
                    ))
                if isinstance(claim, ChatReplay):
                    saved = replay_chat_request(
                        connection, identity, conversation_id, claim,
                        readable_lesson_ids=lesson_ids, space_key=space_key,
                        dimension=embedding.dimension)
                    try:
                        _check_saved_citations(
                            saved["assistant_message"]["citations"],
                            course_id=identity.course_id,
                            base_url=os.environ.get("AI_TUTOR_M2_BASE_URL", ""),
                            secret=os.environ.get("AI_TUTOR_SERVICE_JWT_SECRET", ""),
                            client=client)
                    except SourceUnavailable as exc:
                        raise AiTutorError("AI_INDEX_NOT_READY", 409,
                                           "Course materials are no longer available") from exc
                    except SourceFetchError as exc:
                        raise AiTutorError("AI_TUTOR_UNAVAILABLE", 503,
                                           "AI Tutor is unavailable") from exc
                    yield _frame("start", {"request_id": str(identity.request_id)})
                    yield _frame("final", saved)
                    return

                completed = False
                released = False
                try:
                    yield _frame("start", {"request_id": str(identity.request_id)})
                    history = _history(connection, conversation_id)
                    previous = next((item.content for item in reversed(history)
                                     if item.role == "user"), "")
                    query = (previous + "\n" + question).strip() if history else question
                    client.remaining()
                    evidence = retrieve(
                        connection, store=store, embedding=embedding,
                        course_id=identity.course_id, lesson_ids=lesson_ids,
                        space_key=space_key, query=query,
                        preferred_lesson_id=body.lesson_id,
                        video_timestamp_seconds=body.video_timestamp_seconds)
                    if not evidence or max(item.score for item in evidence) < MIN_COSINE_SIMILARITY:
                        client.remaining()
                        final = finish_chat_request(connection, identity, conversation_id,
                                                    claim, question, ABSTENTION)
                        completed = True
                        yield _frame("final", final)
                        return
                    base_url = os.environ.get("AI_TUTOR_M2_BASE_URL", "")
                    secret = os.environ.get("AI_TUTOR_SERVICE_JWT_SECRET", "")
                    _check_sources(evidence, base_url=base_url, secret=secret, client=client)
                    provider = generation_provider_from_env(client)
                    if hasattr(provider, "session_hash"):
                        provider.session_hash = ephemeral_session_hash(
                            identity.user_id, conversation_id, secret)
                    pieces: list[str] = []
                    try:
                        with GENERATION_CIRCUIT.guard(provider):
                            with client.budget(20.0):
                                for piece in provider.stream(INSTRUCTIONS, history + [
                                    GenerationMessage("user", _prompt(question, evidence))]):
                                    client.remaining()
                                    pieces.append(piece)
                                    yield _frame("delta", {"text": piece})
                                client.remaining()
                    except (GenerationProviderError, httpx.TimeoutException) as exc:
                        if pieces or (isinstance(exc, GenerationProviderError) and exc.category not in
                                      ("rate_limited", "upstream_error", "timeout", "network", "circuit_open")):
                            raise
                        answer, chunks = _retrieval_only(evidence)
                        client.remaining()
                        final = finish_chat_request(
                            connection, identity, conversation_id, claim, question,
                            answer, answer_status="RETRIEVED", cited_chunk_ids=chunks,
                            readable_lesson_ids=lesson_ids, space_key=space_key,
                            dimension=embedding.dimension)
                        completed = True
                        yield _frame("final", final)
                        return
                    answer = _normalize_citation_markers("".join(pieces))
                    usage = getattr(provider, "stream_usage", None)
                    generation_fields = {
                        "input_tokens": usage[0] if usage else None,
                        "output_tokens": usage[1] if usage else None,
                        "generation_model": getattr(provider, "model", None),
                    }
                    if _looks_like_refusal(answer):
                        client.remaining()
                        final = finish_chat_request(connection, identity, conversation_id,
                                                    claim, question, ABSTENTION,
                                                    **generation_fields)
                    else:
                        cited = _cited_chunks(answer, evidence)
                        if not cited:
                            client.remaining()
                            final = finish_chat_request(connection, identity, conversation_id,
                                                        claim, question, ABSTENTION,
                                                        **generation_fields)
                        else:
                            _check_sources([item for item in evidence if item.chunk_id in cited],
                                           base_url=base_url, secret=secret, client=client)
                            client.remaining()
                            final = finish_chat_request(
                                connection, identity, conversation_id, claim, question,
                                answer, answer_status="ANSWERED", cited_chunk_ids=cited,
                                readable_lesson_ids=lesson_ids, space_key=space_key,
                                dimension=embedding.dimension, **generation_fields)
                    completed = True
                    yield _frame("final", final)
                except GeneratorExit:
                    raise
                except Exception as exc:
                    if isinstance(exc, (EmbeddingProviderError, GenerationProviderError)):
                        LOG.warning("Chat stream provider failure stage=%s category=%s upstream_status=%s",
                                    "embedding" if isinstance(exc, EmbeddingProviderError)
                                    else "generation", exc.category, exc.upstream_status)
                    else:
                        LOG.warning("Chat stream failed after start type=%s", type(exc).__name__)
                    release_chat_deadline(connection)
                    fail_chat_request(connection, identity, conversation_id, claim,
                                      retryable=True)
                    released = True
                    yield _safe_error(exc, identity.request_id)
                finally:
                    if not completed and not released:
                        release_chat_deadline(connection)
                        fail_chat_request(connection, identity, conversation_id, claim,
                                          retryable=True)
        except (psycopg.Error, httpx.TimeoutException) as exc:
            raise AiTutorError("AI_TUTOR_UNAVAILABLE", 503,
                               "AI Tutor is unavailable") from exc


@router.post("/conversations/{conversationId}/messages/stream")
def stream_message(request: Request, courseId: UUID, conversationId: UUID,
                   body: SendTurn, idempotency_key: str = Header(alias="Idempotency-Key"),
                   identity: StudentAssertion = Depends(require_student_assertion)) -> StreamingResponse:
    try:
        key = UUID(idempotency_key)
        if key.version != 4 or str(key) != idempotency_key:
            raise ValueError("Invalid UUID-v4 key")
    except ValueError as exc:
        raise AiTutorError("IDEMPOTENCY_CONFLICT", 409, "Invalid idempotency key") from exc
    events = _turn(request, identity, conversationId, body, key)
    # Advancing through preflight preserves normal HTTP errors before SSE headers.
    first = next(events)

    def frames() -> Iterator[bytes]:
        try:
            yield first
            yield from events
        finally:
            events.close()

    return StreamingResponse(frames(), media_type="text/event-stream",
                             headers={"Cache-Control": "no-cache",
                                      "X-Accel-Buffering": "no"})
