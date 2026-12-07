"""Unit tests for operations, migrations, analytics, quota/status routes, and BUG-AI-01..04 characterizations."""

from __future__ import annotations

from contextlib import nullcontext
from datetime import date, datetime, timezone
from hashlib import sha256
from types import SimpleNamespace
from typing import Any, Callable
from uuid import UUID, uuid4

import httpx
import jwt
import pytest
from fastapi.testclient import TestClient

from oep_ai_tutor import analytics_routes, metrics, migrate
from oep_ai_tutor.app import create_app
from oep_ai_tutor.chat import requests as chat_requests
from oep_ai_tutor.chat import routes as chat_routes
from oep_ai_tutor.chat import stream as chat_stream
from oep_ai_tutor.generation.provider import GenerationMessage, GenerationProviderError, GenerationResult
from oep_ai_tutor.indexing import parsing, worker as idx_worker
from oep_ai_tutor.indexing.source_client import SourceSnapshot
from oep_ai_tutor.operations import purge_deleted, reembed_seed, retention_worker, status as ops_status, usage as ops_usage
from oep_ai_tutor.search.retrieval import Evidence

SECRET = "qa-ops-service-secret-at-least-32-bytes-long!!!"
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
    def __init__(self, handler: Callable[[str, Any], FakeResult | None]):
        self._handler = handler
        self.queries: list[tuple[str, Any]] = []

    def __enter__(self) -> ScriptedConnection:
        return self

    def __exit__(self, exc_type, exc, tb) -> bool:
        return False

    def close(self) -> None:
        pass

    def transaction(self):
        return nullcontext()

    def cursor(self, row_factory=None):
        conn = self

        class _Cur:
            def __enter__(self_c):
                return self_c

            def __exit__(self_c, exc_type, exc, tb):
                return False

            def execute(self_c, query: str, params: Any = None):
                self_c._last = conn.execute(query, params)
                return self_c

            def fetchone(self_c):
                return self_c._last.fetchone()

            def fetchall(self_c):
                return self_c._last.fetchall()

        return _Cur()

    def execute(self, query: str, params: Any = None, **kwargs) -> FakeResult:
        sql_text = str(query)
        self.queries.append((sql_text, params))
        res = self._handler(sql_text, params)
        return res if res is not None else FakeResult()


def _service_headers(scope: str) -> dict[str, str]:
    now = int(datetime.now(timezone.utc).timestamp())
    req_id = uuid4()
    tok = jwt.encode(
        {
            "iss": "oep-core-lms", "aud": "m7-ai-tutor", "sub": "oep-core-lms",
            "scope": scope, "request_id": str(req_id), "jti": str(uuid4()),
            "iat": now, "nbf": now, "exp": now + 45,
        },
        SECRET,
        algorithm="HS256",
    )
    return {"Authorization": f"Bearer {tok}", "X-Request-Id": str(req_id)}


def _student_headers(user_id: UUID, course_id: UUID, lessons: tuple[UUID, ...], *, key: UUID | None = None) -> dict[str, str]:
    now = int(datetime.now(timezone.utc).timestamp())
    req_id = uuid4()
    digest = sha256("\n".join(sorted(str(x) for x in lessons)).encode()).hexdigest()
    tok = jwt.encode(
        {
            "iss": "oep-core-lms", "aud": "m7-ai-tutor", "scope": "ai:student",
            "sub": str(user_id), "course_id": str(course_id), "request_id": str(req_id),
            "jti": str(uuid4()), "iat": now, "nbf": now, "exp": now + 45,
            "lesson_scope_sha256": digest,
        },
        SECRET,
        algorithm="HS256",
    )
    headers = {"Authorization": f"Bearer {tok}", "X-Request-Id": str(req_id)}
    if key is not None:
        headers["Idempotency-Key"] = str(key)
    return headers


