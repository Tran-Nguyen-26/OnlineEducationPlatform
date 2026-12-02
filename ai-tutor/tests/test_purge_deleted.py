from __future__ import annotations

from datetime import datetime, timedelta, timezone
import os
from uuid import uuid4

import psycopg
from psycopg import sql
from psycopg.conninfo import make_conninfo
import pytest

from oep_ai_tutor.migrate import migrate
from oep_ai_tutor.purge_deleted import purge


@pytest.mark.integration
def test_purge_requires_explicit_age_and_removes_only_old_deleted_conversations() -> None:
    base = os.environ.get("AI_TUTOR_TEST_DATABASE_URL")
    if not base:
        pytest.skip("Set AI_TUTOR_TEST_DATABASE_URL to disposable pgvector PostgreSQL")
    name = "oep_ai_purge_" + uuid4().hex
    with psycopg.connect(base, autocommit=True) as admin:
        admin.execute(sql.SQL("CREATE DATABASE {}").format(sql.Identifier(name)))
    dsn = make_conninfo(base, dbname=name)
    try:
        assert migrate(dsn) == [1, 2, 3, 4, 5, 6]
        now = datetime.now(timezone.utc)
        user, course = uuid4(), uuid4()
        old, recent, active = uuid4(), uuid4(), uuid4()
        message = uuid4()
        with psycopg.connect(dsn) as connection:
            for conversation, deleted_at in (
                (old, now - timedelta(days=40)),
                (recent, now - timedelta(days=5)),
                (active, None),
            ):
                connection.execute(
                    "INSERT INTO ai_tutor.ai_conversations "
                    "(id, user_id, course_id, title, deleted_at) VALUES (%s, %s, %s, 'test', %s)",
                    (conversation, user, course, deleted_at))
            connection.execute(
                "INSERT INTO ai_tutor.ai_messages "
                "(id, conversation_id, role, content, answer_status) "
                "VALUES (%s, %s, 'ASSISTANT', 'No evidence', 'ABSTAINED')",
                (message, old))
            connection.execute(
                "INSERT INTO ai_tutor.ai_chat_requests "
                "(id, user_id, conversation_id, idempotency_key, payload_hash, "
                "status, response_message_id) "
                "VALUES (%s, %s, %s, %s, %s, 'COMPLETED', %s)",
                (uuid4(), user, old, uuid4(), "a" * 64, message))
        assert purge(dsn, deleted_older_than_days=30, now=now)["selected"] == 1
        with psycopg.connect(dsn) as connection:
            assert connection.execute("SELECT count(*) FROM ai_tutor.ai_conversations").fetchone()[0] == 3
        result = purge(dsn, deleted_older_than_days=30, apply=True, now=now)
        assert result["selected"] == 1 and result["applied"]
        with psycopg.connect(dsn) as connection:
            ids = {row[0] for row in connection.execute(
                "SELECT id FROM ai_tutor.ai_conversations")}
            assert ids == {recent, active}
            assert connection.execute("SELECT count(*) FROM ai_tutor.ai_messages").fetchone()[0] == 0
            assert connection.execute("SELECT count(*) FROM ai_tutor.ai_chat_requests").fetchone()[0] == 0
        assert purge(dsn, deleted_older_than_days=30, apply=True, now=now)["selected"] == 0
    finally:
        with psycopg.connect(base, autocommit=True) as admin:
            admin.execute(sql.SQL("DROP DATABASE {} WITH (FORCE)").format(sql.Identifier(name)))
