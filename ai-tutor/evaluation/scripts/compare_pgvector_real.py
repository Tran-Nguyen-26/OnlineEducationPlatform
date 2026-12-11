"""Compare exact/HNSW on cached Jina vectors in the disposable n1_benchmark DB."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
from hashlib import sha256
import json
from pathlib import Path
import sys
import time
from uuid import UUID, uuid5

import httpx
import psycopg
from psycopg.conninfo import conninfo_to_dict, make_conninfo
from pgvector import Vector
from pgvector.psycopg import register_vector

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT), str(ROOT / "src")]
from evaluation.scripts.run_evaluation import (
    embed, gold_match, load_corpus, make_chunks, setup_env, source_passages,
)
from oep_ai_tutor.search.pgvector_store import PgvectorStore
from oep_ai_tutor.search.embeddings import embedding_provider_from_env

SPACE = "evaluation-real-jina-v5-1024-3000-300"
NAMESPACE = UUID("fbe4140a-3dae-4e6e-adc1-c1830744eda8")


class TrackedHnswStore(PgvectorStore):
    def __init__(self, dsn, **kwargs):
        super().__init__(dsn, search_mode="hnsw", **kwargs)
        self.exact_fallbacks = 0

    def _query_exact(self, *args, **kwargs):
        self.exact_fallbacks += 1
        return super()._query_exact(*args, **kwargs)


def benchmark_dsn():
    settings = dict(line.split("=", 1) for line in
                    (ROOT / ".env.local").read_text(encoding="utf-8-sig").splitlines()
                    if "=" in line and not line.startswith("#"))
    params = conninfo_to_dict(settings["AI_TUTOR_DATABASE_URL"])
    if params.get("host") not in ("127.0.0.1", "localhost"):
        raise ValueError("Only local benchmark DB is allowed")
    params["dbname"] = "n1_benchmark"
    return make_conninfo(**params)


def corpus_and_vectors():
    setup_env()
    manifest = ROOT / "evaluation/corpus/manifest.json"
    _, documents = load_corpus(manifest)
    corpus = [(doc_id, doc.metadata["course_id"], source_passages(doc))
              for doc_id, doc in documents.items()]
    chunks = make_chunks(corpus, 3000, 300)
    with httpx.Client(timeout=45) as client:
        embedder = embedding_provider_from_env(client)
        vectors = embed(embedder, [chunk["text"] for chunk in chunks], "passage",
                        ROOT / "evaluation/results/retrieval/cache.sqlite3")
    return manifest, chunks, vectors


def ids(chunk, index):
    course = uuid5(NAMESPACE, "course:" + chunk["course_id"])
    lesson = uuid5(NAMESPACE, "lesson:" + chunk["document_id"])
    revision = uuid5(NAMESPACE, "revision:" + chunk["document_id"])
    content = uuid5(NAMESPACE, "content:" + chunk["document_id"])
    chunk_id = uuid5(NAMESPACE, f"chunk:{index}")
    return course, lesson, revision, content, chunk_id


def seed(dsn, chunks, vectors, corpus_sha256):
    marker = ROOT / "evaluation/results/retrieval/pgvector-real-seed.json"
    with psycopg.connect(dsn) as connection:
        if connection.info.dbname != "n1_benchmark":
            raise ValueError("Disposable benchmark database required")
        register_vector(connection)
        existing = connection.execute(
            "SELECT count(*) FROM ai_tutor.ai_source_chunks WHERE embedding_space_key=%s",
            (SPACE,)).fetchone()[0]
        if existing == len(chunks):
            if not marker.exists() or json.loads(marker.read_text(encoding="utf-8")) != {
                    "corpus_sha256": corpus_sha256, "chunk_count": len(chunks), "space": SPACE}:
                raise ValueError("Existing seed has no matching corpus fingerprint")
            return
        if existing:
            raise ValueError("Partial seed exists; investigate before resuming")
        seen = set()
        for index, chunk in enumerate(chunks):
            course, lesson, revision, content, chunk_id = ids(chunk, index)
            if revision not in seen:
                connection.execute(
                    "INSERT INTO ai_tutor.ai_source_revisions "
                    "(id,content_id,version_number,course_id,lesson_id,content_type,"
                    "source_title,state,embedding_space_key) "
                    "VALUES (%s,%s,1,%s,%s,'TEXT','Evaluation corpus','READY',%s)",
                    (revision, content, course, lesson, SPACE))
                seen.add(revision)
            connection.execute(
                "INSERT INTO ai_tutor.ai_source_chunks "
                "(id,source_revision_id,course_id,lesson_id,chunk_index,chunk_text,"
                "token_count,embedding_space_key,embedding_dimension,embedding) "
                "VALUES (%s,%s,%s,%s,%s,'Evaluation vector',1,%s,1024,%s)",
                (chunk_id, revision, course, lesson, index, SPACE, Vector(vectors[index].tolist())))
            if index and index % 1000 == 0:
                print(f"seeded {index}/{len(chunks)}", flush=True)
        connection.execute("ANALYZE ai_tutor.ai_source_chunks")
    marker.write_text(json.dumps({"corpus_sha256": corpus_sha256,
                                  "chunk_count": len(chunks), "space": SPACE}) + "\n",
                      encoding="utf-8")


def run(split, dsn, chunks, ef_search=100, candidate_factor=20):
    dataset = ROOT / f"evaluation/datasets/v1/{split}.jsonl"
    cases = [json.loads(line) for line in dataset.read_text(encoding="utf-8").splitlines()]
    with httpx.Client(timeout=45) as client:
        embedder = embedding_provider_from_env(client)
        vectors = embed(embedder, [case["question"] for case in cases], "query",
                        ROOT / "evaluation/results/retrieval/cache.sqlite3")
    mapping = {ids(chunk, index)[4]: index for index, chunk in enumerate(chunks)}
    course_lessons = {}
    for index, chunk in enumerate(chunks):
        course, lesson, *_ = ids(chunk, index)
        course_lessons.setdefault(chunk["course_id"], (course, set()))[1].add(lesson)
    stores = {"exact": PgvectorStore(dsn, search_mode="exact"),
              "hnsw": TrackedHnswStore(dsn, hnsw_ef_search=ef_search,
                                       hnsw_candidate_factor=candidate_factor)}
    outcomes = {mode: [] for mode in stores}
    for position, (case, vector) in enumerate(zip(cases, vectors)):
        course, lessons = course_lessons[case["course_id"]]
        for mode, store in stores.items():
            start = time.perf_counter()
            hits = store.query(course_id=course, lesson_ids=tuple(lessons),
                               space_key=SPACE, vector=vector.tolist(), limit=8)
            duration = (time.perf_counter() - start) * 1000
            order = [mapping[hit.chunk_id] for hit in hits]
            ranks = [next((rank for rank, index in enumerate(order, 1)
                           if gold_match(chunks[index], evidence)), None)
                     for evidence in case.get("reference_evidence", [])]
            outcomes[mode].append({"id": case["id"], "ms": round(duration, 3),
                                   "chunk_ids": [str(hit.chunk_id) for hit in hits],
                                   "gold_ranks": ranks})
        if position and position % 30 == 0:
            print(f"{split} {position}/{len(cases)}", flush=True)
    summaries = {}
    for mode, rows in outcomes.items():
        times = sorted(row["ms"] for row in rows)
        eligible = [row for case, row in zip(cases, rows) if case.get("reference_evidence") and
                    case["expected_behavior"] in ("answer_with_citations", "socratic_hint")]
        summaries[mode] = {"p50_ms": times[len(times) // 2],
                           "p95_ms": times[int((len(times) - 1) * .95)],
                           "hit_at_8": sum(any(rank for rank in row["gold_ranks"])
                                           for row in eligible),
                           "answerable": len(eligible),
                           "evidence_recall": round(sum(
                               sum(rank is not None for rank in row["gold_ranks"]) /
                               len(row["gold_ranks"]) for row in eligible) / len(eligible), 4),
                           "mrr": round(sum(1 / min(rank for rank in row["gold_ranks"] if rank)
                                            for row in eligible if any(row["gold_ranks"])) /
                                        len(eligible), 4)}
    exact, hnsw = outcomes["exact"], outcomes["hnsw"]
    summaries["overlap"] = {"identical_top_8": sum(a["chunk_ids"] == b["chunk_ids"]
                                                    for a, b in zip(exact, hnsw)),
                            "cases": len(cases),
                            "different_ids": [a["id"] for a, b in zip(exact, hnsw)
                                              if a["chunk_ids"] != b["chunk_ids"]]}
    summaries["hnsw_exact_fallbacks"] = stores["hnsw"].exact_fallbacks
    return {"created_at": datetime.now(timezone.utc).isoformat(), "split": split,
            "dataset_sha256": sha256(dataset.read_bytes()).hexdigest(),
            "chunk_count": len(chunks), "hnsw_ef_search": ef_search,
            "hnsw_candidate_factor": candidate_factor, "summary": summaries,
            "cases": {mode: [{"id": row["id"], "ms": row["ms"],
                              "gold_ranks": row["gold_ranks"]} for row in rows]
                      for mode, rows in outcomes.items()},
            "limits": "Local disposable DB; warm sequential queries and fixed corpus. "
                      "No concurrent mixed-course public load or index-build cost."}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--split", choices=("dev", "test"), required=True)
    parser.add_argument("--ef-search", type=int, default=100)
    parser.add_argument("--candidate-factor", type=int, default=20)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    dsn = benchmark_dsn()
    manifest, chunks, vectors = corpus_and_vectors()
    seed(dsn, chunks, vectors, sha256(manifest.read_bytes()).hexdigest())
    result = run(args.split, dsn, chunks, args.ef_search, args.candidate_factor)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(result["summary"], ensure_ascii=False), flush=True)


if __name__ == "__main__":
    main()
