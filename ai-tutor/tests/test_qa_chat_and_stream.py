"""Unit and FastAPI route tests for chat conversations, requests, sync turns, and SSE streaming."""

from __future__ import annotations

from contextlib import nullcontext
from datetime import datetime, timezone
from hashlib import sha256
from typing import Any, Callable
from uuid import UUID, uuid4

import httpx
import jwt
import psycopg
import pytest
from fastapi.testclient import TestClient

from oep_ai_tutor.app import create_app
from oep_ai_tutor.chat import conversations as chat_conversations
from oep_ai_tutor.chat import db as chat_db
from oep_ai_tutor.chat import display as chat_display
from oep_ai_tutor.chat import requests as chat_requests
from oep_ai_tutor.chat import routes as chat_routes
from oep_ai_tutor.chat import stream as chat_stream
from oep_ai_tutor.errors import AiTutorError
from oep_ai_tutor.generation.provider import GenerationMessage, GenerationProviderError, GenerationResult
from oep_ai_tutor.indexing.source_client import SourceFetchError, SourceSnapshot, SourceUnavailable
from oep_ai_tutor.search.embeddings import EmbeddingProviderError
from oep_ai_tutor.search.retrieval import Evidence
from oep_ai_tutor.security import StudentAssertion

SECRET = "qa-chat-service-secret-at-least-32-bytes-long!!"
SPACE = "qa-space:3"


class FakeResult:
    def __init__(self, one: Any = None, many: list[Any] | None = None):
        self._one = one
        self._many = list(many) if many is not None else ([] if one is None else [one])

    def fetchone(self) -> Any:
        return self._one

    def fetchall(self) -> list[Any]:
        return list(self._many)


class ScriptedConnection:
    """Lightweight scripted psycopg connection supporting execute, cursor, and transaction."""

    def __init__(self, handler: Callable[[str, Any], FakeResult | None]):
        self._handler = handler
        self.queries: list[tuple[str, Any]] = []
        self.closed = False
        self.deadline: float | None = None

    def __enter__(self) -> ScriptedConnection:
        return self

    def __exit__(self, exc_type, exc, tb) -> bool:
        self.closed = True
        return False

    def close(self) -> None:
        self.closed = True

    def transaction(self):
        return nullcontext()

    def cursor(self, row_factory=None):
        conn = self

        class _Cursor:
            def __enter__(self_cur):
                return self_cur

            def __exit__(self_cur, exc_type, exc, tb):
                return False

            def execute(self_cur, query: str, params: Any = None):
                self_cur._last = conn.execute(query, params)
                return self_cur

            def fetchone(self_cur):
                return self_cur._last.fetchone()

            def fetchall(self_cur):
                return self_cur._last.fetchall()

        return _Cursor()

    def execute(self, query: str, params: Any = None, **kwargs) -> FakeResult:
        sql_text = str(query)
        self.queries.append((sql_text, params))
        res = self._handler(sql_text, params)
        return res if res is not None else FakeResult()


def make_student_headers(
    user_id: UUID,
    course_id: UUID,
    lessons: tuple[UUID, ...] | None = None,
    *,
    idempotency_key: UUID | None = None,
    secret: str = SECRET,
) -> dict[str, str]:
    now = int(datetime.now(timezone.utc).timestamp())
    request_id = uuid4()
    claims: dict[str, Any] = {
        "iss": "oep-core-lms",
        "aud": "m7-ai-tutor",
        "scope": "ai:student",
        "sub": str(user_id),
        "course_id": str(course_id),
        "request_id": str(request_id),
        "jti": str(uuid4()),
        "iat": now,
        "nbf": now,
        "exp": now + 45,
    }
    if lessons is not None:
        canonical = "\n".join(sorted(str(item) for item in lessons))
        claims["lesson_scope_sha256"] = sha256(canonical.encode("utf-8")).hexdigest()
    token = jwt.encode(claims, secret, algorithm="HS256")
    headers = {
        "Authorization": f"Bearer {token}",
        "X-Request-Id": str(request_id),
    }
    if idempotency_key is not None:
        headers["Idempotency-Key"] = str(idempotency_key)
    return headers


class DummyEmbedding:
    dimension = 3

    def embed_query(self, query: str) -> list[float]:
        return [1.0, 0.0, 0.0]

    def embed_passages(self, passages: list[str]) -> list[list[float]]:
        return [[1.0, 0.0, 0.0] for _ in passages]


