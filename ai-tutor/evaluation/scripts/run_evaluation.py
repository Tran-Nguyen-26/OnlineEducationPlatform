"""Reproducible offline retrieval tuning on the private frozen benchmark.

Uses the production parser, chunker and embedding provider. Measures retrieval
only; database latency, authorization and generation need separate tests.
"""
from __future__ import annotations

import argparse
from collections import Counter
from datetime import datetime, timezone
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import sqlite3
import sys
import time

import httpx
import numpy as np

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT), str(ROOT / "src")]
from evaluation.scripts.inspect_evidence import load_corpus
from oep_ai_tutor.indexing.parsing import chunk_passages, parse_source
from oep_ai_tutor.search.embeddings import embedding_provider_from_env


def setup_env():
    path = ROOT / ".env.local"
    if path.exists():
        for line in path.read_text(encoding="utf-8-sig").splitlines():
            if line and not line.lstrip().startswith("#") and "=" in line:
                key, value = line.split("=", 1)
                os.environ.setdefault(key.strip(), value.strip().strip('"'))


def source_passages(doc):
    data, fmt = doc.data, doc.metadata["format"]
    if fmt == "pdf":
        return parse_source("PDF", data, file_name="source.pdf", mime_type="application/pdf")
    if fmt == "md":
        return parse_source("FILE", data, file_name="source.md", mime_type="text/markdown")
    if fmt == "docx":
        return parse_source("FILE", data, file_name="source.docx", mime_type="application/vnd.openxmlformats-officedocument.wordprocessingml.document")
    return parse_source("TEXT", data.decode("utf-8-sig"))


def make_chunks(documents, size, overlap):
    return [{"document_id": doc_id, "course_id": course_id,
             "page": chunk.page_number, "heading": chunk.heading, "text": chunk.text}
            for doc_id, course_id, source in documents
            for chunk in chunk_passages(source, max_chars=size, overlap_chars=overlap)]


def embed(provider, texts, task, cache):
    cache.parent.mkdir(parents=True, exist_ok=True)
    with sqlite3.connect(cache) as db:
        db.execute("CREATE TABLE IF NOT EXISTS vectors (key TEXT PRIMARY KEY, vector BLOB NOT NULL)")
        keys = [sha256(json.dumps([type(provider).__name__, provider.model,
                                   provider.dimension, task, text],
                                  ensure_ascii=False).encode()).hexdigest() for text in texts]
        unique = dict(zip(keys, texts))
        known = {}
        for key in unique:
            row = db.execute("SELECT vector FROM vectors WHERE key=?", (key,)).fetchone()
            if row:
                vector = np.frombuffer(row[0], dtype=np.float32)
                if vector.shape != (provider.dimension,):
                    raise ValueError("Invalid cached vector")
                known[key] = vector
        pending = [(key, text) for key, text in unique.items() if key not in known]
        for start in range(0, len(pending), 32):
            batch = pending[start:start + 32]
            batch_texts = [text for _, text in batch]
            for attempt in range(7):
                try:
                    vectors = (provider._embed(batch_texts, "retrieval.query")
                               if task == "query" and type(provider).__name__ == "JinaEmbeddingProvider"
                               else [provider.embed_query(text) for text in batch_texts] if task == "query"
                               else provider.embed_passages(batch_texts))
                    break
                except Exception as exc:
                    if attempt == 6:
                        raise
                    # Jina's minute-level token quota can trigger 429 during
                    # a large corpus run. The SQLite checkpoint resumes cleanly.
                    delay = min(60, 5 * (2 ** attempt)) if getattr(exc, "category", None) == "rate_limited" else min(15, 2 ** attempt)
                    print(f"{task}: {type(exc).__name__}; retry in {delay}s", flush=True)
                    time.sleep(delay)
            for (key, _), vector in zip(batch, vectors, strict=True):
                array = np.asarray(vector, dtype=np.float32)
                if array.shape != (provider.dimension,) or not np.isfinite(array).all():
                    raise ValueError("Invalid provider embedding")
                db.execute("INSERT INTO vectors VALUES (?, ?)", (key, array.tobytes()))
                known[key] = array
            db.commit()
            print(f"{task}: {len(known)}/{len(unique)} unique vectors", flush=True)
    return np.stack([known[key] for key in keys])


