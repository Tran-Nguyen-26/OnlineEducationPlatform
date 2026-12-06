"""Bound chat database work by both per-statement and turn-wide deadlines."""

from __future__ import annotations

import psycopg
from psycopg.rows import dict_row
import math
import time

import httpx


CHAT_CONNECT_TIMEOUT_SECONDS = 3
CHAT_STATEMENT_TIMEOUT_MS = 5000
CHAT_LOCK_TIMEOUT_MS = 2000


class ChatConnection(psycopg.Connection):
    deadline: float | None = None

    def execute(self, query, params=None, *, prepare=None, binary=False):
        if self.deadline is not None:
            remaining = self.deadline - time.monotonic()
            if remaining <= 0:
                raise httpx.ReadTimeout("AI Tutor request deadline exceeded")
            timeout_ms = max(1, min(CHAT_STATEMENT_TIMEOUT_MS, math.ceil(remaining * 1000)))
            # Autocommit is required for durable claims, so SET LOCAL would not
            # cover the next statement. Use a session setting before each query.
            super().execute(f"SET statement_timeout = {timeout_ms}")
        return super().execute(query, params, prepare=prepare, binary=binary)


def connect_chat(dsn: str, *, deadline: float | None = None) -> ChatConnection:
    remaining = deadline - time.monotonic() if deadline is not None else None
    if remaining is not None and remaining <= 0:
        raise httpx.ReadTimeout("AI Tutor request deadline exceeded")
    connection = ChatConnection.connect(
        dsn, autocommit=True, row_factory=dict_row,
        connect_timeout=(max(1, min(CHAT_CONNECT_TIMEOUT_SECONDS, math.ceil(remaining)))
                         if remaining is not None else CHAT_CONNECT_TIMEOUT_SECONDS),
        options=(f"-c statement_timeout={CHAT_STATEMENT_TIMEOUT_MS} "
                 f"-c lock_timeout={CHAT_LOCK_TIMEOUT_MS}"),
    )
    if deadline is not None and time.monotonic() >= deadline:
        connection.close()
        raise httpx.ReadTimeout("AI Tutor request deadline exceeded")
    connection.deadline = deadline
    return connection


def release_chat_deadline(connection: psycopg.Connection) -> None:
    """Permit the durable failure marker even after the request budget expires."""
    if isinstance(connection, ChatConnection):
        connection.deadline = None
