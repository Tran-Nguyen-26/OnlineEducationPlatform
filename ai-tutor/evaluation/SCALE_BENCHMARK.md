# N1 synthetic pgvector scale baseline — 26/11/2026

`oep_ai_tutor.evaluation.scale` migrated a **fresh disposable PostgreSQL 17.12
database** and inserted 20,000 synthetic, 1,024-dimensional chunks for one
course/lesson/current `READY` source. The database's bind-mounted data directory
was on drive E. The runner called the actual `PgvectorStore.query` adapter,
which opens a new database connection for each call. It verified that a foreign
course returned no matches. No model provider or production database was used.

Run from `ai-tutor/` against a **fresh** database named `n1_benchmark` with the
pgvector extension available:

```powershell
$env:AI_TUTOR_TEST_DATABASE_URL='postgresql://<user>:<password>@127.0.0.1:<port>/n1_benchmark'
uv run --locked python -m oep_ai_tutor.evaluation.scale --output evaluation/runs/n1-scale-20000.json
```

The script refuses a non-local host, a database with another name or existing M7 data. Raw
timings are in the ignored `evaluation/runs/n1-scale-20000.json` report.

| Condition | Calls after 5 warmups | p50 | p95 | Max |
| --- | ---: | ---: | ---: | ---: |
| Sequential `PgvectorStore.query` | 30 | 630.342 ms | **748.279 ms** | 966.339 ms |
| 20 concurrent query workers, 2 calls each | 40 | 8,387.938 ms | **9,452.510 ms** | 9,485.023 ms |

The 20-worker batch finished in 17.623 seconds. The sequential result is above
the N1 **150 ms retrieval** target even before query embedding and source-text
assembly. The concurrent result measures vector/database contention, **not**
20 simultaneous public chat clients.

`EXPLAIN ANALYZE` on the seeded database showed approximately 418 ms for the
production query shape: a materialized eligible set of 20,000 vectors followed
by exact cosine sort. Removing the materialization but keeping its source
checks still took approximately 335 ms and used a sequential scan. A separate
exploratory 5-result query using the HNSW index's exact
`embedding::vector(1024)` expression took approximately 69 ms, but it did not
perform the production revision/course checks and uses approximate search.
It is **not** a validated replacement. The current adapter intentionally uses
exact ranking after eligibility checks; its HNSW index is not on that SQL path.

These figures are machine/local-Docker baselines using synthetic vectors in
one source and a Windows bind mount. They do not measure realistic multi-course
selectivity, document ingestion, provider time, HTTP, answer generation or
first token. Before changing the production query, compare candidate search
against exact ranking and accepted evidence on a separate reviewed holdout,
verify scope/version filtering under mixed courses and measure its p95 again.

## Opt-in HNSW candidate comparison

An experimental `AI_TUTOR_PGVECTOR_SEARCH_MODE=hnsw` path now scans up to 100
nearest scoped candidates for a top-five request, with `hnsw.iterative_scan = strict_order` and
`hnsw.ef_search = 100`, then checks the current course, lesson, source version,
deactivation job and publication state before returning up to five results. It
falls back to exact search when fewer than five eligible candidates survive.
The default remains `exact`. This path applies only to 1,024-dimensional
vectors and requires pgvector 0.8.0 or newer. [pgvector documents that HNSW
filtering happens after index scanning](https://github.com/pgvector/pgvector#filtering),
which is why short candidate lists need the fallback.

On the **same preserved 20,000-chunk synthetic database**, run the read-only
comparison with:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation.scale --compare-existing --output evaluation/runs/n1-scale-hnsw-comparison.json
```

| Condition | Calls after 5 warmups | p50 | p95 | Max |
| --- | ---: | ---: | ---: | ---: |
| HNSW sequential | 30 | 87.353 ms | **97.668 ms** | 100.819 ms |
| HNSW, 20 query workers × 2 calls | 40 | 504.338 ms | **552.240 ms** | 605.431 ms |

The concurrent batch finished in 1.102 seconds. All 12 deterministic synthetic
query variants had **5/5 top-five overlap** with exact search. An integration
test also checks foreign course/lesson exclusion, a newer pending revision,
deactivation job, inactive course and the short-list exact fallback. The
20,000-chunk query p95 is below 150 ms **for this isolated vector-store call**;
retrieval backend, query embedding and public chat were not measured here.
Approximate ranking can still miss a true nearest eligible page even when five
valid results survive, and the test data contain only one course/source. Keep
HNSW opt-in until a separate reviewed Vietnamese/English relevance holdout and
mixed-course scale run verify quality and latency.

## Existing 40-question course check

The opt-in path was also run through the evaluation CLI on the current
**92-chunk** demo course, using the 40 in-scope Vietnamese questions and their
expanded relevance labels. All 40 ordered top-five chunk-ID lists matched the
saved exact run. Recall@5 remained **0.925** and MRR@5 **0.7404**. The HNSW
run's vector-query p95 was **714.095 ms** and retrieval-backend p95 was
**752.025 ms**; its slowest calls included early queries and one later spike.
The earlier exact run reported vector-query p95 **60.187 ms**, but it was made
at a different time, so those latency values are not a controlled A/B test.
This small-course result does not support switching the default. The raw HNSW
report is ignored at `evaluation/runs/in-scope-40-hnsw-experimental.json`.

The 40 questions were already used for the benchmark label audit, so matching
them is a regression check rather than an independent holdout. A mixed-course
load set must also exercise cases where the HNSW candidate list contains many
foreign, inactive or outdated chunks; the exact fallback may then dominate
latency.
