"""Stress the current previous-turn query concatenation on topic switches.

This diagnostic uses approved single-turn questions paired with a different
approved question from the same course. It cannot judge genuine follow-ups.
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
    embed, load_corpus, make_chunks, metrics, ranked_cases, setup_env,
    source_passages,
)
from oep_ai_tutor.chat.routes import _search_query
from oep_ai_tutor.generation.provider import GenerationMessage
from oep_ai_tutor.search.embeddings import embedding_provider_from_env


FOLLOWUP_QUESTION = "Bạn giải thích kỹ hơn về nội dung vừa hỏi được không?"


def run(split, scenario):
    setup_env()
    manifest = ROOT / "evaluation/corpus/manifest.json"
    dataset = ROOT / f"evaluation/datasets/v1/{split}.jsonl"
    cases = [json.loads(line) for line in dataset.read_text(encoding="utf-8").splitlines()]
    _, documents = load_corpus(manifest)
    corpus = [(doc_id, doc.metadata["course_id"], source_passages(doc))
              for doc_id, doc in documents.items()]
    chunks = make_chunks(corpus, 3000, 300)
    if scenario == "referential":
        prior = [case for case in cases if case["question_type"] in
                 ("direct_factual", "conceptual") and
                 case["expected_behavior"] == "answer_with_citations" and
                 len(case["reference_evidence"]) == 1]
        cases = [{**case, "id": case["id"] + ":followup",
                  "question": FOLLOWUP_QUESTION} for case in prior]
    else:
        prior = []
        for case in cases:
            alternatives = [other for other in cases if other["course_id"] == case["course_id"]
                            and other["id"] != case["id"] and
                            other["question_type"] != case["question_type"]]
            if not alternatives:
                raise ValueError("No same-course alternate topic")
            prior.append(min(alternatives, key=lambda row: sha256(
                (case["id"] + row["id"]).encode()).digest()))
    concat = [previous["question"] + "\n" + case["question"]
              for case, previous in zip(cases, prior)]
    policy = [_search_query(case["question"],
                            [GenerationMessage("user", previous["question"])], None)
              for case, previous in zip(cases, prior)]
    cache = ROOT / "evaluation/results/retrieval/cache.sqlite3"
    with httpx.Client(timeout=45) as client:
        provider = embedding_provider_from_env(client)
        passages = embed(provider, [chunk["text"] for chunk in chunks], "passage", cache)
        current_vectors = embed(provider, [case["question"] for case in cases], "query", cache)
        concat_vectors = embed(provider, concat, "query", cache)
        policy_vectors = embed(provider, policy, "query", cache)
    single = ranked_cases(cases, chunks, current_vectors, passages)
    joined = ranked_cases(cases, chunks, concat_vectors, passages)
    conditional = ranked_cases(cases, chunks, policy_vectors, passages)
    return {"created_at": datetime.now(timezone.utc).isoformat(), "split": split,
            "scenario": scenario,
            "dataset_sha256": sha256(dataset.read_bytes()).hexdigest(),
            "corpus_sha256": sha256(manifest.read_bytes()).hexdigest(),
            "single_question": metrics(single, chunks, 8, .15),
            "previous_plus_current": metrics(joined, chunks, 8, .15),
            "conditional_policy": metrics(conditional, chunks, 8, .15),
            "cases": [{"id": case["id"], "previous_id": previous["id"],
                       "single_gold_ranks": left["gold_ranks"],
                       "joined_gold_ranks": right["gold_ranks"],
                       "policy_gold_ranks": chosen["gold_ranks"]}
                      for case, previous, left, right, chosen in zip(cases, prior, single,
                                                                      joined, conditional)],
            "limits": ("Artificial same-course topic switch; no genuine follow-up labels."
                       if scenario == "topic_switch" else
                       "Synthetic referential question reusing the prior question's single gold span; "
                       "not human-reviewed and not an answer-generation benchmark.")}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--split", choices=("dev", "test"), required=True)
    parser.add_argument("--scenario", choices=("topic_switch", "referential"),
                        default="topic_switch")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    report = run(args.split, args.scenario)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n",
                           encoding="utf-8")
    print(json.dumps({key: report[key] for key in
                      ("single_question", "previous_plus_current", "conditional_policy")},
                     ensure_ascii=False))


if __name__ == "__main__":
    main()
