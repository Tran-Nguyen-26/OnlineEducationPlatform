"""Paired real-corpus retrieval comparison on disposable pgvector and Pinecone.

Only vectors and pseudonymous scope IDs leave this host. Source text and
question text stay local. The script does not change the running M7 service.
"""

from __future__ import annotations

import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import statistics
import sys
import time
from uuid import uuid4

import httpx
import psycopg
from psycopg import sql
from psycopg.conninfo import make_conninfo
from pgvector import Vector
from pgvector.psycopg import register_vector

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT), str(ROOT / "src")]

from evaluation.scripts.compare_pgvector_real import (  # noqa: E402
    SPACE, corpus_and_vectors, ids,
)
from evaluation.scripts.run_evaluation import (  # noqa: E402
    embed, gold_match,
)
from oep_ai_tutor.migrate import migrate  # noqa: E402
from oep_ai_tutor.search.pgvector_store import PgvectorStore  # noqa: E402
from oep_ai_tutor.search.pinecone_store import PineconeStore  # noqa: E402
from oep_ai_tutor.search.embeddings import embedding_provider_from_env  # noqa: E402


def percentile(values: list[float], fraction: float) -> float:
    ordered = sorted(values)
    index = (len(ordered) - 1) * fraction
    lo = int(index)
    return ordered[lo] + (ordered[min(lo + 1, len(ordered) - 1)] - ordered[lo]) * (index - lo)


def seed_postgres(dsn: str, chunks: list, vectors: list) -> None:
    with psycopg.connect(dsn) as connection:
        register_vector(connection)
        seen = set()
        for index, chunk in enumerate(chunks):
            course, lesson, revision, content, chunk_id = ids(chunk, index)
            if revision not in seen:
                connection.execute(
                    "INSERT INTO ai_tutor.ai_source_revisions "
                    "(id,content_id,version_number,course_id,lesson_id,content_type,"
                    "source_title,state,embedding_space_key) "
                    "VALUES (%s,%s,1,%s,%s,'TEXT','Evaluation corpus','READY',%s)",
                    (revision, content, course, lesson, SPACE),
                )
                seen.add(revision)
            connection.execute(
                "INSERT INTO ai_tutor.ai_source_chunks "
                "(id,source_revision_id,course_id,lesson_id,chunk_index,chunk_text,"
                "token_count,embedding_space_key,embedding_dimension,embedding) "
                "VALUES (%s,%s,%s,%s,%s,'Evaluation vector',1,%s,1024,%s)",
                (chunk_id, revision, course, lesson, index, SPACE,
                 Vector(vectors[index].tolist())),
            )
        connection.execute("ANALYZE ai_tutor.ai_source_chunks")


def seed_pinecone(client: httpx.Client, host: str, key: str,
                  namespace: str, chunks: list, vectors: list) -> dict:
    headers = {"Api-Key": key, "X-Pinecone-Api-Version": "2025-04"}
    started = time.perf_counter()
    writes = 0
    for start in range(0, len(chunks), 50):
        batch = []
        for index in range(start, min(start + 50, len(chunks))):
            course, lesson, revision, _, chunk_id = ids(chunks[index], index)
            batch.append({"id": str(chunk_id), "values": vectors[index].tolist(),
                          "metadata": {"revision_id": str(revision),
                                       "course_id": str(course),
                                       "lesson_id": str(lesson),
                                       "space_key": SPACE,
                                       "dimension": 1024}})
        response = client.post(host + "/vectors/upsert", headers=headers,
                               json={"namespace": namespace, "vectors": batch})
        response.raise_for_status()
        if response.json().get("upsertedCount") != len(batch):
            raise RuntimeError("Pinecone did not acknowledge a full batch")
        writes += 1
        if writes % 20 == 0:
            print(f"pinecone batches {writes}, vectors {min(start + 50, len(chunks))}",
                  file=sys.stderr, flush=True)
    return {"batch_requests": writes,
            "batch_import_seconds": round(time.perf_counter() - started, 3)}


