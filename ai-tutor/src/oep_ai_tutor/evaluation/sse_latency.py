"""Measure public SSE first-delta and completion time on reviewed local cases."""

from __future__ import annotations

import argparse
import json
import os
import time
from pathlib import Path
from uuid import UUID

from oep_ai_tutor.evaluation.sse_smoke import run


def percentile(values: list[float], fraction: float) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    position = (len(ordered) - 1) * fraction
    lower = int(position)
    upper = min(lower + 1, len(ordered) - 1)
    return round(ordered[lower] + (ordered[upper] - ordered[lower]) * (position - lower), 1)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cases", type=Path, default=Path("evaluation/poc_cases.jsonl"))
    parser.add_argument("--count", type=int, default=10)
    parser.add_argument("--pause", type=float, default=2.0)
    parser.add_argument("--output", type=Path,
                        default=Path("evaluation/runs/sse-latency.json"))
    args = parser.parse_args()
    if not 1 <= args.count <= 30 or args.pause < 0:
        parser.error("count must be 1..30 and pause nonnegative")
    cases = [json.loads(line) for line in args.cases.read_text(encoding="utf-8").splitlines()
             if line.strip()][:args.count]
    email = os.environ["AI_TUTOR_SMOKE_EMAIL"]
    password = os.environ["AI_TUTOR_SMOKE_PASSWORD"]
    samples = []
    for index, case in enumerate(cases):
        if index:
            time.sleep(args.pause)
        try:
            result = run(UUID(case["course_id"]), case["question"], email, password)
            samples.append({"id": case["id"],
                            "first_status": result["first_status"],
                            "terminal_event": result["terminal_event"],
                            "error_code": result["error_code"],
                            "answer_status": result["answer_status"],
                            "first_delta_ms": result["first_delta_ms"],
                            "completion_ms": result["completion_ms"],
                            "citation_count": result["citation_count"],
                            "replay_events": result["replay_events"]})
        except Exception as exc:
            samples.append({"id": case["id"], "error_type": type(exc).__name__})
    first = [item["first_delta_ms"] for item in samples
             if item.get("terminal_event") == "final" and item.get("first_delta_ms") is not None]
    complete = [item["completion_ms"] for item in samples
                if item.get("terminal_event") == "final" and item.get("completion_ms") is not None]
    report = {"cases": len(cases), "first_delta_samples": len(first),
              "completed_sse_samples": len(complete),
              "terminal_error_count": sum(item.get("terminal_event") == "error"
                                          for item in samples),
              "first_delta_p50_ms": percentile(first, 0.5),
              "first_delta_p95_ms": percentile(first, 0.95),
              "completion_p50_ms": percentile(complete, 0.5),
              "completion_p95_ms": percentile(complete, 0.95),
              "samples": samples}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n",
                           encoding="utf-8")
    print(json.dumps({key: value for key, value in report.items() if key != "samples"}))


if __name__ == "__main__":
    main()
