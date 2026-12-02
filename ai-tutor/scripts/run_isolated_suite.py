"""Run M7 pytest against a disposable pgvector database created from the local DSN."""

from __future__ import annotations

import os
import subprocess
import sys
from uuid import uuid4

import psycopg
from psycopg import sql
from psycopg.conninfo import make_conninfo


def main() -> int:
    base = os.environ.get("AI_TUTOR_DATABASE_URL")
    if not base:
        raise SystemExit("AI_TUTOR_DATABASE_URL is required")
    name = "oep_ai_verify_" + uuid4().hex
    with psycopg.connect(base, autocommit=True) as admin:
        admin.execute(sql.SQL("CREATE DATABASE {}").format(sql.Identifier(name)))
    try:
        env = {**os.environ, "AI_TUTOR_TEST_DATABASE_URL": make_conninfo(base, dbname=name)}
        return subprocess.run([sys.executable, "-m", "pytest", "-q", *sys.argv[1:]],
                              env=env, check=False).returncode
    finally:
        with psycopg.connect(base, autocommit=True) as admin:
            admin.execute(sql.SQL("DROP DATABASE {} WITH (FORCE)").format(
                sql.Identifier(name)))


if __name__ == "__main__":
    raise SystemExit(main())
