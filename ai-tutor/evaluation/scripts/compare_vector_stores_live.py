"""Compare current pgvector and live Pinecone adapters with synthetic scoped data.

Requires an isolated PostgreSQL admin DSN and an existing 1024-dim cosine Pinecone
index. Creates a disposable database and namespace; no course text is uploaded.
"""

from __future__ import annotations

import argparse
import json
import math
import os
import statistics
import time
from uuid import UUID, uuid4

import httpx
import psycopg
from psycopg import sql
from psycopg.conninfo import make_conninfo

from oep_ai_tutor.migrate import migrate
from oep_ai_tutor.search.pgvector_store import PgvectorStore
from oep_ai_tutor.search.pinecone_store import PineconeStore
from oep_ai_tutor.search.vector_store import VectorRecord


DIMENSION = 1024


def percentile(values: list[float], fraction: float) -> float:
    ordered = sorted(values)
    position = (len(ordered) - 1) * fraction
    lo, hi = math.floor(position), math.ceil(position)
    return ordered[lo] + (ordered[hi] - ordered[lo]) * (position - lo)


def source(connection: psycopg.Connection, course: UUID, lesson: UUID,
           space: str) -> tuple[UUID, UUID, UUID]:
    content, revision, chunk = uuid4(), uuid4(), uuid4()
    connection.execute(
        "INSERT INTO ai_tutor.ai_source_revisions "
        "(id, content_id, version_number, course_id, lesson_id, content_type, "
        "source_title, state, embedding_space_key) "
        "VALUES (%s, %s, 1, %s, %s, 'TEXT', 'Synthetic evaluation', 'READY', %s)",
        (revision, content, course, lesson, space),
    )
    connection.execute(
        "INSERT INTO ai_tutor.ai_source_chunks "
        "(id, source_revision_id, course_id, lesson_id, chunk_index, chunk_text, "
        "token_count, embedding_space_key, embedding_dimension) "
        "VALUES (%s, %s, %s, %s, 0, 'synthetic', 1, %s, %s)",
        (chunk, revision, course, lesson, space, DIMENSION),
    )
    return content, revision, chunk


def timed_query(store, *, course: UUID, lesson: UUID, space: str,
                vector: list[float]) -> tuple[list[UUID], float]:
    began = time.perf_counter()
    hits = store.query(course_id=course, lesson_ids=(lesson,),
                       space_key=space, vector=vector, limit=5)
    return [hit.chunk_id for hit in hits], (time.perf_counter() - began) * 1000


