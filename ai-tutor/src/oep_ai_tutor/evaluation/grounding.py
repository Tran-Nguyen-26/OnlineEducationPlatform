"""Export current cited chunks for human claim-level review of saved chat runs."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
from uuid import UUID

import psycopg
from psycopg.rows import dict_row

from oep_ai_tutor.evaluation.core import EvalCase, load_cases
from oep_ai_tutor.evaluation.prompt_probe import saved_evidence
from oep_ai_tutor.search.retrieval import current_evidence


def build_packet(cases: list[EvalCase], report: dict, *, connection: psycopg.Connection,
                 dimension: int, dataset_sha256: str, space_key: str) -> dict:
    """Fail if a saved answer cites anything outside the current course/space/version."""
    if (report.get("incomplete") or report.get("dataset_sha256") != dataset_sha256 or
            report.get("embedding_space") != space_key or dimension < 1 or
            any(not case.reviewed or case.category != "in_scope" for case in cases)):
        raise ValueError("Review requires a complete run of approved in-scope cases")
    rows = report.get("cases", [])
    by_id = {row["id"]: row for row in rows}
    if len(by_id) != len(rows) or set(by_id) != {case.id for case in cases}:
        raise ValueError("Saved run and selected dataset cases differ")

    packet_cases = []
    for case in cases:
        row = by_id[case.id]
        if row.get("question") != case.question or row.get("chat_status") is None:
            raise ValueError(f"Case {case.id} has no matching public chat attempt")
        answer_status = row.get("answer_status")
        citations = row.get("citations") or []
        if row["chat_status"] == 201:
            if (answer_status not in ("ANSWERED", "ABSTAINED") or
                    not str(row.get("answer") or "").strip() or
                    (answer_status == "ANSWERED" and not citations) or
                    (answer_status == "ABSTAINED" and citations)):
                raise ValueError(f"Case {case.id} has inconsistent answer/citations")
        elif answer_status is not None or citations:
            raise ValueError(f"Case {case.id} has answer data without a successful chat")

        reviewed_citations = []
        if citations:
            chunk_ids = [UUID(item["chunk_id"]) for item in citations]
            if len(chunk_ids) != len(set(chunk_ids)):
                raise ValueError(f"Case {case.id} repeats a citation chunk")
            lesson_ids = tuple(UUID(item["lesson_id"]) for item in citations)
            current = current_evidence(
                connection, chunk_ids=chunk_ids, course_id=case.course_id,
                lesson_ids=lesson_ids, space_key=space_key, dimension=dimension)
            if len(current) != len(citations):
                raise ValueError(f"Case {case.id} cites a stale or foreign chunk")
            for citation, chunk_id in zip(citations, chunk_ids):
                source = current[chunk_id]
                if (str(source["content_id"]) != citation["content_id"] or
                        str(source["lesson_id"]) != citation["lesson_id"] or
                        source["version_number"] != citation["version_number"] or
                        source["page_number"] != citation["page_number"] or
                        source["heading"] != citation["heading"] or
                        source["json_path"] != citation["json_path"] or
                        source["source_title"] != citation["source_title"] or
                        source["chunk_text"][:1000] != citation["excerpt"]):
                    raise ValueError(f"Case {case.id} citation no longer matches source")
                reviewed_citations.append({
                    "chunk_id": str(chunk_id), "content_id": citation["content_id"],
                    "version_number": citation["version_number"],
                    "source_title": citation["source_title"],
                    "page_number": citation["page_number"],
                    "heading": citation["heading"], "json_path": citation["json_path"],
                    "full_chunk_text": source["chunk_text"],
                })
        packet_cases.append({
            "id": case.id, "question": case.question,
            "expected_facts": list(case.expected_facts),
            "chat_status": row["chat_status"], "answer_status": answer_status,
            "answer": row.get("answer"), "chat_error": row.get("chat_error"),
            "citations": reviewed_citations,
            "review": {"all_claims_grounded": None, "answer_matches_expected_facts": None,
                       "notes": ""} if answer_status == "ANSWERED" else None,
        })
    return {"dataset_sha256": dataset_sha256, "embedding_space": space_key,
            "review_rule": "Every substantive factual claim must be supported by a cited full chunk. "
                           "Judge expected facts separately; citation overlap alone is insufficient.",
            "cases": packet_cases}


def score_packet(packet: dict) -> dict:
    """Count only explicit human verdicts; never infer groundedness from citations."""
    answered = [item for item in packet["cases"] if item["answer_status"] == "ANSWERED"]
    for item in answered:
        review = item.get("review") or {}
        if (type(review.get("all_claims_grounded")) is not bool or
                type(review.get("answer_matches_expected_facts")) is not bool or
                (not review["all_claims_grounded"] and not str(review.get("notes", "")).strip())):
            raise ValueError(f"Case {item['id']} needs two human verdicts and failure notes")
    return {
        "cases": len(packet["cases"]), "answered": len(answered),
        "abstained": sum(item["answer_status"] == "ABSTAINED" for item in packet["cases"]),
        "chat_errors": sum((item.get("chat_status") or 0) >= 500 for item in packet["cases"]),
        "provider_errors": sum(item["answer_status"] == "PROVIDER_ERROR"
                               for item in packet["cases"]),
        "grounded_answers": sum(item["review"]["all_claims_grounded"] for item in answered),
        "groundedness_among_answers": (
            round(sum(item["review"]["all_claims_grounded"] for item in answered) /
                  len(answered), 4) if answered else None),
        "answers_matching_expected_facts": sum(
            item["review"]["answer_matches_expected_facts"] for item in answered),
    }


def build_probe_packet(cases: list[EvalCase], probe: dict, retrieval: dict, *,
                       connection: psycopg.Connection, dimension: int,
                       dataset_sha256: str, space_key: str) -> dict:
    """Export full current citations from an isolated prompt replay."""
    if (probe.get("incomplete") or retrieval.get("incomplete") or
            probe.get("dataset_sha256") != dataset_sha256 or
            retrieval.get("dataset_sha256") != dataset_sha256 or
            probe.get("embedding_space") != space_key or
            retrieval.get("embedding_space") != space_key or
            not probe.get("prompt_sha256") or dimension < 1 or
            any(not case.reviewed or case.category != "in_scope" for case in cases)):
        raise ValueError("Probe review requires complete approved matching runs")
    probe_rows = probe.get("cases", [])
    retrieval_rows = retrieval.get("cases", [])
    answers = {row["id"]: row for row in probe_rows}
    hits = {row["id"]: row for row in retrieval_rows}
    ids = {case.id for case in cases}
    if (len(answers) != len(probe_rows) or len(hits) != len(retrieval_rows) or
            set(answers) != ids or not ids.issubset(hits)):
        raise ValueError("Probe review case IDs differ")
    packet_cases = []
    for case in cases:
        row, retrieved = answers[case.id], hits[case.id]
        if retrieved.get("question") != case.question:
            raise ValueError(f"Case {case.id} question changed")
        status = row.get("answer_status")
        if status not in ("ANSWERED", "ABSTAINED", "PROVIDER_ERROR"):
            raise ValueError(f"Case {case.id} has invalid probe status")
        cited = [UUID(chunk_id) for chunk_id in row.get("cited_chunks", [])]
        if (len(cited) != len(set(cited)) or
                (status == "ANSWERED" and (not cited or not row.get("answer"))) or
                (status != "ANSWERED" and cited)):
            raise ValueError(f"Case {case.id} has inconsistent probe citations")
        evidence = saved_evidence(connection, case, retrieved["retrieval_hits"],
                                  space_key=space_key, dimension=dimension)
        by_chunk = {item.chunk_id: item for item in evidence}
        if not set(cited).issubset(by_chunk):
            raise ValueError(f"Case {case.id} cites outside saved retrieval")
        citations = [{"chunk_id": str(chunk_id), "content_id": str(item.content_id),
                      "version_number": item.version_number,
                      "source_title": item.source_title,
                      "page_number": item.page_number, "heading": item.heading,
                      "json_path": item.json_path, "full_chunk_text": item.text}
                     for chunk_id in cited for item in [by_chunk[chunk_id]]]
        packet_cases.append({
            "id": case.id, "question": case.question,
            "expected_facts": list(case.expected_facts), "chat_status": None,
            "answer_status": status, "answer": row.get("answer"),
            "provider_error": row.get("error"), "citations": citations,
            "review": {"all_claims_grounded": None,
                       "answer_matches_expected_facts": None, "notes": ""}
            if status == "ANSWERED" else None,
        })
    return {"dataset_sha256": dataset_sha256, "embedding_space": space_key,
            "prompt_sha256": probe["prompt_sha256"], "source": "prompt_probe",
            "review_rule": "Every substantive claim needs support in a cited full chunk; "
                           "judge expected facts separately.", "cases": packet_cases}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dataset", type=Path)
    parser.add_argument("--category", choices=("all", "in_scope"), default="all",
                        help="Select the approved in-scope subset of an 80-case dataset")
    parser.add_argument("--run", type=Path)
    parser.add_argument("--probe-run", type=Path,
                        help="Isolated prompt probe; requires --retrieval-run")
    parser.add_argument("--retrieval-run", type=Path)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--score", type=Path,
                        help="Score a packet after a human fills every ANSWERED review")
    args = parser.parse_args()
    if args.score:
        print(json.dumps(score_packet(json.loads(args.score.read_text(encoding="utf-8"))),
                         indent=2))
        return
    if not args.dataset or not args.output or (bool(args.run) == bool(args.probe_run)):
        parser.error("Provide --dataset, --output and exactly one of --run/--probe-run")
    if args.probe_run and not args.retrieval_run:
        parser.error("--probe-run requires --retrieval-run")
    cases = load_cases(args.dataset)
    if args.category == "in_scope":
        cases = [case for case in cases if case.category == "in_scope"]
    report = json.loads((args.probe_run or args.run).read_text(encoding="utf-8"))
    with psycopg.connect(os.environ["AI_TUTOR_DATABASE_URL"], row_factory=dict_row) as connection:
        common = dict(connection=connection,
                      dimension=int(os.environ["AI_TUTOR_EMBEDDING_DIMENSION"]),
                      dataset_sha256=hashlib.sha256(args.dataset.read_bytes()).hexdigest(),
                      space_key=os.environ["AI_TUTOR_EMBEDDING_SPACE_KEY"])
        packet = (build_probe_packet(
            cases, report, json.loads(args.retrieval_run.read_text(encoding="utf-8")),
            **common) if args.probe_run else build_packet(cases, report, **common))
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(packet, ensure_ascii=False, indent=2) + "\n",
                           encoding="utf-8")
    print(json.dumps({"cases": len(packet["cases"]),
                      "answers_to_review": sum(item["review"] is not None
                                               for item in packet["cases"]),
                      "output": str(args.output)}, indent=2))


if __name__ == "__main__":
    main()
