from __future__ import annotations

import os
from uuid import uuid4

import psycopg
from psycopg import sql
from psycopg.conninfo import make_conninfo
import pytest

from oep_ai_tutor.migrate import MigrationDriftError, migrate, migration_files


@pytest.fixture
def migration_dsn():
    base = os.environ.get("AI_TUTOR_TEST_DATABASE_URL")
    if not base:
        pytest.skip("Set AI_TUTOR_TEST_DATABASE_URL to a PostgreSQL admin database")
    name = "oep_ai_migration_" + uuid4().hex
    with psycopg.connect(base, autocommit=True) as admin:
        admin.execute(sql.SQL("CREATE DATABASE {}").format(sql.Identifier(name)))
    try:
        yield make_conninfo(base, dbname=name)
    finally:
        with psycopg.connect(base, autocommit=True) as admin:
            admin.execute(sql.SQL("DROP DATABASE {} WITH (FORCE)").format(sql.Identifier(name)))


def test_migration_versions_are_consecutive_and_database_url_is_required() -> None:
    assert [version for version, _, _ in migration_files()] == [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12]
    with pytest.raises(ValueError, match="AI_TUTOR_DATABASE_URL"):
        migrate("")


@pytest.mark.integration
def test_postgres_schema_migrates_idempotently_and_enforces_ownership_constraints(
    monkeypatch: pytest.MonkeyPatch,
    migration_dsn: str,
) -> None:
    dsn = migration_dsn

    assert migrate(dsn) == [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12]
    assert migrate(dsn) == []

    with psycopg.connect(dsn) as connection:
        with connection.cursor() as cursor:
            cursor.execute(
                "SELECT count(*) FROM ai_tutor.schema_migrations"
            )
            assert cursor.fetchone() == (12,)
            cursor.execute(
                "SELECT indexname FROM pg_indexes WHERE schemaname = 'ai_tutor' "
                "AND indexname IN ('ai_conversations_inactive_retention', "
                "'ai_conversations_deleted_retention')"
            )
            assert {row[0] for row in cursor.fetchall()} == {
                "ai_conversations_inactive_retention",
                "ai_conversations_deleted_retention",
            }
            cursor.execute("SELECT extversion FROM pg_extension WHERE extname = 'vector'")
            assert cursor.fetchone() is not None
            cursor.execute(
                "SELECT count(*) FROM information_schema.tables "
                "WHERE table_schema = 'ai_tutor' AND table_name LIKE 'ai_%'"
            )
            assert cursor.fetchone() == (9,)
            cursor.execute(
                "SELECT count(*) FROM information_schema.tables "
                "WHERE table_schema = 'public' AND table_name LIKE 'ai_%'"
            )
            assert cursor.fetchone() == (0,)

            user_id, course_id, conversation_id = uuid4(), uuid4(), uuid4()
            cursor.execute(
                "INSERT INTO ai_tutor.ai_conversations (id, user_id, course_id, title) "
                "VALUES (%s, %s, %s, %s)",
                (conversation_id, user_id, course_id, "Test chat"),
            )
            key = uuid4()
            cursor.execute(
                "INSERT INTO ai_tutor.ai_chat_requests "
                "(id, user_id, conversation_id, idempotency_key, payload_hash, status) "
                "VALUES (%s, %s, %s, %s, %s, 'PROCESSING')",
                (uuid4(), user_id, conversation_id, key, "a" * 64),
            )
            with pytest.raises(psycopg.errors.UniqueViolation):
                with connection.transaction():
                    cursor.execute(
                        "INSERT INTO ai_tutor.ai_chat_requests "
                        "(id, user_id, conversation_id, idempotency_key, payload_hash, status) "
                        "VALUES (%s, %s, %s, %s, %s, 'PROCESSING')",
                        (uuid4(), user_id, conversation_id, key, "a" * 64),
                    )

            content_id = uuid4()
            for version, space, should_succeed in (
                (1, "jina-v5", True),
                (2, "jina-v5", False),
                (1, "openai-v1", True),
            ):
                statement = (
                    "INSERT INTO ai_tutor.ai_source_revisions "
                    "(id, content_id, version_number, course_id, lesson_id, content_type, "
                    "source_title, state, embedding_space_key) "
                    "VALUES (%s, %s, %s, %s, %s, 'TEXT', 'Source', 'READY', %s)"
                )
                values = (uuid4(), content_id, version, course_id, uuid4(), space)
                if should_succeed:
                    cursor.execute(statement, values)
                else:
                    with pytest.raises(psycopg.errors.UniqueViolation):
                        with connection.transaction():
                            cursor.execute(statement, values)

            cursor.execute(
                "SELECT id, lesson_id FROM ai_tutor.ai_source_revisions "
                "WHERE content_id = %s AND embedding_space_key = 'jina-v5' AND state = 'READY'",
                (content_id,),
            )
            revision_id, lesson_id = cursor.fetchone()
            chunk_sql = (
                "INSERT INTO ai_tutor.ai_source_chunks "
                "(id, source_revision_id, course_id, lesson_id, chunk_index, chunk_text, "
                "token_count, embedding_space_key, embedding_dimension) "
                "VALUES (%s, %s, %s, %s, 0, 'Grounded text', 2, 'jina-v5', 1024)"
            )
            with pytest.raises(psycopg.errors.ForeignKeyViolation):
                with connection.transaction():
                    cursor.execute(chunk_sql, (uuid4(), revision_id, uuid4(), lesson_id))
            cursor.execute(chunk_sql, (uuid4(), revision_id, course_id, lesson_id))
            with pytest.raises(psycopg.errors.CheckViolation):
                with connection.transaction():
                    cursor.execute(
                        "INSERT INTO ai_tutor.ai_source_chunks "
                        "(id, source_revision_id, course_id, lesson_id, chunk_index, chunk_text, "
                        "token_count, embedding_space_key, embedding_dimension, embedding) "
                        "VALUES (%s, %s, %s, %s, 1, 'Wrong dimensions', 2, 'jina-v5', 1024, "
                        "'[1,2,3]'::vector)",
                        (uuid4(), revision_id, course_id, lesson_id),
                    )

            event_id = uuid4()
            job_sql = (
                "INSERT INTO ai_tutor.ai_index_jobs "
                "(id, event_id, content_id, course_id, lesson_id, version_number, action, status) "
                "VALUES (%s, %s, %s, %s, %s, 1, 'UPSERT', 'QUEUED')"
            )
            cursor.execute(job_sql, (uuid4(), event_id, content_id, course_id, lesson_id))
            with pytest.raises(psycopg.errors.UniqueViolation):
                with connection.transaction():
                    cursor.execute(job_sql, (uuid4(), event_id, content_id, course_id, lesson_id))

    original = migration_files()
    monkeypatch.setattr(
        "oep_ai_tutor.migrate.migration_files",
        lambda: [(1, original[0][1], original[0][2] + "\n-- changed")],
    )
    with pytest.raises(MigrationDriftError):
        migrate(dsn)


