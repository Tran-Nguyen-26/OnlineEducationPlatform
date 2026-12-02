# Course-wide lexical retrieval baseline — 27/11/2026

`oep_ai_tutor.evaluation_lexical` ranks every **current, course-scoped** M7
chunk by word-level BM25. It reads the same indexed text and reviewed gold
labels as the vector runs, makes no embedding/generation calls, and never
changes production retrieval. Vietnamese words are matched as Unicode tokens;
there is no language-specific segmentation, stemming or synonym expansion.
Raw per-case reports are ignored under `evaluation/runs/`.

| Reviewed set | Method | Recall@5 | MRR@5 |
| --- | --- | ---: | ---: |
| 10-case PoC | Exact vector baseline | 0.80 | 0.72 |
| 10-case PoC | Word BM25 | 0.80 | 0.75 |
| 40 in-scope cases | Exact vector baseline, expanded accepted pages | 0.925 | 0.7404 |
| 40 in-scope cases | Word BM25 | 0.80 | 0.6083 |

The lexical top five misses `rag-10` as well as `rag-09`. On the 40-case set it
misses `in-07`, `in-19`, `in-26`, `in-34`, `in-36`, `in-37`, `in-39` and `in-40`.
Thus it does not recover any of the three remaining vector misses. A simple
lexical replacement is not supported by this evidence. This is an exploratory
comparison on the same labels used to inspect the vector baseline; it is not a
holdout, and it says nothing about answer grounding or large-scale latency.

Run locally with the current M7 database and environment loaded:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation_lexical --dataset evaluation/poc_cases.jsonl --output evaluation/runs/poc-lexical.json
uv run --locked python -m oep_ai_tutor.evaluation_lexical --dataset evaluation/benchmark_80_draft.jsonl --output evaluation/runs/in-scope-40-lexical.json
```