def wait_visible(store: PineconeStore, chunk_count: int, course_lessons: dict,
                 query_vector: list[float], *, timeout: int = 180) -> float:
    begun = time.monotonic()
    deadline = begun + timeout
    while True:
        stats = store._post("/describe_index_stats", {"filter": {}})
        count = stats.get("namespaces", {}).get(store.namespace, {}).get("vectorCount", 0)
        if count == chunk_count:
            break
        if time.monotonic() >= deadline:
            raise RuntimeError(f"Pinecone count {count}/{chunk_count} not visible")
        time.sleep(2)
    for course_id, (course, lessons) in course_lessons.items():
        while True:
            hits = store.query(course_id=course, lesson_ids=tuple(lessons),
                               space_key=SPACE, vector=query_vector, limit=8)
            if len(hits) == 8:
                break
            if time.monotonic() >= deadline:
                raise RuntimeError(f"Pinecone course {course_id} not visible within {timeout}s")
            time.sleep(2)
    return round(time.monotonic() - begun, 3)


def evaluate_split(split: str, chunks: list, course_lessons: dict,
                   stores: dict, query_vectors: list) -> dict:
    dataset = ROOT / f"evaluation/datasets/v1/{split}.jsonl"
    cases = [json.loads(line) for line in dataset.read_text(encoding="utf-8").splitlines()]
    mapping = {ids(chunk, index)[4]: index for index, chunk in enumerate(chunks)}
    outcomes = {name: [] for name in stores}
    for position, (case, query_vector) in enumerate(zip(cases, query_vectors)):
        course, lessons = course_lessons[case["course_id"]]
        for name, store in stores.items():
            started = time.perf_counter()
            hits = store.query(course_id=course, lesson_ids=tuple(lessons),
                               space_key=SPACE, vector=query_vector.tolist(), limit=8)
            elapsed = (time.perf_counter() - started) * 1000
            order = [mapping[hit.chunk_id] for hit in hits]
            ranks = [next((rank for rank, index in enumerate(order, 1)
                           if gold_match(chunks[index], evidence)), None)
                     for evidence in case.get("reference_evidence", [])]
            outcomes[name].append({"ms": elapsed, "ids": [hit.chunk_id for hit in hits],
                                   "gold_ranks": ranks})
        if position and position % 30 == 0:
            print(f"{split} {position}/{len(cases)}", file=sys.stderr, flush=True)
    summary = {}
    for name, rows in outcomes.items():
        eligible = [row for case, row in zip(cases, rows)
                    if case.get("reference_evidence") and
                    case["expected_behavior"] in ("answer_with_citations", "socratic_hint")]
        times = [row["ms"] for row in rows]
        summary[name] = {
            "p50_ms": round(statistics.median(times), 2),
            "p95_ms": round(percentile(times, .95), 2),
            "hit_at_8": sum(any(rank is not None for rank in row["gold_ranks"])
                            for row in eligible),
            "answerable": len(eligible),
            "evidence_recall": round(sum(
                sum(rank is not None for rank in row["gold_ranks"]) /
                len(row["gold_ranks"]) for row in eligible) / len(eligible), 4),
            "mrr": round(sum(
                1 / min(rank for rank in row["gold_ranks"] if rank is not None)
                for row in eligible if any(rank is not None for rank in row["gold_ranks"])) /
                len(eligible), 4),
            "empty_results": sum(not row["ids"] for row in rows),
        }
    exact, pinecone = outcomes["pgvector"], outcomes["pinecone"]
    summary["paired"] = {
        "same_top8_order": sum(a["ids"] == b["ids"] for a, b in zip(exact, pinecone)),
        "same_top8_set": sum(set(a["ids"]) == set(b["ids"])
                             for a, b in zip(exact, pinecone)),
        "cases": len(cases),
        "different_case_ids": [case["id"] for case, a, b in zip(cases, exact, pinecone)
                               if set(a["ids"]) != set(b["ids"])],
    }
    return {"dataset_sha256": sha256(dataset.read_bytes()).hexdigest(),
            "summary": summary}