@pytest.mark.integration
def test_migrate_upgrades_legacy_wave4_v9_without_drift_error(migration_dsn: str) -> None:
    files = migration_files()
    legacy_v9_sql = (
        "-- Wave 4: Video subtitle indexing, timestamp provenance (±90s), FALLBACK status & FinOps/session columns\n"
        "ALTER TABLE ai_tutor.ai_messages\n"
        "    DROP CONSTRAINT IF EXISTS ai_messages_role_status;\n\n"
        "ALTER TABLE ai_tutor.ai_messages\n"
        "    ADD CONSTRAINT ai_messages_role_status CHECK (\n"
        "        (role = 'USER' AND answer_status IS NULL)\n"
        "        OR (role = 'ASSISTANT' AND answer_status IN ('ANSWERED', 'ABSTAINED', 'RETRIEVED', 'FALLBACK'))\n"
        "    );\n\n"
        "ALTER TABLE ai_tutor.ai_messages\n"
        "    ADD COLUMN IF NOT EXISTS model VARCHAR(120),\n"
        "    ADD COLUMN IF NOT EXISTS latency_ms INTEGER,\n"
        "    ADD COLUMN IF NOT EXISTS prompt_version VARCHAR(32),\n"
        "    ADD COLUMN IF NOT EXISTS ephemeral_session_hash VARCHAR(64),\n"
        "    ADD COLUMN IF NOT EXISTS video_timestamp_seconds INTEGER;\n\n"
        "CREATE INDEX IF NOT EXISTS idx_ai_messages_created_finops\n"
        "    ON ai_tutor.ai_messages (created_at DESC)\n"
        "    WHERE role = 'ASSISTANT';\n\n"
        "ALTER TABLE ai_tutor.ai_source_revisions\n"
        "    DROP CONSTRAINT IF EXISTS ai_source_revisions_type;\n\n"
        "ALTER TABLE ai_tutor.ai_source_revisions\n"
        "    ADD CONSTRAINT ai_source_revisions_type\n"
        "    CHECK (content_type IN ('TEXT', 'PDF', 'FILE', 'DOCUMENT', 'VIDEO'));\n\n"
        "ALTER TABLE ai_tutor.ai_source_chunks\n"
        "    ADD COLUMN IF NOT EXISTS start_seconds INTEGER,\n"
        "    ADD COLUMN IF NOT EXISTS end_seconds INTEGER;\n\n"
        "CREATE INDEX IF NOT EXISTS idx_ai_source_chunks_timestamps\n"
        "    ON ai_tutor.ai_source_chunks (lesson_id, start_seconds, end_seconds)\n"
        "    WHERE start_seconds IS NOT NULL;\n\n"
        "ALTER TABLE ai_tutor.ai_message_citations\n"
        "    ADD COLUMN IF NOT EXISTS start_seconds INTEGER,\n"
        "    ADD COLUMN IF NOT EXISTS end_seconds INTEGER;\n"
    )
    with psycopg.connect(migration_dsn) as connection:
        with connection.cursor() as cursor:
            cursor.execute("CREATE SCHEMA IF NOT EXISTS ai_tutor")
            cursor.execute(
                "CREATE TABLE IF NOT EXISTS ai_tutor.schema_migrations ("
                "version integer PRIMARY KEY, name text NOT NULL, "
                "checksum char(64) NOT NULL, applied_at timestamptz NOT NULL DEFAULT now())"
            )
            from hashlib import sha256
            for version, name, script in files[:8]:
                cursor.execute(script)
                cursor.execute(
                    "INSERT INTO ai_tutor.schema_migrations (version, name, checksum) VALUES (%s, %s, %s)",
                    (version, name, sha256(script.encode("utf-8")).hexdigest()),
                )
            cursor.execute(legacy_v9_sql)
            cursor.execute(
                "INSERT INTO ai_tutor.schema_migrations (version, name, checksum) VALUES (9, %s, %s)",
                ("V9__wave4_video_timestamps_and_finops.sql", sha256(legacy_v9_sql.encode("utf-8")).hexdigest()),
            )

    assert migrate(migration_dsn) == [9, 10, 11, 12]
    assert migrate(migration_dsn) == []

    with psycopg.connect(migration_dsn) as connection:
        with connection.cursor() as cursor:
            cursor.execute("SELECT to_regclass('ai_tutor.ai_mistake_explanations')")
            assert cursor.fetchone() == ("ai_tutor.ai_mistake_explanations",)
            cursor.execute("SELECT to_regclass('ai_tutor.ai_source_chunks_hnsw_768')")
            assert cursor.fetchone() == ("ai_tutor.ai_source_chunks_hnsw_768",)
            cursor.execute(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'ai_messages_role_status'"
            )
            defn = cursor.fetchone()[0]
            assert "FALLBACK" in defn and "CLARIFYING" in defn
