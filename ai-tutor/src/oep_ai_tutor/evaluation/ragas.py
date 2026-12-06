"""Prepare reviewed M7 chat runs and score them with an optional Ragas judge.

The prepare command is local-only. The score command sends questions, answers,
and source chunks in the packet to the configured evaluation provider.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import math
import os
import time
from pathlib import Path

import psycopg
from psycopg.rows import dict_row

from oep_ai_tutor.evaluation.core import load_cases
from oep_ai_tutor.evaluation.grounding import build_packet
from oep_ai_tutor.evaluation.prompt_probe import saved_evidence


def prepare(dataset: Path, run: Path, *, connection: psycopg.Connection,
            space_key: str, dimension: int) -> dict:
    cases = load_cases(dataset)
    cases = [case for case in cases if case.category == "in_scope"]
    report = json.loads(run.read_text(encoding="utf-8"))
    if not cases or {case.id for case in cases} != {
            row["id"] for row in report.get("cases", [])}:
        raise ValueError("Run must contain exactly the approved in-scope cases")
    digest = hashlib.sha256(dataset.read_bytes()).hexdigest()
    grounded = build_packet(
        cases, report, connection=connection, dimension=dimension,
        dataset_sha256=digest, space_key=space_key)
    by_id = {row["id"]: row for row in report["cases"]}
    rows = []
    for case, checked in zip(cases, grounded["cases"]):
        saved = by_id[case.id]
        if saved.get("question") != case.question:
            raise ValueError(f"Case {case.id} question changed")
        evidence = saved_evidence(
            connection, case, saved["retrieval_hits"],
            space_key=space_key, dimension=dimension)
        rows.append({
            "id": case.id, "question": case.question,
            "reference": "\n".join(case.expected_facts),
            "response": checked["answer"] if checked["answer_status"] == "ANSWERED" else None,
            "answer_status": checked["answer_status"],
            "chat_status": checked["chat_status"],
            "retrieved_contexts": [item.text for item in evidence],
            "cited_contexts": [item["full_chunk_text"] for item in checked["citations"]],
            "retrieved_chunk_ids": [str(item.chunk_id) for item in evidence],
            "cited_chunk_ids": [item["chunk_id"] for item in checked["citations"]],
        })
    source_summary = report.get("summary") or {}
    source_metrics = {name: source_summary[name]
                      for name in ("recall_at_5", "mrr_at_5", "chat_p95_ms",
                                   "retrieval_backend_p95_ms")
                      if isinstance(source_summary.get(name), (int, float)) and
                      math.isfinite(source_summary[name])}
    return {"dataset_sha256": digest, "embedding_space": space_key,
            "source_run": str(run), "source_metrics": source_metrics,
            "cases": rows}


def validate_packet(packet: dict) -> list[dict]:
    rows = packet.get("cases")
    if (not packet.get("dataset_sha256") or not packet.get("embedding_space") or
            not isinstance(rows, list) or not rows):
        raise ValueError("Invalid Ragas packet")
    ids = set()
    for row in rows:
        case_id = row.get("id")
        if not case_id or case_id in ids or not row.get("question") or not row.get("reference"):
            raise ValueError("Duplicate or incomplete Ragas case")
        ids.add(case_id)
        if (not isinstance(row.get("retrieved_contexts"), list) or
                not all(isinstance(text, str) and text.strip()
                        for text in row["retrieved_contexts"])):
            raise ValueError(f"Case {case_id} has invalid retrieved contexts")
        if row.get("answer_status") == "ANSWERED" and (
                row.get("chat_status") != 201 or not row.get("response") or
                not row["retrieved_contexts"] or not row.get("cited_contexts") or
                not all(isinstance(text, str) and text.strip()
                        for text in row["cited_contexts"])):
            raise ValueError(f"Case {case_id} has no grounded answer inputs")
    return rows


def packet_sha256(packet: dict) -> str:
    return hashlib.sha256(json.dumps(packet, ensure_ascii=False,
                                     sort_keys=True).encode("utf-8")).hexdigest()


def _safe_judge_error(exc: Exception) -> dict:
    """Record the failure class/status without provider body or course text."""
    cause = exc
    status = None
    while cause is not None:
        status = getattr(cause, "status_code", None)
        if isinstance(status, int):
            break
        cause = cause.__cause__
    return {"type": type(exc).__name__, "http_status": status if isinstance(status, int) else None}


def score(packet: dict, *, model: str, judge, output: Path,
          pause_seconds: float = 0, resume: bool = False,
          max_cases: int | None = None, retry_errors: bool = False) -> dict:
    from ragas.metrics.collections import ContextPrecision, Faithfulness

    rows = validate_packet(packet)
    if (not model or pause_seconds < 0 or (max_cases is not None and max_cases < 1) or
            (retry_errors and not resume)):
        raise ValueError("Invalid judge model, pause or case limit")
    fingerprint = packet_sha256(packet)
    previous = json.loads(output.read_text(encoding="utf-8")) if resume and output.exists() else None
    if previous and (previous.get("packet_sha256") != fingerprint or
                     previous.get("judge_model") != model):
        raise ValueError("Cannot resume with a different packet or judge model")
    results = list(previous["cases"]) if previous else []
    completed = {row["id"] for row in results}
    if len(completed) != len(results) or not completed.issubset({row["id"] for row in rows}):
        raise ValueError("Invalid saved Ragas results")
    faithfulness = Faithfulness(llm=judge)
    precision = ContextPrecision(llm=judge)
    new_count = 0
    output.parent.mkdir(parents=True, exist_ok=True)
    for row in rows:
        existing = next((item for item in results if item["id"] == row["id"]), None)
        if existing and (not retry_errors or not any(
                existing.get(f"{name}_error") for name in
                ("faithfulness", "context_precision"))):
            continue
        if max_cases is not None and new_count >= max_cases:
            break
        result = dict(existing) if existing else {
            "id": row["id"], "answer_status": row.get("answer_status"),
            "faithfulness": None, "context_precision": None}
        if row.get("answer_status") == "ANSWERED":
            calls = {
                "faithfulness": (faithfulness, {
                    "user_input": row["question"], "response": row["response"],
                    # Support from an uncited hit is insufficient.
                    "retrieved_contexts": row["cited_contexts"]}),
                "context_precision": (precision, {
                    "user_input": row["question"], "reference": row["reference"],
                    "retrieved_contexts": row["retrieved_contexts"]}),
            }
            for name, (metric, arguments) in calls.items():
                if existing and not result.get(f"{name}_error"):
                    continue
                try:
                    metric_result = metric.score(**arguments)
                    value = metric_result.value
                    result[name] = float(value) if math.isfinite(value) else None
                    result[f"{name}_reason"] = getattr(metric_result, "reason", None)
                    result.pop(f"{name}_error", None)
                except Exception as exc:
                    result[name] = None
                    result[f"{name}_error"] = _safe_judge_error(exc)
        if existing:
            results[results.index(existing)] = result
        else:
            results.append(result)
        new_count += 1
        output.write_text(json.dumps({
            "packet_sha256": fingerprint, "dataset_sha256": packet["dataset_sha256"],
            "embedding_space": packet["embedding_space"], "judge_model": model,
            "incomplete": len(results) != len(rows),
            "judge_error_cases": sum(any(item.get(f"{name}_error") for name in
                                          ("faithfulness", "context_precision"))
                                     for item in results),
            "cases": results,
        }, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        if pause_seconds:
            time.sleep(pause_seconds)
    return {"cases_scored": len(results), "cases_total": len(rows),
            "judge_error_cases": sum(any(item.get(f"{name}_error") for name in
                                          ("faithfulness", "context_precision"))
                                     for item in results),
            "output": str(output)}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    prep = sub.add_parser("prepare", help="Validate sources and export local review packet")
    prep.add_argument("--dataset", type=Path, required=True)
    prep.add_argument("--run", type=Path, required=True)
    prep.add_argument("--output", type=Path, required=True)
    judge_parser = sub.add_parser("score", help="Send packet to the configured Ragas judge")
    judge_parser.add_argument("--packet", type=Path, required=True)
    judge_parser.add_argument("--output", type=Path, required=True)
    judge_parser.add_argument("--resume", action="store_true")
    judge_parser.add_argument("--retry-errors", action="store_true",
                              help="With --resume, re-score only failed metrics")
    judge_parser.add_argument("--max-cases", type=int)
    judge_parser.add_argument("--pause-seconds", type=float, default=0)
    args = parser.parse_args()
    if args.command == "prepare":
        with psycopg.connect(os.environ["AI_TUTOR_DATABASE_URL"], row_factory=dict_row,
                             connect_timeout=3) as connection:
            packet = prepare(args.dataset, args.run, connection=connection,
                             space_key=os.environ["AI_TUTOR_EMBEDDING_SPACE_KEY"],
                             dimension=int(os.environ.get("AI_TUTOR_EMBEDDING_DIMENSION", "1024")))
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(packet, ensure_ascii=False, indent=2) + "\n",
                               encoding="utf-8")
        print(json.dumps({"cases": len(packet["cases"]), "output": str(args.output)}))
    else:
        from openai import OpenAI
        from ragas.llms import llm_factory

        packet = json.loads(args.packet.read_text(encoding="utf-8"))
        validate_packet(packet)
        model = os.environ["RAGAS_EVAL_MODEL"]
        client = OpenAI(api_key=os.environ["RAGAS_EVAL_API_KEY"],
                        base_url=os.environ.get("RAGAS_EVAL_BASE_URL") or None)
        judge = llm_factory(model, provider="openai", client=client)
        print(json.dumps(score(packet, model=model, judge=judge,
                               output=args.output, pause_seconds=args.pause_seconds,
                               resume=args.resume, max_cases=args.max_cases,
                               retry_errors=args.retry_errors),
                         ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
