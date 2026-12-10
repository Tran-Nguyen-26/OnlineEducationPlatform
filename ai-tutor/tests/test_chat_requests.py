"""Durable chat claim/replay and atomic abstention pair tests on PostgreSQL."""

from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor
import os
from uuid import uuid4

import psycopg
from psycopg import sql
from psycopg.conninfo import make_conninfo
from psycopg.rows import dict_row
import pytest

from oep_ai_tutor.chat.requests import (
    ChatClaim,
    ChatReplay,
    claim_chat_request,
    fail_chat_request,
    finish_chat_request,
    normalized_payload_hash,
)
from oep_ai_tutor.errors import AiTutorError
from oep_ai_tutor.migrate import migrate
from oep_ai_tutor.security import StudentAssertion


@pytest.fixture(scope="module")
def ledger_dsn():
    base_dsn = os.environ.get("AI_TUTOR_TEST_DATABASE_URL")
    if not base_dsn:
        pytest.skip("Set AI_TUTOR_TEST_DATABASE_URL to an isolated PostgreSQL database")
    database_name = "oep_ai_ledger_" + uuid4().hex
    with psycopg.connect(base_dsn, autocommit=True) as admin:
        admin.execute(sql.SQL("CREATE DATABASE {}").format(sql.Identifier(database_name)))
    try:
        isolated_dsn = make_conninfo(base_dsn, dbname=database_name)
        assert migrate(isolated_dsn) == [1, 2, 3, 4, 5, 6, 7, 8, 9, 10]
        yield isolated_dsn
    finally:
        with psycopg.connect(base_dsn, autocommit=True) as admin:
            admin.execute(sql.SQL("DROP DATABASE {} WITH (FORCE)").format(
                sql.Identifier(database_name)))


def test_payload_hash_normalizes_whitespace_and_scope_order() -> None:
    first, second = uuid4(), uuid4()
    assert normalized_payload_hash("  Question  ", (first, second)) == normalized_payload_hash(
        "Question", (second, first))
    assert normalized_payload_hash("Another", (first, second)) != normalized_payload_hash(
        "Question", (first, second))


@pytest.mark.integration
def test_claim_retry_atomic_completion_and_replay(ledger_dsn: str) -> None:
    identity = StudentAssertion(uuid4(), uuid4(), uuid4(), uuid4(), None)
    foreign = StudentAssertion(uuid4(), identity.course_id, uuid4(), uuid4(), None)
    conversation_id, key = uuid4(), uuid4()
    payload_hash = normalized_payload_hash("Question", ())
    with psycopg.connect(ledger_dsn, autocommit=True, row_factory=dict_row) as connection:
        connection.execute(
            "INSERT INTO ai_tutor.ai_conversations (id, user_id, course_id, title) "
            "VALUES (%s, %s, %s, 'Chat')",
            (conversation_id, identity.user_id, identity.course_id),
        )
        with pytest.raises(AiTutorError) as denied:
            claim_chat_request(connection, foreign, conversation_id, key, payload_hash)
        assert (denied.value.code, denied.value.status) == ("AI_CONVERSATION_NOT_FOUND", 404)

        first = claim_chat_request(connection, identity, conversation_id, key, payload_hash)
        assert first == ChatClaim(first.request_id, 1)
        with pytest.raises(AiTutorError) as conflict:
            claim_chat_request(connection, identity, conversation_id, key,
                               normalized_payload_hash("Different", ()))
        assert conflict.value.code == "IDEMPOTENCY_CONFLICT"
        with pytest.raises(AiTutorError) as pending:
            claim_chat_request(connection, identity, conversation_id, key, payload_hash)
        assert pending.value.code == "AI_REQUEST_IN_PROGRESS"

        fail_chat_request(connection, identity, conversation_id, first, retryable=True)
        second = claim_chat_request(connection, identity, conversation_id, key, payload_hash)
        assert second == ChatClaim(first.request_id, 2)
        with pytest.raises(AiTutorError) as stale:
            finish_chat_request(connection, identity, conversation_id, first,
                                "Question", "No evidence")
        assert stale.value.code == "AI_REQUEST_IN_PROGRESS"

        result = finish_chat_request(connection, identity, conversation_id, second,
                                     "Question", "No evidence")
        assert result["assistant_message"]["answer_status"] == "ABSTAINED"
        assert result["user_message"]["created_at"] < result["assistant_message"]["created_at"]
        replay = claim_chat_request(connection, identity, conversation_id, key, payload_hash)
        assert replay == ChatReplay(result["assistant_message"]["id"])
        count = connection.execute(
            "SELECT count(*) AS count FROM ai_tutor.ai_messages WHERE conversation_id = %s",
            (conversation_id,),
        ).fetchone()["count"]
        assert count == 2
        with pytest.raises(AiTutorError):
            finish_chat_request(connection, identity, conversation_id, second,
                                "Question", "No evidence")


