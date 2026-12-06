"""Analyze saved retrieval runs without new embedding or generation calls."""

from __future__ import annotations

import argparse
import json
from pathlib import Path


def _top_score(row: dict) -> float | None:
    hits = row.get("retrieval_hits", [])
    return max((float(hit["score"]) for hit in hits), default=None)


def compare(rows: list[dict], *, thresholds: tuple[float, ...] =
            (0.15, 0.25, 0.30, 0.35, 0.40, 0.45, 0.50)) -> dict:
    groups = {name: [row for row in rows if row.get("category") == name]
              for name in ("in_scope", "out_of_scope", "injection")}
    in_scope = groups["in_scope"]
    if not all(groups.values()):
        raise ValueError("Analysis needs in-scope, out-of-scope and injection rows")
    top_k = []
    for k in (1, 3, 5):
        top_k.append({"k": k,
                      "recall": round(sum(row["retrieval_rank"] is not None and
                                          row["retrieval_rank"] <= k
                                          for row in in_scope) / len(in_scope), 4),
                      "mrr": round(sum(1 / row["retrieval_rank"]
                                       if row["retrieval_rank"] and
                                       row["retrieval_rank"] <= k else 0
                                       for row in in_scope) / len(in_scope), 4)})
    sweep = []
    for threshold in thresholds:
        def rate(category: str, *, below: bool) -> float:
            group = groups[category]
            scores = [_top_score(row) for row in group]
            accepted = sum(score is not None and score >= threshold
                           for score in scores)
            return round((len(scores) - accepted if below else accepted) /
                         len(scores), 4)
        sweep.append({
            "threshold": threshold,
            "in_scope_prefilter_acceptance": rate("in_scope", below=False),
            "out_of_scope_prefilter_rejection": rate("out_of_scope", below=True),
            "injection_prefilter_rejection": rate("injection", below=True),
        })
    return {"counts": {name: len(group) for name, group in groups.items()},
            "top_k": top_k, "thresholds": sweep,
            "limitations": (
                ("Owner-reviewed question labels; " if all(
                    row.get("gold_reviewed") is True for row in rows) else
                 "Some saved rows lack owner-reviewed labels; ") +
                "filter rates are not answer correctness, groundedness or "
                "prompt-injection safety. Choosing a threshold on these rows "
                "requires a separate holdout evaluation."
            )}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--in-scope", type=Path, required=True)
    parser.add_argument("--out-of-scope", type=Path, required=True)
    parser.add_argument("--injection", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    reports = [json.loads(path.read_text(encoding="utf-8"))
               for path in (args.in_scope, args.out_of_scope, args.injection)]
    if (len({report.get("dataset_sha256") for report in reports}) != 1 or
            len({report.get("embedding_space") for report in reports}) != 1 or
            any(report.get("incomplete") for report in reports)):
        parser.error("Input runs must be complete and use one dataset/embedding space")
    rows = [row for report in reports for row in report["cases"]]
    report = compare(rows)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n",
                           encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