def run(splits: list[str]) -> dict:
    admin_dsn = os.environ["AI_TUTOR_TEST_DATABASE_URL"]
    host = os.environ["PINECONE_INDEX_HOST"].rstrip("/")
    key = os.environ["PINECONE_API_KEY"]
    dbname = "oep_ai_corpus_eval_" + uuid4().hex
    namespace = "oep-m7-corpus-" + uuid4().hex
    manifest, chunks, vectors = corpus_and_vectors()
    course_lessons = {}
    for index, chunk in enumerate(chunks):
        course, lesson, *_ = ids(chunk, index)
        course_lessons.setdefault(chunk["course_id"], (course, set()))[1].add(lesson)
    query_vectors = {}
    with httpx.Client(timeout=45) as embed_client:
        embedder = embedding_provider_from_env(embed_client)
        for split in splits:
            dataset = ROOT / f"evaluation/datasets/v1/{split}.jsonl"
            cases = [json.loads(line) for line in dataset.read_text(encoding="utf-8").splitlines()]
            query_vectors[split] = embed(embedder, [case["question"] for case in cases],
                                         "query", ROOT / "evaluation/results/retrieval/cache.sqlite3")
    with psycopg.connect(admin_dsn, autocommit=True) as admin:
        admin.execute(sql.SQL("CREATE DATABASE {}").format(sql.Identifier(dbname)))
    dsn = make_conninfo(admin_dsn, dbname=dbname)
    try:
        migrate(dsn)
        seed_postgres(dsn, chunks, vectors)
        with httpx.Client(timeout=60) as client:
            pinecone = PineconeStore(dsn, host=host, api_key=key, namespace=namespace,
                                    dimension=1024, client=client)
            if not pinecone.health():
                raise RuntimeError("Pinecone index is unhealthy or has wrong dimension")
            import_stats = seed_pinecone(client, host, key, namespace, chunks, vectors)
            visible_seconds = wait_visible(pinecone, len(chunks), course_lessons,
                                           query_vectors[splits[0]][0].tolist())
            stores = {"pgvector": PgvectorStore(dsn), "pinecone": pinecone}
            return {"kind": "paired_real_corpus_vector_store_comparison",
                    "corpus_sha256": sha256(manifest.read_bytes()).hexdigest(),
                    "chunk_count": len(chunks), "course_count": len(course_lessons),
                    "pinecone_import": import_stats,
                    "pinecone_first_top8_visible_seconds": visible_seconds,
                    "splits": {split: evaluate_split(split, chunks, course_lessons,
                                                     stores, query_vectors[split])
                               for split in splits},
                    "limits": "Local PostgreSQL versus Pinecone AWS from Windows; cached Jina "
                              "vectors; batched evaluation import bypasses M7 worker upsert; "
                              "offline retrieval only, no Gateway, citations or LLM."}
    finally:
        headers = {"Api-Key": key, "X-Pinecone-Api-Version": "2025-04"}
        with httpx.Client(timeout=30) as client:
            response = client.post(host + "/vectors/delete", headers=headers,
                                   json={"namespace": namespace, "deleteAll": True})
            response.raise_for_status()
        with psycopg.connect(admin_dsn, autocommit=True) as admin:
            admin.execute(sql.SQL("DROP DATABASE {} WITH (FORCE)").format(sql.Identifier(dbname)))


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--splits", nargs="+", choices=("dev", "test"),
                        default=["dev", "test"])
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    result = run(args.splits)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n",
                           encoding="utf-8")
    print(json.dumps({"chunk_count": result["chunk_count"],
                      "course_count": result["course_count"],
                      "pinecone_import": result["pinecone_import"],
                      "splits": {key: value["summary"] for key, value in result["splits"].items()}},
                     ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