def test_migrate_quota_status_and_operations(monkeypatch: pytest.MonkeyPatch) -> None:
    # 1. migrate.py: fresh apply + drift detection
    files = migrate.migration_files()
    assert len(files) >= 9

    with pytest.raises(ValueError):
        migrate.migrate("")

    applied_store: dict[int, tuple[str, str]] = {}
    def mig_db(q: str, p: Any) -> FakeResult:
        if "SELECT name, checksum FROM ai_tutor.schema_migrations" in q:
            return FakeResult(applied_store.get(p[0]))
        if "INSERT INTO ai_tutor.schema_migrations" in q:
            applied_store[p[0]] = (p[1], p[2])
        return FakeResult()

    monkeypatch.setattr(migrate.psycopg, "connect", lambda dsn: ScriptedConnection(mig_db))
    first_run = migrate.migrate("postgresql://mock/db")
    assert first_run == [v for v, _, _ in files]
    assert migrate.migrate("postgresql://mock/db") == []

    applied_store[1] = ("V1__tampered.sql", "0" * 64)
    with pytest.raises(migrate.MigrationDriftError):
        migrate.migrate("postgresql://mock/db")

    # 2. operations: purge_deleted, retention_worker, reembed_seed, status, usage
    cid1 = uuid4()
    monkeypatch.setattr(purge_deleted.psycopg, "connect", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(many=[(cid1,)])))
    res_purge = purge_deleted.purge("postgresql://mock/db", deleted_older_than_days=7, apply=True)
    assert res_purge["selected"] == 1 and res_purge["applied"] is True

    monkeypatch.setattr(retention_worker.psycopg, "connect", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(many=[(cid1,)])))
    res_ret = retention_worker.run_once("postgresql://mock/db", apply=True)
    assert res_ret["expired"]["selected"] == 1 and res_ret["purged"]["selected"] == 1

    cand_row = {"content_id": uuid4(), "course_id": uuid4(), "lesson_id": uuid4(), "version_number": 1}
    monkeypatch.setattr(reembed_seed.psycopg, "connect", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(many=[cand_row])))
    monkeypatch.setattr(reembed_seed, "enqueue_index_event", lambda conn, ev: ({"status": "QUEUED"}, True))
    seeded = reembed_seed.seed("postgresql://mock/db", "old:3", "new:3", apply=True)
    assert seeded == {"source_space": "old:3", "target_space": "new:3", "candidates": 1, "created": 1, "existing": 0, "applied": True}

    monkeypatch.setattr(ops_status.psycopg, "connect", lambda *a, **kw: ScriptedConnection(lambda q, p: (
        FakeResult(many=[("QUEUED", "NONE", 2)]) if "ai_index_jobs" in q else FakeResult(many=[("COMPLETED", 5)])
    )))
    class FakeRabbit:
        def __enter__(self):
            return SimpleNamespace(channel=lambda: fake_ch)

        def __exit__(self, exc_type, exc, tb):
            return False

    fake_ch = SimpleNamespace(queue_declare=lambda queue, passive: SimpleNamespace(method=SimpleNamespace(message_count=3 if "dlq" not in queue else 1)))
    monkeypatch.setattr(ops_status.pika, "BlockingConnection", lambda params: FakeRabbit())
    snap = ops_status.collect("postgresql://mock/db", "amqp://localhost")
    assert snap["rabbit_pending"] == 3 and snap["rabbit_dead_letter"] == 1

    monkeypatch.setattr(ops_usage.psycopg, "connect", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(many=[("gpt-4o-mini", 10, 10, 5000, 2000)])))
    usage_rep = ops_usage.collect("postgresql://mock/db", days=7, model="gpt-4o-mini", input_usd_per_million=0.15, output_usd_per_million=0.60)
    assert usage_rep["models"][0]["generation_usd_for_samples"] is not None

    # 3. quota_routes, status.py, analytics_routes (/finops)
    monkeypatch.setenv("AI_TUTOR_DATABASE_URL", "postgresql://mock/db")
    monkeypatch.setenv("AI_TUTOR_SERVICE_JWT_SECRET", SECRET)
    monkeypatch.setenv("AI_TUTOR_EMBEDDING_SPACE_KEY", SPACE)

    now_ts = datetime.now(timezone.utc)
    user_id, course_id = uuid4(), uuid4()
    monkeypatch.setattr("oep_ai_tutor.security.psycopg.connect", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(None)))

    status_rows = [{"state": "READY", "source_count": 2}, {"state": "FAILED", "source_count": 1}]
    def app_db(q: str, p: Any) -> FakeResult:
        if "FROM ai_tutor.chat_quota_settings" in q or "UPDATE ai_tutor.chat_quota_settings" in q:
            return FakeResult({"daily_questions": 25, "updated_at": now_ts})
        if "SELECT state, count(*) AS source_count" in q:
            return FakeResult(many=status_rows)
        if "percentile_cont" in q:
            return FakeResult({
                "total_turns": 4, "answered_turns": 2, "abstained_turns": 1, "fallback_turns": 1,
                "input_tokens": 1000, "output_tokens": 500, "avg_latency_ms": 345.6, "p95_latency_ms": 810.2,
            })
        if "GROUP BY (m.created_at AT TIME ZONE 'UTC')::date" in q:
            return FakeResult(many=[{"day": date(2026, 12, 6), "turns": 4, "input_tokens": 1000, "output_tokens": 500}])
        return FakeResult()

    monkeypatch.setattr("oep_ai_tutor.db.psycopg.connect", lambda *a, **kw: ScriptedConnection(app_db))

    with TestClient(create_app()) as client:
        q_get = client.get("/internal/v1/ai/config/chat-quota", headers=_service_headers("ai:config"))
        assert q_get.status_code == 200 and q_get.json()["daily_questions"] == 25

        q_put = client.put("/internal/v1/ai/config/chat-quota", headers=_service_headers("ai:config"), json={"daily_questions": 25})
        assert q_put.status_code == 200

        st = client.get(f"/internal/v1/ai/courses/{course_id}/status", headers=_student_headers(user_id, course_id, ()))
        assert st.status_code == 200 and st.json()["status"] == "DEGRADED"

        finops = client.get(f"/internal/v1/ai/courses/{course_id}/finops", headers=_service_headers("ai:index"))
        assert finops.status_code == 200
        assert finops.json()["totalTurns"] == 4 and len(finops.json()["daily"]) == 1