def _make_evidence(course_id: UUID, lesson_id: UUID, *, score: float = 0.91) -> Evidence:
    return Evidence(
        chunk_id=uuid4(),
        revision_id=uuid4(),
        content_id=uuid4(),
        course_id=course_id,
        lesson_id=lesson_id,
        version_number=1,
        source_title="Lecture 1",
        text="Binary search halves the sorted search interval in O(log n).",
        page_number=2,
        heading="Binary Search",
        json_path=None,
        score=score,
        start_seconds=90,
        end_seconds=125,
    )


def test_display_and_chat_db_deadlines(monkeypatch: pytest.MonkeyPatch) -> None:
    msg = {"id": uuid4(), "role": "ASSISTANT", "content": "raw text", "answer_status": "RETRIEVED"}
    cites = [{"chunk_id": uuid4(), "excerpt": "secret source text"}]
    viewed = chat_display.message_view(msg, cites)
    assert viewed["content"] == chat_display.RETRIEVAL_ONLY_NOTICE
    assert viewed["citations"][0]["excerpt"] == ""

    normal = chat_display.message_view({"id": uuid4(), "content": "ok", "answer_status": "ANSWERED"}, cites)
    assert normal["content"] == "ok"
    assert normal["citations"][0]["excerpt"] == "secret source text"

    # connect_chat expired before connect
    with pytest.raises(httpx.ReadTimeout):
        chat_db.connect_chat("postgresql://localhost/test", deadline=0.0)

    # connect_chat expires right after connect
    ticks = iter([100.0, 105.0])
    monkeypatch.setattr(chat_db.time, "monotonic", lambda: next(ticks))

    class FakeChatConn(chat_db.ChatConnection):
        def __init__(self):
            self.closed_flag = False
            self.executed: list[str] = []

        def close(self):
            self.closed_flag = True

    fake_conn = FakeChatConn()
    monkeypatch.setattr(chat_db.ChatConnection, "connect", classmethod(lambda cls, *a, **kw: fake_conn))
    with pytest.raises(httpx.ReadTimeout):
        chat_db.connect_chat("postgresql://localhost/test", deadline=102.0)
    assert fake_conn.closed_flag is True

    # connect_chat succeeds and sets deadline, release_chat_deadline clears it
    monkeypatch.setattr(chat_db.time, "monotonic", lambda: 50.0)
    fake_conn2 = FakeChatConn()
    monkeypatch.setattr(chat_db.ChatConnection, "connect", classmethod(lambda cls, *a, **kw: fake_conn2))
    connected = chat_db.connect_chat("postgresql://localhost/test", deadline=55.0)
    assert connected.deadline == 55.0

    executed_parent: list[tuple[Any, Any]] = []
    monkeypatch.setattr(
        psycopg.Connection,
        "execute",
        lambda self, query, params=None, **kw: executed_parent.append((query, params)) or FakeResult(),
    )
    connected.execute("SELECT 1")
    assert any("SET statement_timeout =" in str(q) for q, _ in executed_parent)

    monkeypatch.setattr(chat_db.time, "monotonic", lambda: 60.0)
    with pytest.raises(httpx.ReadTimeout):
        connected.execute("SELECT 1")

    chat_db.release_chat_deadline(connected)
    assert connected.deadline is None
    connected.execute("SELECT 2")


