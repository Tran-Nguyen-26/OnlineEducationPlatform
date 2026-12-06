"""Seed idempotent jobs for a new embedding space from old current revisions."""

from __future__ import annotations

import argparse
import json
import os
from uuid import UUID, uuid5

import psycopg
from psycopg.rows import dict_row

from oep_ai_tutor.indexing.jobs import IndexEvent, enqueue_index_event


REEMBED_NAMESPACE = UUID("d9a26dbc-0f61-4b6f-a1f4-2277d2a58dbd")


def candidates(connection: psycopg.Connection, source_space: str,
               target_space: str) -> list[dict]:
    if not source_space or not target_space or source_space == target_space:
        raise ValueError("Distinct source and target embedding spaces are required")
    return connection.execute(
        "SELECT old.content_id, old.course_id, old.lesson_id, old.version_number "
        "FROM ai_tutor.ai_source_revisions AS old "
        "WHERE old.embedding_space_key = %s AND old.state = 'READY' "
        "AND NOT EXISTS (SELECT 1 FROM ai_tutor.ai_source_revisions AS newer "
        "WHERE newer.content_id = old.content_id AND newer.version_number > old.version_number) "
        "AND NOT EXISTS (SELECT 1 FROM ai_tutor.ai_source_revisions AS target "
        "WHERE target.content_id = old.content_id AND target.version_number = old.version_number "
        "AND target.embedding_space_key = %s AND target.state = 'READY') "
        "AND NOT EXISTS (SELECT 1 FROM ai_tutor.ai_course_access AS access "
        "WHERE access.course_id = old.course_id AND access.active = false) "
        "ORDER BY old.course_id, old.content_id",
        (source_space, target_space),
    ).fetchall()


def seed(database_url: str, source_space: str, target_space: str, *, apply: bool) -> dict:
    if not database_url:
        raise ValueError("AI_TUTOR_DATABASE_URL is required")
    with psycopg.connect(database_url, autocommit=True, row_factory=dict_row,
                         connect_timeout=3) as connection:
        with connection.transaction():
            rows = candidates(connection, source_space, target_space)
            created = 0
            existing = 0
            if apply:
                for row in rows:
                    event_id = uuid5(REEMBED_NAMESPACE,
                                     f"{target_space}:{row['content_id']}:{row['version_number']}")
                    job, inserted = enqueue_index_event(connection, IndexEvent(
                        event_id, row["content_id"], row["course_id"], row["lesson_id"],
                        row["version_number"], "UPSERT"))
                    if not inserted and job["status"] == "SUCCEEDED":
                        raise ValueError("A re-embedding job succeeded without a ready target revision")
                    created += int(inserted)
                    existing += int(not inserted)
            return {"source_space": source_space, "target_space": target_space,
                    "candidates": len(rows), "created": created, "existing": existing,
                    "applied": apply}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-space", required=True)
    parser.add_argument("--target-space", required=True)
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    if args.apply and os.environ.get("AI_TUTOR_EMBEDDING_SPACE_KEY") != args.target_space:
        parser.error("Worker embedding space must match --target-space before applying")
    print(json.dumps(seed(os.environ.get("AI_TUTOR_DATABASE_URL", ""),
                          args.source_space, args.target_space, apply=args.apply)))


if __name__ == "__main__":
    main()
