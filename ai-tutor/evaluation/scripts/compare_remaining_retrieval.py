"""Paired dense/BM25/hybrid comparison on the approved private benchmark.

Uses the production parser and cached Jina vectors. Writes only aggregate and
case identifiers; source passages, questions and vectors stay in the local cache.
"""
from __future__ import annotations

import argparse
from collections import Counter
from datetime import datetime, timezone
from hashlib import sha256
import json
import math
from pathlib import Path
import sys
import time

import httpx
import numpy as np

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT), str(ROOT / "src")]
from evaluation.scripts.run_evaluation import (
    embed, gold_match, load_corpus, make_chunks, setup_env, source_passages,
)
from oep_ai_tutor.evaluation.lexical import tokens
from oep_ai_tutor.search.embeddings import embedding_provider_from_env


def prepare(split: str):
    manifest = ROOT / "evaluation/corpus/manifest.json"
    dataset = ROOT / f"evaluation/datasets/v1/{split}.jsonl"
    _, documents = load_corpus(manifest)
    corpus = [(doc_id, doc.metadata["course_id"], source_passages(doc))
              for doc_id, doc in documents.items()]
    cases = [json.loads(line) for line in dataset.read_text(encoding="utf-8").splitlines()]
    if any(case.get("review_status") != "approved" for case in cases):
        raise ValueError("Only approved cases can be compared")
    return manifest, dataset, make_chunks(corpus, 3000, 300), cases


def lexical_index(chunks):
    docs = [Counter(tokens(chunk["text"])) for chunk in chunks]
    lengths = np.array([sum(doc.values()) for doc in docs], dtype=np.float64)
    posting = {}
    for index, doc in enumerate(docs):
        for word, count in doc.items():
            posting.setdefault(word, []).append((index, count))
    return lengths, posting


def lexical_scores(question, indices, lengths, posting):
    scores = np.zeros(len(lengths), dtype=np.float64)
    mask = np.zeros(len(lengths), dtype=np.bool_)
    mask[indices] = True
    n = len(indices)
    avg_len = float(lengths[indices].mean())
    for word in set(tokens(question)):
        entries = [(index, count) for index, count in posting.get(word, ()) if mask[index]]
        if not entries:
            continue
        idf = math.log(1 + (n - len(entries) + .5) / (len(entries) + .5))
        for index, count in entries:
            scores[index] += idf * (count * 2.2) / (
                count + 1.2 * (.25 + .75 * lengths[index] / avg_len))
    return scores


def score_order(indices, scores):
    return indices[np.argsort(-scores[indices], kind="stable")]


def combine(dense_order, lexical_order, weight):
    # RRF uses ranks, avoiding incomparable cosine and BM25 score scales.
    union = list(dict.fromkeys([*dense_order[:40], *lexical_order[:40]]))
    dense_rank = {int(index): rank for rank, index in enumerate(dense_order[:40], 1)}
    lexical_rank = {int(index): rank for rank, index in enumerate(lexical_order[:40], 1)}
    return sorted(union, key=lambda index: -(
        1 / (60 + dense_rank[index]) if index in dense_rank else 0) -
        weight * (1 / (60 + lexical_rank[index]) if index in lexical_rank else 0))


def metrics(cases, chunks, orders, top_k=8):
    selected = [(case, order) for case, order in zip(cases, orders)
                if case.get("reference_evidence") and case["expected_behavior"] in
                ("answer_with_citations", "socratic_hint")]
    ranks, recalls, context = [], [], []
    for case, order in selected:
        gold_ranks = [next((position for position, index in enumerate(order[:top_k], 1)
                            if gold_match(chunks[index], evidence)), None)
                      for evidence in case["reference_evidence"]]
        ranks.append(min((rank for rank in gold_ranks if rank), default=None))
        recalls.append(sum(rank is not None for rank in gold_ranks) / len(gold_ranks))
        context.append(sum(len(chunks[index]["text"]) for index in order[:top_k]))
    n = len(selected)
    return {"answerable": n, "hit_at_8": sum(rank is not None for rank in ranks),
            "evidence_recall": round(sum(recalls) / n, 4),
            "complete_evidence": sum(value == 1 for value in recalls),
            "mrr": round(sum(1 / rank for rank in ranks if rank) / n, 4),
            "mean_context_chars": round(sum(context) / n, 1),
            "missed_ids": [case["id"] for (case, _), rank in zip(selected, ranks)
                           if rank is None]}


