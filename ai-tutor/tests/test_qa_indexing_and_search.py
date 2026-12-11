"""Unit and FastAPI route tests for indexing jobs, worker, consumer, routes, and vector search."""

from __future__ import annotations

from contextlib import nullcontext
from datetime import datetime, timezone
import json
from types import SimpleNamespace
from typing import Any, Callable
from uuid import UUID, uuid4

import httpx
import jwt
import psycopg
import pytest
from fastapi.testclient import TestClient

from oep_ai_tutor.app import create_app
from oep_ai_tutor.errors import AiTutorError
from oep_ai_tutor.indexing import consumer as idx_consumer
from oep_ai_tutor.indexing import jobs as idx_jobs
from oep_ai_tutor.indexing import routes as idx_routes
from oep_ai_tutor.indexing import worker as idx_worker
from oep_ai_tutor.indexing.parsing import UnsupportedSource
from oep_ai_tutor.indexing.source_client import SourceFetchError, SourceSnapshot, SourceUnavailable
from oep_ai_tutor.search import pgvector_store, pinecone_store, retrieval
from oep_ai_tutor.search.embeddings import EmbeddingProviderError
from oep_ai_tutor.search.vector_store import VectorMatch, VectorRecord

SECRET = "qa-index-service-secret-at-least-32-bytes-long!!"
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
        self.closed = False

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


def make_service_headers(scope: str = "ai:index", *, secret: str = SECRET) -> dict[str, str]:
    now = int(datetime.now(timezone.utc).timestamp())
    req_id = uuid4()
    token = jwt.encode(
        {
            "iss": "oep-core-lms",
            "aud": "m7-ai-tutor",
            "sub": "oep-core-lms",
            "scope": scope,
            "request_id": str(req_id),
            "jti": str(uuid4()),
            "iat": now,
            "nbf": now,
            "exp": now + 45,
        },
        secret,
        algorithm="HS256",
    )
    return {"Authorization": f"Bearer {token}", "X-Request-Id": str(req_id)}


class DummyEmbed:
    dimension = 3

    def embed_query(self, query: str) -> list[float]:
        return [0.6, 0.8, 0.0]

    def embed_passages(self, passages: list[str]) -> list[list[float]]:
        return [[0.6, 0.8, 0.0] for _ in passages]


