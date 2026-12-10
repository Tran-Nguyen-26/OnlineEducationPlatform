"""Estimate 100-document embedding usage from a stratified Jina usage sample.

The 18-document corpus is highly uneven; this is a scaled estimate, not an
invoice or a production-document population forecast.
"""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
from hashlib import sha256
import json
from pathlib import Path
import sys

import httpx

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT), str(ROOT / "src")]
from evaluation.scripts.run_evaluation import (
    load_corpus, make_chunks, setup_env, source_passages,
)
from oep_ai_tutor.search.embeddings import embedding_provider_from_env


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--usd-per-million", type=float, required=True)
    args = parser.parse_args()
    if args.usd_per_million < 0:
        raise ValueError("Price must be nonnegative")
    setup_env()
    manifest_path = ROOT / "evaluation/corpus/manifest.json"
    _, documents = load_corpus(manifest_path)
    corpus = [(doc_id, doc.metadata["course_id"], source_passages(doc))
              for doc_id, doc in documents.items()]
    chunks = make_chunks(corpus, 3000, 300)
    grouped = {doc_id: [item["text"] for item in chunks if item["document_id"] == doc_id]
               for doc_id in documents}
    sample = [texts[index] for texts in grouped.values()
              for index in sorted({0, len(texts) // 2, len(texts) - 1})]
    sample_chars = sum(len(text) for text in sample)
    usage = 0
    with httpx.Client(timeout=45) as client:
        provider = embedding_provider_from_env(client)
        if type(provider).__name__ != "JinaEmbeddingProvider":
            raise ValueError("This usage estimator requires Jina API responses")
        for start in range(0, len(sample), 32):
            payload = provider._post("https://api.jina.ai/v1/embeddings",
                                     {"model": provider.model, "task": "retrieval.passage",
                                      "dimensions": provider.dimension,
                                      "input": sample[start:start + 32]},
                                     headers={"Authorization": f"Bearer {provider.api_key}"})
            count = payload.get("usage", {}).get("total_tokens")
            if type(count) is not int or count <= 0:
                raise ValueError("Jina did not report valid token usage")
            usage += count
    total_chars = sum(len(item["text"]) for item in chunks)
    tokens_18 = round(total_chars * usage / sample_chars)
    tokens_100 = round(tokens_18 * 100 / len(documents))
    report = {"created_at": datetime.now(timezone.utc).isoformat(),
              "corpus_sha256": sha256(manifest_path.read_bytes()).hexdigest(),
              "embedding_model": provider.model, "dimension": provider.dimension,
              "documents": len(documents), "chunks": len(chunks),
              "sample_passages": len(sample), "sample_chars": sample_chars,
              "sample_provider_tokens": usage, "all_chunk_chars": total_chars,
              "estimated_corpus_tokens": tokens_18,
              "estimated_100_document_tokens": tokens_100,
              "usd_per_million": args.usd_per_million,
              "estimated_100_document_usd": round(tokens_100 * args.usd_per_million / 1_000_000, 4),
              "limitations": ["Extrapolates one token-to-character ratio from three passages per document.",
                              "The 18 frozen documents vary greatly in length; a real 100-document workload may differ.",
                              "Excludes query embedding, retries, hosting and vector-storage costs."]}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
