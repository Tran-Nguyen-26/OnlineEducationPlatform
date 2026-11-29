# N1 synthetic 50-page indexing benchmark — 29/11/2026

The repeatable runner generated a 50-page text PDF (64,108 bytes) in memory,
queued one UPSERT job in a fresh local PostgreSQL/pgvector database and called
the production M7 `IndexWorker.run_once`. It used real Jina
`jina-embeddings-v5-text-small` 1,024-dimensional embeddings and production
pgvector writes. A local HTTP fake supplied the M2 source snapshot and PDF
download; no Java, MinIO or RabbitMQ process was measured. The raw report is
ignored at `evaluation/runs/n1-pdf-50-indexing.json`.

| Measure | Result |
| --- | ---: |
| Worker elapsed time | 4.397 s |
| Indexed / embedded pages | 50 / 50 |
| Indexed / embedded chunks | 50 / 50 |
| Embedding batches | 32, 18 |
| Embedding batch times | 1.456 s, 0.834 s |
| Final job status | `SUCCEEDED` |

The run is below the proposed 180-second ingestion time on this small synthetic
document. It does **not** establish that a real 50-page PDF with varied page
lengths, tables or complex extraction meets that target. It also does not
measure M2 upload, object storage, queue delay, multiple jobs or public chat.
The worker's existing 32-passage batch boundary was exercised, not introduced
by this runner. The benchmark refuses non-local databases, database names other
than `n1_pdf_benchmark`, and pre-existing index jobs.

To reproduce, create a fresh local pgvector database named
`n1_pdf_benchmark`, set `AI_TUTOR_TEST_DATABASE_URL` to that database, load the
normal AI Tutor provider settings, then run from `ai-tutor/`:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation_indexing --output evaluation/runs/n1-pdf-50-indexing.json
```

The runner saves the status and batch sizes even if the worker returns a failed
job. Use a new empty database for another run; do not point it at the demo or
production M7 database.
