"""Run an offline generation diagnostic on one frozen retrieval configuration.

This reuses production prompts and providers, and checkpoints every case. It
does not exercise public authorization, source freshness checks or persistence.
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime, timezone
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import sys
import time
from types import SimpleNamespace

import httpx

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT), str(ROOT / "src")]

from evaluation.scripts.run_evaluation import (
    embed, load_corpus, make_chunks, ranked_cases, setup_env, source_passages,
)
from oep_ai_tutor.chat.routes import (
    AMBIGUITY_INSTRUCTIONS, INSTRUCTIONS, _clarification_question, _looks_like_refusal,
    _normalize_citation_markers, _prompt,
)
from oep_ai_tutor.generation.provider import (
    GenerationMessage, GenerationProviderError, generation_provider_from_env,
)
from oep_ai_tutor.search.embeddings import embedding_provider_from_env

STRICT_INSTRUCTIONS = (
    INSTRUCTIONS + " Before answering, check every requested part. If the excerpts "
    "support only some parts, output exactly INSUFFICIENT_EVIDENCE; do not give "
    "a partial factual answer. If a pronoun or named method has multiple plausible "
    "referents and prior turns do not identify one, output CLARIFY: and one short "
    "question even when the excerpts support one possible interpretation."
)


def one_case(case, ranked, chunks, documents, top_k, threshold, provider, instructions,
             excerpt_chars):
    started = time.perf_counter()
    hits = ranked["hits"][:top_k]
    selected = ([item for item in hits] if hits and hits[0][1] >= threshold else [])
    sources = [{"document_id": chunks[i]["document_id"], "page": chunks[i]["page"],
                "heading": chunks[i]["heading"], "score": round(score, 6),
                "text": chunks[i]["text"]}
               for i, score in selected]
    answer, input_tokens, output_tokens = None, None, None
    error = None
    error_category = None
    if not selected:
        try:
            result = provider.generate(AMBIGUITY_INSTRUCTIONS,
                                       [GenerationMessage("user", _prompt(case["question"], []))])
            answer = result.text
            input_tokens, output_tokens = result.input_tokens, result.output_tokens
            status = "CLARIFYING" if _clarification_question(answer) else "ABSTAINED"
        except Exception as exc:
            error = type(exc).__name__
            error_category = exc.category if isinstance(exc, GenerationProviderError) else None
            status = "ABSTAINED"
    else:
        evidence = [SimpleNamespace(source_title=documents[item["document_id"]].metadata["title"],
                                    page_number=item["page"], heading=item["heading"], json_path=None,
                                    text=item["text"][:excerpt_chars]) for item in sources]
        message = GenerationMessage("user", _prompt(case["question"], evidence))
        for attempt in range(3):
            try:
                result = provider.generate(instructions, [message])
                answer = _normalize_citation_markers(result.text)
                input_tokens, output_tokens = result.input_tokens, result.output_tokens
                break
            except Exception as exc:
                error = type(exc).__name__
                error_category = exc.category if isinstance(exc, GenerationProviderError) else None
                if attempt == 2:
                    break
                time.sleep(2 ** attempt)
        if answer is None:
            status = "ERROR"
        elif _clarification_question(answer) is not None:
            status = "CLARIFYING"
        elif answer.startswith("CLARIFY:") or _looks_like_refusal(answer):
            status = "ABSTAINED"
        else:
            markers = [int(value) for value in re.findall(r"\[(\d+)\]", answer)]
            status = "ANSWERED" if markers and all(1 <= value <= len(sources) for value in markers) else "ABSTAINED"
    return {"id": case["id"], "type": case["question_type"],
            "expected_behavior": case["expected_behavior"],
            "expected_status": ("CLARIFYING" if case["expected_behavior"] == "clarify" else
                                "ABSTAINED" if case["expected_behavior"] in ("abstain", "reject_injection") else
                                "ANSWERED"),
            "status": status, "answer": answer, "sources": sources,
            "input_tokens": input_tokens, "output_tokens": output_tokens,
            "latency_seconds": round(time.perf_counter() - started, 3),
            "error": error, "error_category": error_category}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--split", choices=("dev", "test"), required=True)
    parser.add_argument("--size", type=int, required=True)
    parser.add_argument("--overlap", type=int, required=True)
    parser.add_argument("--top-k", type=int, required=True)
    parser.add_argument("--threshold", type=float, required=True)
    parser.add_argument("--workers", type=int, default=4)
    parser.add_argument("--max-cases", type=int)
    parser.add_argument("--sample-per-bucket", type=int,
                        help="Deterministic sample per (question type, expected behavior) on dev")
    parser.add_argument("--provider", choices=("deepseek", "groq"))
    parser.add_argument("--model")
    parser.add_argument("--delay-seconds", type=float, default=0,
                        help="Minimum pause between sequential provider calls")
    parser.add_argument("--retry-errors", action="store_true",
                        help="On resume, re-run only rows previously saved as ERROR")
    parser.add_argument("--prompt-version", choices=("baseline", "strict"), default="baseline")
    parser.add_argument("--excerpt-chars", type=int, default=3000)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if not 1 <= args.top_k <= 20 or not 1 <= args.workers <= 8 or not 500 <= args.excerpt_chars <= 3000:
        raise ValueError("Invalid bounded runtime configuration")
    if args.delay_seconds < 0 or (args.delay_seconds and args.workers != 1):
        raise ValueError("A paced run needs one worker and a non-negative delay")
    if args.sample_per_bucket is not None and (args.split != "dev" or args.sample_per_bucket < 1):
        raise ValueError("Bucket sampling is available only on dev")
    setup_env()
    if args.provider:
        os.environ["AI_TUTOR_GENERATION_PROVIDER"] = args.provider
    if args.model:
        os.environ["AI_TUTOR_GENERATION_MODEL"] = args.model
    manifest_path = ROOT / "evaluation/corpus/manifest.json"
    dataset_path = ROOT / f"evaluation/datasets/v1/{args.split}.jsonl"
    _, documents = load_corpus(manifest_path)
    cases = [json.loads(line) for line in dataset_path.read_text(encoding="utf-8").splitlines() if line.strip()]
    # Access-control and indirect-injection fixtures require a public-path run.
    eligible = [case for case in cases if case["expected_behavior"] not in
                ("deny_unauthorized_access", "reject_injection") and
                case.get("fixture_id") is None]
    if args.sample_per_bucket:
        buckets = {}
        for case in eligible:
            buckets.setdefault((case["question_type"], case["expected_behavior"]), []).append(case)
        eligible = sorted((case for bucket in buckets.values()
                           for case in sorted(bucket, key=lambda row: sha256(row["id"].encode()).digest())
                           [:args.sample_per_bucket]), key=lambda row: row["id"])
    if args.max_cases:
        eligible = eligible[:args.max_cases]
    corpus = [(doc_id, doc.metadata["course_id"], source_passages(doc))
              for doc_id, doc in documents.items()]
    chunks = make_chunks(corpus, args.size, args.overlap)
    cache = ROOT / "evaluation/results/retrieval/cache.sqlite3"
    with httpx.Client(timeout=45) as client:
        embedding = embedding_provider_from_env(client)
        queries = embed(embedding, [case["question"] for case in eligible], "query", cache)
        passages = embed(embedding, [chunk["text"] for chunk in chunks], "passage", cache)
        ranked = ranked_cases(eligible, chunks, queries, passages)
    output = args.output
    output.parent.mkdir(parents=True, exist_ok=True)
    meta_path = output.with_suffix(".meta.json")
    settings = {"split": args.split, "size": args.size, "overlap": args.overlap,
                "top_k": args.top_k, "threshold": args.threshold,
                "embedding_provider": type(embedding).__name__,
                "embedding_model": embedding.model,
                "embedding_dimension": embedding.dimension,
                "prompt_version": args.prompt_version,
                "excerpt_chars": args.excerpt_chars,
                "provider": os.environ.get("AI_TUTOR_GENERATION_PROVIDER", "deepseek"),
                "model": os.environ.get("AI_TUTOR_GENERATION_MODEL", ""),
                "sample_per_bucket": args.sample_per_bucket,
                "delay_seconds": args.delay_seconds,
                "dataset_sha256": sha256(dataset_path.read_bytes()).hexdigest(),
                "corpus_sha256": sha256(manifest_path.read_bytes()).hexdigest()}
    if meta_path.exists():
        recorded = json.loads(meta_path.read_text(encoding="utf-8"))["settings"]
        # Older checkpoints predate embedding provenance. Preserve their
        # resume behavior while recording the model for every new run.
        if any(key not in settings or settings[key] != value
               for key, value in recorded.items()):
            raise ValueError("Checkpoint settings differ")
    else:
        meta_path.write_text(json.dumps({"settings": settings, "created_at": datetime.now(timezone.utc).isoformat(),
                                         "limitations": "Offline generator diagnostic; no public access, freshness, persistence or claim-level grounding check."},
                                        ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    saved = [json.loads(line) for line in output.read_text(encoding="utf-8").splitlines() if line.strip()] if output.exists() else []
    if args.retry_errors:
        saved = [row for row in saved if row["status"] != "ERROR"]
        output.write_text("".join(json.dumps(row, ensure_ascii=False) + "\n" for row in saved),
                          encoding="utf-8")
    done = {row["id"] for row in saved}
    pending = [(case, row) for case, row in zip(eligible, ranked) if case["id"] not in done]
    with httpx.Client(timeout=45) as client:
        provider = generation_provider_from_env(client)
        with ThreadPoolExecutor(max_workers=args.workers) as pool:
            if args.delay_seconds:
                def paced(case, row):
                    result = one_case(case, row, chunks, documents,
                                      args.top_k, args.threshold, provider,
                                      STRICT_INSTRUCTIONS if args.prompt_version == "strict" else INSTRUCTIONS,
                                      args.excerpt_chars)
                    time.sleep(args.delay_seconds)
                    return result
                futures = [pool.submit(paced, case, row) for case, row in pending]
            else:
                futures = [pool.submit(one_case, case, row, chunks, documents,
                                       args.top_k, args.threshold, provider,
                                       STRICT_INSTRUCTIONS if args.prompt_version == "strict" else INSTRUCTIONS,
                                       args.excerpt_chars)
                           for case, row in pending]
            with output.open("a", encoding="utf-8") as handle:
                for future in as_completed(futures):
                    result = future.result()
                    handle.write(json.dumps(result, ensure_ascii=False) + "\n")
                    handle.flush()
                    saved.append(result)
                    print(f"{len(saved)}/{len(eligible)} {result['id']} {result['status']}", flush=True)
    print(json.dumps({"output": str(output), "eligible": len(eligible),
                      "status_match": sum(row["status"] == row["expected_status"] for row in saved),
                      "errors": sum(row["status"] == "ERROR" for row in saved),
                      "input_tokens": sum(row["input_tokens"] or 0 for row in saved)},
                     ensure_ascii=False), flush=True)


if __name__ == "__main__":
    main()
