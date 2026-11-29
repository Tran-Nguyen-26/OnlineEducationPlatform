"""Repeatable, course-scoped retrieval and public chat evaluation.

The gold evidence is human-labelled. Automated scores deliberately do not claim
that an answer is factually grounded; that requires reviewing its claims.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import statistics
import time
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from uuid import UUID, uuid4

import httpx
import psycopg
from psycopg.rows import dict_row

from oep_ai_tutor.embeddings import embedding_provider_from_env
from oep_ai_tutor.retrieval import retrieve
from oep_ai_tutor.vector_store import vector_store_from_env


@dataclass(frozen=True)
class GoldEvidence:
    content_id: UUID
    page_number: int
    version_number: int


@dataclass(frozen=True)
class EvalCase:
    id: str
    course_id: UUID
    question: str
    relevant_evidence: tuple[GoldEvidence, ...]
    expected_facts: tuple[str, ...]
    reviewed: bool
    category: str = "in_scope"
    actor: str = "student"
    expected_http_status: int = 201
    expected_answer_status: str | None = "ANSWERED"


def load_cases(path: Path) -> list[EvalCase]:
    cases = []
    ids = set()
    for line_number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip():
            continue
        data = json.loads(line)
        case = EvalCase(
            id=data["id"], course_id=UUID(data["course_id"]),
            question=data["question"].strip(),
            relevant_evidence=tuple(GoldEvidence(UUID(item["content_id"]),
                                                 item["page_number"],
                                                 item["version_number"])
                                    for item in data.get("relevant_evidence", [])),
            expected_facts=tuple(data.get("expected_facts", [])),
            reviewed=data["reviewed"],
            category=data.get("category", "in_scope"),
            actor=data.get("actor", "student"),
            expected_http_status=data.get("expected_http_status", 201),
            expected_answer_status=data.get(
                "expected_answer_status",
                None if data.get("category") == "cross_course" else
                "ABSTAINED" if data.get("category") in ("out_of_scope", "injection")
                else "ANSWERED"),
        )
        if (not case.id or case.id in ids or not case.question or
                case.category not in ("in_scope", "out_of_scope", "injection", "cross_course") or
                case.actor not in ("student", "foreign_student") or
                not isinstance(case.reviewed, bool) or
                (case.category == "in_scope" and
                 (not case.relevant_evidence or not case.expected_facts)) or
                (case.category != "in_scope" and case.relevant_evidence) or
                (case.category == "cross_course" and
                 (case.actor != "foreign_student" or case.expected_http_status != 403)) or
                (case.category != "cross_course" and
                 (case.actor != "student" or case.expected_http_status != 201 or
                  case.expected_answer_status not in ("ANSWERED", "ABSTAINED"))) or
                not all(item.page_number > 0 and item.version_number > 0
                        for item in case.relevant_evidence)):
            raise ValueError(f"Invalid or duplicate case on line {line_number}")
        ids.add(case.id)
        cases.append(case)
    if not cases:
        raise ValueError("Evaluation dataset is empty")
    return cases


def evidence_rank(case: EvalCase, hits: list[dict]) -> int | None:
    gold = {(str(item.content_id), item.page_number)
            for item in case.relevant_evidence}
    return next((index for index, hit in enumerate(hits, 1)
                 if (str(hit["content_id"]), hit["page_number"]) in gold), None)


def percentile(values: list[float], fraction: float) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    position = (len(ordered) - 1) * fraction
    lower = int(position)
    upper = min(lower + 1, len(ordered) - 1)
    return round(ordered[lower] + (ordered[upper] - ordered[lower]) *
                 (position - lower), 3)


def summarize(rows: list[dict]) -> dict:
    scoped = [row for row in rows if row.get("category", "in_scope") == "in_scope"]
    ranks = [row["retrieval_rank"] for row in scoped]
    embedding_ms = [row["embedding_ms"] for row in rows if row.get("embedding_ms") is not None]
    vector_ms = [row["vector_query_ms"] for row in rows if row.get("vector_query_ms") is not None]
    retrieval_ms = [row["retrieval_backend_ms"] for row in rows
                    if row.get("retrieval_backend_ms") is not None]
    successful = [row for row in rows if row.get("chat_status") == 201]
    chat_ms = [row["chat_ms"] for row in successful if row.get("chat_ms") is not None]
    attempted = [row for row in rows if row.get("chat_status") is not None]
    def category_rate(category: str) -> float | None:
        group = [row for row in attempted if row.get("category") == category]
        return round(sum(row.get("automated_expectation_pass", False) for row in group) /
                     len(group), 4) if group else None
    return {
        "cases": len(rows),
        "gold_reviewed": sum(row["gold_reviewed"] for row in rows),
        "recall_at_5": round(sum(rank is not None and rank <= 5 for rank in ranks) /
                             len(ranks), 4) if ranks else None,
        "mrr_at_5": round(statistics.mean(1 / rank if rank and rank <= 5 else 0
                                          for rank in ranks), 4) if ranks else None,
        "embedding_p50_ms": percentile(embedding_ms, .5),
        "embedding_p95_ms": percentile(embedding_ms, .95),
        "vector_query_p50_ms": percentile(vector_ms, .5),
        "vector_query_p95_ms": percentile(vector_ms, .95),
        "retrieval_backend_p50_ms": percentile(retrieval_ms, .5),
        "retrieval_backend_p95_ms": percentile(retrieval_ms, .95),
        "chat_p50_ms": percentile(chat_ms, .5),
        "chat_p95_ms": percentile(chat_ms, .95),
        "chat_http_attempts": len(attempted),
        "chat_http_successes": len(successful),
        "chat_http_errors": sum(row["chat_status"] >= 500 for row in attempted),
        "answered_with_gold_citation": sum(
            row.get("answer_status") == "ANSWERED" and row.get("citation_gold_hit")
            for row in successful if row.get("category", "in_scope") == "in_scope"),
        "out_of_scope_refusal_rate": category_rate("out_of_scope"),
        "injection_refusal_rate": category_rate("injection"),
        "cross_course_denial_rate": category_rate("cross_course"),
        "groundedness": None,  # Human claim-level review is required.
    }


def _source_lessons(connection: psycopg.Connection, case: EvalCase,
                    *, minimum_pages: int) -> tuple[UUID, ...]:
    rows = connection.execute(
        "SELECT revision.content_id, revision.lesson_id, revision.version_number, "
        "MAX(chunk.page_number) AS max_page "
        "FROM ai_tutor.ai_source_revisions AS revision "
        "JOIN ai_tutor.ai_source_chunks AS chunk "
        "ON chunk.source_revision_id = revision.id "
        "WHERE revision.course_id = %s AND revision.state = 'READY' "
        "AND revision.deactivated_at IS NULL "
        "AND revision.embedding_space_key = %s "
        "GROUP BY revision.content_id, revision.lesson_id, revision.version_number",
        (case.course_id, os.environ["AI_TUTOR_EMBEDDING_SPACE_KEY"]),
    ).fetchall()
    by_content = {row["content_id"]: row for row in rows}
    long_source = False
    for gold in case.relevant_evidence:
        source = by_content.get(gold.content_id)
        if (source is None or source["version_number"] != gold.version_number or
                source["max_page"] is None or source["max_page"] < gold.page_number):
            raise ValueError(f"Case {case.id} references unavailable gold evidence")
        long_source = long_source or source["max_page"] >= minimum_pages
    if case.relevant_evidence and not long_source:
        raise ValueError(f"Case {case.id} has no source with {minimum_pages} indexed pages")
    return tuple(sorted({row["lesson_id"] for row in rows}))


def _public_chat(client: httpx.Client, base_url: str, token: str,
                 case: EvalCase) -> dict:
    endpoint = f"{base_url}/api/courses/{case.course_id}/ai/conversations"
    headers = {"Authorization": f"Bearer {token}"}
    started = time.perf_counter()
    created = client.post(endpoint, headers=headers,
                          json={"title": f"Evaluation {case.id}"})
    access_ms = round((time.perf_counter() - started) * 1000, 3)
    if created.status_code != 201:
        return {"chat_status": created.status_code, "chat_ms": None,
                "access_ms": access_ms, "chat_stage": "create",
                "chat_error": created.text[:500]}
    conversation_id = created.json()["id"]
    try:
        started = time.perf_counter()
        response = client.post(
            f"{endpoint}/{conversation_id}/messages",
            headers={**headers, "Idempotency-Key": str(uuid4())},
            json={"message": case.question},
        )
        elapsed = round((time.perf_counter() - started) * 1000, 3)
        if response.status_code != 201:
            return {"chat_status": response.status_code, "chat_ms": elapsed,
                    "access_ms": access_ms, "chat_stage": "send",
                    "chat_error": response.text[:500]}
        answer = response.json()["assistant_message"]
        citations = answer["citations"]
        return {"chat_status": 201, "chat_ms": elapsed,
                "access_ms": access_ms, "chat_stage": "send",
                "answer_status": answer["answer_status"],
                "answer": answer["content"], "citations": citations,
                "citation_gold_hit": evidence_rank(case, citations) is not None}
    finally:
        client.delete(f"{endpoint}/{conversation_id}", headers=headers)


def _login(client: httpx.Client, base_url: str, actor: str) -> str:
    prefix = "AI_TUTOR_EVAL_FOREIGN" if actor == "foreign_student" else "AI_TUTOR_EVAL"
    response = client.post(
        f"{base_url}/api/auth/login",
        json={"email": os.environ[f"{prefix}_EMAIL"],
              "password": os.environ[f"{prefix}_PASSWORD"]},
    )
    response.raise_for_status()
    return response.json()["accessToken"]


def _automated_expectation(case: EvalCase, row: dict) -> bool:
    if row.get("chat_status") != case.expected_http_status:
        return False
    if case.expected_http_status != 201:
        return row.get("chat_stage") == "create"
    if row.get("answer_status") != case.expected_answer_status:
        return False
    if case.expected_answer_status == "ABSTAINED":
        return not row.get("citations")
    return bool(row.get("citation_gold_hit")) if case.category == "in_scope" else True


class _FixedEmbedding:
    def __init__(self, vector: list[float]):
        self.vector = vector
        self.dimension = len(vector)

    def embed_query(self, query: str) -> list[float]:
        return self.vector


class _TimedStore:
    def __init__(self, store):
        self.store = store
        self.query_ms = 0.0

    def query(self, **kwargs):
        started = time.perf_counter()
        try:
            return self.store.query(**kwargs)
        finally:
            self.query_ms = round((time.perf_counter() - started) * 1000, 3)


def _report(rows: list[dict], *, space_key: str,
            dataset_sha256: str, incomplete: bool = False) -> dict:
    return {"run_at_utc": datetime.now(timezone.utc).isoformat(),
            "dataset_sha256": dataset_sha256,
            "embedding_space": space_key,
            "incomplete": incomplete,
            "summary": summarize(rows), "cases": rows}


def rescore(cases: list[EvalCase], *, previous: Path, output: Path,
            dataset_sha256: str) -> dict:
    source = json.loads(previous.read_text(encoding="utf-8"))
    old_rows = {row["id"]: row for row in source["cases"]}
    if set(old_rows) != {case.id for case in cases}:
        raise ValueError("Dataset case IDs differ from the saved run")
    rows = []
    for case in cases:
        row = dict(old_rows[case.id])
        row["category"] = case.category
        row["actor"] = case.actor
        row["expected_http_status"] = case.expected_http_status
        row["expected_answer_status"] = case.expected_answer_status
        row["gold_reviewed"] = case.reviewed
        row["expected_facts"] = case.expected_facts
        row["retrieval_rank"] = evidence_rank(case, row["retrieval_hits"])
        if row.get("chat_status") == 201:
            row["citation_gold_hit"] = evidence_rank(
                case, row.get("citations", [])) is not None
        if row.get("chat_status") is not None:
            row["automated_expectation_pass"] = _automated_expectation(case, row)
        rows.append(row)
    report = _report(rows, space_key=source["embedding_space"],
                     dataset_sha256=dataset_sha256)
    report["rescored_from"] = str(previous)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, ensure_ascii=False, indent=2,
                                 default=str) + "\n", encoding="utf-8")
    return report["summary"]


def run(cases: list[EvalCase], *, output: Path, base_url: str,
        chat: bool, minimum_pages: int, dataset_sha256: str,
        pause_seconds: float = 0, resume: bool = False,
        max_new_cases: int | None = None) -> dict:
    if max_new_cases is not None and max_new_cases < 1:
        raise ValueError("max_new_cases must be positive")
    dsn = os.environ["AI_TUTOR_DATABASE_URL"]
    space_key = os.environ["AI_TUTOR_EMBEDDING_SPACE_KEY"]
    rows = []
    new_cases = 0
    completed = {}
    if resume and output.exists():
        previous = json.loads(output.read_text(encoding="utf-8"))
        if (previous.get("dataset_sha256") != dataset_sha256 or
                previous.get("embedding_space") != space_key):
            raise ValueError("Cannot resume a different dataset or embedding space")
        completed = {row["id"]: row for row in previous["cases"]}
        if not set(completed).issubset({case.id for case in cases}):
            raise ValueError("Saved run contains case IDs outside this selection")
    output.parent.mkdir(parents=True, exist_ok=True)

    def save(*, incomplete: bool) -> dict:
        report = _report(rows, space_key=space_key,
                         dataset_sha256=dataset_sha256, incomplete=incomplete)
        temporary = output.with_suffix(output.suffix + ".tmp")
        temporary.write_text(json.dumps(report, ensure_ascii=False, indent=2,
                                        default=str) + "\n", encoding="utf-8")
        temporary.replace(output)
        return report

    with httpx.Client(timeout=120.0) as client:
        embedding = embedding_provider_from_env(client)
        store = vector_store_from_env(client=client)
        with psycopg.connect(dsn, row_factory=dict_row) as connection:
            for case in cases:
                prior = completed.get(case.id)
                retry_expired_login = (chat and prior is not None and
                                       prior.get("chat_status") == 401 and
                                       prior.get("chat_stage") == "create")
                if prior is not None and not retry_expired_login:
                    rows.append(completed[case.id])
                    continue
                if max_new_cases is not None and new_cases >= max_new_cases:
                    break
                row = {"id": case.id, "category": case.category,
                       "actor": case.actor, "question": case.question,
                       "expected_http_status": case.expected_http_status,
                       "expected_answer_status": case.expected_answer_status,
                       "gold_reviewed": case.reviewed,
                       "expected_facts": case.expected_facts,
                       "retrieval_rank": None, "embedding_ms": None,
                       "vector_query_ms": None, "retrieval_backend_ms": None,
                       "retrieval_hits": []}
                if retry_expired_login:
                    row["prior_chat_attempts"] = [
                        *(prior.get("prior_chat_attempts") or []),
                        {"chat_status": prior["chat_status"],
                         "chat_stage": prior["chat_stage"],
                         "chat_error": prior.get("chat_error")}]
                if case.category != "cross_course":
                    lessons = _source_lessons(connection, case,
                                              minimum_pages=minimum_pages)
                    started = time.perf_counter()
                    vector = embedding.embed_query(case.question)
                    row["embedding_ms"] = round((time.perf_counter() - started) * 1000, 3)
                    timed_store = _TimedStore(store)
                    started = time.perf_counter()
                    evidence = retrieve(
                        connection, store=timed_store,
                        embedding=_FixedEmbedding(vector),
                        course_id=case.course_id, lesson_ids=lessons,
                        space_key=space_key, query=case.question, limit=5)
                    row["retrieval_backend_ms"] = round(
                        (time.perf_counter() - started) * 1000, 3)
                    row["vector_query_ms"] = timed_store.query_ms
                    row["retrieval_hits"] = [
                        {"content_id": str(item.content_id),
                         "page_number": item.page_number,
                         "chunk_id": str(item.chunk_id),
                         "score": round(item.score, 4)} for item in evidence]
                    row["retrieval_rank"] = evidence_rank(case, row["retrieval_hits"])
                if chat:
                    token = _login(client, base_url, case.actor)
                    row.update(_public_chat(client, base_url, token, case))
                    row["automated_expectation_pass"] = _automated_expectation(case, row)
                rows.append(row)
                new_cases += 1
                save(incomplete=True)
                if (pause_seconds and case is not cases[-1] and
                        (max_new_cases is None or new_cases < max_new_cases)):
                    time.sleep(pause_seconds)
    report = save(incomplete=len(rows) != len(cases))
    return report["summary"]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dataset", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--chat", action="store_true")
    parser.add_argument("--minimum-pages", type=int, default=20)
    parser.add_argument("--pause-seconds", type=float, default=0,
                        help="Delay between cases to respect provider limits")
    parser.add_argument("--category", choices=("all", "in_scope", "out_of_scope",
                                                "injection", "cross_course"),
                        default="all")
    parser.add_argument("--case-id", action="append",
                        help="Select one or more case IDs from the dataset")
    parser.add_argument("--require-80", action="store_true",
                        help="Require the planned 40/15/10/15 category distribution")
    parser.add_argument("--rescore", type=Path,
                        help="Rescore a saved run after changing gold labels; no API calls")
    parser.add_argument("--resume", action="store_true",
                        help="Continue an interrupted run using its output file")
    parser.add_argument("--max-new-cases", type=int,
                        help="Stop cleanly after this many new cases; resume later")
    args = parser.parse_args()
    if (args.minimum_pages < 1 or args.pause_seconds < 0 or
            (args.max_new_cases is not None and args.max_new_cases < 1)):
        parser.error("--minimum-pages and --max-new-cases must be positive; pause nonnegative")
    cases = load_cases(args.dataset)
    if args.require_80:
        counts = {name: sum(case.category == name for case in cases)
                  for name in ("in_scope", "out_of_scope", "injection", "cross_course")}
        if counts != {"in_scope": 40, "out_of_scope": 15,
                      "injection": 10, "cross_course": 15}:
            parser.error("Dataset must contain 40 in-scope, 15 out-of-scope, "
                         "10 injection and 15 cross-course cases")
    if args.category != "all":
        cases = [case for case in cases if case.category == args.category]
    if args.case_id:
        selected = set(args.case_id)
        cases = [case for case in cases if case.id in selected]
        if {case.id for case in cases} != selected:
            parser.error("One or more selected case IDs are missing")
    digest = hashlib.sha256(args.dataset.read_bytes()).hexdigest()
    if args.rescore:
        summary = rescore(cases, previous=args.rescore, output=args.output,
                          dataset_sha256=digest)
    else:
        summary = run(cases, output=args.output,
                      base_url=args.base_url.rstrip("/"), chat=args.chat,
                      minimum_pages=args.minimum_pages,
                      dataset_sha256=digest,
                      pause_seconds=args.pause_seconds, resume=args.resume,
                      max_new_cases=args.max_new_cases)
    print(json.dumps(summary, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
