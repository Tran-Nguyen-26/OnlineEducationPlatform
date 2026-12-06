"""Summarize recorded provider token usage and forecast volume without guessing prices."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
from statistics import mean, median


def summarize(rows: list[dict], *, questions_per_student: int,
              input_usd_per_million: float | None,
              output_usd_per_million: float | None) -> dict:
    measured = [row for row in rows if isinstance(row.get("input_tokens"), int)
                and isinstance(row.get("output_tokens"), int)]
    if not measured or any(row["input_tokens"] < 0 or row["output_tokens"] < 0
                               for row in measured):
        raise ValueError("No valid provider usage records")
    input_mean = mean(row["input_tokens"] for row in measured)
    output_mean = mean(row["output_tokens"] for row in measured)
    per_thousand = None
    if input_usd_per_million is not None and output_usd_per_million is not None:
        per_thousand = round((input_mean * input_usd_per_million +
                              output_mean * output_usd_per_million) / 1000, 4)
    return {
        "attempts": len(rows), "usage_samples": len(measured),
        "input_tokens_total": sum(row["input_tokens"] for row in measured),
        "output_tokens_total": sum(row["output_tokens"] for row in measured),
        "input_tokens_mean": round(input_mean, 1),
        "output_tokens_mean": round(output_mean, 1),
        "input_tokens_median": median(row["input_tokens"] for row in measured),
        "output_tokens_median": median(row["output_tokens"] for row in measured),
        "generation_usd_per_1000_questions": per_thousand,
        "forecast": [{
            "students": students,
            "questions": students * questions_per_student,
            "input_tokens": round(students * questions_per_student * input_mean),
            "output_tokens": round(students * questions_per_student * output_mean),
            "generation_usd": (round(students * questions_per_student *
                                     per_thousand / 1000, 2)
                               if per_thousand is not None else None),
        } for students in (100, 500, 1000)],
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--report", type=Path,
                        default=Path("evaluation/runs/strict-prompt-poc.json"))
    parser.add_argument("--questions-per-student", type=int, default=10)
    parser.add_argument("--input-usd-per-million", type=float)
    parser.add_argument("--output-usd-per-million", type=float)
    args = parser.parse_args()
    if args.questions_per_student < 0 or any(
        rate is not None and rate < 0 for rate in
        (args.input_usd_per_million, args.output_usd_per_million)
    ) or (args.input_usd_per_million is None) != (args.output_usd_per_million is None):
        parser.error("Questions and prices must be nonnegative; provide both token prices")
    report = json.loads(args.report.read_text(encoding="utf-8"))
    print(json.dumps(summarize(report["cases"],
                               questions_per_student=args.questions_per_student,
                               input_usd_per_million=args.input_usd_per_million,
                               output_usd_per_million=args.output_usd_per_million),
                     indent=2))


if __name__ == "__main__":
    main()