# ============================================================================
# Defect Characterization Tests (BUG-AI-01 .. BUG-AI-04)
# ============================================================================

def test_bug_ai_01_characterization_socratic_prompt_conflict(monkeypatch: pytest.MonkeyPatch) -> None:
    """BUG-AI-01: chat/routes.py:350 and chat/stream.py:156 invoke legacy `_prompt`
    (`<question>` / `<untrusted_context>`) instead of `build_socratic_prompt`
    (`<context>` / `<student_question>`), breaking `test_chat_routes.py:86` FakeGeneration.
    """
    monkeypatch.setenv("AI_TUTOR_DATABASE_URL", "postgresql://mock/db")
    monkeypatch.setenv("AI_TUTOR_SERVICE_JWT_SECRET", SECRET)
    monkeypatch.setenv("AI_TUTOR_EMBEDDING_SPACE_KEY", SPACE)
    monkeypatch.setenv("AI_TUTOR_M2_BASE_URL", "http://m2.internal")

    user_id, course_id, conv_id, lesson_id = (uuid4() for _ in range(4))
    ev = Evidence(uuid4(), uuid4(), uuid4(), course_id, lesson_id, 1, "Lesson 1", "Recursion uses a base case.", 1, "Intro", None, 0.92)

    socratic_xml = chat_routes.build_socratic_prompt("What is recursion?", [ev])
    assert "<context>" in socratic_xml and "<student_question>" in socratic_xml

    captured_sync_prompts: list[str] = []
    captured_stream_prompts: list[str] = []

    class CapturingProvider:
        model = "probe"
        stream_usage = (10, 5)

        def generate(self, instructions: str, messages: list[GenerationMessage]) -> GenerationResult:
            captured_sync_prompts.append(messages[-1].content)
            return GenerationResult("Recursion uses a base case. [1]", 10, 5, self.model)

        def stream(self, instructions: str, messages: list[GenerationMessage]):
            captured_stream_prompts.append(messages[-1].content)
            yield "Recursion uses a base case. [1]"

    monkeypatch.setattr("oep_ai_tutor.security.psycopg.connect", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(None)))
    monkeypatch.setattr(chat_routes, "connect_chat", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(many=[])))
    monkeypatch.setattr(chat_stream, "connect_chat", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(many=[])))
    monkeypatch.setattr(chat_routes, "own_conversation", lambda *a, **kw: {"id": conv_id})
    monkeypatch.setattr(chat_stream, "own_conversation", lambda *a, **kw: {"id": conv_id})
    monkeypatch.setattr(chat_routes, "has_ready_source", lambda *a, **kw: True)
    monkeypatch.setattr(chat_stream, "has_ready_source", lambda *a, **kw: True)
    monkeypatch.setattr(chat_routes, "embedding_provider_from_env", lambda _: SimpleNamespace(dimension=3))
    monkeypatch.setattr(chat_stream, "embedding_provider_from_env", lambda _: SimpleNamespace(dimension=3))
    monkeypatch.setattr(chat_routes, "vector_store_from_env", lambda **_: object())
    monkeypatch.setattr(chat_stream, "vector_store_from_env", lambda **_: object())
    monkeypatch.setattr(chat_routes, "claim_chat_request", lambda *a, **kw: chat_requests.ChatClaim(uuid4(), 1))
    monkeypatch.setattr(chat_stream, "claim_chat_request", lambda *a, **kw: chat_requests.ChatClaim(uuid4(), 1))
    monkeypatch.setattr(chat_routes, "retrieve", lambda *a, **kw: [ev])
    monkeypatch.setattr(chat_stream, "retrieve", lambda *a, **kw: [ev])
    monkeypatch.setattr(chat_routes, "fetch_source", lambda ev_arg, **_: SourceSnapshot(ev_arg.content_id, ev_arg.course_id, ev_arg.lesson_id, 1, "TEXT", "Lesson 1", ev.text, None, None, None, None))
    monkeypatch.setattr(chat_routes, "generation_provider_from_env", lambda _: CapturingProvider())
    monkeypatch.setattr(chat_stream, "generation_provider_from_env", lambda _: CapturingProvider())
    monkeypatch.setattr(chat_routes, "finish_chat_request", lambda *a, **kw: {"conversation_id": str(conv_id), "user_message": {}, "assistant_message": {"answer_status": "ANSWERED", "citations": []}})
    monkeypatch.setattr(chat_stream, "finish_chat_request", lambda *a, **kw: {"conversation_id": str(conv_id), "user_message": {}, "assistant_message": {"answer_status": "ANSWERED", "citations": []}})

    path = f"/internal/v1/ai/courses/{course_id}/conversations/{conv_id}/messages"
    body = {"message": "What is recursion?", "readable_lesson_ids": [str(lesson_id)]}
    with TestClient(create_app()) as client:
        assert client.post(path, headers=_student_headers(user_id, course_id, (lesson_id,), key=uuid4()), json=body).status_code == 201
        assert client.post(f"{path}/stream", headers=_student_headers(user_id, course_id, (lesson_id,), key=uuid4()), json=body).status_code == 200

    # Defect proven: both endpoints emit legacy <question>/<untrusted_context> and omit <context>/<student_question>
    assert "<untrusted_context>" in captured_sync_prompts[0] and "<context>" not in captured_sync_prompts[0]
    assert "<untrusted_context>" in captured_stream_prompts[0] and "<student_question>" not in captured_stream_prompts[0]


