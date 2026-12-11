"""Paired Jina/Gemini retrieval diagnostic on the frozen development corpus.

Uses the production parser/chunks and exact per-course cosine ranking. Gemini
batchEmbedContents is used only by this evaluator; production Gemini indexing
still uses its own adapter. Vectors and case-level results stay in ignored files.
"""
from __future__ import annotations

import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import sqlite3
import sys
import time

import httpx
import numpy as np

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT), str(ROOT / "src")]

from evaluation.scripts.run_evaluation import (
    embed, load_corpus, make_chunks, metrics, ranked_cases, setup_env, source_passages,
)
from oep_ai_tutor.search.embeddings import JinaEmbeddingProvider

MODEL = "gemini-embedding-001"
DIMENSION = 1024


def gemini_vectors(client: httpx.Client, texts: list[str], task: str, cache: Path) -> np.ndarray:
    cache.parent.mkdir(parents=True, exist_ok=True)
    keys = [sha256(json.dumps(["GeminiEmbeddingProvider", MODEL, DIMENSION, task, text],
                               ensure_ascii=False).encode()).hexdigest() for text in texts]
    unique = dict(zip(keys, texts))
    with sqlite3.connect(cache) as db:
        db.execute("CREATE TABLE IF NOT EXISTS vectors (key TEXT PRIMARY KEY, vector BLOB NOT NULL)")
        known = {}
        for key in unique:
            saved = db.execute("SELECT vector FROM vectors WHERE key=?", (key,)).fetchone()
            if saved:
                vector = np.frombuffer(saved[0], dtype=np.float32)
                if vector.shape != (DIMENSION,) or not np.isfinite(vector).all():
                    raise ValueError("Invalid cached Gemini vector")
                known[key] = vector
        pending = [(key, text) for key, text in unique.items() if key not in known]
        # Large batches exhaust the per-request token quota for long course chunks.
        for start in range(0, len(pending), 32):
            batch = pending[start:start + 32]
            body = {"requests": [
                {"model": f"models/{MODEL}", "content": {"parts": [{"text": text}]},
                 "taskType": "RETRIEVAL_QUERY" if task == "query" else "RETRIEVAL_DOCUMENT",
                 "outputDimensionality": DIMENSION}
                for _, text in batch]}
            for attempt in range(5):
                response = client.post(
                    f"https://generativelanguage.googleapis.com/v1beta/models/{MODEL}:batchEmbedContents",
                    json=body, headers={"x-goog-api-key": os.environ["GEMINI_API_KEY"]})
                if response.status_code == 200:
                    break
                if response.status_code == 429:
                    error = response.json().get("error", {})
                    reasons = [(item.get("reason"),
                                [(violation.get("quotaMetric"), violation.get("quotaId"))
                                 for violation in item.get("violations", [])],
                                item.get("retryDelay"))
                               for item in error.get("details", [])]
                    print(f"{task}: quota status={error.get('status')} details={reasons}", flush=True)
                    if any("PerDay" in str(quota_id) for _, violations, _ in reasons
                           for _, quota_id in violations):
                        raise RuntimeError("Gemini daily embedding quota exhausted; checkpoint saved")
                if response.status_code not in (429, 500, 503) or attempt == 4:
                    raise RuntimeError(f"Gemini batch HTTP {response.status_code}")
                delay = min(60, 5 * 2 ** attempt)
                print(f"{task}: Gemini HTTP {response.status_code}; retry in {delay}s", flush=True)
                time.sleep(delay)
            items = response.json().get("embeddings")
            if not isinstance(items, list) or len(items) != len(batch):
                raise ValueError("Invalid Gemini batch count")
            for (key, _), item in zip(batch, items, strict=True):
                vector = np.asarray(item.get("values"), dtype=np.float32)
                if vector.shape != (DIMENSION,) or not np.isfinite(vector).all():
                    raise ValueError("Invalid Gemini embedding")
                db.execute("INSERT INTO vectors VALUES (?, ?)", (key, vector.tobytes()))
                known[key] = vector
            db.commit()
            print(f"{task}: {len(known)}/{len(unique)} Gemini vectors", flush=True)
    return np.stack([known[key] for key in keys])


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--courses", nargs="+", help="Restrict ranking to complete named courses")
    args = parser.parse_args()
    setup_env()
    manifest = ROOT / "evaluation/corpus/manifest.json"
    dataset = ROOT / "evaluation/datasets/v1/dev.jsonl"
    _, source_documents = load_corpus(manifest)
    corpus = [(doc_id, doc.metadata["course_id"], source_passages(doc))
              for doc_id, doc in source_documents.items()]
    chunks = make_chunks(corpus, 3000, 300)
    cases = [json.loads(line) for line in dataset.read_text(encoding="utf-8").splitlines()]
    if args.courses:
        courses = set(args.courses)
        chunks = [chunk for chunk in chunks if chunk["course_id"] in courses]
        cases = [case for case in cases if case["course_id"] in courses]
    cache = ROOT / "evaluation/results/retrieval/cache.sqlite3"
    report = {"corpus_sha256": sha256(manifest.read_bytes()).hexdigest(),
              "dataset_sha256": sha256(dataset.read_bytes()).hexdigest(),
              "chunk_size": 3000, "overlap": 300, "top_k": 8,
              "dimensions": DIMENSION, "chunk_count": len(chunks), "case_count": len(cases),
              "split": "dev", "courses": args.courses or "all", "models": {}}
    with httpx.Client(timeout=120) as client:
        jina = JinaEmbeddingProvider("jina-embeddings-v5-text-small", DIMENSION,
                                     os.environ["JINA_API_KEY"], client)
        for name in ("jina", "gemini"):
            started = time.perf_counter()
            if name == "jina":
                queries = embed(jina, [case["question"] for case in cases], "query", cache)
                passages = embed(jina, [chunk["text"] for chunk in chunks], "passage", cache)
            else:
                queries = gemini_vectors(client, [case["question"] for case in cases], "query", cache)
                passages = gemini_vectors(client, [chunk["text"] for chunk in chunks], "passage", cache)
            ranked = ranked_cases(cases, chunks, queries, passages)
            report["models"][name] = {
                "model": jina.model if name == "jina" else MODEL,
                "cache_aware_run_wall_seconds": round(time.perf_counter() - started, 3),
                "retrieval_no_gate": metrics(ranked, chunks, 8, 0),
                "retrieval_threshold_0_15": metrics(ranked, chunks, 8, .15),
                "cases": [{"id": row["id"], "gold_ranks": row["gold_ranks"],
                           "top_score": round(row["hits"][0][1], 6) if row["hits"] else None}
                          for row in ranked],
            }
            args.output.parent.mkdir(parents=True, exist_ok=True)
            args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n",
                                   encoding="utf-8")
            print(f"{name}: {report['models'][name]['retrieval_no_gate']}", flush=True)


if __name__ == "__main__":
    main()
