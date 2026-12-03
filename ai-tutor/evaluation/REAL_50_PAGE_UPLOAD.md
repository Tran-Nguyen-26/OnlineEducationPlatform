# N1 local 50-page upload-to-ready benchmark — 03/12/2026

One local Admin upload followed the production path from M2 upload grant and
MinIO PUT through M2 completion, outbox/RabbitMQ delivery, M7 indexing, live
Jina embeddings and pgvector. The PDF was 2,730,926 bytes and had 50
text-extractable A4 pages. It combined 31 pages of the published RAG demo PDF
#12, 13 pages of PDF #13 and the first 6 pages of PDF #14. This is real course
material, but a composite document rather than one original 50-page source.

| Measure | Observed result |
| --- | ---: |
| Object upload from M2 grant | 0.568 s |
| M2 upload completion | 0.710 s from grant |
| Grant to Admin `READY` state | 11.315 s |
| Index chunks | 50 |
| Embedding batches | 32 and 18 passages |
| UPSERT job | `SUCCEEDED`, one attempt |

The temporary course was archived and its content deleted afterward. M7 then
recorded a successful `DEACTIVATE` job and an `INACTIVE` source revision.
The ignored machine-readable run is at
`evaluation/runs/n1-real-50-upload.json`. The source PDF is a local temporary
artifact on drive E, not a repository fixture.

Two further local batches each started three uploads of the **same** PDF into
three separate temporary courses. With one worker, all three reached `READY`
in 10.444, 14.645 and 20.837 seconds from their respective grants. Their
UPSERT jobs were created within 67 ms and completed sequentially. With three
worker processes, all three reached `READY` in 8.945, 8.983 and 8.994 seconds.
Those UPSERT jobs were created within 27 ms and completed within 1.016 seconds
of one another; each succeeded on its first attempt. All six temporary courses
were archived, contents deleted and source deactivations succeeded. The worker
count was restored to one afterward. Raw runs are ignored under
`evaluation/runs/n1-real-50-concurrent-*.json` and
`evaluation/runs/n1-real-50-three-workers-*.json`.

The first complete attempt exposed a local configuration error: core LMS used
the internal `minio` address in signed download URLs, which the M7 worker
could not reach. Binding `STORAGE_PUBLIC_ENDPOINT` in the regular core LMS
configuration made subsequent signed URLs use `host.docker.internal`. The
successful run occurred after rebuilding and restarting core LMS. The worker
also now suppresses HTTPX INFO request logs because they include full signed
download URLs.

These observed times are below the proposed 180-second 50-page target for this
local composite PDF. The three-worker batch exercises three concurrent jobs,
but reuses identical content in separate courses and is too small to establish
a latency percentile, sustained provider capacity, or performance on scanned
and layout-heavy PDFs. A mixed-content, larger load and 20-client chat latency
remain separate N1 acceptance work.

To repeat against a local stack, set `AI_TUTOR_EVAL_ADMIN_EMAIL` and
`AI_TUTOR_EVAL_ADMIN_PASSWORD`, then run from `ai-tutor/`:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation_real_upload --pdf E:\Temp\OnlineEducationPlatform\n1-real-pdf\rag-50-page-benchmark.pdf --subject-id 68880566-a628-49a9-8f0c-ee4b915e88ab --base-url http://127.0.0.1:8081 --output evaluation/runs/n1-real-50-upload.json
```

The runner requires an exactly 50-page text PDF, limits the API and storage
hosts to local addresses, records state and timings, and archives/deletes the
temporary content even on a failed index attempt. Use a currently valid local
subject ID and an authorized local Admin account.
