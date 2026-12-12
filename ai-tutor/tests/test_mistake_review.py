"""Mistake guidance is grounded, scoped and reused across attempts."""

from __future__ import annotations

from datetime import datetime, timezone
from hashlib import sha256
import os
from uuid import uuid4

import jwt
import psycopg
from psycopg import sql
from psycopg.conninfo import make_conninfo
import pytest
from fastapi.testclient import TestClient

from oep_ai_tutor.app import create_app
from oep_ai_tutor.chat import mistakes, routes
from oep_ai_tutor.generation.provider import GenerationResult
from oep_ai_tutor.indexing.source_client import SourceSnapshot
from oep_ai_tutor.migrate import migrate
from oep_ai_tutor.search.pgvector_store import PgvectorStore
from oep_ai_tutor.search.vector_store import VectorRecord


SECRET = "mistake-review-service-secret-longer-than-32-bytes"
SPACE = "mistake-test:3"


class FakeEmbedding:
    dimension = 3

    def embed_query(self, query):
        return [1.0, 0.0, 0.0]


class FakeGeneration:
    model = "fake-mistake"

    def __init__(self):
        self.calls = 0

    def generate(self, instructions, messages):
        self.calls += 1
        assert "Answer key" in messages[-1].content
        return GenerationResult(
            '{"explanation":"Tài liệu phân biệt vector và payload [1].",'
            '"open_question":"Payload chứa loại thông tin gì?"}', 30, 16, self.model)


def _headers(user, course, lesson, *, cache_only=False):
    request_id = uuid4()
    now = int(datetime.now(timezone.utc).timestamp())
    scope = sha256(str(lesson).encode()).hexdigest()
    token = jwt.encode({"iss": "oep-core-lms", "aud": "m7-ai-tutor",
                        "scope": "ai:mistake:cache" if cache_only else "ai:student", "sub": str(user),
                        "course_id": str(course), "request_id": str(request_id),
                        "jti": str(uuid4()), "iat": now, "nbf": now,
                        "exp": now + 45, "lesson_scope_sha256": scope},
                       SECRET, algorithm="HS256")
    return {"Authorization": "Bearer " + token, "X-Request-Id": str(request_id)}


@pytest.fixture
def isolated_dsn():
    base = os.environ.get("AI_TUTOR_TEST_DATABASE_URL")
    if not base:
        pytest.skip("Set AI_TUTOR_TEST_DATABASE_URL to an isolated pgvector database")
    name = "oep_ai_mistake_" + uuid4().hex
    with psycopg.connect(base, autocommit=True) as admin:
        admin.execute(sql.SQL("CREATE DATABASE {}").format(sql.Identifier(name)))
    try:
        dsn = make_conninfo(base, dbname=name)
        assert migrate(dsn) == list(range(1, 13))
        yield dsn
    finally:
        with psycopg.connect(base, autocommit=True) as admin:
            admin.execute(sql.SQL("DROP DATABASE {} WITH (FORCE)").format(sql.Identifier(name)))