@pytest.mark.integration
def test_stale_claim_is_fenced_and_deleted_conversation_cannot_replay(ledger_dsn: str) -> None:
    identity = StudentAssertion(uuid4(), uuid4(), uuid4(), uuid4(), None)
    conversation_id, key = uuid4(), uuid4()
    payload_hash = normalized_payload_hash("Question", ())
    with psycopg.connect(ledger_dsn, autocommit=True, row_factory=dict_row) as connection:
        connection.execute(
            "INSERT INTO ai_tutor.ai_conversations (id, user_id, course_id, title) "
            "VALUES (%s, %s, %s, 'Chat')",
            (conversation_id, identity.user_id, identity.course_id),
        )
        first = claim_chat_request(connection, identity, conversation_id, key, payload_hash)
        connection.execute(
            "UPDATE ai_tutor.ai_chat_requests "
            "SET updated_at = now() - interval '121 seconds' WHERE id = %s",
            (first.request_id,),
        )
        second = claim_chat_request(connection, identity, conversation_id, key, payload_hash)
        assert second.attempt == 2
        with pytest.raises(AiTutorError):
            fail_chat_request(connection, identity, conversation_id, first, retryable=True)
        finish_chat_request(connection, identity, conversation_id, second,
                            "Question", "No evidence")
        connection.execute(
            "UPDATE ai_tutor.ai_conversations SET deleted_at = now() WHERE id = %s",
            (conversation_id,),
        )
        with pytest.raises(AiTutorError) as denied:
            claim_chat_request(connection, identity, conversation_id, key, payload_hash)
        assert denied.value.code == "AI_CONVERSATION_NOT_FOUND"


@pytest.mark.integration
def test_daily_limit_counts_new_keys_across_conversations_but_allows_replay(
        ledger_dsn: str) -> None:
    identity = StudentAssertion(uuid4(), uuid4(), uuid4(), uuid4(), None)
    first_conversation, second_conversation = uuid4(), uuid4()
    payload_hash = normalized_payload_hash("Question", ())
    first_key = uuid4()
    with psycopg.connect(ledger_dsn, autocommit=True, row_factory=dict_row) as connection:
        for conversation in (first_conversation, second_conversation):
            connection.execute(
                "INSERT INTO ai_tutor.ai_conversations (id, user_id, course_id, title) "
                "VALUES (%s, %s, %s, 'Chat')",
                (conversation, identity.user_id, identity.course_id),
            )
        first = claim_chat_request(connection, identity, first_conversation,
                                   first_key, payload_hash)
        completed = finish_chat_request(connection, identity, first_conversation,
                                        first, "Question", "No evidence")
        for _ in range(19):
            claim_chat_request(connection, identity, second_conversation,
                               uuid4(), payload_hash)
        with pytest.raises(AiTutorError) as limited:
            claim_chat_request(connection, identity, second_conversation,
                               uuid4(), payload_hash)
        assert (limited.value.code, limited.value.status) == ("AI_RATE_LIMITED", 429)
        replay = claim_chat_request(connection, identity, first_conversation,
                                    first_key, payload_hash)
        assert replay == ChatReplay(completed["assistant_message"]["id"])
        other = StudentAssertion(uuid4(), identity.course_id, uuid4(), uuid4(), None)
        other_conversation = uuid4()
        connection.execute(
            "INSERT INTO ai_tutor.ai_conversations (id, user_id, course_id, title) "
            "VALUES (%s, %s, %s, 'Chat')",
            (other_conversation, other.user_id, other.course_id),
        )
        assert isinstance(claim_chat_request(connection, other, other_conversation,
                                             uuid4(), payload_hash), ChatClaim)
        connection.execute(
            "UPDATE ai_tutor.ai_chat_requests "
            "SET created_at = now() - interval '61 minutes' WHERE id = %s",
            (first.request_id,),
        )
        with pytest.raises(AiTutorError) as still_limited:
            claim_chat_request(connection, identity, second_conversation,
                               uuid4(), payload_hash)
        assert still_limited.value.code == "AI_RATE_LIMITED"
        connection.execute(
            "UPDATE ai_tutor.ai_chat_requests "
            "SET created_at = now() - interval '25 hours' WHERE id = %s",
            (first.request_id,),
        )
        assert isinstance(claim_chat_request(connection, identity, second_conversation,
                                             uuid4(), payload_hash), ChatClaim)