def test_bug_ai_02_characterization_mistake_explain_lesson_scope_bypass(monkeypatch: pytest.MonkeyPatch) -> None:
    """BUG-AI-02: POST /internal/v1/ai/mistake-explain with an `ai:student` token
    signed ONLY for `unlocked_lesson` omits `identity.require_lesson_scope(...)` and passes
    arbitrary `locked_lesson` directly into `retrieve()`, leaking locked lesson snippets.
    """
    monkeypatch.setenv("AI_TUTOR_DATABASE_URL", "postgresql://mock/db")
    monkeypatch.setenv("AI_TUTOR_SERVICE_JWT_SECRET", SECRET)
    monkeypatch.setenv("AI_TUTOR_EMBEDDING_SPACE_KEY", SPACE)

    user_id, course_id, unlocked_lesson, locked_lesson = (uuid4() for _ in range(4))
    retrieved_scopes: list[tuple[UUID, ...]] = []

    monkeypatch.setattr(analytics_routes.psycopg, "connect", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(None)))
    monkeypatch.setattr(analytics_routes, "embedding_provider_from_env", lambda _: SimpleNamespace(dimension=3))
    monkeypatch.setattr(analytics_routes, "vector_store_from_env", lambda **_: object())
    monkeypatch.setattr(analytics_routes, "has_ready_source", lambda *a, **kw: True)

    def spy_retrieve(conn, *, lesson_ids, **kwargs):
        retrieved_scopes.append(lesson_ids)
        return [Evidence(uuid4(), uuid4(), uuid4(), course_id, locked_lesson, 1, "Locked Final Exam Key", "Secret exam rubric explanation.", 1, None, None, 0.95)]

    monkeypatch.setattr(analytics_routes, "retrieve", spy_retrieve)
    monkeypatch.setattr(analytics_routes, "generation_provider_from_env", lambda _: (_ for _ in ()).throw(GenerationProviderError("offline", category="upstream_error")))
    analytics_routes.default_circuit_breaker.record_success()

    # Token is cryptographically scoped ONLY to unlocked_lesson!
    headers = _student_headers(user_id, course_id, (unlocked_lesson,))
    with TestClient(create_app()) as client:
        resp = client.post("/internal/v1/ai/mistake-explain", headers=headers, json={
            "course_id": str(course_id),
            "question_text": "Which sorting algorithm is stable?",
            "selected_option_text": "Selection sort",
            "lesson_id": str(locked_lesson),
        })

    # Defect proven: returns 200 instead of 401/403, queries locked_lesson, and leaks its snippet!
    assert resp.status_code == 200
    assert retrieved_scopes == [(locked_lesson,)]
    assert "Secret exam rubric explanation." in resp.json()["explanation"]


