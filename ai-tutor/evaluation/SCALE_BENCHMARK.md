# N1 synthetic pgvector scale baseline — 26/11/2026

`oep_ai_tutor.evaluation_scale` migrated a **fresh disposable PostgreSQL 17.12
database** and inserted 20,000 synthetic, 1,024-dimensional chunks for one
course/lesson/current `READY` source. The database's bind-mounted data directory
was on drive E. The runner called the actual `PgvectorStore.query` adapter,
which opens a new database connection for each call. It verified that a foreign
course returned no matches. No model provider or production database was used.

Run from `ai-tutor/` against a **fresh** database named `n1_benchmark` with the
pgvector extension available:

```powershell
$env:AI_TUTOR_TEST_DATABASE_URL='postgresql://<user>:<password>@127.0.0.1:<port>/n1_benchmark'
uv run --locked python -m oep_ai_tutor.evaluation_scale --output evaluation/runs/n1-scale-20000.json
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
