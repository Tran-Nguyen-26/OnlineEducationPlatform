"""Opt-in, service-only RAG trace for isolated evaluation courses.

This endpoint does not create chat messages or bypass the public Student route.
It uses the same retrieval, prompt, generation and citation checks for a
single-turn diagnostic run, then returns the otherwise private observations.
"""

from __future__ import annotations

import os
import time
from typing import Literal
from uuid import UUID

import httpx
import psycopg
from fastapi import APIRouter, Depends, Request, Response
from pydantic import BaseModel, ConfigDict, Field, field_validator

from oep_ai_tutor.chat.db import connect_chat
from oep_ai_tutor.chat.routes import (
    ABSTENTION, AMBIGUITY_INSTRUCTIONS, CHAT_DEADLINE_SECONDS, INSTRUCTIONS,
    MIN_COSINE_SIMILARITY, _clarify_without_evidence,
    _check_sources, _cited_chunks, _clarification_question, _looks_like_refusal,
    _normalize_citation_markers, _prompt,
)
from oep_ai_tutor.errors import AiTutorError
from oep_ai_tutor.generation.circuit import GENERATION_CIRCUIT
from oep_ai_tutor.generation.http import DeadlineClient
from oep_ai_tutor.generation.provider import (
    GenerationMessage, GenerationProviderError, generation_fallback_from_env,
    generation_provider_from_env,
)
from oep_ai_tutor.indexing.source_client import SourceFetchError, SourceUnavailable
from oep_ai_tutor.search.embeddings import EmbeddingProviderError, embedding_provider_from_env
from oep_ai_tutor.search.retrieval import has_ready_source, retrieve
from oep_ai_tutor.search.vector_store import vector_store_from_env
from oep_ai_tutor.security import require_evaluation_assertion


router = APIRouter(prefix="/internal/v1/ai/evaluation", include_in_schema=False)


class TraceHistoryMessage(BaseModel):
    model_config = ConfigDict(extra="forbid")
    role: Literal["user", "assistant"]
    content: str = Field(min_length=1, max_length=4000)


class TraceRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    course_id: UUID
    readable_lesson_ids: list[UUID] = Field(min_length=1, max_length=20000)
    question: str = Field(min_length=1, max_length=1000)
    history: list[TraceHistoryMessage] = Field(default_factory=list, max_length=6)

    @field_validator("question")
    @classmethod
    def nonblank_question(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("question cannot be blank")
        return value.strip()

    @field_validator("readable_lesson_ids")
    @classmethod
    def unique_lessons(cls, value: list[UUID]) -> list[UUID]:
        if len(value) != len(set(value)):
            raise ValueError("readable_lesson_ids must be unique")
        return value


def _allowed_courses() -> set[UUID]:
    raw = os.environ.get("AI_TUTOR_EVALUATION_COURSE_IDS", "")
    try:
        return {UUID(item.strip()) for item in raw.split(",") if item.strip()}
    except ValueError as exc:
        raise AiTutorError("AI_TUTOR_UNAVAILABLE", 503,
                           "Evaluation course configuration is invalid") from exc


@router.post("/trace")
def trace_single_turn(request: Request, response: Response, body: TraceRequest,
                      request_id: UUID = Depends(require_evaluation_assertion)) -> dict:
    response.headers["Cache-Control"] = "no-store"
    if os.environ.get("AI_TUTOR_EVALUATION_API_ENABLED", "").lower() != "true":
        raise AiTutorError("AI_TUTOR_UNAVAILABLE", 503, "Evaluation API is disabled")
    allowed = _allowed_courses()
    if not allowed:
        raise AiTutorError("AI_TUTOR_UNAVAILABLE", 503, "Evaluation courses are not configured")
    if body.course_id not in allowed:
        raise AiTutorError("AI_COURSE_ACCESS_DENIED", 403,
                           "Course is outside the evaluation allowlist")
    dsn = request.app.state.database_url
    space_key = request.app.state.embedding_space_key
    if not dsn or not space_key:
        raise AiTutorError("AI_TUTOR_UNAVAILABLE", 503, "AI Tutor is unavailable")

    started = time.monotonic()
    try:
        with DeadlineClient(deadline=started + CHAT_DEADLINE_SECONDS,
                            timeout=30.0) as client:
            embedding = embedding_provider_from_env(client)
            store = vector_store_from_env(
                client=client, environ={**os.environ, "AI_TUTOR_DATABASE_URL": dsn})
            with connect_chat(dsn, deadline=client.deadline) as connection:
                if not has_ready_source(connection, course_id=body.course_id,
                                        space_key=space_key, dimension=embedding.dimension):
                    raise AiTutorError("AI_INDEX_NOT_READY", 409,
                                       "Course materials are not indexed yet")
                history = [GenerationMessage(item.role, item.content)
                           for item in body.history]
                previous_question = next((item.content for item in reversed(history)
                                          if item.role == "user"), "")
                search_query = ((previous_question + "\n" + body.question).strip()
                                if history else body.question)
                retrieval_started = time.monotonic()
                evidence = retrieve(
                    connection, store=store, embedding=embedding,
                    course_id=body.course_id, lesson_ids=tuple(body.readable_lesson_ids),
                    space_key=space_key, query=search_query)
                retrieval_elapsed_ms = round((time.monotonic() - retrieval_started) * 1000, 3)
                ranked = [
                    {"rank": rank, "chunk_id": item.chunk_id,
                     "content_id": item.content_id, "lesson_id": item.lesson_id,
                     "version_number": item.version_number,
                     "source_title": item.source_title, "score": item.score,
                     "text": item.text, "page_number": item.page_number,
                     "heading": item.heading, "json_path": item.json_path}
                    for rank, item in enumerate(evidence, start=1)
                ]
                result = {
                    "request_id": request_id, "course_id": body.course_id,
                    "retrieval_query": search_query, "ranked_chunks": ranked,
                    "retrieval_elapsed_ms": retrieval_elapsed_ms,
                    "min_cosine_similarity": MIN_COSINE_SIMILARITY,
                    "assembled_context": None, "system_instructions": None,
                    "prompt_messages": [],
                    "answer": ABSTENTION, "answer_status": "ABSTAINED",
                    "raw_model_output": None,
                    "decision_reason": "no_evidence" if not evidence else "low_score",
                    "citations": [], "generation_model": None,
                    "input_tokens": None, "output_tokens": None,
                    "generation_elapsed_ms": None,
                }
                if not evidence or max(item.score for item in evidence) < MIN_COSINE_SIMILARITY:
                    check_started = time.monotonic()
                    clarification, check = _clarify_without_evidence(
                        client, body.question, history)
                    if check is not None:
                        context = _prompt(body.question, [])
                        result.update(
                            assembled_context=context,
                            system_instructions=AMBIGUITY_INSTRUCTIONS,
                            prompt_messages=[
                                {"role": item.role, "content": item.content}
                                for item in history + [GenerationMessage("user", context)]],
                            raw_model_output=check.text,
                            generation_model=check.model,
                            input_tokens=check.input_tokens,
                            output_tokens=check.output_tokens,
                            generation_elapsed_ms=round(
                                (time.monotonic() - check_started) * 1000, 3),
                        )
                    if clarification is not None:
                        result.update(answer=clarification, answer_status="CLARIFYING",
                                      decision_reason="clarification")
                    result["elapsed_ms"] = round((time.monotonic() - started) * 1000, 3)
                    return result

                base_url = os.environ.get("AI_TUTOR_M2_BASE_URL", "")
                secret = os.environ.get("AI_TUTOR_SERVICE_JWT_SECRET", "")
                _check_sources(evidence, base_url=base_url, secret=secret, client=client)
                context = _prompt(body.question, evidence)
                result["assembled_context"] = context
                result["system_instructions"] = INSTRUCTIONS
                messages = history + [GenerationMessage("user", context)]
                result["prompt_messages"] = [
                    {"role": item.role, "content": item.content} for item in messages]
                provider = generation_provider_from_env(client)
                fallback = generation_fallback_from_env(client)
                generation_started = time.monotonic()
                try:
                    with client.budget(20.0):
                        try:
                            with client.budget(8.0):
                                with GENERATION_CIRCUIT.guard(provider):
                                    generated = provider.generate(INSTRUCTIONS, messages)
                        except (GenerationProviderError, httpx.TimeoutException):
                            if fallback is None:
                                raise
                            provider = fallback
                            with GENERATION_CIRCUIT.guard(provider):
                                generated = provider.generate(INSTRUCTIONS, messages)
                except (GenerationProviderError, httpx.TimeoutException):
                    raise
                client.remaining()
                answer = _normalize_citation_markers(generated.text)
                result.update(generation_model=generated.model,
                              input_tokens=generated.input_tokens,
                              output_tokens=generated.output_tokens,
                              raw_model_output=generated.text,
                              generation_elapsed_ms=round(
                                  (time.monotonic() - generation_started) * 1000, 3))
                clarification = _clarification_question(answer)
                if clarification is not None:
                    result.update(answer=clarification, answer_status="CLARIFYING",
                                  decision_reason="clarification")
                elif answer.startswith("CLARIFY:"):
                    result["decision_reason"] = "malformed_clarification"
                elif _looks_like_refusal(answer):
                    result["decision_reason"] = "model_refusal"
                else:
                    cited_ids = _cited_chunks(answer, evidence)
                    if cited_ids:
                        cited = [item for item in evidence if item.chunk_id in cited_ids]
                        _check_sources(cited, base_url=base_url, secret=secret, client=client)
                        result.update(answer=answer, answer_status="ANSWERED",
                                      citations=[item.citation() for item in cited],
                                      decision_reason="answered")
                    else:
                        result["decision_reason"] = "missing_or_invalid_citation"
                result["elapsed_ms"] = round((time.monotonic() - started) * 1000, 3)
                return result
    except (EmbeddingProviderError, GenerationProviderError, SourceFetchError,
            SourceUnavailable, httpx.HTTPError, psycopg.Error, ValueError) as exc:
        raise AiTutorError("AI_PROVIDER_UNAVAILABLE", 503,
                           "Evaluation trace is unavailable") from exc