def grams(text):
    words = re.findall(r"\w+", text.casefold(), flags=re.UNICODE)
    return set(zip(*(words[i:] for i in range(5)))) if len(words) >= 5 else set()


def gold_match(chunk, gold):
    if chunk["document_id"] != gold["document_id"]:
        return False
    if "page" in gold["locator"]:
        return chunk["page"] == gold["locator"]["page"]
    expected = grams(gold["excerpt"])
    return (len(expected & grams(chunk["text"])) / len(expected) >= 0.2 if expected
            else gold["excerpt"].casefold().strip() in chunk["text"].casefold())


def ranked_cases(cases, chunks, queries, passages):
    queries = queries / np.maximum(np.linalg.norm(queries, axis=1, keepdims=True), 1e-12)
    passages = passages / np.maximum(np.linalg.norm(passages, axis=1, keepdims=True), 1e-12)
    scores = queries @ passages.T
    course_indices = {course: np.asarray([i for i, chunk in enumerate(chunks)
                                          if chunk["course_id"] == course], dtype=np.int32)
                      for course in {case["course_id"] for case in cases}}
    result = []
    for j, case in enumerate(cases):
        candidates = course_indices[case["course_id"]]
        order = candidates[np.argsort(-scores[j, candidates], kind="stable")][:20]
        hits = [(int(i), float(scores[j, i])) for i in order]
        gold = case.get("reference_evidence", [])
        ranks = [next((rank for rank, (i, _) in enumerate(hits, 1)
                       if gold_match(chunks[i], evidence)), None) for evidence in gold]
        result.append({"id": case["id"], "type": case["question_type"],
                       "behavior": case["expected_behavior"],
                       "answerability": case.get("answerability"),
                       "gold_ranks": ranks, "hits": hits})
    return result