@pytest.mark.integration
def test_mistake_review_cache_and_source_revocation(isolated_dsn, monkeypatch):
    monkeypatch.setenv("AI_TUTOR_DATABASE_URL", isolated_dsn)
    monkeypatch.setenv("AI_TUTOR_SERVICE_JWT_SECRET", SECRET)
    monkeypatch.setenv("AI_TUTOR_EMBEDDING_SPACE_KEY", SPACE)
    monkeypatch.setenv("AI_TUTOR_M2_BASE_URL", "http://m2.internal")
    monkeypatch.setattr(mistakes, "embedding_provider_from_env", lambda _: FakeEmbedding())
    monkeypatch.setattr(mistakes, "vector_store_from_env",
                        lambda **_: PgvectorStore(isolated_dsn))
    provider = FakeGeneration()
    monkeypatch.setattr(mistakes, "generation_provider_from_env", lambda _: provider)
    monkeypatch.setattr(mistakes, "generation_fallback_from_env", lambda _: None)
    monkeypatch.setattr(routes, "fetch_source", lambda event, **_: SourceSnapshot(
        event.content_id, event.course_id, event.lesson_id, event.version_number,
        "TEXT", "Lesson", "Vector and payload are distinct.", None, None, None, None))
    user, course, lesson, content, revision, chunk, question = (uuid4() for _ in range(7))
    with psycopg.connect(isolated_dsn) as connection:
        connection.execute(
            "INSERT INTO ai_tutor.ai_source_revisions "
            "(id, content_id, version_number, course_id, lesson_id, content_type, "
            "source_title, state, embedding_space_key) "
            "VALUES (%s, %s, 1, %s, %s, 'TEXT', 'Lesson', 'READY', %s)",
            (revision, content, course, lesson, SPACE))
        connection.execute(
            "INSERT INTO ai_tutor.ai_source_chunks "
            "(id, source_revision_id, course_id, lesson_id, chunk_index, chunk_text, "
            "token_count, embedding_space_key, embedding_dimension) "
            "VALUES (%s, %s, %s, %s, 0, 'Vector and payload are distinct.', 6, %s, 3)",
            (chunk, revision, course, lesson, SPACE))
    PgvectorStore(isolated_dsn).upsert(VectorRecord(
        chunk, revision, course, lesson, SPACE, [1.0, 0.0, 0.0]))
    path = f"/internal/v1/ai/courses/{course}/mistake-review"
    body = {"question": {"attempt_id": str(uuid4()), "question_id": str(question),
                         "question": "What does payload store?", "selected": ["Vector"],
                         "correct": ["Payload"], "question_version": "v1",
                         "quiz_version": "1"},
            "readable_lesson_ids": [str(lesson)]}
    with TestClient(create_app()) as client:
        first = client.post(path, headers=_headers(user, course, lesson), json=body)
        assert first.status_code == 200, first.text
        assert first.json()["available"] and not first.json()["cache_hit"]
        assert first.json()["citations"][0]["chunk_id"] == str(chunk)
        second = client.post(path, headers=_headers(user, course, lesson),
                             json={**body, "question": {**body["question"],
                                                      "attempt_id": str(uuid4())}})
        assert second.status_code == 200, second.text
        assert second.json()["cache_hit"] and second.json()["input_tokens"] == 0
        assert provider.calls == 1
        with psycopg.connect(isolated_dsn) as connection:
            connection.execute(
                "INSERT INTO ai_tutor.ai_course_access (course_id, course_version, active) "
                "VALUES (%s, 2, false)", (course,))
        denied = client.post(path, headers=_headers(user, course, lesson), json=body)
        assert denied.status_code == 403
        archived = client.post(path, headers=_headers(user, course, lesson, cache_only=True),
                               json=body)
        assert archived.status_code == 200, archived.text
        assert archived.json()["cache_hit"] and archived.json()["input_tokens"] == 0
        missing = client.post(path, headers=_headers(user, course, lesson, cache_only=True),
                              json={**body, "question": {**body["question"],
                                                         "question_version": "v2"}})
        assert missing.status_code == 200 and not missing.json()["available"]
        assert provider.calls == 1
        with psycopg.connect(isolated_dsn) as connection:
            connection.execute(
                "UPDATE ai_tutor.ai_source_revisions SET state = 'INACTIVE', "
                "deactivated_at = now() WHERE id = %s", (revision,))
        revoked = client.post(path, headers=_headers(user, course, lesson, cache_only=True),
                              json=body)
        assert revoked.status_code == 200 and not revoked.json()["available"]
        assert revoked.json()["citations"] == []
        assert provider.calls == 1


def test_mistake_cache_hit_skips_advisory_lock_and_m2_http_roundtrip(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AI_TUTOR_DATABASE_URL", "postgresql://mock/db")
    monkeypatch.setenv("AI_TUTOR_SERVICE_JWT_SECRET", SECRET)
    monkeypatch.setenv("AI_TUTOR_EMBEDDING_SPACE_KEY", SPACE)

    user, course, lesson, chunk, question = (uuid4() for _ in range(5))
    executed_sql: list[str] = []

    class FastConn:
        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def execute(self, sql_text: str, params=()):
            executed_sql.append(sql_text)
            raise AssertionError("Not reached directly")

    monkeypatch.setattr(mistakes, "connect_chat", lambda *a, **kw: FastConn())
    monkeypatch.setattr(routes, "fetch_source", lambda *a, **kw: (_ for _ in ()).throw(AssertionError("M2 HTTP roundtrip should be skipped on cache hit")))

    class _CourseOkConn:
        def __enter__(self):
            return self

        def __exit__(self, *a):
            return False

        def execute(self, q, p=()):
            class _R:
                def fetchone(self_inner):
                    return (True,)
            return _R()

    monkeypatch.setattr("oep_ai_tutor.security.psycopg.connect", lambda *a, **kw: _CourseOkConn())
    monkeypatch.setattr(
        mistakes,
        "_try_cached_review",
        lambda *a, **kw: {
            "available": True,
            "explanation": "Giải thích từ cache [1].",
            "open_question": "Gợi ý?",
            "citations": [{"chunk_id": str(chunk)}],
            "cache_hit": True,
            "input_tokens": 0,
            "output_tokens": 0,
        },
    )

    body = {
        "question": {
            "attempt_id": str(uuid4()),
            "question_id": str(question),
            "question": "Q?",
            "selected": ["A"],
            "correct": ["B"],
            "question_version": "v1",
            "quiz_version": "1",
        },
        "readable_lesson_ids": [str(lesson)],
    }
    with TestClient(create_app()) as client:
        resp = client.post(f"/internal/v1/ai/courses/{course}/mistake-review", headers=_headers(user, course, lesson), json=body)
    assert resp.status_code == 200
    assert resp.json()["cache_hit"] is True
    assert resp.json()["input_tokens"] == 0
    assert not any("pg_advisory_xact_lock" in q for q in executed_sql)