def test_conversation_crud_and_messages_routes(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AI_TUTOR_DATABASE_URL", "postgresql://mock/db")
    monkeypatch.setenv("AI_TUTOR_SERVICE_JWT_SECRET", SECRET)
    monkeypatch.setenv("AI_TUTOR_EMBEDDING_SPACE_KEY", SPACE)

    user_id, course_id, conv_id = uuid4(), uuid4(), uuid4()
    msg_user_id, msg_asst_id, chunk_id, content_id, lesson_id = (uuid4() for _ in range(5))
    now_iso = datetime.now(timezone.utc)

    # security.require_student_assertion checks ai_course_access via security.psycopg.connect
    monkeypatch.setattr("oep_ai_tutor.security.psycopg.connect", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(None)))

    found_conv = {"id": conv_id, "course_id": course_id, "title": "Study Session", "created_at": now_iso, "updated_at": now_iso}
    missing_mode = {"missing": False}

    def db_handler(query: str, params: Any) -> FakeResult:
        if "INSERT INTO ai_tutor.ai_conversations" in query:
            return FakeResult(found_conv)
        if "SELECT count(*) AS total FROM ai_tutor.ai_conversations" in query:
            return FakeResult({"total": 1})
        if "FROM ai_tutor.ai_conversations" in query and "LIMIT" in query:
            return FakeResult(many=[found_conv])
        if "FROM ai_tutor.ai_conversations" in query and "FOR SHARE" in query:
            return FakeResult(None if missing_mode["missing"] else found_conv)
        if "UPDATE ai_tutor.ai_conversations SET deleted_at" in query:
            return FakeResult(None if missing_mode["missing"] else {"id": conv_id})
        if "SELECT count(*) AS total FROM ai_tutor.ai_messages" in query:
            return FakeResult({"total": 2})
        if "FROM ai_tutor.ai_messages WHERE conversation_id" in query:
            return FakeResult(many=[
                {"id": msg_user_id, "conversation_id": conv_id, "role": "USER", "content": "Hi", "answer_status": None, "created_at": now_iso},
                {"id": msg_asst_id, "conversation_id": conv_id, "role": "ASSISTANT", "content": "Raw", "answer_status": "RETRIEVED", "created_at": now_iso},
            ])
        if "FROM ai_tutor.ai_message_citations" in query:
            return FakeResult(many=[{
                "message_id": msg_asst_id, "chunk_id": chunk_id, "content_id": content_id,
                "lesson_id": lesson_id, "source_title": "Doc", "excerpt": "hidden",
                "version_number": 1, "page_number": 1, "heading": "H1", "json_path": None,
                "start_seconds": None, "end_seconds": None,
            }])
        return FakeResult()

    monkeypatch.setattr("oep_ai_tutor.db.psycopg.connect", lambda *a, **kw: ScriptedConnection(db_handler))

    base = f"/internal/v1/ai/courses/{course_id}/conversations"
    with TestClient(create_app()) as client:
        # Blank title rejected
        assert client.post(base, headers=make_student_headers(user_id, course_id), json={"title": "   "}).status_code == 422

        created = client.post(base, headers=make_student_headers(user_id, course_id), json={"title": "Study Session"})
        assert created.status_code == 201
        assert created.json()["title"] == "Study Session"

        listed = client.get(base, headers=make_student_headers(user_id, course_id))
        assert listed.status_code == 200
        assert listed.json()["pagination"]["total"] == 1

        got = client.get(f"{base}/{conv_id}", headers=make_student_headers(user_id, course_id))
        assert got.status_code == 200

        msgs = client.get(f"{base}/{conv_id}/messages", headers=make_student_headers(user_id, course_id))
        assert msgs.status_code == 200
        items = msgs.json()["items"]
        assert "answer_status" not in items[0]
        assert items[1]["content"] == chat_display.RETRIEVAL_ONLY_NOTICE
        assert items[1]["citations"][0]["excerpt"] == ""

        deleted = client.delete(f"{base}/{conv_id}", headers=make_student_headers(user_id, course_id))
        assert deleted.status_code == 204

        missing_mode["missing"] = True
        assert client.get(f"{base}/{conv_id}", headers=make_student_headers(user_id, course_id)).status_code == 404
        assert client.delete(f"{base}/{conv_id}", headers=make_student_headers(user_id, course_id)).status_code == 404