def run(split, weights):
    setup_env()
    manifest, dataset, chunks, cases = prepare(split)
    cache = ROOT / "evaluation/results/retrieval/cache.sqlite3"
    with httpx.Client(timeout=45) as client:
        provider = embedding_provider_from_env(client)
        queries = embed(provider, [case["question"] for case in cases], "query", cache)
        passages = embed(provider, [chunk["text"] for chunk in chunks], "passage", cache)
    queries = queries / np.maximum(np.linalg.norm(queries, axis=1, keepdims=True), 1e-12)
    passages = passages / np.maximum(np.linalg.norm(passages, axis=1, keepdims=True), 1e-12)
    lengths, posting = lexical_index(chunks)
    by_course = {course: np.asarray([i for i, chunk in enumerate(chunks)
                                     if chunk["course_id"] == course], dtype=np.int32)
                 for course in {case["course_id"] for case in cases}}
    orders = {"dense": [], "bm25": [], **{f"rrf_{weight:g}": [] for weight in weights}}
    top_scores = []
    elapsed = {key: 0.0 for key in orders}
    for case, query in zip(cases, queries):
        indices = by_course[case["course_id"]]
        start = time.perf_counter()
        cosine = passages[indices] @ query
        dense_scores = np.zeros(len(chunks), dtype=np.float32)
        dense_scores[indices] = cosine
        dense = score_order(indices, dense_scores)
        elapsed["dense"] += time.perf_counter() - start
        start = time.perf_counter()
        lexical = score_order(indices, lexical_scores(case["question"], indices, lengths, posting))
        elapsed["bm25"] += time.perf_counter() - start
        orders["dense"].append(dense[:8].tolist())
        orders["bm25"].append(lexical[:8].tolist())
        top_scores.append(float(dense_scores[dense[0]]))
        for weight in weights:
            start = time.perf_counter()
            key = f"rrf_{weight:g}"
            orders[key].append(combine(dense, lexical, weight)[:8])
            elapsed[key] += time.perf_counter() - start
    variants = {key: {**metrics(cases, chunks, value),
                      "offline_ranking_mean_ms": round(1000 * elapsed[key] / len(cases), 3)}
                for key, value in orders.items()}
    negative = [i for i, case in enumerate(cases) if case["question_type"] == "unanswerable"]
    positive = [i for i, case in enumerate(cases) if case.get("reference_evidence") and
                case["expected_behavior"] in ("answer_with_citations", "socratic_hint")]
    gates = {}
    for threshold in (0.15, 0.3, 0.4, 0.5, 0.6):
        gates[str(threshold)] = {
            "unanswerable_rejected": sum(top_scores[i] < threshold for i in negative),
            "unanswerable_total": len(negative),
            "answerable_rejected": sum(top_scores[i] < threshold for i in positive),
            "answerable_total": len(positive)}
    return {"created_at": datetime.now(timezone.utc).isoformat(), "split": split,
            "corpus_sha256": sha256(manifest.read_bytes()).hexdigest(),
            "dataset_sha256": sha256(dataset.read_bytes()).hexdigest(),
            "chunk_count": len(chunks), "case_count": len(cases),
            "embedding_model": provider.model, "embedding_dimensions": provider.dimension,
            "variants": variants, "score_gates": gates,
            "limits": "Offline Python ranking from cached vectors; timing excludes database, "
                      "network, generation, index build, and auth. Word tokenization is basic; "
                      "the RRF variants are retrieval candidates, not production implementations."}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--split", choices=("dev", "test"), required=True)
    parser.add_argument("--weights", type=float, nargs="+", default=[0.25, 0.5, 1.0])
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if any(not 0 < weight <= 2 for weight in args.weights):
        parser.error("RRF lexical weights must be in (0, 2]")
    result = run(args.split, args.weights)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"output": str(args.output), "variants": result["variants"],
                      "score_gates": result["score_gates"]}, ensure_ascii=False))


if __name__ == "__main__":
    main()
