"""Encode a fixed course subset with a local embedding model for paired RAG evaluation.

Run with the dedicated CPU environment on E:, with HF_HOME on E:. This script
stores only vectors and timings; score_local_embedding_probe.py scores them with
the same production chunk and dev-case evaluator as the hosted models.
"""
from __future__ import annotations

import argparse
from hashlib import sha256
import json
from pathlib import Path
import time

import numpy as np
from sentence_transformers import SentenceTransformer

ROOT = Path(__file__).resolve().parents[2]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", required=True, choices=["BAAI/bge-m3", "Qwen/Qwen3-Embedding-0.6B"])
    parser.add_argument("--model-dir", type=Path, help="Local snapshot path when the Hub cache is incomplete")
    parser.add_argument("--chunks", type=Path, required=True)
    parser.add_argument("--courses", nargs="+", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    courses = set(args.courses)
    all_chunks = json.loads(args.chunks.read_text(encoding="utf-8"))
    all_cases = [json.loads(line) for line in
                 (ROOT / "evaluation/datasets/v1/dev.jsonl").read_text(encoding="utf-8").splitlines()]
    chunks = [chunk for chunk in all_chunks if chunk["course_id"] in courses]
    cases = [case for case in all_cases if case["course_id"] in courses]
    unique = list(dict.fromkeys(chunk["text"] for chunk in chunks))
    print(f"inputs: {len(chunks)} chunks, {len(unique)} unique, {len(cases)} cases", flush=True)
    start = time.perf_counter()
    model = SentenceTransformer(str(args.model_dir or args.model), device="cpu",
                                local_files_only=bool(args.model_dir))
    load_seconds = time.perf_counter() - start
    if model.get_sentence_embedding_dimension() != 1024:
        raise ValueError("This probe expects 1024-dimensional vectors")
    query_options = {"prompt_name": "query"} if args.model.startswith("Qwen/") else {}
    # Warm-up is excluded from latency measurements.
    model.encode([cases[0]["question"]], normalize_embeddings=True, **query_options)
    query_seconds = []
    query_vectors = []
    for case in cases:
        start = time.perf_counter()
        query_vectors.append(model.encode(case["question"], normalize_embeddings=True,
                                          **query_options))
        query_seconds.append(time.perf_counter() - start)
    passage_vectors = []
    start = time.perf_counter()
    for i in range(0, len(unique), 4):
        batch = model.encode(unique[i:i + 4], batch_size=4, normalize_embeddings=True)
        passage_vectors.extend(batch)
        if (i + 4) % 40 == 0 or i + 4 >= len(unique):
            print(f"passages: {min(i + 4, len(unique))}/{len(unique)}", flush=True)
    indexing_seconds = time.perf_counter() - start
    mapped = {text: i for i, text in enumerate(unique)}
    passage_matrix = np.stack(passage_vectors)[[mapped[chunk["text"]] for chunk in chunks]]
    args.output.parent.mkdir(parents=True, exist_ok=True)
    np.savez_compressed(args.output, queries=np.stack(query_vectors), passages=passage_matrix)
    summary = {
        "model": args.model, "courses": sorted(courses), "chunks": len(chunks),
        "unique_passages": len(unique), "cases": len(cases),
        "chunks_sha256": sha256(args.chunks.read_bytes()).hexdigest(),
        "dataset_sha256": sha256((ROOT / "evaluation/datasets/v1/dev.jsonl").read_bytes()).hexdigest(),
        "load_seconds": round(load_seconds, 3),
        "indexing_seconds": round(indexing_seconds, 3),
        "query_p50_seconds": round(float(np.percentile(query_seconds, 50)), 3),
        "query_p95_seconds": round(float(np.percentile(query_seconds, 95)), 3),
        "query_mean_seconds": round(float(np.mean(query_seconds)), 3),
        "dimension": 1024,
    }
    args.output.with_suffix(".timing.json").write_text(json.dumps(summary, indent=2) + "\n", encoding="utf-8")
    print(summary, flush=True)


if __name__ == "__main__":
    main()
