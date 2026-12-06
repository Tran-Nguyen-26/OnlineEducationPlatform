"""Publish Ragas scores to an MLflow experiment without uploading course text."""

from __future__ import annotations

import argparse
import json
import math
import os
import statistics
import subprocess
import sys
from pathlib import Path

from oep_ai_tutor.evaluation_ragas import packet_sha256, validate_packet


def checked_results(packet: dict, scores: dict) -> list[dict]:
    cases = validate_packet(packet)
    fingerprint = packet_sha256(packet)
    if (scores.get("packet_sha256") != fingerprint or
            scores.get("dataset_sha256") != packet["dataset_sha256"] or
            scores.get("embedding_space") != packet["embedding_space"] or
            not scores.get("judge_model")):
        raise ValueError("Scores do not match the prepared packet")
    by_id = {case["id"]: case for case in cases}
    results = scores.get("cases")
    if not isinstance(results, list) or not results:
        raise ValueError("No Ragas scores to publish")
    ids = set()
    for row in results:
        case_id = row.get("id")
        if case_id in ids or case_id not in by_id:
            raise ValueError("Duplicate or unknown scored case")
        ids.add(case_id)
        if row.get("answer_status") != by_id[case_id].get("answer_status"):
            raise ValueError(f"Case {case_id} answer status changed")
        for name in ("faithfulness", "context_precision"):
            value = row.get(name)
            if value is not None and (not isinstance(value, (int, float)) or
                                      not math.isfinite(value) or not 0 <= value <= 1):
                raise ValueError(f"Case {case_id} has an invalid {name} score")
    if scores.get("incomplete") != (len(results) != len(cases)):
        raise ValueError("Inconsistent Ragas run completion state")
    return results


def summarize(packet: dict, results: list[dict]) -> dict:
    metrics = {"cases_total": len(packet["cases"]), "cases_processed": len(results),
               "answered_scored": sum(row.get("faithfulness") is not None
                                      for row in results),
               "judge_error_cases": sum(any(row.get(f"{name}_error") for name in
                                             ("faithfulness", "context_precision"))
                                        for row in results)}
    for name in ("faithfulness", "context_precision"):
        values = [row[name] for row in results if row.get(name) is not None]
        if values:
            metrics[f"mean_{name}"] = statistics.mean(values)
    metrics["coverage"] = len(results) / len(packet["cases"])
    if len(results) == len(packet["cases"]):
        for name, value in (packet.get("source_metrics") or {}).items():
            if name in ("recall_at_5", "mrr_at_5", "chat_p95_ms",
                        "retrieval_backend_p95_ms") and isinstance(value, (int, float)) and math.isfinite(value):
                metrics[f"source_{name}"] = value
    return metrics


def _git_commit() -> str | None:
    found = subprocess.run(["git", "rev-parse", "HEAD"], capture_output=True,
                           text=True, check=False)
    return found.stdout.strip() if found.returncode == 0 else None


def publish(packet: dict, scores: dict, *, tracking_uri: str, experiment: str,
            run_name: str | None = None, mlflow_module=None) -> dict:
    results = checked_results(packet, scores)
    if not tracking_uri or not experiment:
        raise ValueError("Tracking URI and experiment name are required")
    if mlflow_module is None:
        import mlflow as mlflow_module
    metrics = summarize(packet, results)
    mlflow_module.set_tracking_uri(tracking_uri)
    mlflow_module.set_experiment(experiment)
    commit = _git_commit()
    tags = {"evaluation": "ragas", "data_policy": "scores-only"}
    if commit:
        tags["git_commit"] = commit
    with mlflow_module.start_run(
            run_name=run_name or f"ragas-{packet['dataset_sha256'][:8]}",
            tags=tags) as run:
        mlflow_module.log_params({
            "dataset_sha256": packet["dataset_sha256"],
            "packet_sha256": scores["packet_sha256"],
            "embedding_space": packet["embedding_space"],
            "judge_model": scores["judge_model"],
            "complete": not scores["incomplete"],
        })
        mlflow_module.log_metrics(metrics)
        mlflow_module.log_table({
            "case_id": [row["id"] for row in results],
            "answer_status": [row["answer_status"] for row in results],
            "faithfulness": [row.get("faithfulness") for row in results],
            "context_precision": [row.get("context_precision") for row in results],
        }, "per_case_scores.json")
        mlflow_module.log_dict({"summary": metrics,
                                "dataset_sha256": packet["dataset_sha256"],
                                "judge_model": scores["judge_model"]},
                               "summary.json")
        return {"run_id": run.info.run_id,
                "experiment_id": run.info.experiment_id,
                "tracking_uri": tracking_uri, "metrics": metrics}


def main() -> None:
    # MLflow prints an emoji run link on exit; Windows' cp1252 console rejects it.
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--packet", type=Path, required=True)
    parser.add_argument("--scores", type=Path, required=True)
    parser.add_argument("--tracking-uri", default=os.environ.get(
        "MLFLOW_TRACKING_URI", "http://127.0.0.1:5000"))
    parser.add_argument("--experiment", default="AI Tutor RAG")
    parser.add_argument("--run-name")
    args = parser.parse_args()
    packet = json.loads(args.packet.read_text(encoding="utf-8"))
    scores = json.loads(args.scores.read_text(encoding="utf-8"))
    print(json.dumps(publish(packet, scores, tracking_uri=args.tracking_uri,
                             experiment=args.experiment, run_name=args.run_name),
                     ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
