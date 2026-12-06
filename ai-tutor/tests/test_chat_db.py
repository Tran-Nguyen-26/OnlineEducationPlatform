"""Verify that a stalled database statement cannot hold a chat request forever."""

from __future__ import annotations

import os
import time

import httpx
import psycopg
import pytest

from oep_ai_tutor.chat_db import connect_chat
from oep_ai_tutor.pgvector_store import PgvectorStore
from oep_ai_tutor.provider_http import DeadlineClient
from oep_ai_tutor.vector_store import vector_store_from_env


def test_chat_statement_timeout_on_postgres() -> None:
    dsn = os.environ.get("AI_TUTOR_TEST_DATABASE_URL")
    if not dsn:
        pytest.skip("Set AI_TUTOR_TEST_DATABASE_URL to an isolated PostgreSQL database")

    with connect_chat(dsn) as connection:
        with pytest.raises(psycopg.errors.QueryCanceled):
            connection.execute("SELECT pg_sleep(6)")


def test_chat_vector_query_uses_remaining_deadline() -> None:
    dsn = os.environ.get("AI_TUTOR_TEST_DATABASE_URL")
    if not dsn:
        pytest.skip("Set AI_TUTOR_TEST_DATABASE_URL to an isolated PostgreSQL database")

    with psycopg.connect(dsn) as connection:
        connection.execute("CREATE EXTENSION IF NOT EXISTS vector")
    with DeadlineClient(deadline=time.monotonic() + 1) as client:
        store = vector_store_from_env(
            client=client,
            environ={"VECTOR_STORE": "pgvector", "AI_TUTOR_DATABASE_URL": dsn},
        )
        assert isinstance(store, PgvectorStore)
        with store._connect() as connection:
            with pytest.raises(psycopg.errors.QueryCanceled):
                connection.execute("SELECT pg_sleep(3)")
    with pytest.raises(httpx.ReadTimeout):
        store._connect()
