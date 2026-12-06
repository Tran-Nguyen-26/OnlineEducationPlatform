# N1 page-preserving chunk-size comparison — 29/11/2026

The isolated evaluator read the current 92 indexed PDF pages in the local demo
course and embedded three page-preserving chunk variants with live Jina. It
ranked the same 40 owner-approved in-scope questions using the expanded
accepted-page labels. The raw top-five hits and vectors' scores are in ignored
`evaluation/runs/chunk-size-comparison-expanded.json`. Production chunks and
vectors were not modified.

| Maximum characters | Chunks | Recall@5 | MRR@5 | Passage embedding time |
| ---: | ---: | ---: | ---: | ---: |
| 1,000 | 192 | 0.900 | 0.6692 | 7.287 s |
| 1,500 | 132 | 0.950 | 0.7438 | 6.007 s |
| 3,000 | 92 | 0.925 | 0.7383 | 3.564 s |

All variants used 200-character overlap. Each question's five highest-ranked
content/page IDs and similarity scores are saved, so the same report can be
rescored after a label correction without another provider call. A same-label
offline rescore reproduced every aggregate value above. The rescorer checks
question text, course and the saved source version for each gold page; it does
not prove that the live database still contains those versions.

Compared with 3,000 characters in this same run, 1,500 characters recovered
`in-37` at rank 3. Both variants still missed `in-36` and `in-40`. The
1,000-character variant also missed `in-09` and `in-19`. The 1,500-character
variant improved some ranks and worsened others; the small aggregate gain is
one additional top-five hit on this set. The fresh 3,000-character MRR differs
slightly from the prior production exact-vector run because this is a separate
embedding and exhaustive in-memory ranking run.

This is an exploratory comparison on the same questions used to inspect
retrieval misses, with no independent holdout. It excludes pgvector query
latency, indexing end-to-end time and answer quality. Keep the current
production chunking until a fresh reviewed holdout and end-to-end checks show
that a change improves the desired outcomes.

Reproduce from `ai-tutor/` with the local M7 database and provider settings:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation.chunking --dataset evaluation/benchmark_80_draft.jsonl --output evaluation/runs/chunk-size-comparison-expanded.json
uv run --locked python -m oep_ai_tutor.evaluation.chunking --dataset evaluation/benchmark_80_draft.jsonl --rescore evaluation/runs/chunk-size-comparison-expanded.json --output evaluation/runs/chunk-size-comparison-expanded-rescored.json
```
