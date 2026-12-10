from __future__ import annotations

import os
from uuid import uuid4

import psycopg
from psycopg import sql
from psycopg.conninfo import make_conninfo
from psycopg.rows import dict_row
import pytest

from oep_ai_tutor.migrate import migrate
from oep_ai_tutor.operations.reembed_seed import seed


@pytest.mark.integration
def test_reembedding_seed_is_idempotent_and_space_scoped() -> None:
    base = os.environ.get("AI_TUTOR_TEST_DATABASE_URL")
    if not base:
        pytest.skip("Set AI_TUTOR_TEST_DATABASE_URL to disposable pgvector PostgreSQL")
    name = "oep_ai_reembed_" + uuid4().hex
    with psycopg.connect(base, autocommit=True) as admin:
        admin.execute(sql.SQL("CREATE DATABASE {}").format(sql.Identifier(name)))
    dsn = make_conninfo(base, dbname=name)
    try:
        assert migrate(dsn) == [1, 2, 3, 4, 5, 6, 7, 8, 9, 10]
        content, course, lesson = uuid4(), uuid4(), uuid4()
        with psycopg.connect(dsn, autocommit=True) as connection:
            connection.execute(
                "INSERT INTO ai_tutor.ai_source_revisions "
                "(id, content_id, version_number, course_id, lesson_id, "
                "content_type, source_title, state, embedding_space_key) "
                "VALUES (%s, %s, 1, %s, %s, 'TEXT', 'test', 'READY', 'old-space')",
                (uuid4(), content, course, lesson))
        assert seed(dsn, "old-space", "new-space", apply=False)["candidates"] == 1
        first = seed(dsn, "old-space", "new-space", apply=True)
        assert (first["created"], first["existing"]) == (1, 0)
        second = seed(dsn, "old-space", "new-space", apply=True)
        assert (second["created"], second["existing"]) == (0, 1)
        with psycopg.connect(dsn, row_factory=dict_row) as connection:
            job = connection.execute(
                "SELECT content_id, course_id, lesson_id, version_number, status "
                "FROM ai_tutor.ai_index_jobs").fetchone()
        assert job == {"content_id": content, "course_id": course,
                       "lesson_id": lesson, "version_number": 1, "status": "QUEUED"}
        with psycopg.connect(dsn, autocommit=True) as connection:
            connection.execute(
                "INSERT INTO ai_tutor.ai_source_revisions "
                "(id, content_id, version_number, course_id, lesson_id, "
                "content_type, source_title, state, embedding_space_key) "
                "VALUES (%s, %s, 1, %s, %s, 'TEXT', 'test', 'READY', 'new-space')",
                (uuid4(), content, course, lesson))
        assert seed(dsn, "old-space", "new-space", apply=False)["candidates"] == 0
    finally:
        with psycopg.connect(base, autocommit=True) as admin:
            admin.execute(sql.SQL("DROP DATABASE {} WITH (FORCE)").format(sql.Identifier(name)))