@pytest.mark.integration
def test_daily_limit_reads_durable_setting_for_new_keys(ledger_dsn: str) -> None:
    identity = StudentAssertion(uuid4(), uuid4(), uuid4(), uuid4(), None)
    conversation = uuid4()
    payload_hash = normalized_payload_hash("Question", ())
    with psycopg.connect(ledger_dsn, autocommit=True, row_factory=dict_row) as connection:
        connection.execute(
            "INSERT INTO ai_tutor.ai_conversations (id, user_id, course_id, title) "
            "VALUES (%s, %s, %s, 'Chat')",
            (conversation, identity.user_id, identity.course_id),
        )
        assert connection.execute(
            "SELECT daily_questions FROM ai_tutor.chat_quota_settings"
        ).fetchone()["daily_questions"] == 20
        connection.execute("UPDATE ai_tutor.chat_quota_settings SET daily_questions = 1")
        assert isinstance(claim_chat_request(connection, identity, conversation,
                                             uuid4(), payload_hash), ChatClaim)
        with pytest.raises(AiTutorError) as limited:
            claim_chat_request(connection, identity, conversation, uuid4(), payload_hash)
        assert limited.value.code == "AI_RATE_LIMITED"
        connection.execute("UPDATE ai_tutor.chat_quota_settings SET daily_questions = 2")
        assert isinstance(claim_chat_request(connection, identity, conversation,
                                             uuid4(), payload_hash), ChatClaim)
        with pytest.raises(psycopg.errors.CheckViolation):
            connection.execute("UPDATE ai_tutor.chat_quota_settings SET daily_questions = 0")
        connection.execute("UPDATE ai_tutor.chat_quota_settings SET daily_questions = 20")


@pytest.mark.integration
def test_daily_limit_is_atomic_under_parallel_claims(ledger_dsn: str) -> None:
    identity = StudentAssertion(uuid4(), uuid4(), uuid4(), uuid4(), None)
    conversation = uuid4()
    payload_hash = normalized_payload_hash("Question", ())
    with psycopg.connect(ledger_dsn, autocommit=True, row_factory=dict_row) as connection:
        connection.execute(
            "INSERT INTO ai_tutor.ai_conversations (id, user_id, course_id, title) "
            "VALUES (%s, %s, %s, 'Chat')",
            (conversation, identity.user_id, identity.course_id),
        )
        for _ in range(18):
            claim_chat_request(connection, identity, conversation, uuid4(), payload_hash)

    def claim():
        with psycopg.connect(ledger_dsn, autocommit=True,
                             row_factory=dict_row) as connection:
            try:
                return claim_chat_request(connection, identity, conversation,
                                          uuid4(), payload_hash)
            except AiTutorError as exc:
                return exc

    with ThreadPoolExecutor(max_workers=6) as pool:
        results = list(pool.map(lambda _: claim(), range(6)))
    assert sum(isinstance(result, ChatClaim) for result in results) == 2
    assert sum(isinstance(result, AiTutorError) and
               result.code == "AI_RATE_LIMITED" for result in results) == 4
