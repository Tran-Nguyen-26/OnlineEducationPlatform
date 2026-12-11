"""Score local embedding vectors with the existing paired RAG retrieval metrics."""
from __future__ import annotations

import argparse
from hashlib import sha256
import json
from pathlib import Path
import sys

import numpy as np

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT), str(ROOT / "src")]
from evaluation.scripts.run_evaluation import metrics, ranked_cases


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--vectors", type=Path, required=True)
    parser.add_argument("--chunks", type=Path, required=True)
    parser.add_argument("--courses", nargs="+", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    courses = set(args.courses)
    chunks = [chunk for chunk in json.loads(args.chunks.read_text(encoding="utf-8"))
              if chunk["course_id"] in courses]
    cases = [json.loads(line) for line in
             (ROOT / "evaluation/datasets/v1/dev.jsonl").read_text(encoding="utf-8").splitlines()]
    cases = [case for case in cases if case["course_id"] in courses]
    timing = json.loads(args.vectors.with_suffix(".timing.json").read_text(encoding="utf-8"))
    if (timing["chunks_sha256"] != sha256(args.chunks.read_bytes()).hexdigest()
            or timing["dataset_sha256"] != sha256(
                (ROOT / "evaluation/datasets/v1/dev.jsonl").read_bytes()).hexdigest()
            or timing["courses"] != sorted(courses)):
        raise ValueError("Vector checkpoint inputs differ from scoring inputs")
    with np.load(args.vectors) as data:
        queries, passages = data["queries"], data["passages"]
    if queries.shape != (len(cases), 1024) or passages.shape != (len(chunks), 1024):
        raise ValueError("Vector and case order mismatch")
    ranked = ranked_cases(cases, chunks, queries, passages)
    report = {
        "timing": timing,
        "retrieval_no_gate": metrics(ranked, chunks, 8, 0),
        "retrieval_threshold_0_15": metrics(ranked, chunks, 8, .15),
        "cases": [{"id": row["id"], "gold_ranks": row["gold_ranks"],
                   "top_score": round(row["hits"][0][1], 6) if row["hits"] else None}
                  for row in ranked],
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(report["retrieval_no_gate"])


if __name__ == "__main__":
    main()
