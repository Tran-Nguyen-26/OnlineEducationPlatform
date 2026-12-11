"""Benchmark the production pgvector query on disposable synthetic M7 data.

Set AI_TUTOR_TEST_DATABASE_URL to a fresh database named n1_benchmark. The
runner migrates and seeds that database, then times PgvectorStore.query. It
refuses an existing populated M7 database and never calls a model provider.
"""

from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import time
from uuid import uuid4

import psycopg

from oep_ai_tutor.evaluation.core import percentile
from oep_ai_tutor.migrate import migrate
from oep_ai_tutor.search.pgvector_store import PgvectorStore


SPACE = "n1-scale-synthetic-1024"
QUERY_VECTOR = [1.0, 0.5, 0.25] + [0.0] * 1021


def _check_target(connection: psycopg.Connection) -> None:
    if connection.info.dbname != "n1_benchmark":
        raise ValueError("Scale benchmark requires a database named n1_benchmark")
    if connection.info.host not in ("127.0.0.1", "localhost", "::1"):
        raise ValueError("Scale benchmark requires a local PostgreSQL host")


def _require_disposable(dsn: str) -> None:
    with psycopg.connect(dsn) as connection:
        _check_target(connection)
        existing = connection.execute(
            "SELECT to_regclass('ai_tutor.ai_source_chunks')"
        ).fetchone()[0]
        if existing is not None:
            for table in ("ai_source_revisions", "ai_source_chunks",
                          "ai_index_jobs", "ai_conversations"):
                count = connection.execute(
                    f"SELECT count(*) FROM ai_tutor.{table}"
                ).fetchone()[0]
                if count:
                    raise ValueError("Scale benchmark requires an empty M7 database")


def _seed(dsn: str, count: int):
    if count < 5:
        raise ValueError("Seed at least five synthetic chunks")
    course_id, lesson_id, revision_id, content_id = (uuid4() for _ in range(4))
    with psycopg.connect(dsn) as connection:
        connection.execute(
            "INSERT INTO ai_tutor.ai_source_revisions "
            "(id, content_id, version_number, course_id, lesson_id, "
            "content_type, source_title, state, embedding_space_key) "
            "VALUES (%s, %s, 1, %s, %s, 'TEXT', 'Synthetic N1 scale data', "
            "'READY', %s)",
            (revision_id, content_id, course_id, lesson_id, SPACE),
        )
        connection.execute(
            "INSERT INTO ai_tutor.ai_source_chunks "
            "(id, source_revision_id, course_id, lesson_id, chunk_index, "
            "chunk_text, token_count, embedding_space_key, "
            "embedding_dimension, embedding) "
            "SELECT gen_random_uuid(), %s, %s, %s, series.n - 1, "
            "'Synthetic retrieval passage ' || series.n, 4, %s, 1024, "
            "(ARRAY[(series.n %% 997)::real / 997, "
            "((series.n * 17) %% 991)::real / 991, 1::real] "
            "|| array_fill(0::real, ARRAY[1021]))::vector "
            "FROM generate_series(1, %s) AS series(n)",
            (revision_id, course_id, lesson_id, SPACE, count),
        )
        connection.execute("ANALYZE ai_tutor.ai_source_revisions")
        connection.execute("ANALYZE ai_tutor.ai_source_chunks")
    return course_id, lesson_id


def _measure(store: PgvectorStore, course_id, lesson_id) -> float:
    start = time.perf_counter()
    hits = store.query(course_id=course_id, lesson_ids=(lesson_id,),
                       space_key=SPACE, vector=QUERY_VECTOR, limit=5)
    elapsed = (time.perf_counter() - start) * 1000
    if len(hits) != 5:
        raise RuntimeError("Expected five scoped vector matches")
    return elapsed


def _stats(samples: list[float]) -> dict:
    return {"count": len(samples), "p50_ms": round(percentile(samples, .5), 3),
            "p95_ms": round(percentile(samples, .95), 3),
            "max_ms": round(max(samples), 3)}


def run(*, dsn: str, chunks: int, warmups: int, samples: int,
        clients: int, queries_per_client: int) -> dict:
    if min(warmups, samples, clients, queries_per_client) < 1:
        raise ValueError("Warmups, samples, clients and queries per client must be positive")
    _require_disposable(dsn)
    migrate(dsn)
    course_id, lesson_id = _seed(dsn, chunks)
    store = PgvectorStore(dsn)
    if store.query(course_id=uuid4(), lesson_ids=(lesson_id,),
                   space_key=SPACE, vector=QUERY_VECTOR, limit=5):
        raise RuntimeError("Foreign course must not return synthetic vectors")
    for _ in range(warmups):
        _measure(store, course_id, lesson_id)
    sequential = [_measure(store, course_id, lesson_id) for _ in range(samples)]
    start = time.perf_counter()
    with ThreadPoolExecutor(max_workers=clients) as pool:
        concurrent = list(pool.map(
            lambda _: _measure(store, course_id, lesson_id),
            range(clients * queries_per_client),
        ))
    wall_seconds = time.perf_counter() - start
    with psycopg.connect(dsn) as connection:
        server_version = connection.execute("SHOW server_version").fetchone()[0]
        actual = connection.execute(
            "SELECT count(*) FROM ai_tutor.ai_source_chunks "
            "WHERE course_id = %s AND embedding IS NOT NULL", (course_id,)
        ).fetchone()[0]
    if actual != chunks:
        raise RuntimeError("Seeded chunk count changed during benchmark")
    return {"run_at_utc": datetime.now(timezone.utc).isoformat(),
            "database": "n1_benchmark", "server_version": server_version,
            "store": "PgvectorStore.query", "embedding_dimension": 1024,
            "synthetic_chunks": actual, "warmups": warmups,
            "sequential": _stats(sequential), "concurrent_clients": clients,
            "concurrent_queries_per_client": queries_per_client,
            "concurrent": _stats(concurrent),
            "concurrent_wall_seconds": round(wall_seconds, 3),
            "limits": "Synthetic vectors; query plus new DB connection per call. "
                      "No query embedding, generation, HTTP or 20-client chat flow."}


