"""Compare page-preserving chunk sizes against labelled retrieval questions.

This is an isolated experiment: it reads current M7 page text and obtains new
Jina passage embeddings, but never changes production chunks or vectors.
"""

from __future__ import annotations

import argparse
import json
import math
import os
import time
from pathlib import Path
from uuid import UUID

import httpx
import psycopg
from psycopg.rows import dict_row

from oep_ai_tutor.embeddings import embedding_provider_from_env
from oep_ai_tutor.evaluation import EvalCase, load_cases
from oep_ai_tutor.parsing import Passage, chunk_passages
from oep_ai_tutor.retrieval import CURRENT_SOURCE


def cosine(left: list[float], right: list[float]) -> float:
    numerator = sum(a * b for a, b in zip(left, right, strict=True))
    left_norm = math.sqrt(sum(a * a for a in left))
    right_norm = math.sqrt(sum(b * b for b in right))
    if left_norm == 0 or right_norm == 0:
        raise ValueError("Zero-length embedding")
    return numerator / (left_norm * right_norm)


def score_questions(cases: list[EvalCase], queries: list[list[float]],
                    chunks: list[tuple[UUID, int, str]],
                    vectors: list[list[float]], *, k: int = 5) -> dict:
    if len(cases) != len(queries) or len(chunks) != len(vectors) or not chunks:
        raise ValueError("Cases, queries and chunks must align")
    ranks = []
    for case, query in zip(cases, queries, strict=True):
        gold = {(item.content_id, item.page_number)
                for item in case.relevant_evidence}
        ordered = sorted(range(len(chunks)),
                         key=lambda index: cosine(query, vectors[index]),
                         reverse=True)[:k]
        rank = next((position for position, index in enumerate(ordered, 1)
                     if (chunks[index][0], chunks[index][1]) in gold), None)
        ranks.append(rank)
    return {"recall_at_5": round(sum(rank is not None for rank in ranks) /
                                  len(ranks), 4),
            "mrr_at_5": round(sum(1 / rank if rank else 0 for rank in ranks) /
                              len(ranks), 4),
            "case_ranks": {case.id: rank for case, rank in
                           zip(cases, ranks, strict=True)},
            "missed_case_ids": [case.id for case, rank in zip(cases, ranks, strict=True)
                                if rank is None]}


def _source_pages(connection: psycopg.Connection, course_id: UUID,
                  space_key: str) -> list[tuple[UUID, int, int, str]]:
    rows = connection.execute(
        "SELECT revision.content_id, revision.version_number, "
        "chunk.page_number, chunk.chunk_text "
        "FROM ai_tutor.ai_source_chunks AS chunk "
        "JOIN ai_tutor.ai_source_revisions AS revision "
        "ON revision.id = chunk.source_revision_id "
        "WHERE chunk.course_id = %s AND chunk.embedding_space_key = %s "
        "AND chunk.page_number IS NOT NULL AND " + CURRENT_SOURCE +
        " ORDER BY revision.content_id, chunk.page_number, chunk.chunk_index",
        (course_id, space_key),
    ).fetchall()
    pages = [(row["content_id"], row["version_number"],
              row["page_number"], row["chunk_text"])
             for row in rows]
    if not pages or len({(content_id, page) for content_id, _, page, _ in pages}) != len(pages):
        raise ValueError("Experiment expects exactly one current chunk per PDF page")
    return pages


def validate_gold_versions(cases: list[EvalCase],
                           pages: list[tuple[UUID, int, int, str]]) -> None:
    current = {(content_id, page): version
               for content_id, version, page, _ in pages}
    for case in cases:
        for gold in case.relevant_evidence:
            if current.get((gold.content_id, gold.page_number)) != gold.version_number:
                raise ValueError(f"Case {case.id} references a missing or stale source page")


def compare_chunk_sizes(cases: list[EvalCase], *, max_chars: tuple[int, ...],
                        overlap_chars: int, output: Path,
                        query_pause_seconds: float = 0) -> dict:
    if not cases or any(case.category != "in_scope" for case in cases):
        raise ValueError("Chunk-size experiment needs in-scope gold cases")
    courses = {case.course_id for case in cases}
    if len(courses) != 1 or not max_chars:
        raise ValueError("Use one course and at least one chunk size")
    space_key = os.environ["AI_TUTOR_EMBEDDING_SPACE_KEY"]
    with httpx.Client(timeout=30) as client:
        embedding = embedding_provider_from_env(client)
        with psycopg.connect(os.environ["AI_TUTOR_DATABASE_URL"],
                             row_factory=dict_row) as connection:
            pages = _source_pages(connection, next(iter(courses)), space_key)
        validate_gold_versions(cases, pages)
        queries = []
        for case in cases:
            queries.append(embedding.embed_query(case.question))
            if query_pause_seconds and case is not cases[-1]:
                time.sleep(query_pause_seconds)
        variants = []
        for size in max_chars:
            if size <= overlap_chars * 2:
                raise ValueError("Chunk size must exceed twice the overlap")
            chunks = []
            for content_id, _, page, text in pages:
                for chunk in chunk_passages(
                        [Passage(text, page_number=page)],
                        max_chars=size, overlap_chars=overlap_chars):
                    chunks.append((content_id, page, chunk.text))
            started = time.perf_counter()
            vectors = []
            for start in range(0, len(chunks), 32):
                vectors.extend(embedding.embed_passages(
                    [text for _, _, text in chunks[start:start + 32]]))
            embed_seconds = round(time.perf_counter() - started, 3)
            metrics = score_questions(cases, queries, chunks, vectors)
            variants.append({"max_chars": size, "overlap_chars": overlap_chars,
                             "chunks": len(chunks),
                             "embedding_seconds": embed_seconds, **metrics})
    labels_reviewed = all(case.reviewed for case in cases)
    report = {"course_id": str(next(iter(courses))),
              "embedding_space": space_key, "cases": len(cases),
              "labels_reviewed": labels_reviewed,
              "source_pages": len(pages), "variants": variants,
              "limitations": "Local exhaustive cosine experiment on current page text; "
                             "not the production pgvector latency benchmark. "
                             + ("Reviewed labels" if labels_reviewed else "Draft labels")
                             + "; no independent holdout."}
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n",
                      encoding="utf-8")
    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dataset", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--sizes", nargs="+", type=int, default=[1000, 1500, 3000])
    parser.add_argument("--overlap", type=int, default=200)
    parser.add_argument("--query-pause-seconds", type=float, default=1)
    args = parser.parse_args()
    cases = [case for case in load_cases(args.dataset)
             if case.category == "in_scope"]
    report = compare_chunk_sizes(cases,
                                 max_chars=tuple(args.sizes),
                                 overlap_chars=args.overlap,
                                 output=args.output,
                                 query_pause_seconds=args.query_pause_seconds)
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
