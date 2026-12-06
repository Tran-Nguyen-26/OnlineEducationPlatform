"""Verify that a stalled database statement cannot hold a chat request forever."""

from __future__ import annotations

import os
import time

import httpx
import psycopg
import pytest

from oep_ai_tutor.chat.db import connect_chat, release_chat_deadline
from oep_ai_tutor.search.pgvector_store import PgvectorStore
from oep_ai_tutor.generation.http import DeadlineClient
from oep_ai_tutor.search.vector_store import vector_store_from_env


def test_chat_statement_timeout_on_postgres() -> None:
    dsn = os.environ.get("AI_TUTOR_TEST_DATABASE_URL")
    if not dsn:
        pytest.skip("Set AI_TUTOR_TEST_DATABASE_URL to an isolated PostgreSQL database")

    with connect_chat(dsn) as connection:
        with pytest.raises(psycopg.errors.QueryCanceled):
            connection.execute("SELECT pg_sleep(6)")


def test_chat_statements_share_one_deadline_on_postgres() -> None:
    dsn = os.environ.get("AI_TUTOR_TEST_DATABASE_URL")
    if not dsn:
        pytest.skip("Set AI_TUTOR_TEST_DATABASE_URL to an isolated PostgreSQL database")

    deadline = time.monotonic() + 1.2
    with connect_chat(dsn, deadline=deadline) as connection:
        connection.execute("SELECT pg_sleep(0.3)")
        with pytest.raises((psycopg.errors.QueryCanceled, httpx.ReadTimeout)):
            connection.execute("SELECT pg_sleep(2)")
        assert time.monotonic() - deadline < 0.5
        release_chat_deadline(connection)
        assert connection.execute("SELECT 1 AS alive").fetchone()["alive"] == 1


def test_chat_vector_query_uses_remaining_deadline() -> None:
    dsn = os.environ.get("AI_TUTOR_TEST_DATABASE_URL")
    if not dsn:
        pytest.skip("Set AI_TUTOR_TEST_DATABASE_URL to an isolated PostgreSQL database")

    with psycopg.connect(dsn) as connection:
        connection.execute("CREATE EXTENSION IF NOT EXISTS vector")
    with DeadlineClient(deadline=time.monotonic() + 3) as client:
        store = vector_store_from_env(
            client=client,
            environ={"VECTOR_STORE": "pgvector", "AI_TUTOR_DATABASE_URL": dsn},
        )
        assert isinstance(store, PgvectorStore)
        with store._connect() as connection:
            with pytest.raises(psycopg.errors.QueryCanceled):
                connection.execute("SELECT pg_sleep(6)")
    with pytest.raises(httpx.ReadTimeout):
        store._connect()