def compare_existing(*, dsn: str, warmups: int, samples: int,
                     clients: int, queries_per_client: int,
                     hnsw_ef_search: int = 100,
                     hnsw_candidate_factor: int = 20) -> dict:
    """Compare exact and opt-in HNSW on the preserved synthetic seed, read-only."""
    if min(warmups, samples, clients, queries_per_client) < 1:
        raise ValueError("Warmups, samples, clients and queries per client must be positive")
    with psycopg.connect(dsn) as connection:
        _check_target(connection)
        rows = connection.execute(
            "SELECT revision.course_id, revision.lesson_id, count(*) "
            "FROM ai_tutor.ai_source_chunks AS chunk "
            "JOIN ai_tutor.ai_source_revisions AS revision "
            "ON revision.id = chunk.source_revision_id "
            "WHERE chunk.embedding_space_key = %s AND chunk.embedding IS NOT NULL "
            "AND revision.state = 'READY' "
            "GROUP BY revision.course_id, revision.lesson_id", (SPACE,)
        ).fetchall()
    if len(rows) != 1 or rows[0][2] != 20_000:
        raise ValueError("Comparison requires the preserved 20,000-chunk seed")
    course_id, lesson_id, _ = rows[0]
    exact = PgvectorStore(dsn, search_mode="exact")
    hnsw = PgvectorStore(dsn, search_mode="hnsw", hnsw_ef_search=hnsw_ef_search,
                         hnsw_candidate_factor=hnsw_candidate_factor)
    overlap = []
    for index in range(12):
        query = [1.0, (index + 1) / 13, (12 - index) / 19] + [0.0] * 1021
        left = exact.query(course_id=course_id, lesson_ids=(lesson_id,),
                           space_key=SPACE, vector=query, limit=5)
        right = hnsw.query(course_id=course_id, lesson_ids=(lesson_id,),
                           space_key=SPACE, vector=query, limit=5)
        overlap.append(len({hit.chunk_id for hit in left} &
                           {hit.chunk_id for hit in right}))
    for _ in range(warmups):
        _measure(hnsw, course_id, lesson_id)
    sequential = [_measure(hnsw, course_id, lesson_id) for _ in range(samples)]
    start = time.perf_counter()
    with ThreadPoolExecutor(max_workers=clients) as pool:
        concurrent = list(pool.map(
            lambda _: _measure(hnsw, course_id, lesson_id),
            range(clients * queries_per_client),
        ))
    return {"run_at_utc": datetime.now(timezone.utc).isoformat(),
            "database": "n1_benchmark", "store": "PgvectorStore.query",
            "search_mode": "hnsw", "synthetic_chunks": 20_000,
            "hnsw_ef_search": hnsw_ef_search,
            "hnsw_candidate_factor": hnsw_candidate_factor,
            "embedding_dimension": 1024, "warmups": warmups,
            "top5_overlap_with_exact": overlap,
            "sequential": _stats(sequential), "concurrent_clients": clients,
            "concurrent_queries_per_client": queries_per_client,
            "concurrent": _stats(concurrent),
            "concurrent_wall_seconds": round(time.perf_counter() - start, 3),
            "limits": "Read-only comparison on one synthetic course. Approximate "
                      "ranking, no independent or multi-course quality holdout."}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--chunks", type=int, default=20_000)
    parser.add_argument("--warmups", type=int, default=5)
    parser.add_argument("--samples", type=int, default=30)
    parser.add_argument("--clients", type=int, default=20)
    parser.add_argument("--queries-per-client", type=int, default=2)
    parser.add_argument("--compare-existing", action="store_true",
                        help="Read-only exact/HNSW comparison on the preserved seed")
    parser.add_argument("--hnsw-ef-search", type=int, default=100)
    parser.add_argument("--hnsw-candidate-factor", type=int, default=20)
    args = parser.parse_args()
    dsn = os.environ.get("AI_TUTOR_TEST_DATABASE_URL", "")
    if not dsn:
        parser.error("AI_TUTOR_TEST_DATABASE_URL is required")
    report = (compare_existing(dsn=dsn, warmups=args.warmups,
                               samples=args.samples, clients=args.clients,
                               queries_per_client=args.queries_per_client,
                               hnsw_ef_search=args.hnsw_ef_search,
                               hnsw_candidate_factor=args.hnsw_candidate_factor)
              if args.compare_existing else
              run(dsn=dsn, chunks=args.chunks, warmups=args.warmups,
                  samples=args.samples, clients=args.clients,
                  queries_per_client=args.queries_per_client))
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
