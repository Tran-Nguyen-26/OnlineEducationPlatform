"""Replay saved retrieval hits against a candidate prompt without changing chat or vectors."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import time
from pathlib import Path
from uuid import UUID

import httpx
import psycopg
from psycopg.rows import dict_row

from oep_ai_tutor.chat.routes import _cited_chunks, _looks_like_refusal, _normalize_citation_markers, build_socratic_prompt
from oep_ai_tutor.evaluation.core import EvalCase, evidence_rank, load_cases
from oep_ai_tutor.generation.provider import GenerationMessage, GenerationProviderError, generation_provider_from_env
from oep_ai_tutor.search.retrieval import Evidence, current_evidence


def saved_evidence(connection: psycopg.Connection, case: EvalCase, hits: list[dict],
                   *, space_key: str, dimension: int) -> list[Evidence]:
    """Rehydrate only current, course-scoped chunks from a saved retrieval run."""
    chunk_ids = [UUID(hit["chunk_id"]) for hit in hits]
    if len(chunk_ids) != len(set(chunk_ids)):
        raise ValueError(f"Case {case.id} has duplicate retrieval chunks")
    if not chunk_ids:
        return []
    lessons = connection.execute(
        "SELECT DISTINCT lesson_id FROM ai_tutor.ai_source_chunks "
        "WHERE id = ANY(%s) AND course_id = %s AND embedding_space_key = %s "
        "AND embedding_dimension = %s",
        (chunk_ids, case.course_id, space_key, dimension),
    ).fetchall()
    current = current_evidence(
        connection, chunk_ids=chunk_ids, course_id=case.course_id,
        lesson_ids=tuple(row["lesson_id"] for row in lessons),
        space_key=space_key, dimension=dimension)
    if len(current) != len(chunk_ids):
        raise ValueError(f"Case {case.id} has stale or foreign retrieval hits")
    evidence = []
    for hit, chunk_id in zip(hits, chunk_ids):
        row = current[chunk_id]
        if (str(row["content_id"]) != hit["content_id"] or
                row["page_number"] != hit["page_number"]):
            raise ValueError(f"Case {case.id} retrieval hit changed source")
        evidence.append(Evidence(
            chunk_id, row["revision_id"], row["content_id"], row["course_id"],
            row["lesson_id"], row["version_number"], row["source_title"],
            row["chunk_text"], row["page_number"], row["heading"],
            row["json_path"], float(hit["score"])))
    return evidence


def probe(cases: list[EvalCase], report: dict, *, connection: psycopg.Connection,
          provider, instructions: str, space_key: str, dimension: int,
          dataset_sha256: str, pause_seconds: float, output: Path,
          resume: bool = False) -> dict:
    if (report.get("incomplete") or report.get("dataset_sha256") != dataset_sha256 or
            report.get("embedding_space") != space_key or not instructions.strip() or
            dimension < 1 or pause_seconds < 0 or
            any(not case.reviewed or case.category != "in_scope" for case in cases)):
        raise ValueError("Prompt probe requires a complete approved retrieval run")
    by_id = {row["id"]: row for row in report.get("cases", [])}
    if len(by_id) != len(report.get("cases", [])) or not {case.id for case in cases}.issubset(by_id):
        raise ValueError("Saved retrieval run and selected cases differ")
    prompt_sha256 = hashlib.sha256(instructions.encode("utf-8")).hexdigest()
    completed = {}
    if resume and output.exists():
        previous = json.loads(output.read_text(encoding="utf-8"))
        if (previous.get("dataset_sha256") != dataset_sha256 or
                previous.get("prompt_sha256") != prompt_sha256 or
                previous.get("embedding_space") != space_key):
            raise ValueError("Cannot resume a different dataset, prompt or space")
        completed = {row["id"]: row for row in previous["cases"]}
        if not set(completed).issubset(by_id):
            raise ValueError("Saved probe contains unknown cases")
    rows = []
    output.parent.mkdir(parents=True, exist_ok=True)
    for index, case in enumerate(cases):
        if case.id in completed:
            rows.append(completed[case.id])
            continue
        saved = by_id[case.id]
        if saved.get("question") != case.question:
            raise ValueError(f"Case {case.id} question changed")
        evidence = saved_evidence(
            connection, case, saved["retrieval_hits"],
            space_key=space_key, dimension=dimension)
        started = time.perf_counter()
        try:
            result = provider.generate(instructions, [
                GenerationMessage("user", build_socratic_prompt(case.question, evidence))])
            answer = _normalize_citation_markers(result.text)
            cited = () if _looks_like_refusal(answer) else _cited_chunks(answer, evidence)
            row = {"id": case.id, "answer": answer,
                   "answer_status": "ANSWERED" if cited else "ABSTAINED",
                   "citation_gold_hit": evidence_rank(case, [
                       {"content_id": str(item.content_id), "page_number": item.page_number}
                       for item in evidence if item.chunk_id in cited]) is not None,
                   "cited_chunks": [str(chunk_id) for chunk_id in cited],
                   "input_tokens": result.input_tokens,
                   "output_tokens": result.output_tokens}
        except GenerationProviderError as exc:
            row = {"id": case.id, "answer_status": "PROVIDER_ERROR",
                   "error": str(exc)}
            if isinstance(exc.__cause__, httpx.HTTPStatusError):
                row["provider_http_status"] = exc.__cause__.response.status_code
                row["retry_after"] = exc.__cause__.response.headers.get("retry-after")
        row["elapsed_ms"] = round((time.perf_counter() - started) * 1000, 3)
        rows.append(row)
        output.write_text(json.dumps({
            "dataset_sha256": dataset_sha256, "prompt_sha256": prompt_sha256,
            "embedding_space": space_key, "model": provider.model,
            "incomplete": len(rows) != len(cases),
            "cases": rows}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        if pause_seconds and index != len(cases) - 1:
            time.sleep(pause_seconds)
    output.write_text(json.dumps({
        "dataset_sha256": dataset_sha256, "prompt_sha256": prompt_sha256,
        "embedding_space": space_key, "model": provider.model,
        "incomplete": False, "cases": rows}, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8")
    return {"cases": len(rows),
            "answered": sum(row["answer_status"] == "ANSWERED" for row in rows),
            "abstained": sum(row["answer_status"] == "ABSTAINED" for row in rows),
            "provider_errors": sum(row["answer_status"] == "PROVIDER_ERROR" for row in rows),
            "gold_citations": sum(row.get("citation_gold_hit", False) for row in rows)}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dataset", type=Path, required=True)
    parser.add_argument("--retrieval-run", type=Path, required=True)
    parser.add_argument("--prompt", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--pause-seconds", type=float, default=0)
    parser.add_argument("--case-id", action="append",
                        help="Probe one or more case IDs from the approved dataset")
    parser.add_argument("--resume", action="store_true")
    args = parser.parse_args()
    cases = load_cases(args.dataset)
    if args.case_id:
        selected = set(args.case_id)
        cases = [case for case in cases if case.id in selected]
        if {case.id for case in cases} != selected:
            parser.error("One or more selected case IDs are missing")
    report = json.loads(args.retrieval_run.read_text(encoding="utf-8"))
    instructions = args.prompt.read_text(encoding="utf-8")
    with (httpx.Client(timeout=60.0) as client,
          psycopg.connect(os.environ["AI_TUTOR_DATABASE_URL"], row_factory=dict_row) as connection):
        summary = probe(
            cases, report, connection=connection,
            provider=generation_provider_from_env(client), instructions=instructions,
            space_key=os.environ["AI_TUTOR_EMBEDDING_SPACE_KEY"],
            dimension=int(os.environ["AI_TUTOR_EMBEDDING_DIMENSION"]),
            dataset_sha256=hashlib.sha256(args.dataset.read_bytes()).hexdigest(),
            pause_seconds=args.pause_seconds, output=args.output, resume=args.resume)
    print(json.dumps(summary, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