def run(queries: int, vectors_per_course: int) -> dict:
    if queries < 20 or vectors_per_course < 5:
        raise ValueError("Use at least 20 queries and 5 vectors per course")
    admin_dsn = os.environ["AI_TUTOR_TEST_DATABASE_URL"]
    host = os.environ["PINECONE_INDEX_HOST"]
    key = os.environ["PINECONE_API_KEY"]
    database_name = "oep_ai_store_eval_" + uuid4().hex
    namespace = "oep-m7-eval-" + uuid4().hex
    space = "synthetic:1024"
    headers = {"Api-Key": key, "X-Pinecone-Api-Version": "2025-04"}
    with psycopg.connect(admin_dsn, autocommit=True) as admin:
        admin.execute(sql.SQL("CREATE DATABASE {}").format(sql.Identifier(database_name)))
    dsn = make_conninfo(admin_dsn, dbname=database_name)
    try:
        migrate(dsn)
        course_a, course_b = uuid4(), uuid4()
        lesson_a, lesson_b, locked_lesson = uuid4(), uuid4(), uuid4()
        specs = [(course_a, lesson_a, vectors_per_course),
                 (course_b, lesson_b, vectors_per_course),
                 (course_a, locked_lesson, 2)]
        records = []
        allowed: dict[UUID, set[UUID]] = {course_a: set(), course_b: set()}
        first_content = first_revision = first_chunk = None
        with psycopg.connect(dsn) as connection:
            for course, lesson, count in specs:
                for index in range(count):
                    content, revision, chunk = source(connection, course, lesson, space)
                    angle = 0.025 + index * 0.07
                    vector = [math.cos(angle), math.sin(angle)] + [0.0] * (DIMENSION - 2)
                    records.append(VectorRecord(chunk, revision, course, lesson, space, vector))
                    if lesson != locked_lesson:
                        allowed[course].add(chunk)
                    if first_chunk is None:
                        first_content, first_revision, first_chunk = content, revision, chunk
        pg = PgvectorStore(dsn)
        with httpx.Client(timeout=30) as client:
            pinecone = PineconeStore(dsn, host=host, api_key=key,
                                    namespace=namespace, dimension=DIMENSION,
                                    client=client)
            if not pinecone.health():
                raise RuntimeError("Pinecone index is not healthy or dimension differs")
            for record in records:
                pg.upsert(record)
                pinecone.upsert(record)
            query_vector = [1.0] + [0.0] * (DIMENSION - 1)
            # Pinecone serverless is eventually consistent; wait for both course scopes.
            deadline = time.monotonic() + 90
            while True:
                a, _ = timed_query(pinecone, course=course_a, lesson=lesson_a,
                                   space=space, vector=query_vector)
                b, _ = timed_query(pinecone, course=course_b, lesson=lesson_b,
                                   space=space, vector=query_vector)
                if len(a) == len(b) == 5:
                    break
                if time.monotonic() >= deadline:
                    raise RuntimeError("Pinecone writes did not become query-visible in 90 s")
                time.sleep(1)
            pg_ms, pinecone_ms = [], []
            mismatches = leaks = 0
            for index in range(queries):
                course, lesson = ((course_a, lesson_a) if index % 2 == 0
                                  else (course_b, lesson_b))
                angle = (index % 25) * 0.025
                varied_query = ([math.cos(angle), math.sin(angle)] +
                                [0.0] * (DIMENSION - 2))
                expected, elapsed_pg = timed_query(pg, course=course, lesson=lesson,
                                                   space=space, vector=varied_query)
                observed, elapsed_pc = timed_query(pinecone, course=course, lesson=lesson,
                                                   space=space, vector=varied_query)
                pg_ms.append(elapsed_pg)
                pinecone_ms.append(elapsed_pc)
                mismatches += set(expected) != set(observed)
                leaks += any(chunk not in allowed[course] for chunk in observed)
            assert first_content and first_revision and first_chunk
            with psycopg.connect(dsn) as connection:
                connection.execute(
                    "INSERT INTO ai_tutor.ai_source_revisions "
                    "(id, content_id, version_number, course_id, lesson_id, "
                    "content_type, source_title, state, embedding_space_key) "
                    "VALUES (%s, %s, 2, %s, %s, 'TEXT', 'New pending revision', "
                    "'PENDING', %s)",
                    (uuid4(), first_content, course_a, lesson_a, space),
                )
            stale_excluded = all(first_chunk not in timed_query(store, course=course_a,
                lesson=lesson_a, space=space, vector=query_vector)[0]
                for store in (pg, pinecone))
            with psycopg.connect(dsn) as connection:
                connection.execute(
                    "INSERT INTO ai_tutor.ai_course_access "
                    "(course_id, course_version, active) VALUES (%s, 1, false)",
                    (course_b,),
                )
            archived_excluded = all(timed_query(store, course=course_b,
                lesson=lesson_b, space=space, vector=query_vector)[0] == []
                for store in (pg, pinecone))
            report = {
                "kind": "live_pinecone_vs_pgvector_synthetic",
                "queries": queries,
                "vectors_per_course": vectors_per_course,
                "top5_set_mismatches": mismatches,
                "cross_course_or_locked_lesson_leaks": leaks,
                "stale_revision_excluded": stale_excluded,
                "archived_course_excluded": archived_excluded,
                "pgvector_query_p50_ms": round(statistics.median(pg_ms), 2),
                "pgvector_query_p95_ms": round(percentile(pg_ms, 0.95), 2),
                "pinecone_query_p50_ms": round(statistics.median(pinecone_ms), 2),
                "pinecone_query_p95_ms": round(percentile(pinecone_ms, 0.95), 2),
                "scope": "One Windows host to AWS us-east-1; synthetic vectors; "
                         "actual adapters and PostgreSQL validation; no chat/provider latency",
            }
            if mismatches or leaks or not stale_excluded or not archived_excluded:
                raise AssertionError(json.dumps(report))
            return report
    finally:
        # Namespace is random and owned only by this run.
        with httpx.Client(timeout=30) as client:
            cleanup = client.post(host.rstrip("/") + "/vectors/delete",
                                  headers=headers,
                                  json={"namespace": namespace, "deleteAll": True})
            cleanup.raise_for_status()
        with psycopg.connect(admin_dsn, autocommit=True) as admin:
            admin.execute(sql.SQL("DROP DATABASE {} WITH (FORCE)").format(
                sql.Identifier(database_name)))


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--queries", type=int, default=100)
    parser.add_argument("--vectors-per-course", type=int, default=10)
    args = parser.parse_args()
    print(json.dumps(run(args.queries, args.vectors_per_course), indent=2))


if __name__ == "__main__":
    main()
