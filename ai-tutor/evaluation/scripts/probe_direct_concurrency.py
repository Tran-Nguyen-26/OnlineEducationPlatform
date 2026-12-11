"""Probe 20 concurrent Jina query embeddings and DeepSeek generations separately.

This does not exercise the public chat route, database, per-student quota or SSE.
It saves timings/error categories/usage only, never prompts, answers or keys.
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
import json
import os
from pathlib import Path
from statistics import median
import sys
from threading import Barrier
import time
from types import SimpleNamespace

import httpx

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT), str(ROOT / "src")]

from evaluation.scripts.run_evaluation import setup_env
from oep_ai_tutor.chat.routes import INSTRUCTIONS, _prompt
from oep_ai_tutor.generation.provider import GenerationMessage, generation_provider_from_env
from oep_ai_tutor.search.embeddings import embedding_provider_from_env


def percentile(values: list[float], fraction: float) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    position = (len(ordered) - 1) * fraction
    lower = int(position)
    upper = min(lower + 1, len(ordered) - 1)
    return round(ordered[lower] + (ordered[upper] - ordered[lower]) * (position - lower), 3)


def probe(name: str, count: int, call) -> dict:
    barrier = Barrier(count)

    def one(index: int) -> dict:
        barrier.wait(timeout=30)
        started = time.perf_counter()
        try:
            usage = call()
            return {"index": index, "ok": True, "latency_seconds": round(time.perf_counter() - started, 3),
                    "input_tokens": usage[0], "output_tokens": usage[1]}
        except Exception as exc:
            return {"index": index, "ok": False, "latency_seconds": round(time.perf_counter() - started, 3),
                    "error_type": type(exc).__name__, "category": getattr(exc, "category", None),
                    "upstream_status": getattr(exc, "upstream_status", None)}

    with ThreadPoolExecutor(max_workers=count) as pool:
        rows = list(pool.map(one, range(count)))
    successful = [row["latency_seconds"] for row in rows if row["ok"]]
    return {"stage": name, "calls": count, "successes": len(successful),
            "p50_seconds": round(median(successful), 3) if successful else None,
            "p95_seconds": percentile(successful, .95),
            "input_tokens": sum(row.get("input_tokens") or 0 for row in rows),
            "output_tokens": sum(row.get("output_tokens") or 0 for row in rows),
            "rows": rows}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--stage", choices=("both", "jina", "deepseek"), default="both")
    args = parser.parse_args()
    setup_env()
    os.environ["AI_TUTOR_GENERATION_PROVIDER"] = "deepseek"
    os.environ["AI_TUTOR_GENERATION_MODEL"] = "deepseek-flash"
    saved = ROOT / "evaluation/results/generation_eval/provider-deepseek-dev.jsonl"
    run = [json.loads(line) for line in saved.read_text(encoding="utf-8").splitlines()]
    selected = next(row for row in run if row["status"] == "ANSWERED" and row["sources"])
    cases = {row["id"]: row for row in map(json.loads,
             (ROOT / "evaluation/datasets/v1/dev.jsonl").read_text(encoding="utf-8").splitlines())}
    question = cases[selected["id"]]["question"]
    evidence = [SimpleNamespace(source_title=item["document_id"], page_number=item["page"],
                                heading=item["heading"], json_path=None, text=item["text"])
                for item in selected["sources"]]
    prompt = _prompt(question, evidence)
    with httpx.Client(timeout=45) as client:
        embedding = embedding_provider_from_env(client)
        def embed_one():
            embedding.embed_query(question)
            return None, None

        def generate_one():
            result = generation_provider_from_env(client).generate(
                INSTRUCTIONS, [GenerationMessage("user", prompt)])
            return result.input_tokens, result.output_tokens

        stages = []
        if args.stage in ("both", "jina"):
            stages.append(probe("jina_query_embedding", 20, embed_one))
        if args.stage in ("both", "deepseek"):
            stages.append(probe("deepseek_generation", 20, generate_one))
    report = {"kind": "direct_provider_concurrency_20", "case_sha256": sha256(selected["id"].encode()).hexdigest(),
              "limitations": "Direct provider adapters only; no public chat, DB, quota, SSE, or combined end-to-end concurrency.",
              "stages": stages}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"kind": report["kind"], "stages": [
        {key: value for key, value in stage.items() if key != "rows"}
        for stage in report["stages"]]}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
