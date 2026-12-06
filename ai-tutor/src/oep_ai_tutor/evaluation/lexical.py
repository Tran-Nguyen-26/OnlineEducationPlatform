"""Offline BM25 baseline over current course chunks; never changes production retrieval."""

from __future__ import annotations

import argparse
from collections import Counter
import hashlib
import json
import math
import os
from pathlib import Path
import re

import psycopg
from psycopg.rows import dict_row

from oep_ai_tutor.evaluation.core import EvalCase, evidence_rank, load_cases
from oep_ai_tutor.search.retrieval import CURRENT_SOURCE


TOKEN = re.compile(r"[^\W_]+", re.UNICODE)


def tokens(text: str) -> list[str]:
    return TOKEN.findall(text.casefold())


def rank(question: str, chunks: list[dict], *, limit: int = 5) -> list[dict]:
    """Rank one course's current chunks by simple word-level BM25."""
    if not 1 <= limit <= 20:
        raise ValueError("Limit must be between 1 and 20")
    query = set(tokens(question))
    docs = [Counter(tokens(row["chunk_text"])) for row in chunks]
    count = len(docs)
    if not count or not query:
        return []
    avg_length = sum(sum(doc.values()) for doc in docs) / count
    df = Counter(word for doc in docs for word in doc)
    scored = []
    for row, doc in zip(chunks, docs):
        length = sum(doc.values())
        score = sum(
            math.log(1 + (count - df[word] + .5) / (df[word] + .5)) *
            (frequency * 2.2) /
            (frequency + 1.2 * (.25 + .75 * length / avg_length))
            for word in query if (frequency := doc[word])
        )
        scored.append((score, str(row["chunk_id"]), row))
    scored.sort(key=lambda item: (-item[0], item[1]))
    return [{"chunk_id": str(row["chunk_id"]), "content_id": str(row["content_id"]),
             "page_number": row["page_number"], "score": round(score, 6)}
            for score, _, row in scored[:limit]]


def current_chunks(connection: psycopg.Connection, case: EvalCase, *,
                   space_key: str, dimension: int) -> list[dict]:
    return connection.execute(
        "SELECT chunk.id AS chunk_id, revision.content_id, revision.version_number, "
        "chunk.page_number, chunk.chunk_text FROM ai_tutor.ai_source_chunks AS chunk "
        "JOIN ai_tutor.ai_source_revisions AS revision "
        "ON revision.id = chunk.source_revision_id "
        "WHERE chunk.course_id = %s AND chunk.embedding_space_key = %s "
        "AND chunk.embedding_dimension = %s AND " + CURRENT_SOURCE,
        (case.course_id, space_key, dimension),
    ).fetchall()


def evaluate(cases: list[EvalCase], *, connection: psycopg.Connection,
             space_key: str, dimension: int, dataset_sha256: str) -> dict:
    if any(not case.reviewed or case.category != "in_scope" for case in cases):
        raise ValueError("Lexical evaluation requires reviewed in-scope cases")
    rows = []
    for case in cases:
        hits = rank(case.question, current_chunks(
            connection, case, space_key=space_key, dimension=dimension))
        rows.append({"id": case.id, "retrieval_rank": evidence_rank(case, hits),
                     "retrieval_hits": hits})
    ranks = [row["retrieval_rank"] for row in rows]
    return {"dataset_sha256": dataset_sha256, "embedding_space": space_key,
            "method": "word_bm25_course_wide", "cases": rows,
            "summary": {"count": len(rows),
                        "recall_at_5": round(sum(rank is not None for rank in ranks) /
                                             len(ranks), 4),
                        "mrr_at_5": round(sum(1 / rank for rank in ranks if rank) /
                                          len(ranks), 4)}}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dataset", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    cases = [case for case in load_cases(args.dataset) if case.category == "in_scope"]
    with psycopg.connect(os.environ["AI_TUTOR_DATABASE_URL"], row_factory=dict_row) as connection:
        report = evaluate(
            cases, connection=connection,
            space_key=os.environ["AI_TUTOR_EMBEDDING_SPACE_KEY"],
            dimension=int(os.environ["AI_TUTOR_EMBEDDING_DIMENSION"]),
            dataset_sha256=hashlib.sha256(args.dataset.read_bytes()).hexdigest())
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n",
                           encoding="utf-8")
    print(json.dumps(report["summary"], indent=2))


if __name__ == "__main__":
    main()
