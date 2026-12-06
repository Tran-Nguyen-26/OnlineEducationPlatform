"""Summarize stored chat generation tokens without reading message text or identities."""

from __future__ import annotations

import argparse
import json
import math
import os

import psycopg


def summarize(rows: list[tuple], *, model: str | None = None,
              input_usd_per_million: float | None = None,
              output_usd_per_million: float | None = None) -> list[dict]:
    if (input_usd_per_million is None) != (output_usd_per_million is None):
        raise ValueError("Provide both token prices")
    if input_usd_per_million is not None and not model:
        raise ValueError("Select one exact model when supplying prices")
    if any(rate is not None and (not math.isfinite(rate) or rate < 0)
           for rate in (input_usd_per_million, output_usd_per_million)):
        raise ValueError("Token prices must be finite and nonnegative")
    result = []
    for name, turns, samples, input_total, output_total in rows:
        cost = None
        per_thousand = None
        if samples and input_usd_per_million is not None:
            raw_cost = ((input_total * input_usd_per_million +
                         output_total * output_usd_per_million) / 1_000_000)
            cost = round(raw_cost, 6)
            per_thousand = round(raw_cost * 1000 / samples, 4)
        result.append({
            "model": name,
            "assistant_turns": turns,
            "usage_samples": samples,
            "missing_usage": turns - samples,
            "input_tokens": input_total,
            "output_tokens": output_total,
            "generation_usd_for_samples": cost,
            "generation_usd_per_1000_sampled_questions": per_thousand,
        })
    return result


def collect(database_url: str, *, days: int = 30, model: str | None = None,
            input_usd_per_million: float | None = None,
            output_usd_per_million: float | None = None) -> dict:
    if not database_url or days < 1 or days > 3650:
        raise ValueError("A database URL and days from 1 to 3650 are required")
    summarize([], model=model, input_usd_per_million=input_usd_per_million,
              output_usd_per_million=output_usd_per_million)
    with psycopg.connect(database_url, connect_timeout=3) as connection:
        rows = connection.execute(
            "SELECT generation_model, count(*) AS turns, "
            "count(*) FILTER (WHERE input_tokens IS NOT NULL AND output_tokens IS NOT NULL) AS samples, "
            "COALESCE(sum(input_tokens) FILTER (WHERE output_tokens IS NOT NULL), 0) AS input_total, "
            "COALESCE(sum(output_tokens) FILTER (WHERE input_tokens IS NOT NULL), 0) AS output_total "
            "FROM ai_tutor.ai_messages WHERE role = 'ASSISTANT' "
            "AND created_at >= now() - make_interval(days => %s) "
            "AND (%s::text IS NULL OR generation_model = %s) "
            "GROUP BY generation_model ORDER BY generation_model NULLS LAST",
            (days, model, model),
        ).fetchall()
    return {"window_days": days, "model_filter": model,
            "models": summarize(rows, model=model,
                                input_usd_per_million=input_usd_per_million,
                                output_usd_per_million=output_usd_per_million)}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--days", type=int, default=30)
    parser.add_argument("--model")
    parser.add_argument("--input-usd-per-million", type=float)
    parser.add_argument("--output-usd-per-million", type=float)
    args = parser.parse_args()
    try:
        report = collect(os.environ.get("AI_TUTOR_DATABASE_URL", ""), days=args.days,
                         model=args.model,
                         input_usd_per_million=args.input_usd_per_million,
                         output_usd_per_million=args.output_usd_per_million)
    except ValueError as exc:
        parser.error(str(exc))
    print(json.dumps(report, sort_keys=True))


if __name__ == "__main__":
    main()
