"""Summarize paired dev generation runs after changing only the embedding model.

Both runs must use the same corpus, cases, generator, prompt and retrieval policy.
The judge is a model-based diagnostic, not independent human review.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

import numpy as np


def rows(path: Path) -> dict[str, dict]:
    data = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]
    if len(data) != len({row["id"] for row in data}):
        raise ValueError(f"Duplicate case in {path}")
    return {row["id"]: row for row in data}


def summary(run: dict[str, dict], judge: dict[str, dict]) -> dict:
    values = list(run.values())
    judged = [judge[row["id"]] for row in values if judge[row["id"]].get("applicable")]
    valid = [row for row in judged if not row.get("error")]
    input_tokens = sum(row.get("input_tokens") or 0 for row in values)
    output_tokens = sum(row.get("output_tokens") or 0 for row in values)
    latency = [row["latency_seconds"] for row in values]
    return {
        "cases": len(values),
        "status_match": sum(row["status"] == row["expected_status"] for row in values),
        "errors": sum(row["status"] == "ERROR" for row in values),
        "answered": sum(row["status"] == "ANSWERED" for row in values),
        "judged": len(judged), "judge_valid": len(valid),
        "grounded": sum(row["grounded"] for row in valid),
        "key_points_complete": sum(row["key_points_complete"] for row in valid),
        "socratic_compliant": sum(row["socratic_compliant"] for row in valid),
        "input_tokens": input_tokens, "output_tokens": output_tokens,
        "estimated_generation_usd_per_1000": round(
            (input_tokens * .30 + output_tokens * 1.20) / 1_000_000 / len(values) * 1000, 5),
        "generation_latency_p50_s": round(float(np.percentile(latency, 50)), 3),
        "generation_latency_p95_s": round(float(np.percentile(latency, 95)), 3),
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jina-run", type=Path, required=True)
    parser.add_argument("--jina-judge", type=Path, required=True)
    parser.add_argument("--gemini-run", type=Path, required=True)
    parser.add_argument("--gemini-judge", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    jr, gj = rows(args.jina_run), rows(args.gemini_run)
    jj, gg = rows(args.jina_judge), rows(args.gemini_judge)
    if not jr or jr.keys() != gj.keys() or jr.keys() != jj.keys() or jr.keys() != gg.keys():
        raise ValueError("All generation and judge runs must cover identical cases")
    jmeta = json.loads(args.jina_run.with_suffix(".meta.json").read_text(encoding="utf-8"))["settings"]
    gmeta = json.loads(args.gemini_run.with_suffix(".meta.json").read_text(encoding="utf-8"))["settings"]
    embedding_keys = {"embedding_provider", "embedding_model", "embedding_dimension"}
    if ({key: value for key, value in jmeta.items() if key not in embedding_keys}
            != {key: value for key, value in gmeta.items() if key not in embedding_keys}):
        raise ValueError("Generator/prompt/retrieval settings differ")
    if (jmeta.get("embedding_provider") != "JinaEmbeddingProvider"
            or gmeta.get("embedding_provider") != "GeminiEmbeddingProvider"
            or jmeta.get("embedding_model") == gmeta.get("embedding_model")
            or jmeta.get("embedding_dimension") != gmeta.get("embedding_dimension")):
        raise ValueError("Expected distinct embedding models at equal dimensions")
    transitions = {"gemini_better": 0, "jina_better": 0, "tie": 0}
    paired_judges = {name: {"gemini_better": 0, "jina_better": 0, "tie": 0, "comparable": 0}
                     for name in ("grounded", "key_points_complete")}
    for case_id in jr:
        j = jr[case_id]["status"] == jr[case_id]["expected_status"]
        g = gj[case_id]["status"] == gj[case_id]["expected_status"]
        transitions["gemini_better" if g and not j else
                    "jina_better" if j and not g else "tie"] += 1
        if jj[case_id].get("applicable") and gg[case_id].get("applicable") and not (
                jj[case_id].get("error") or gg[case_id].get("error")):
            for name, counts in paired_judges.items():
                jvalue, gvalue = jj[case_id][name], gg[case_id][name]
                counts["comparable"] += 1
                counts["gemini_better" if gvalue and not jvalue else
                       "jina_better" if jvalue and not gvalue else "tie"] += 1
    report = {"settings": jmeta, "jina": summary(jr, jj),
              "gemini": summary(gj, gg), "paired_status": transitions,
              "paired_judge": paired_judges,
              "limitation": "Model judge and non-deterministic generator; not independent human review."}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({key: report[key] for key in ("jina", "gemini", "paired_status")},
                     ensure_ascii=False))


if __name__ == "__main__":
    main()
