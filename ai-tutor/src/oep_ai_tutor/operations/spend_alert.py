"""Content-free generation spend check for a scheduler or alerting job."""

from __future__ import annotations

import argparse
import json
import math
import os

from oep_ai_tutor.operations.usage import collect


def check_spend(report: dict, *, budget_usd: float,
                minimum_coverage: float = 0.9) -> dict:
    if not math.isfinite(budget_usd) or budget_usd <= 0:
        raise ValueError("Budget must be a positive finite USD amount")
    if not math.isfinite(minimum_coverage) or not 0 < minimum_coverage <= 1:
        raise ValueError("Minimum coverage must be in (0, 1]")
    models = report["models"]
    turns = sum(row["assistant_turns"] for row in models)
    samples = sum(row["usage_samples"] for row in models)
    coverage = samples / turns if turns else 1.0
    if turns and coverage < minimum_coverage:
        status = "INSUFFICIENT_USAGE"
    else:
        status = "OVER_BUDGET" if sum(
            row["generation_usd_for_samples"] or 0 for row in models
        ) > budget_usd else "WITHIN_BUDGET"
    return {
        "status": status,
        "window_days": report["window_days"],
        "model": report["model_filter"],
        "assistant_turns": turns,
        "usage_samples": samples,
        "usage_coverage": round(coverage, 4),
        "sampled_generation_usd": round(sum(
            row["generation_usd_for_samples"] or 0 for row in models), 6),
        "budget_usd": budget_usd,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", required=True)
    parser.add_argument("--days", type=int, default=1)
    parser.add_argument("--input-usd-per-million", type=float, required=True)
    parser.add_argument("--output-usd-per-million", type=float, required=True)
    parser.add_argument("--budget-usd", type=float, required=True)
    parser.add_argument("--minimum-coverage", type=float, default=0.9)
    args = parser.parse_args()
    try:
        report = collect(
            os.environ.get("AI_TUTOR_DATABASE_URL", ""), days=args.days,
            model=args.model, input_usd_per_million=args.input_usd_per_million,
            output_usd_per_million=args.output_usd_per_million)
        alert = check_spend(report, budget_usd=args.budget_usd,
                            minimum_coverage=args.minimum_coverage)
    except ValueError as exc:
        parser.error(str(exc))
    print(json.dumps(alert, sort_keys=True))
    return {"WITHIN_BUDGET": 0, "OVER_BUDGET": 2,
            "INSUFFICIENT_USAGE": 3}[alert["status"]]


if __name__ == "__main__":
    raise SystemExit(main())