def test_chat_requests_claim_finish_replay_and_fail_unit(monkeypatch: pytest.MonkeyPatch) -> None:
    user_id, course_id, conv_id, lesson_id, chunk_id = (uuid4() for _ in range(5))
    identity = StudentAssertion(user_id, course_id, uuid4(), uuid4(), None)
    key = uuid4()

    with pytest.raises(ValueError):
        chat_requests.normalized_payload_hash("   ", (lesson_id,))

    h1 = chat_requests.normalized_payload_hash("Hello", (lesson_id,), lesson_id=lesson_id, video_timestamp_seconds=42)
    assert len(h1) == 64

    with pytest.raises(ValueError):
        chat_requests.claim_chat_request(ScriptedConnection(lambda q, p: FakeResult()), identity, conv_id, key, "bad-hash")

    # 1. Quota missing -> 503
    def quota_missing(q: str, p: Any) -> FakeResult:
        if "FROM ai_tutor.ai_conversations" in q:
            return FakeResult({"id": conv_id})
        if "SELECT 1 FROM ai_tutor.ai_chat_requests" in q:
            return FakeResult(None)
        if "FROM ai_tutor.chat_quota_settings" in q:
            return FakeResult(None)
        return FakeResult()

    with pytest.raises(AiTutorError) as exc_info:
        chat_requests.claim_chat_request(ScriptedConnection(quota_missing), identity, conv_id, key, h1)
    assert exc_info.value.status == 503

    # 2. Quota exceeded -> 429
    def quota_exceeded(q: str, p: Any) -> FakeResult:
        if "FROM ai_tutor.ai_conversations" in q:
            return FakeResult({"id": conv_id})
        if "SELECT 1 FROM ai_tutor.ai_chat_requests" in q:
            return FakeResult(None)
        if "FROM ai_tutor.chat_quota_settings" in q:
            return FakeResult({"daily_questions": 5})
        if "SELECT count(*) AS used" in q:
            return FakeResult({"used": 5})
        return FakeResult()

    with pytest.raises(AiTutorError) as exc_info:
        chat_requests.claim_chat_request(ScriptedConnection(quota_exceeded), identity, conv_id, key, h1)
    assert exc_info.value.code == "AI_RATE_LIMITED"

    # 3. Fresh insert -> ChatClaim
    req_id = uuid4()
    def fresh_claim(q: str, p: Any) -> FakeResult:
        if "FROM ai_tutor.ai_conversations" in q:
            return FakeResult({"id": conv_id})
        if "SELECT 1 FROM ai_tutor.ai_chat_requests" in q:
            return FakeResult(None)
        if "FROM ai_tutor.chat_quota_settings" in q:
            return FakeResult({"daily_questions": 20})
        if "SELECT count(*) AS used" in q:
            return FakeResult({"used": 1})
        if "INSERT INTO ai_tutor.ai_chat_requests" in q:
            return FakeResult({"id": req_id, "attempt_count": 1})
        return FakeResult()

    claim = chat_requests.claim_chat_request(ScriptedConnection(fresh_claim), identity, conv_id, key, h1)
    assert isinstance(claim, chat_requests.ChatClaim) and claim.attempt == 1

    # 4. Existing variants: conflict, completed, failed_final, in_progress, stale resume
    state = {"payload_hash": "0" * 64, "status": "PROCESSING", "stale": False, "response_message_id": uuid4()}
    def existing_handler(q: str, p: Any) -> FakeResult:
        if "FROM ai_tutor.ai_conversations" in q:
            return FakeResult({"id": conv_id})
        if "SELECT 1 FROM ai_tutor.ai_chat_requests" in q:
            return FakeResult({"?column?": 1})
        if "INSERT INTO ai_tutor.ai_chat_requests" in q:
            return FakeResult(None)
        if "FOR UPDATE" in q and "FROM ai_tutor.ai_chat_requests" in q:
            return FakeResult({"id": req_id, "attempt_count": 1, **state})
        if "UPDATE ai_tutor.ai_chat_requests" in q:
            return FakeResult({"id": req_id, "attempt_count": 2})
        return FakeResult()

    with pytest.raises(AiTutorError) as exc_info:
        chat_requests.claim_chat_request(ScriptedConnection(existing_handler), identity, conv_id, key, h1)
    assert exc_info.value.code == "IDEMPOTENCY_CONFLICT"

    state["payload_hash"] = h1
    with pytest.raises(AiTutorError) as exc_info:
        chat_requests.claim_chat_request(ScriptedConnection(existing_handler), identity, conv_id, key, h1)
    assert exc_info.value.code == "AI_REQUEST_IN_PROGRESS"

    state["status"] = "FAILED_FINAL"
    with pytest.raises(AiTutorError) as exc_info:
        chat_requests.claim_chat_request(ScriptedConnection(existing_handler), identity, conv_id, key, h1)
    assert exc_info.value.code == "AI_SERVICE_UNAVAILABLE"

    state["status"] = "COMPLETED"
    replay = chat_requests.claim_chat_request(ScriptedConnection(existing_handler), identity, conv_id, key, h1)
    assert isinstance(replay, chat_requests.ChatReplay)

    state["status"] = "PROCESSING"
    state["stale"] = True
    resumed = chat_requests.claim_chat_request(ScriptedConnection(existing_handler), identity, conv_id, key, h1)
    assert isinstance(resumed, chat_requests.ChatClaim) and resumed.attempt == 2

    # 5. finish_chat_request validation & full execution
    with pytest.raises(ValueError):
        chat_requests.finish_chat_request(ScriptedConnection(lambda q, p: FakeResult()), identity, conv_id, claim, "", "ans")
    with pytest.raises(ValueError):
        chat_requests.finish_chat_request(ScriptedConnection(lambda q, p: FakeResult()), identity, conv_id, claim, "q", "ans", answer_status="ANSWERED")
    with pytest.raises(ValueError):
        chat_requests.finish_chat_request(ScriptedConnection(lambda q, p: FakeResult()), identity, conv_id, claim, "q", "ans", answer_status="ABSTAINED", cited_chunk_ids=(chunk_id,))
    with pytest.raises(ValueError):
        chat_requests.finish_chat_request(ScriptedConnection(lambda q, p: FakeResult()), identity, conv_id, claim, "q", "ans", input_tokens=-1)
    with pytest.raises(ValueError):
        chat_requests.finish_chat_request(ScriptedConnection(lambda q, p: FakeResult()), identity, conv_id, claim, "q", "ans", generation_model="x" * 151)

    now_ts = datetime.now(timezone.utc)
    monkeypatch.setattr(chat_requests, "current_evidence", lambda *a, **kw: {
        chunk_id: {
            "chunk_id": chunk_id, "content_id": uuid4(), "lesson_id": lesson_id,
            "source_title": "S1", "chunk_text": "Grounded text", "version_number": 1,
            "page_number": 1, "heading": "H", "json_path": None, "start_seconds": 10, "end_seconds": 20,
        }
    })

    def finish_handler(q: str, p: Any) -> FakeResult:
        if "FROM ai_tutor.ai_conversations" in q:
            return FakeResult({"id": conv_id})
        if "SELECT status, attempt_count FROM ai_tutor.ai_chat_requests" in q:
            return FakeResult({"status": "PROCESSING", "attempt_count": 1})
        if "INSERT INTO ai_tutor.ai_messages" in q and "'USER'" in q:
            return FakeResult({"id": uuid4(), "conversation_id": conv_id, "role": "USER", "content": "q", "created_at": now_ts})
        if "INSERT INTO ai_tutor.ai_messages" in q and "'ASSISTANT'" in q:
            return FakeResult({"id": uuid4(), "conversation_id": conv_id, "role": "ASSISTANT", "content": "ans [1]", "answer_status": "ANSWERED", "created_at": now_ts})
        return FakeResult()

    finished = chat_requests.finish_chat_request(
        ScriptedConnection(finish_handler), identity, conv_id, claim, "q", "ans [1]",
        answer_status="ANSWERED", cited_chunk_ids=(chunk_id,), readable_lesson_ids=(lesson_id,),
        space_key=SPACE, dimension=3, input_tokens=10, output_tokens=15, generation_model="gpt-test",
        latency_ms=120, prompt_version="socratic-v2", ephemeral_session_hash="abc", video_timestamp_seconds=15,
    )
    assert finished["assistant_message"]["answer_status"] == "ANSWERED"
    assert len(finished["assistant_message"]["citations"]) == 1

    # 6. replay_chat_request & fail_chat_request
    asst_id = uuid4()
    def replay_handler(q: str, p: Any) -> FakeResult:
        if "FROM ai_tutor.ai_conversations" in q:
            return FakeResult({"id": conv_id})
        if "AND role = 'ASSISTANT'" in q:
            return FakeResult({
                "id": asst_id, "conversation_id": conv_id, "role": "ASSISTANT", "content": "ans [1]",
                "answer_status": "ANSWERED", "input_tokens": 5, "output_tokens": 6, "model": "m",
                "latency_ms": 50, "prompt_version": "socratic-v2", "created_at": now_ts,
            })
        if "AND role = 'USER'" in q:
            return FakeResult({"id": uuid4(), "conversation_id": conv_id, "role": "USER", "content": "q", "created_at": now_ts})
        if "FROM ai_tutor.ai_message_citations" in q:
            return FakeResult(many=[{
                "chunk_id": chunk_id, "content_id": uuid4(), "lesson_id": lesson_id,
                "source_title": "S1", "excerpt": "Grounded text", "version_number": 1,
                "page_number": 1, "heading": "H", "json_path": None, "start_seconds": 10, "end_seconds": 20,
            }])
        return FakeResult()

    replayed = chat_requests.replay_chat_request(
        ScriptedConnection(replay_handler), identity, conv_id, chat_requests.ChatReplay(asst_id),
        readable_lesson_ids=(lesson_id,), space_key=SPACE, dimension=3,
    )
    assert replayed["assistant_message"]["id"] == asst_id

    chat_requests.fail_chat_request(
        ScriptedConnection(lambda q, p: FakeResult({"id": req_id})),
        identity, conv_id, claim, retryable=True,
    )
    with pytest.raises(AiTutorError):
        chat_requests.fail_chat_request(
            ScriptedConnection(lambda q, p: FakeResult(None)),
            identity, conv_id, claim, retryable=False,
        )


