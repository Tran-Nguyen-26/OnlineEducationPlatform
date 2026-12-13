# AI Tutor provider and embedding-space migration

This is an operator procedure, not an automatic cutover. Apply it first to a
disposable copy of the environment and record the exact provider/model,
dimension, task mode, chunking and `AI_TUTOR_EMBEDDING_SPACE_KEY` in the change
ticket. Back up M7 PostgreSQL and the M2 source objects before starting. Keep
the existing source revisions and vectors until the new space passes review.

## Generation model only

Change `AI_TUTOR_GENERATION_PROVIDER`, model, key and output cap in M7 API.
Run a cited-answer, abstention and terminal-error smoke check through the
gateway, with an approved quality set and latency record. Generation-only
changes do not require re-embedding. Keep the prior configuration for rollback.

## Embedding provider, model, dimension or task mode

1. Choose a **new** space key for the exact embedding configuration. Prepare a
   compatible pgvector expression/index or Pinecone dense index if the
   dimension or store changes. Verify `/readyz` and the new provider credentials
   in a disposable environment.
2. Keep the public API on the old space while building the new one. Stop **all
   old-space index workers** before seeding. The durable job table does not
   identify a destination space; a worker running with old settings could
   consume a new-space job and falsely mark it succeeded. Start only workers
   configured for the new provider/model/dimension/space.
3. With M7's database URL and new worker space key in the environment, preview
   and then seed jobs from current `READY` old-space revisions:

   ```powershell
   uv run --locked python -m oep_ai_tutor.operations.reembed_seed --source-space OLD --target-space NEW
   uv run --locked python -m oep_ai_tutor.operations.reembed_seed --source-space OLD --target-space NEW --apply
   ```

   The CLI prints counts only. It uses deterministic event IDs for safe repeat
   invocation; it excludes deactivated courses, versions superseded by newer
   revisions, and sources already `READY` in the target space. M7 fetches each
   source again from authoritative M2 before embedding. A previously succeeded
   seed job with no target `READY` revision is an error to investigate, not an
   automatic duplicate retry.
4. Monitor `oep_ai_tutor.operations.status` and per-course AI index status for the new
   space. Investigate failed jobs and the dead-letter queue. The old-space
   inventory is only a seed set; reconcile it against M2's current eligible
   source list so new or previously failed sources are not silently omitted.
   Keep old-space workers stopped until this reconciliation is complete.
5. Run a separately reviewed retrieval and answer holdout, source deletion,
   wrong-course denial, replay and live citation check against a new-space M7
   API instance. Confirm current source versions, Recall@5, groundedness,
   availability and latency before switching the public proxy. Once approved,
   route the API to the new instance and retain the old configuration for
   rollback. Rollback routes the API back to the old space; stop new workers
   before restarting old workers. Do not switch a live M7 process's space key
   without restarting it, because `app.state` captures the key at startup.

The current implementation cannot run old and new worker pools against the
same untagged job queue at once. A true zero-downtime dual-worker migration
needs destination-space ownership in the job schema and claim predicate.
This runbook does not authorize deleting old vectors or source revisions;
their retention and backup-purge windows still require an owner decision.

## Moving from pgvector to Pinecone

The project owner selected pgvector exact for the current AI Tutor deployment. This section is a future migration procedure, not an active cutover. Provision a dense cosine index with the active embedding dimension (currently 1,024), then follow the new-space procedure above with `VECTOR_STORE=pinecone` on the new worker/API instance. Before cutover, compare exact pgvector, HNSW and Pinecone on the same reviewed questions: Recall@5, MRR@5, current-source and cross-course isolation, source deletion/replay, p50/p95 query and chat latency, failure rate and storage/query cost. The [13/12 evaluation](../evaluation/vector-databases.md) includes a paired real-corpus retrieval measurement; it does not establish a public-chat Pinecone cutover. Keep the old pgvector space and backups until rollback and retention windows close.

For a candidate environment, create a **separate non-evaluation** Pinecone index with dense vectors, cosine metric and the Jina dimension. Copy the index **host** (HTTPS origin) and API key into the secret environment file, and set `PINECONE_NAMESPACE` to a dedicated namespace. Configure the candidate API and worker with `VECTOR_STORE=pinecone`, `PINECONE_INDEX_HOST`, `PINECONE_API_KEY`, `PINECONE_NAMESPACE`, and a **new** `AI_TUTOR_EMBEDDING_SPACE_KEY`. Keep `AI_TUTOR_DATABASE_URL`: Pinecone replaces only vector search/storage, not M7's relational database. The local Compose profile reads `.env.local`; `backend/docker-compose.prod.yml` currently hardcodes `VECTOR_STORE: pgvector` and would need a reviewed deployment change before any production cutover. Do not point a live API at the empty evaluation index or change only `VECTOR_STORE` without re-indexing current sources.
