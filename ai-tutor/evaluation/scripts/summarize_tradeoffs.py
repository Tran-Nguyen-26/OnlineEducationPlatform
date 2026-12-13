"""Summarize saved offline generation runs without exporting question or answer text."""
from __future__ import annotations

import argparse
from collections import Counter
from datetime import datetime, timezone
import json
from pathlib import Path


def percentile(values: list[float], rank: float) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    return round(ordered[round((len(ordered) - 1) * rank)], 3)


def summarize(path: Path, *, input_rate: float, output_rate: float) -> dict:
    rows = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]
    if not rows or len({row["id"] for row in rows}) != len(rows):
        raise ValueError(f"Empty or duplicate-case run: {path}")
    judged_path = path.with_name(path.stem + "-judge.jsonl")
    judged = ([json.loads(line) for line in judged_path.read_text(encoding="utf-8").splitlines()
               if line.strip()] if judged_path.exists() else [])
    applicable = [row for row in judged if row.get("applicable") and "error" not in row]
    input_tokens = sum(row.get("input_tokens") or 0 for row in rows)
    output_tokens = sum(row.get("output_tokens") or 0 for row in rows)
    latency = [row["latency_seconds"] for row in rows]
    total_cost = (input_tokens * input_rate + output_tokens * output_rate) / 1_000_000
    return {
        "run": path.name, "cases": len(rows),
        "status_match": sum(row["status"] == row["expected_status"] for row in rows),
        "status_counts": dict(sorted(Counter(row["status"] for row in rows).items())),
        "provider_errors": sum(row["status"] == "ERROR" for row in rows),
        "latency_p50_seconds": percentile(latency, .50),
        "latency_p95_seconds": percentile(latency, .95),
        "input_tokens": input_tokens, "output_tokens": output_tokens,
        "estimated_usd_per_1000": round(total_cost * 1000 / len(rows), 4),
        "judge_applicable": len(applicable),
        "judge_grounded": (sum(row["grounded"] for row in applicable)
                           if applicable else None),
        "judge_key_points_complete": (sum(row["key_points_complete"] for row in applicable)
                                      if applicable else None),
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--runs", nargs="+", type=Path, required=True)
    parser.add_argument("--input-rate", type=float, required=True,
                        help="USD per million input tokens")
    parser.add_argument("--output-rate", type=float, required=True,
                        help="USD per million output tokens")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.input_rate < 0 or args.output_rate < 0:
        raise ValueError("Token rates cannot be negative")
    result = {
        "created_at": datetime.now(timezone.utc).isoformat(),
        "price_assumption": "Public cache-miss token rates; excludes embeddings, infrastructure, retries and tax",
        "input_usd_per_million": args.input_rate,
        "output_usd_per_million": args.output_rate,
        "runs": [summarize(path, input_rate=args.input_rate,
                           output_rate=args.output_rate) for path in args.runs],
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"output": str(args.output), "runs": len(result["runs"])}, ensure_ascii=False))


if __name__ == "__main__":
    main()
