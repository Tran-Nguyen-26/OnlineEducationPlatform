"""Summarize paired provider diagnostics using published peak cache-miss prices."""
from __future__ import annotations

import argparse
import json
from pathlib import Path
from statistics import median


PRICES = {
    "deepseek": (0.30, 1.20),
    "groq": (0.33, 0.71),
}


def rows(path: Path) -> dict[str, dict]:
    items = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]
    result = {item["id"]: item for item in items}
    if len(result) != len(items):
        raise ValueError(f"Duplicate case ID in {path}")
    return result


def percentile(values: list[float], fraction: float) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    index = (len(ordered) - 1) * fraction
    low, high = int(index), min(int(index) + 1, len(ordered) - 1)
    return round(ordered[low] + (ordered[high] - ordered[low]) * (index - low), 3)


def summarize(name: str, run: dict[str, dict], judged: dict[str, dict]) -> dict:
    if not set(judged).issubset(run):
        raise ValueError(f"Judge IDs differ for {name}")
    good_judges = [row for row in judged.values() if row.get("applicable") and "error" not in row]
    input_tokens = sum(row.get("input_tokens") or 0 for row in run.values())
    output_tokens = sum(row.get("output_tokens") or 0 for row in run.values())
    input_price, output_price = PRICES[name]
    cost = input_tokens * input_price / 1_000_000 + output_tokens * output_price / 1_000_000
    latencies = [row["latency_seconds"] for row in run.values() if row["status"] != "ERROR"]
    return {
        "cases": len(run),
        "status_matches": sum(row["status"] == row["expected_status"] for row in run.values()),
        "answered": sum(row["status"] == "ANSWERED" for row in run.values()),
        "errors": sum(row["status"] == "ERROR" for row in run.values()),
        "error_types": sorted({str(row.get("error")) for row in run.values() if row["status"] == "ERROR"}),
        "judge_applicable": len(good_judges),
        "judge_errors": sum(bool(row.get("error")) for row in judged.values()),
        "grounded": sum(row["grounded"] for row in good_judges),
        "complete": sum(row["key_points_complete"] for row in good_judges),
        "socratic": sum(row["socratic_compliant"] for row in good_judges),
        "input_tokens": input_tokens,
        "output_tokens": output_tokens,
        "latency_p50_seconds": round(median(latencies), 3) if latencies else None,
        "latency_p95_seconds": percentile(latencies, 0.95),
        "peak_cache_miss_usd_per_1000": round(cost * 1000 / len(run), 4),
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--deepseek", type=Path, required=True)
    parser.add_argument("--deepseek-judge", type=Path, required=True)
    parser.add_argument("--groq", type=Path, required=True)
    parser.add_argument("--groq-judge", type=Path, required=True)
    parser.add_argument("--groq-first-pass", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    runs = {"deepseek": rows(args.deepseek), "groq": rows(args.groq)}
    if set(runs["deepseek"]) != set(runs["groq"]):
        raise ValueError("Provider runs must use identical case IDs")
    judges = {"deepseek": rows(args.deepseek_judge), "groq": rows(args.groq_judge)}
    report = {name: summarize(name, runs[name], judges[name]) for name in runs}
    report["paired_status"] = {
        "both_correct": sum(all(runs[name][case_id]["status"] == runs[name][case_id]["expected_status"]
                                for name in runs) for case_id in runs["deepseek"]),
        "deepseek_only_correct": sum(runs["deepseek"][case_id]["status"] == runs["deepseek"][case_id]["expected_status"]
                                     and runs["groq"][case_id]["status"] != runs["groq"][case_id]["expected_status"]
                                     for case_id in runs["deepseek"]),
        "groq_only_correct": sum(runs["groq"][case_id]["status"] == runs["groq"][case_id]["expected_status"]
                                 and runs["deepseek"][case_id]["status"] != runs["deepseek"][case_id]["expected_status"]
                                 for case_id in runs["deepseek"]),
    }
    if args.groq_first_pass:
        first = rows(args.groq_first_pass)
        if set(first) != set(runs["groq"]):
            raise ValueError("Groq first pass case IDs differ")
        report["groq_first_pass_errors"] = sum(row["status"] == "ERROR" for row in first.values())
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