def test_send_message_and_stream_message_routes_comprehensive(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AI_TUTOR_DATABASE_URL", "postgresql://mock/db")
    monkeypatch.setenv("AI_TUTOR_SERVICE_JWT_SECRET", SECRET)
    monkeypatch.setenv("AI_TUTOR_EMBEDDING_SPACE_KEY", SPACE)
    monkeypatch.setenv("AI_TUTOR_M2_BASE_URL", "http://m2.internal")

    user_id, course_id, conv_id, lesson_id, locked_lesson = (uuid4() for _ in range(5))
    ev = _make_evidence(course_id, lesson_id)

    monkeypatch.setattr("oep_ai_tutor.security.psycopg.connect", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(None)))
    monkeypatch.setattr(chat_routes, "connect_chat", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(many=[{"role": "USER", "content": "prior", "answer_status": None}])))
    monkeypatch.setattr(chat_stream, "connect_chat", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(many=[{"role": "ASSISTANT", "content": "old", "answer_status": "RETRIEVED"}])))
    monkeypatch.setattr(chat_routes, "own_conversation", lambda *a, **kw: {"id": conv_id})
    monkeypatch.setattr(chat_stream, "own_conversation", lambda *a, **kw: {"id": conv_id})
    monkeypatch.setattr(chat_routes, "has_ready_source", lambda *a, **kw: True)
    monkeypatch.setattr(chat_stream, "has_ready_source", lambda *a, **kw: True)
    monkeypatch.setattr(chat_routes, "embedding_provider_from_env", lambda _: DummyEmbedding())
    monkeypatch.setattr(chat_stream, "embedding_provider_from_env", lambda _: DummyEmbedding())
    monkeypatch.setattr(chat_routes, "vector_store_from_env", lambda **_: object())
    monkeypatch.setattr(chat_stream, "vector_store_from_env", lambda **_: object())
    monkeypatch.setattr(chat_routes, "fetch_source", lambda event, **_: SourceSnapshot(
        event.content_id, event.course_id, event.lesson_id, event.version_number,
        "TEXT", "Lecture 1", ev.text, None, None, None, None,
    ))

    claim_obj = chat_requests.ChatClaim(uuid4(), 1)
    monkeypatch.setattr(chat_routes, "claim_chat_request", lambda *a, **kw: claim_obj)
    monkeypatch.setattr(chat_stream, "claim_chat_request", lambda *a, **kw: claim_obj)
    monkeypatch.setattr(chat_routes, "fail_chat_request", lambda *a, **kw: None)
    monkeypatch.setattr(chat_stream, "fail_chat_request", lambda *a, **kw: None)

    recorded_finishes: list[dict[str, Any]] = []

    def fake_finish(conn, identity, cid, claim, question, answer, **kwargs):
        recorded_finishes.append({"answer": answer, **kwargs})
        return {
            "conversation_id": str(cid),
            "user_message": {"id": str(uuid4()), "role": "USER", "content": question, "citations": []},
            "assistant_message": {
                "id": str(uuid4()),
                "role": "ASSISTANT",
                "content": answer,
                "answer_status": kwargs.get("answer_status", "ABSTAINED"),
                "citations": [{"chunk_id": str(c), "content_id": str(ev.content_id), "lesson_id": str(ev.lesson_id), "version_number": 1, "excerpt": ""} for c in kwargs.get("cited_chunk_ids", ())],
            },
        }

    monkeypatch.setattr(chat_routes, "finish_chat_request", fake_finish)
    monkeypatch.setattr(chat_stream, "finish_chat_request", fake_finish)
    monkeypatch.setattr(chat_routes, "retrieve", lambda *a, **kw: [ev])
    monkeypatch.setattr(chat_stream, "retrieve", lambda *a, **kw: [ev])

    class ProviderOK:
        model = "qa-model"
        session_hash = None
        stream_usage = (14, 9)

        def generate(self, instructions: str, messages: list[GenerationMessage]) -> GenerationResult:
            return GenerationResult("Grounded explanation 【1】", 14, 9, self.model)

        def stream(self, instructions: str, messages: list[GenerationMessage]):
            yield "Grounded "
            yield "explanation [1]"

    monkeypatch.setattr(chat_routes, "generation_provider_from_env", lambda _: ProviderOK())
    monkeypatch.setattr(chat_stream, "generation_provider_from_env", lambda _: ProviderOK())

    sync_path = f"/internal/v1/ai/courses/{course_id}/conversations/{conv_id}/messages"
    stream_path = f"{sync_path}/stream"
    payload = {"message": "Explain binary search", "readable_lesson_ids": [str(lesson_id)], "lesson_id": str(lesson_id), "video_timestamp_seconds": 95}

    with TestClient(create_app()) as client:
        # Invalid idempotency key -> 409
        bad_headers = make_student_headers(user_id, course_id, (lesson_id,))
        bad_headers["Idempotency-Key"] = "not-a-uuid"
        assert client.post(sync_path, headers=bad_headers, json=payload).status_code == 409
        assert client.post(stream_path, headers=bad_headers, json=payload).status_code == 409

        # Unauthorized lesson_id on sync route -> 403
        denied = client.post(
            sync_path,
            headers=make_student_headers(user_id, course_id, (lesson_id,), idempotency_key=uuid4()),
            json={**payload, "lesson_id": str(locked_lesson)},
        )
        assert denied.status_code == 403
        assert denied.json()["error"]["code"] == "AI_LESSON_ACCESS_DENIED"

        # Grounded ANSWERED sync turn
        res_ok = client.post(sync_path, headers=make_student_headers(user_id, course_id, (lesson_id,), idempotency_key=uuid4()), json=payload)
        assert res_ok.status_code == 201
        assert res_ok.json()["assistant_message"]["answer_status"] == "ANSWERED"
        assert res_ok.json()["assistant_message"]["content"] == "Grounded explanation [1]"

        # Uncited answer -> ABSTAINED
        class ProviderUncited(ProviderOK):
            def generate(self, instructions, messages):
                return GenerationResult("Uncited statement without brackets.", 10, 5, self.model)

            def stream(self, instructions, messages):
                yield "Uncited statement without brackets."

        monkeypatch.setattr(chat_routes, "generation_provider_from_env", lambda _: ProviderUncited())
        monkeypatch.setattr(chat_stream, "generation_provider_from_env", lambda _: ProviderUncited())
        res_uncited = client.post(sync_path, headers=make_student_headers(user_id, course_id, (lesson_id,), idempotency_key=uuid4()), json=payload)
        assert res_uncited.status_code == 201
        assert res_uncited.json()["assistant_message"]["answer_status"] == "ABSTAINED"

        sse_uncited = client.post(stream_path, headers=make_student_headers(user_id, course_id, (lesson_id,), idempotency_key=uuid4()), json=payload)
        assert sse_uncited.status_code == 200
        assert '"answer_status":"ABSTAINED"' in sse_uncited.text

        # Refusal answer -> ABSTAINED on SSE
        class ProviderRefusal(ProviderOK):
            def stream(self, instructions, messages):
                yield "INSUFFICIENT_EVIDENCE"

        monkeypatch.setattr(chat_stream, "generation_provider_from_env", lambda _: ProviderRefusal())
        sse_refusal = client.post(stream_path, headers=make_student_headers(user_id, course_id, (lesson_id,), idempotency_key=uuid4()), json=payload)
        assert sse_refusal.status_code == 200
        assert '"answer_status":"ABSTAINED"' in sse_refusal.text

        # Rate limited provider -> RETRIEVED fallback on sync & stream
        class ProviderRateLimited:
            def generate(self, instructions, messages):
                raise GenerationProviderError("429", category="rate_limited", upstream_status=429)

            def stream(self, instructions, messages):
                raise GenerationProviderError("429", category="rate_limited", upstream_status=429)
                yield ""

        monkeypatch.setattr(chat_routes, "generation_provider_from_env", lambda _: ProviderRateLimited())
        monkeypatch.setattr(chat_stream, "generation_provider_from_env", lambda _: ProviderRateLimited())
        res_fb = client.post(sync_path, headers=make_student_headers(user_id, course_id, (lesson_id,), idempotency_key=uuid4()), json=payload)
        assert res_fb.status_code == 201
        assert res_fb.json()["assistant_message"]["answer_status"] == "RETRIEVED"

        sse_fb = client.post(stream_path, headers=make_student_headers(user_id, course_id, (lesson_id,), idempotency_key=uuid4()), json=payload)
        assert sse_fb.status_code == 200
        assert '"answer_status":"RETRIEVED"' in sse_fb.text

        # EmbeddingProviderError -> 503 AI_PROVIDER_UNAVAILABLE on sync, event: error on SSE
        monkeypatch.setattr(chat_routes, "retrieve", lambda *a, **kw: (_ for _ in ()).throw(EmbeddingProviderError("embed down", category="upstream_error", upstream_status=502)))
        res_emb_err = client.post(sync_path, headers=make_student_headers(user_id, course_id, (lesson_id,), idempotency_key=uuid4()), json=payload)
        assert res_emb_err.status_code == 503
        assert res_emb_err.json()["error"]["code"] == "AI_PROVIDER_UNAVAILABLE"

        monkeypatch.setattr(chat_stream, "retrieve", lambda *a, **kw: (_ for _ in ()).throw(SourceFetchError("m2 down")))
        sse_err = client.post(stream_path, headers=make_student_headers(user_id, course_id, (lesson_id,), idempotency_key=uuid4()), json=payload)
        assert sse_err.status_code == 200
        assert "event: error" in sse_err.text
        assert "AI_PROVIDER_UNAVAILABLE" in sse_err.text


