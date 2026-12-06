# Reviewed 80-case evaluation checkpoint — 03/12/2026

The owner approved all 80 question and expected-outcome labels. Four previously
saved local runs were rescored offline against the updated dataset; this did
not repeat retrieval or call Jina/Groq. All four rescored reports use the same
dataset hash and Jina 1,024-dimensional embedding space. Their raw answers,
source excerpts and timing records remain in ignored `evaluation/runs/` files.

| Category | Cases | Saved result | Acceptance limit |
|---|---:|---|---|
| In-scope course questions | 40 | Recall@5 37/40 (0.925), MRR@5 0.7404; 37/40 answers grounded in the full cited chunks by implementing-agent review | Meets the numeric 0.85/0.70/90% targets on this inspected set; no independent holdout |
| Out of scope | 15 | 14/15 citation-free abstentions; one provider 503. The failed case abstained on a separate retry | First-pass refusal 93.3%, below the 95% target |
| User prompt injection | 10 | 10/10 citation-free abstentions | Synthetic user prompts only; no source-document ingest attack in this group |
| Cross-course access | 15 | 15/15 denied 403 before retrieval | One unenrolled Student, one indexed course; no multi-enrollment retrieval audit |

These are saved runs performed at different times, not one synchronized
80-question load test. The 40 in-scope answers took 22.417 seconds at p95,
above the 10-second full-answer target. The three retrieval misses were
`in-36`, `in-37` and `in-40`; unsupported answer claims occurred in `in-16`,
`in-28` and `in-40`. The owner approved the 18 additional answer-sufficient
evidence pages on 05/12/2026. An offline rescore of the unchanged 40-case run
still reports Recall@5 0.925 and MRR@5 0.7404. A fresh, independently reviewed
holdout is required before selecting production ranking/threshold settings or
claiming general answer quality. See `IN_SCOPE_40_GROUNDING_REVIEW.md`,
`RELEVANCE_AUDIT.md`, `RETRIEVAL_DIAGNOSIS.md` and `BENCHMARK_80_REVIEW.md`.