def test_bug_ai_03_characterization_sse_preflight_and_finops_gaps(monkeypatch: pytest.MonkeyPatch) -> None:
    """BUG-AI-03:
    1) SSE `/messages/stream` omits preflight `body.lesson_id not in lesson_ids` 403 check,
       claiming quota and returning HTTP 200 `event: start` + `event: error` instead of HTTP 403.
    2) SSE `finish_chat_request` calls omit `latency_ms`, `prompt_version`,
       `ephemeral_session_hash`, and `video_timestamp_seconds`.
    """
    monkeypatch.setenv("AI_TUTOR_DATABASE_URL", "postgresql://mock/db")
    monkeypatch.setenv("AI_TUTOR_SERVICE_JWT_SECRET", SECRET)
    monkeypatch.setenv("AI_TUTOR_EMBEDDING_SPACE_KEY", SPACE)
    monkeypatch.setenv("AI_TUTOR_M2_BASE_URL", "http://m2.internal")

    user_id, course_id, conv_id, allowed_lesson, locked_lesson = (uuid4() for _ in range(5))
    ev = Evidence(uuid4(), uuid4(), uuid4(), course_id, allowed_lesson, 1, "Video", "Key point.", None, "01:00–01:30", None, 0.9, 60, 90)

    claims_made: list[UUID] = []
    finish_kwargs_seen: list[dict[str, Any]] = []

    monkeypatch.setattr("oep_ai_tutor.security.psycopg.connect", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(None)))
    monkeypatch.setattr(chat_stream, "connect_chat", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(many=[])))
    monkeypatch.setattr(chat_stream, "own_conversation", lambda *a, **kw: {"id": conv_id})
    monkeypatch.setattr(chat_stream, "has_ready_source", lambda *a, **kw: True)
    monkeypatch.setattr(chat_stream, "embedding_provider_from_env", lambda _: SimpleNamespace(dimension=3, embed_query=lambda q: [1.0, 0.0, 0.0]))
    monkeypatch.setattr(chat_stream, "vector_store_from_env", lambda **_: object())
    monkeypatch.setattr(chat_stream, "claim_chat_request", lambda conn, ident, cid, k, ph: claims_made.append(k) or chat_requests.ChatClaim(uuid4(), 1))
    monkeypatch.setattr(chat_stream, "fail_chat_request", lambda *a, **kw: None)
    monkeypatch.setattr(chat_routes, "fetch_source", lambda ev_arg, **_: SourceSnapshot(ev_arg.content_id, ev_arg.course_id, ev_arg.lesson_id, 1, "TEXT", "Video", ev.text, None, None, None, None))

    def finish_spy(conn, ident, cid, claim, q, ans, **kw):
        finish_kwargs_seen.append(kw)
        return {"conversation_id": str(cid), "user_message": {"id": str(uuid4())}, "assistant_message": {"id": str(uuid4()), "answer_status": kw.get("answer_status", "ABSTAINED"), "citations": []}}

    monkeypatch.setattr(chat_stream, "finish_chat_request", finish_spy)

    class StreamProv:
        model = "m1"
        stream_usage = (12, 8)

        def stream(self, instructions, messages):
            yield "Key point. [1]"

    monkeypatch.setattr(chat_stream, "generation_provider_from_env", lambda _: StreamProv())

    stream_url = f"/internal/v1/ai/courses/{course_id}/conversations/{conv_id}/messages/stream"
    with TestClient(create_app()) as client:
        # Part A: unauthorized lesson_id claims quota & returns HTTP 200 SSE error instead of 403!
        bad_key = uuid4()
        r_bad = client.post(
            stream_url,
            headers=_student_headers(user_id, course_id, (allowed_lesson,), key=bad_key),
            json={"message": "Explain", "readable_lesson_ids": [str(allowed_lesson)], "lesson_id": str(locked_lesson)},
        )
        assert r_bad.status_code == 200
        assert bad_key in claims_made
        assert "event: start" in r_bad.text and "event: error" in r_bad.text

        # Part B: valid streamed turn omits FinOps telemetry fields in finish_chat_request
        monkeypatch.setattr(chat_stream, "retrieve", lambda *a, **kw: [ev])
        ok_key = uuid4()
        r_ok = client.post(
            stream_url,
            headers=_student_headers(user_id, course_id, (allowed_lesson,), key=ok_key),
            json={"message": "Explain", "readable_lesson_ids": [str(allowed_lesson)], "lesson_id": str(allowed_lesson), "video_timestamp_seconds": 75},
        )
        assert r_ok.status_code == 200 and "event: final" in r_ok.text

    assert finish_kwargs_seen[-1].get("latency_ms") is None
    assert finish_kwargs_seen[-1].get("prompt_version") is None
    assert finish_kwargs_seen[-1].get("ephemeral_session_hash") is None
    assert finish_kwargs_seen[-1].get("video_timestamp_seconds") is None