def test_indexing_jobs_and_routes(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AI_TUTOR_DATABASE_URL", "postgresql://mock/db")
    monkeypatch.setenv("AI_TUTOR_SERVICE_JWT_SECRET", SECRET)
    monkeypatch.setenv("AI_TUTOR_EMBEDDING_SPACE_KEY", SPACE)

    event_id, content_id, course_id, lesson_id, job_id, rev_id = (uuid4() for _ in range(6))
    now_ts = datetime.now(timezone.utc)
    event = idx_jobs.IndexEvent(event_id, content_id, course_id, lesson_id, 2, "UPSERT")

    with pytest.raises(ValueError):
        idx_jobs.IndexEvent(event_id, content_id, course_id, lesson_id, 0, "UPSERT")

    base_row = {
        "id": job_id, "event_id": event_id, "content_id": content_id, "course_id": course_id,
        "lesson_id": lesson_id, "version_number": 2, "action": "UPSERT", "status": "QUEUED",
        "attempt_count": 0, "error_code": None, "created_at": now_ts, "updated_at": now_ts,
    }

    # Newly created event
    conn_new = ScriptedConnection(lambda q, p: FakeResult(base_row) if "INSERT INTO ai_tutor.ai_index_jobs" in q else FakeResult())
    row, created = idx_jobs.enqueue_index_event(conn_new, event)
    assert created is True and row["id"] == job_id

    # Redelivered exact event vs conflicting payload
    conn_dup = ScriptedConnection(lambda q, p: FakeResult(None) if "INSERT INTO" in q else FakeResult(base_row))
    row2, created2 = idx_jobs.enqueue_index_event(conn_dup, event)
    assert created2 is False and row2["id"] == job_id

    bad_event = idx_jobs.IndexEvent(event_id, content_id, course_id, lesson_id, 99, "UPSERT")
    with pytest.raises(AiTutorError) as exc_info:
        idx_jobs.enqueue_index_event(conn_dup, bad_event)
    assert exc_info.value.code == "INDEX_EVENT_CONFLICT"

    # superseded_event & deactivate_source
    assert idx_jobs.superseded_event(ScriptedConnection(lambda q, p: FakeResult({"superseded": True})), event) is True
    deact_conn = ScriptedConnection(lambda q, p: (
        FakeResult({**base_row, "action": "DEACTIVATE"}) if "INSERT INTO ai_tutor.ai_index_jobs" in q
        else FakeResult(many=[{"id": rev_id}]) if "FROM ai_tutor.ai_source_revisions" in q
        else FakeResult()
    ))
    rev_ids = idx_jobs.deactivate_source(deact_conn, content_id=content_id, course_id=course_id, lesson_id=lesson_id, version_number=2)
    assert rev_ids == [rev_id]

    # FastAPI routes in indexing/routes.py
    route_state = {"created": True, "job_found": True, "access_applied": True, "access_conflict": False}
    deactivated_revs: list[UUID] = []

    class FakeStore:
        def __init__(self):
            self._client = SimpleNamespace(close=lambda: None)

        def deactivate_revision(self, rid: UUID) -> None:
            deactivated_revs.append(rid)

    monkeypatch.setattr(idx_routes, "vector_store_from_env", lambda **_: FakeStore())

    def route_db(q: str, p: Any) -> FakeResult:
        if "INSERT INTO ai_tutor.ai_index_jobs" in q:
            return FakeResult(base_row if route_state["created"] else None)
        if "FROM ai_tutor.ai_index_jobs WHERE event_id" in q:
            return FakeResult(base_row)
        if "FROM ai_tutor.ai_index_jobs WHERE id" in q:
            return FakeResult(base_row if route_state["job_found"] else None)
        if "WITH latest_revision AS" in q:
            return FakeResult(many=[{"content_id": content_id, "version_number": 2, "source_title": "Slide", "updated_at": now_ts, "state": "READY", "error_code": None}])
        if "FROM ai_tutor.ai_source_revisions" in q:
            return FakeResult(many=[{"id": rev_id}])
        if "INSERT INTO ai_tutor.ai_course_access" in q:
            return FakeResult({"course_version": 2} if route_state["access_applied"] else None)
        if "SELECT course_version, active FROM ai_tutor.ai_course_access" in q:
            return FakeResult({"course_version": 2, "active": not route_state["access_conflict"]})
        return FakeResult()

    monkeypatch.setattr("oep_ai_tutor.db.psycopg.connect", lambda *a, **kw: ScriptedConnection(route_db))

    with TestClient(create_app()) as client:
        r1 = client.post("/internal/v1/ai/index-jobs", headers=make_service_headers(), json={
            "event_id": str(event_id), "content_id": str(content_id), "course_id": str(course_id),
            "lesson_id": str(lesson_id), "version_number": 2, "action": "UPSERT",
        })
        assert r1.status_code == 202

        route_state["created"] = False
        r2 = client.post("/internal/v1/ai/index-jobs", headers=make_service_headers(), json={
            "event_id": str(event_id), "content_id": str(content_id), "course_id": str(course_id),
            "lesson_id": str(lesson_id), "version_number": 2, "action": "UPSERT",
        })
        assert r2.status_code == 200

        assert client.get(f"/internal/v1/ai/index-jobs/{job_id}", headers=make_service_headers()).status_code == 200
        route_state["job_found"] = False
        assert client.get(f"/internal/v1/ai/index-jobs/{job_id}", headers=make_service_headers()).status_code == 404

        st = client.get(f"/internal/v1/ai/courses/{course_id}/index-status", headers=make_service_headers())
        assert st.status_code == 200 and len(st.json()["items"]) == 1

        route_state["created"] = True
        deact = client.post(f"/internal/v1/ai/sources/{content_id}/deactivate", headers=make_service_headers(), json={
            "course_id": str(course_id), "lesson_id": str(lesson_id), "version_number": 2,
        })
        assert deact.status_code == 204
        assert deactivated_revs == [rev_id]

        assert client.put(f"/internal/v1/ai/courses/{course_id}/access", headers=make_service_headers(), json={"course_version": 2, "active": True}).status_code == 204
        route_state["access_applied"] = False
        route_state["access_conflict"] = True
        assert client.put(f"/internal/v1/ai/courses/{course_id}/access", headers=make_service_headers(), json={"course_version": 2, "active": True}).status_code == 409


def test_indexing_consumer_unit(monkeypatch: pytest.MonkeyPatch) -> None:
    eid, cid, course_id, lid = (uuid4() for _ in range(4))
    valid_payload = {
        "event_id": str(eid), "content_id": str(cid), "course_id": str(course_id),
        "lesson_id": str(lid), "version_number": 1, "action": "UPSERT",
    }
    raw = json.dumps(valid_payload).encode("utf-8")
    parsed = idx_consumer.parse_event(raw, str(eid), "application/json")
    assert parsed.event_id == eid

    with pytest.raises(ValueError):
        idx_consumer.parse_event(raw, str(eid), "text/plain")
    with pytest.raises(ValueError):
        idx_consumer.parse_event(b'{"a":1,"a":2}', str(eid), "application/json")
    with pytest.raises(ValueError):
        idx_consumer.parse_event(raw, str(uuid4()), "application/json")

    class FakeChannel:
        def __init__(self):
            self.acked: list[int] = []
            self.rejected: list[tuple[int, bool]] = []
            self.declared: list[str] = []

        def basic_ack(self, *, delivery_tag: int):
            self.acked.append(delivery_tag)

        def basic_reject(self, *, delivery_tag: int, requeue: bool):
            self.rejected.append((delivery_tag, requeue))

        def exchange_declare(self, **kw):
            self.declared.append(kw["exchange"])

        def queue_declare(self, **kw):
            self.declared.append(kw["queue"])

        def queue_bind(self, **kw):
            pass

        def basic_qos(self, **kw):
            pass

        def basic_consume(self, **kw):
            self._cb = kw["on_message_callback"]

        def start_consuming(self):
            self._cb(self, SimpleNamespace(delivery_tag=1), SimpleNamespace(message_id=str(eid), content_type="application/json"), raw)

    ch = FakeChannel()
    idx_consumer.declare_topology(ch)
    assert idx_consumer.QUEUE in ch.declared and idx_consumer.DEAD_LETTER_QUEUE in ch.declared

    # Malformed -> reject without requeue
    idx_consumer.receive(ch, SimpleNamespace(delivery_tag=10), SimpleNamespace(message_id="bad", content_type="text/plain"), b"{}", "postgresql://db")
    assert ch.rejected == [(10, False)]

    # Conflict -> reject without requeue
    monkeypatch.setattr(idx_consumer.psycopg, "connect", lambda *a, **kw: ScriptedConnection(lambda q, p: FakeResult()))
    monkeypatch.setattr(idx_consumer, "enqueue_index_event", lambda conn, ev: (_ for _ in ()).throw(AiTutorError("INDEX_EVENT_CONFLICT", 409, "dup")))
    idx_consumer.receive(ch, SimpleNamespace(delivery_tag=11), SimpleNamespace(message_id=str(eid), content_type="application/json"), raw, "postgresql://db")
    assert (11, False) in ch.rejected

    # Valid -> ack via consume_once
    class FakeRabbitConn:
        def __enter__(self):
            return SimpleNamespace(channel=lambda: ch)

        def __exit__(self, exc_type, exc, tb):
            return False

    monkeypatch.setattr(idx_consumer, "enqueue_index_event", lambda conn, ev: ({"id": uuid4()}, True))
    monkeypatch.setattr(idx_consumer.pika, "BlockingConnection", lambda params: FakeRabbitConn())
    idx_consumer.consume_once("amqp://guest:guest@localhost/", "postgresql://db")
    assert 1 in ch.acked


def test_index_worker_lifecycle_and_download(monkeypatch: pytest.MonkeyPatch) -> None:
    job_id, event_id, content_id, course_id, lesson_id = (uuid4() for _ in range(5))
    job_row = {
        "id": job_id, "event_id": event_id, "content_id": content_id, "course_id": course_id,
        "lesson_id": lesson_id, "version_number": 1, "action": "UPSERT", "attempt_count": 0,
    }

    # 1. claim_next_job: lock busy, max parallel, and successful claim
    assert idx_worker.claim_next_job(ScriptedConnection(lambda q, p: FakeResult({"locked": False}))) is None
    assert idx_worker.claim_next_job(ScriptedConnection(lambda q, p: FakeResult({"locked": True}) if "pg_try" in q else FakeResult({"active": 3}))) is None

    def claim_ok(q: str, p: Any) -> FakeResult:
        if "pg_try_advisory_xact_lock" in q:
            return FakeResult({"locked": True})
        if "SELECT count(*) AS active" in q:
            return FakeResult({"active": 0})
        if "FOR UPDATE SKIP LOCKED" in q:
            return FakeResult(job_row)
        return FakeResult()

    claimed = idx_worker.claim_next_job(ScriptedConnection(claim_ok))
    assert claimed is not None and claimed["attempt_count"] == 1

    # 2. download_source: TEXT, invalid origin, oversized, exact binary stream
    text_snap = SourceSnapshot(content_id, course_id, lesson_id, 1, "TEXT", "Intro", "Hello world", None, None, None, None)
    assert idx_worker.download_source(text_snap, client=httpx.Client(), storage_origin="https://cdn.local") == "Hello world"

    bad_origin = SourceSnapshot(content_id, course_id, lesson_id, 1, "PDF", "Doc", None, "a.pdf", "application/pdf", 10, "https://evil.com/a.pdf")
    with pytest.raises(SourceFetchError):
        idx_worker.download_source(bad_origin, client=httpx.Client(), storage_origin="https://cdn.local")

    def stream_handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(200, content=b"12345")

    mock_http = httpx.Client(transport=httpx.MockTransport(stream_handler))
    bin_snap = SourceSnapshot(content_id, course_id, lesson_id, 1, "FILE", "notes.md", None, "notes.md", "text/markdown", 5, "https://cdn.local/notes.md")
    assert idx_worker.download_source(bin_snap, client=mock_http, storage_origin="https://cdn.local") == b"12345"

    # 3. IndexWorker full run_once success + error branches
    with pytest.raises(ValueError):
        idx_worker.IndexWorker(database_url="", m2_base_url="", service_secret="", storage_origin="", space_key="", embedding=DummyEmbed(), store=SimpleNamespace(), client=mock_http)

    upserted: list[VectorRecord] = []
    store = SimpleNamespace(upsert=lambda rec: upserted.append(rec))
    worker = idx_worker.IndexWorker(
        database_url="postgresql://mock/db",
        m2_base_url="http://m2.internal",
        service_secret=SECRET,
        storage_origin="https://cdn.local",
        space_key=SPACE,
        embedding=DummyEmbed(),
        store=store,
        client=mock_http,
    )

    state = {"has_job": True, "superseded": False, "rev_state": None}
    finished_updates: list[tuple[str, Any]] = []

    def worker_db(q: str, p: Any) -> FakeResult:
        if "pg_try_advisory_xact_lock" in q:
            return FakeResult({"locked": True})
        if "SELECT count(*) AS active" in q:
            return FakeResult({"active": 0})
        if "FOR UPDATE SKIP LOCKED" in q:
            return FakeResult(job_row if state["has_job"] else None)
        if "SELECT status, attempt_count FROM ai_tutor.ai_index_jobs" in q:
            return FakeResult({"status": "PROCESSING", "attempt_count": 1})
        if "FROM ai_tutor.ai_source_revisions WHERE content_id" in q:
            return FakeResult(state["rev_state"])
        if "SELECT state FROM ai_tutor.ai_source_revisions WHERE id" in q:
            return FakeResult({"state": "PROCESSING"})
        if "FROM ai_tutor.ai_course_access" in q:
            return FakeResult(None)
        if "UPDATE ai_tutor.ai_index_jobs SET status =" in q and "error_code =" in q and "attempt_count" not in q:
            finished_updates.append((q, p))
        return FakeResult()

    monkeypatch.setattr(worker, "_connect", lambda: ScriptedConnection(worker_db))
    monkeypatch.setattr(idx_worker, "superseded_event", lambda conn, ev: state["superseded"])
    monkeypatch.setattr(idx_worker, "fetch_source", lambda ev, **kw: SourceSnapshot(
        ev.content_id, ev.course_id, ev.lesson_id, ev.version_number,
        "TEXT", "Lesson 1", "# Heading\n\nDetailed course material about algorithms.", None, None, None, None,
    ))

    assert worker.run_once() is True
    assert len(upserted) >= 1
    assert any(p[0] == "SUCCEEDED" for _, p in finished_updates)

    # UnsupportedSource -> UNSUPPORTED
    monkeypatch.setattr(idx_worker, "fetch_source", lambda ev, **kw: (_ for _ in ()).throw(UnsupportedSource("EMPTY_PDF")))
    assert worker.run_once() is True
    assert any(p[1] == "EMPTY_PDF" for _, p in finished_updates)

    # SourceUnavailable -> INACTIVE
    monkeypatch.setattr(idx_worker, "fetch_source", lambda ev, **kw: (_ for _ in ()).throw(SourceUnavailable("hidden")))
    assert worker.run_once() is True

    # EmbeddingProviderError retryable -> RETRYABLE
    monkeypatch.setattr(idx_worker, "fetch_source", lambda ev, **kw: (_ for _ in ()).throw(EmbeddingProviderError("429", category="rate_limited", upstream_status=429)))
    assert worker.run_once() is True
    assert any(p[1] == "RETRYABLE" for _, p in finished_updates)


def test_pgvector_pinecone_and_retrieval_unit(monkeypatch: pytest.MonkeyPatch) -> None:
    course_id, lesson_1, lesson_2, chunk_1, chunk_2, rev_id, content_id = (uuid4() for _ in range(7))

    # 1. _checked_vector validation
    with pytest.raises(ValueError):
        pgvector_store._checked_vector([])
    with pytest.raises(ValueError):
        pgvector_store._checked_vector([True])  # type: ignore[list-item]
    with pytest.raises(ValueError):
        pgvector_store._checked_vector([float("nan")])
    with pytest.raises(ValueError):
        pgvector_store._checked_vector([0.0, 0.0])

    # 2. PgvectorStore exact & hnsw & deactivate & health
    with pytest.raises(ValueError):
        pgvector_store.PgvectorStore("")
    with pytest.raises(ValueError):
        pgvector_store.PgvectorStore("postgresql://db", search_mode="invalid")
    with pytest.raises(ValueError):
        pgvector_store.PgvectorStore("postgresql://db", hnsw_ef_search=0)
    with pytest.raises(ValueError):
        pgvector_store.PgvectorStore("postgresql://db", hnsw_candidate_factor=101)

    monkeypatch.setattr(pgvector_store, "register_vector", lambda conn: None)
    pg_conn = ScriptedConnection(lambda q, p: (
        FakeResult({"id": chunk_1}) if "UPDATE ai_tutor.ai_source_chunks" in q
        else FakeResult(many=[{"id": chunk_1, "score": 0.88}]) if "SELECT id, 1 -" in q or "SELECT nearest.id" in q
        else FakeResult({"?column?": 1}) if "pg_extension" in q
        else FakeResult()
    ))
    monkeypatch.setattr(pgvector_store.psycopg, "connect", lambda *a, **kw: pg_conn)

    pg_exact = pgvector_store.PgvectorStore("postgresql://db", search_mode="exact", deadline=1e12)
    pg_exact.upsert(VectorRecord(chunk_1, rev_id, course_id, lesson_1, SPACE, [0.5, 0.5, 0.0]))
    assert pg_exact.query(course_id=course_id, lesson_ids=(), space_key=SPACE, vector=[0.5, 0.5, 0.0], limit=5) == []
    hits = pg_exact.query(course_id=course_id, lesson_ids=(lesson_1,), space_key=SPACE, vector=[0.5, 0.5, 0.0], limit=5)
    assert len(hits) == 1 and hits[0].chunk_id == chunk_1
    pg_exact.deactivate_revision(rev_id)
    assert pg_exact.health() is True

    pg_hnsw = pgvector_store.PgvectorStore("postgresql://db", search_mode="hnsw")
    hnsw_vec = [1.0] + [0.0] * 1023
    hnsw_hits = pg_hnsw.query(course_id=course_id, lesson_ids=(lesson_1,), space_key=SPACE, vector=hnsw_vec, limit=5)
    assert len(hnsw_hits) == 1

    # 3. PineconeStore upsert, query, deactivate, health
    with pytest.raises(ValueError):
        pinecone_store.PineconeStore("postgresql://db", host="http://insecure.local", api_key="k", namespace="ns", dimension=3, client=httpx.Client())

    def pinecone_http(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/vectors/upsert":
            return httpx.Response(200, json={"upsertedCount": 1})
        if request.url.path == "/query":
            return httpx.Response(200, json={"matches": [{"id": str(chunk_1), "score": 0.92}]})
        if request.url.path == "/vectors/delete":
            return httpx.Response(200, json={})
        if request.url.path == "/describe_index_stats":
            return httpx.Response(200, json={"dimension": 3})
        return httpx.Response(404)

    pc_conn = ScriptedConnection(lambda q, p: (
        FakeResult({"id": chunk_1}) if "FOR UPDATE OF revision, chunk" in q
        else FakeResult(many=[{"id": rev_id}]) if "SELECT revision.id FROM" in q
        else FakeResult(many=[{"id": chunk_1}]) if "SELECT chunk.id FROM" in q
        else FakeResult((1,))
    ))
    monkeypatch.setattr(pinecone_store.psycopg, "connect", lambda *a, **kw: pc_conn)
    pc = pinecone_store.PineconeStore(
        "postgresql://db",
        host="https://index-1.svc.pinecone.io",
        api_key="pc-key",
        namespace="ns1",
        dimension=3,
        client=httpx.Client(transport=httpx.MockTransport(pinecone_http)),
    )
    pc.upsert(VectorRecord(chunk_1, rev_id, course_id, lesson_1, SPACE, [0.6, 0.8, 0.0]))
    pc_hits = pc.query(course_id=course_id, lesson_ids=(lesson_1,), space_key=SPACE, vector=[0.6, 0.8, 0.0], limit=5)
    assert len(pc_hits) == 1 and pc_hits[0].chunk_id == chunk_1
    pc.deactivate_revision(rev_id)
    assert pc.health() is True

    # 4. Retrieval with timestamp window ±90s merging and prioritization
    def ret_db(q: str, p: Any) -> FakeResult:
        if "SELECT EXISTS" in q:
            return FakeResult({"ready": True})
        if "WHERE chunk.id = ANY" in q:
            return FakeResult(many=[{
                "chunk_id": chunk_1, "revision_id": rev_id, "content_id": content_id,
                "version_number": 1, "source_title": "Video 1", "course_id": course_id,
                "lesson_id": lesson_2, "chunk_text": "Other lesson text", "page_number": None,
                "heading": "05:00", "json_path": None, "start_seconds": 300, "end_seconds": 330,
            }])
        if "AND chunk.start_seconds IS NOT NULL" in q:
            return FakeResult(many=[{
                "chunk_id": chunk_2, "revision_id": rev_id, "content_id": content_id,
                "version_number": 1, "source_title": "Video 1", "course_id": course_id,
                "lesson_id": lesson_1, "chunk_text": "Timestamp window match", "page_number": None,
                "heading": "01:30–02:00", "json_path": None, "start_seconds": 90, "end_seconds": 120,
            }])
        return FakeResult()

    conn_ret = ScriptedConnection(ret_db)
    assert retrieval.has_ready_source(conn_ret, course_id=course_id, space_key=SPACE, dimension=3) is True

    fake_vstore = SimpleNamespace(query=lambda **kw: [VectorMatch(chunk_1, 0.75)])
    results = retrieval.retrieve(
        conn_ret,
        store=fake_vstore,
        embedding=DummyEmbed(),
        course_id=course_id,
        lesson_ids=(lesson_1, lesson_2),
        space_key=SPACE,
        query="What was explained here?",
        preferred_lesson_id=lesson_1,
        video_timestamp_seconds=100,
        limit=5,
    )
    assert len(results) == 2
    # Timestamp-overlapping chunk on preferred lesson is prioritized first!
    assert results[0].chunk_id == chunk_2
    assert results[0].citation()["start_seconds"] == 90

    with pytest.raises(ValueError):
        retrieval.retrieve(conn_ret, store=fake_vstore, embedding=DummyEmbed(), course_id=course_id, lesson_ids=(lesson_1,), space_key=SPACE, query="q", preferred_lesson_id=uuid4())