def metrics(rows, chunks, k, threshold):
    negatives = [row for row in rows if row["type"] == "unanswerable"]
    rows = [row for row in rows if row["gold_ranks"] and row["behavior"] in
            ("answer_with_citations", "socratic_hint")]
    # The production route gates on the best score, then passes every top-k
    # hit to the generator. It does not filter individual low-scored hits.
    accepted = [[r for r in row["gold_ranks"] if r is not None and r <= k]
                if row["hits"] and row["hits"][0][1] >= threshold else []
                for row in rows]
    first = [min(ranks) if ranks else None for ranks in accepted]
    recall = [len(ranks) / len(row["gold_ranks"]) for row, ranks in zip(rows, accepted)]
    context = [sum(len(chunks[i]["text"]) for i, _ in row["hits"][:k])
               if row["hits"] and row["hits"][0][1] >= threshold else 0
               for row in rows]
    n = len(rows)
    return {"answerable_cases": n, "hit_rate": round(sum(r is not None for r in first)/n, 4),
            "evidence_recall": round(sum(recall)/n, 4),
            "complete_evidence_rate": round(sum(value == 1 for value in recall)/n, 4),
            "mrr": round(sum(1/r if r else 0 for r in first)/n, 4),
            "mean_context_chars": round(sum(context)/n, 1),
            "negative_cases": len(negatives),
            "negative_gate_rate": (round(sum(not row["hits"] or row["hits"][0][1] < threshold
                                             for row in negatives)/len(negatives), 4)
                                   if negatives else None),
            "missed_ids": [row["id"] for row, rank in zip(rows, first) if rank is None]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--split", choices=("dev", "test"), required=True)
    parser.add_argument("--sizes", nargs="+", type=int, default=[1000, 1800, 3000])
    parser.add_argument("--overlaps", nargs="+", type=int, default=[0, 200, 300])
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--embedding-dimension", type=int)
    parser.add_argument("--top-k", type=int, default=8,
                        help="Fixed top-k for the held-out test split")
    parser.add_argument("--threshold", type=float, default=0.15,
                        help="Fixed cosine gate for the held-out test split")
    args = parser.parse_args()
    if args.split == "test" and len(args.sizes) * len(args.overlaps) != 1:
        raise ValueError("Holdout test requires one fixed chunk configuration")
    if not 1 <= args.top_k <= 20 or not 0 <= args.threshold <= 1:
        raise ValueError("Invalid retrieval policy")
    setup_env()
    if args.embedding_dimension is not None:
        if not 128 <= args.embedding_dimension <= 3072:
            raise ValueError("Invalid embedding dimension")
        os.environ["AI_TUTOR_EMBEDDING_DIMENSION"] = str(args.embedding_dimension)
    manifest_path = ROOT / "evaluation/corpus/manifest.json"
    dataset_path = ROOT / f"evaluation/datasets/v1/{args.split}.jsonl"
    _, source_documents = load_corpus(manifest_path)
    documents = [(doc_id, doc.metadata["course_id"], source_passages(doc))
                 for doc_id, doc in source_documents.items()]
    cases = [json.loads(line) for line in dataset_path.read_text(encoding="utf-8").splitlines() if line.strip()]
    if not cases or any(case.get("review_status") != "approved" for case in cases):
        raise ValueError("Expected approved benchmark cases")
    cache = ROOT / "evaluation/results/retrieval/cache.sqlite3"
    variants = []
    case_runs = []
    with httpx.Client(timeout=45) as client:
        provider = embedding_provider_from_env(client)
        queries = embed(provider, [case["question"] for case in cases], "query", cache)
        for size in args.sizes:
            for overlap in args.overlaps:
                chunks = make_chunks(documents, size, overlap)
                passages = embed(provider, [chunk["text"] for chunk in chunks], "passage", cache)
                ranked = ranked_cases(cases, chunks, queries, passages)
                case_runs.append({"chunk_size": size, "overlap": overlap,
                                  "cases": [{"id": row["id"], "type": row["type"],
                                             "gold_ranks": row["gold_ranks"],
                                             "top_score": round(row["hits"][0][1], 6) if row["hits"] else None,
                                             "top_20": [{"document_id": chunks[i]["document_id"],
                                                         "page": chunks[i]["page"],
                                                         "score": round(score, 6)}
                                                        for i, score in row["hits"]]}
                                            for row in ranked]})
                for k in ((args.top_k,) if args.split == "test" else (3, 5, 8, 12)):
                    for threshold in ((args.threshold,) if args.split == "test" else
                                      (0, 0.1, 0.15, 0.2, 0.25, 0.3,
                                       0.35, 0.4, 0.45, 0.5, 0.55, 0.6)):
                        variants.append({"chunk_size": size, "overlap": overlap,
                                         "chunk_count": len(chunks), "top_k": k,
                                         "threshold": threshold,
                                         **metrics(ranked, chunks, k, threshold)})
                print(f"variant {size}/{overlap}: {len(chunks)} chunks", flush=True)
    report = {"created_at": datetime.now(timezone.utc).isoformat(), "split": args.split,
              "corpus_sha256": sha256(manifest_path.read_bytes()).hexdigest(),
              "dataset_sha256": sha256(dataset_path.read_bytes()).hexdigest(),
              "runner_sha256": sha256(Path(__file__).read_bytes()).hexdigest(),
              "parsing_sha256": sha256((ROOT / "src/oep_ai_tutor/indexing/parsing.py").read_bytes()).hexdigest(),
              "embeddings_sha256": sha256((ROOT / "src/oep_ai_tutor/search/embeddings.py").read_bytes()).hexdigest(),
              "embedding_provider": type(provider).__name__, "embedding_model": provider.model,
              "dimension": provider.dimension, "cases": len(cases),
              "case_types": dict(Counter(case["question_type"] for case in cases)),
              "variants": variants, "case_runs": case_runs,
              "limitations": ["Offline exact cosine on production parser output; no pgvector or public authorization latency.",
                              "No generated answer, groundedness, citation support or true abstention score.",
                              "Gold chunk alignment uses exact page or 5-word overlap covering 20% of the evidence span."]}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    best = sorted(variants, key=lambda x: (-x["evidence_recall"], -x["mrr"],
                                                x["mean_context_chars"], x["chunk_count"]))[:5]
    print(json.dumps({"output": str(args.output), "variants": len(variants), "best": best}, ensure_ascii=False), flush=True)


if __name__ == "__main__":
    main()
