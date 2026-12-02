"""Bound database connection and individual statement waits for chat turns."""

from __future__ import annotations

import psycopg
from psycopg.rows import dict_row


CHAT_CONNECT_TIMEOUT_SECONDS = 3
CHAT_STATEMENT_TIMEOUT_MS = 5000
CHAT_LOCK_TIMEOUT_MS = 2000


def connect_chat(dsn: str) -> psycopg.Connection:
    return psycopg.connect(
        dsn, autocommit=True, row_factory=dict_row,
        connect_timeout=CHAT_CONNECT_TIMEOUT_SECONDS,
        options=(f"-c statement_timeout={CHAT_STATEMENT_TIMEOUT_MS} "
                 f"-c lock_timeout={CHAT_LOCK_TIMEOUT_MS}"),
    )