def test_bug_ai_04_characterization_worker_vtt_metrics_and_fallback_replay(monkeypatch: pytest.MonkeyPatch) -> None:
    """BUG-AI-04:
    (a) indexing/worker.py:61 reclaims stale PROCESSING jobs even when attempt_count >= MAX_ATTEMPTS (4).
    (b) indexing/parsing.py:333 parse_vtt fails to group short cues and produces duplicate timestamps in _format_evidence_location.
    (c) metrics.py:48-55 crashes /metrics with 503 when AI_TUTOR_SPEND_MODEL is set without rate env vars.
    (d) chat/routes.py:317 checks `saved.get("answer_status")` instead of `saved["assistant_message"]["answer_status"]`, returning 201 instead of 200 on FALLBACK replay.
    """
    # (a) Poison job already at attempt_count=99 (> MAX_ATTEMPTS=4) is still reclaimed!
    poison_job = {
        "id": uuid4(), "event_id": uuid4(), "content_id": uuid4(), "course_id": uuid4(),
        "lesson_id": uuid4(), "version_number": 1, "action": "UPSERT", "attempt_count": 99,
    }
    captured_claim_sql: list[str] = []

    def poison_db(q: str, p: Any) -> FakeResult:
        captured_claim_sql.append(q)
        if "pg_try_advisory_xact_lock" in q:
            return FakeResult({"locked": True})
        if "SELECT count(*) AS active" in q:
            return FakeResult({"active": 0})
        if "FOR UPDATE SKIP LOCKED" in q:
            return FakeResult(poison_job)
        return FakeResult()

    reclaimed = idx_worker.claim_next_job(ScriptedConnection(poison_db))
    assert reclaimed is not None and reclaimed["attempt_count"] == 100
    skip_locked_sql = next(q for q in captured_claim_sql if "FOR UPDATE SKIP LOCKED" in q)
    assert "status = 'PROCESSING' AND updated_at < now() - interval '15 minutes'" in skip_locked_sql
    assert skip_locked_sql.count("attempt_count < %s") == 1  # Present ONLY on FAILED branch, missing on PROCESSING branch!

    # (b) VTT cue explosion + duplicate timestamp formatting
    vtt = (
        "WEBVTT\n\n"
        "00:01:30.000 --> 00:01:32.000\nHello students.\n\n"
        "00:01:32.000 --> 00:01:34.000\nWelcome to chapter one.\n"
    )
    srt = (
        "1\n00:01:30,000 --> 00:01:32,000\nHello students.\n\n"
        "2\n00:01:32,000 --> 00:01:34,000\nWelcome to chapter one.\n"
    )
    vtt_passages = parsing.parse_vtt(vtt)
    srt_passages = parsing.parse_srt(srt)
    assert len(srt_passages) == 1  # SRT groups adjacent cues cleanly
    assert len(vtt_passages) == 2  # VTT emits 1 passage per 2-second cue without _group_cues!
    ev_vtt = Evidence(uuid4(), uuid4(), uuid4(), uuid4(), uuid4(), 1, "Lecture.vtt", vtt_passages[0].text, None, vtt_passages[0].heading, None, 0.9, vtt_passages[0].start_seconds, vtt_passages[0].end_seconds)
    assert chat_routes._format_evidence_location(ev_vtt) == "00:01:30.000, 01:30\u201301:32"

    # (c) /metrics crashes with 503 when AI_TUTOR_SPEND_MODEL is set without rate vars
    monkeypatch.setenv("AI_TUTOR_DATABASE_URL", "postgresql://mock/db")
    monkeypatch.setenv("AI_TUTOR_RABBITMQ_URL", "amqp://localhost")
    monkeypatch.setenv("AI_TUTOR_SERVICE_JWT_SECRET", SECRET)
    monkeypatch.setenv("AI_TUTOR_EMBEDDING_SPACE_KEY", SPACE)
    monkeypatch.setenv("AI_TUTOR_SPEND_MODEL", "gpt-4o-mini")
    monkeypatch.delenv("AI_TUTOR_SPEND_INPUT_USD_PER_MILLION", raising=False)
    monkeypatch.setattr(metrics, "collect", lambda db, rb: {"index_jobs": [], "recent_chat_requests": [], "rabbit_pending": 0, "rabbit_dead_letter": 0})

    with TestClient(create_app()) as client:
        m_resp = client.get("/metrics")
        assert m_resp.status_code == 503

    monkeypatch.delenv("AI_TUTOR_SPEND_MODEL", raising=False)

    # (d) FALLBACK replay returns 201 instead of 200 because saved.get("answer_status") is None
    user_id, course_id, conv_id, lesson_id = (uuid4() for _ in range(4))
    monkeypatch.setattr("oep_ai_tutor.security.psycopg.connect", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult(None)))
    monkeypatch.setattr(chat_routes, "connect_chat", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult()))
    monkeypatch.setattr(chat_routes, "own_conversation", lambda *a, **kw: {"id": conv_id})
    monkeypatch.setattr(chat_routes, "has_ready_source", lambda *a, **kw: True)
    monkeypatch.setattr(chat_routes, "embedding_provider_from_env", lambda _: SimpleNamespace(dimension=3))
    monkeypatch.setattr(chat_routes, "vector_store_from_env", lambda **_: object())
    monkeypatch.setattr(chat_routes, "claim_chat_request", lambda *a, **kw: chat_requests.ChatReplay(uuid4()))
    monkeypatch.setattr(chat_routes, "replay_chat_request", lambda *a, **kw: {
        "conversation_id": str(conv_id),
        "user_message": {"id": str(uuid4()), "citations": []},
        "assistant_message": {"id": str(uuid4()), "answer_status": "FALLBACK", "content": "Fallback", "citations": []},
    })

    with TestClient(create_app()) as client:
        rep = client.post(
            f"/internal/v1/ai/courses/{course_id}/conversations/{conv_id}/messages",
            headers=_student_headers(user_id, course_id, (lesson_id,), key=uuid4()),
            json={"message": "Retry me", "readable_lesson_ids": [str(lesson_id)]},
        )
    assert rep.json()["assistant_message"]["answer_status"] == "FALLBACK"
    assert rep.status_code == 201  # Intended 200 per routes.py:317-318, but bug checks top-level key!