def test_chat_routes_helpers_and_persist_fallback(monkeypatch: pytest.MonkeyPatch) -> None:
    course_id, lesson_id = uuid4(), uuid4()
    ev = _make_evidence(course_id, lesson_id)
    socratic = chat_routes.build_socratic_prompt("How does <binary> work?", [ev])
    assert "<context>" in socratic
    assert "<student_question>How does &lt;binary&gt; work?</student_question>" in socratic
    assert 'start_seconds="90"' in socratic

    # _call_generate with and without timeout_seconds parameter
    class WithTimeout:
        def generate(self, instructions, messages, *, timeout_seconds: float = 10.0):
            return GenerationResult(f"t={timeout_seconds}", 1, 1, "m")

    class WithoutTimeout:
        def generate(self, instructions, messages):
            return GenerationResult("no-timeout", 1, 1, "m")

    assert chat_routes._call_generate(WithTimeout(), "inst", [], 12.5).text == "t=12.5"
    assert chat_routes._call_generate(WithoutTimeout(), "inst", [], 12.5).text == "no-timeout"

    # _persist_fallback
    monkeypatch.setattr(chat_routes, "fetch_source", lambda *a, **kw: None)
    captured: dict[str, Any] = {}
    monkeypatch.setattr(chat_routes, "finish_chat_request", lambda *a, **kw: captured.update(kw) or {"ok": True})
    identity = StudentAssertion(uuid4(), course_id, uuid4(), uuid4(), None)
    out = chat_routes._persist_fallback(
        ScriptedConnection(lambda q, p: FakeResult()),
        identity,
        uuid4(),
        chat_requests.ChatClaim(uuid4(), 1),
        "Question?",
        [ev],
        lesson_ids=(lesson_id,),
        space_key=SPACE,
        dimension=3,
        base_url="http://m2",
        secret=SECRET,
        client=httpx.Client(),
        session_hash="hash1",
        video_timestamp_seconds=90,
        started_at=0.0,
    )
    assert out == {"ok": True}
    assert captured["answer_status"] == "FALLBACK"
    assert captured["model"] == "retrieval-fallback"

    # _safe_error branches in stream.py
    req_id = uuid4()
    assert b"AI_INDEX_NOT_READY" in chat_stream._safe_error(SourceUnavailable("gone"), req_id)
    assert b"AI_PROVIDER_UNAVAILABLE" in chat_stream._safe_error(SourceFetchError("down"), req_id)
    assert b"AI_RATE_LIMITED" in chat_stream._safe_error(AiTutorError("AI_RATE_LIMITED", 429, "limit"), req_id)
    assert b"AI_TUTOR_UNAVAILABLE" in chat_stream._safe_error(RuntimeError("boom"), req_id)
