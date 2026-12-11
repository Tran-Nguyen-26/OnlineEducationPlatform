# M7 AI Tutor service

**Current product scope (06/12/2026):** AI Tutor answers from course documents only: TEXT, text PDF, Markdown, JSON and DOCX. Video transcripts/VTT are not AI sources, and AI Tutor has no ask-at-video-time, video citation seeking or AI Quiz Generator feature. Subtitles in the course player are independent of AI Tutor. See the [critical use-case test plan](TESTING_GUIDE.md).

Python/FastAPI is a private service called by the Spring Boot backend. It verifies short-lived internal student assertions, owns versioned relational migrations, serves private status, conversation/history/send and index-job routes, and runs a separate worker for supported content formats. Spring has authorized public proxy routes, and the React lesson viewer now has an AI Tutor panel. Track remaining integration and functional checks in [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md).

## Source layout

The Python package lives in `src/oep_ai_tutor/`. Its entrypoint (`app.py`), shared security, database and migration modules stay at the package root. Feature code is grouped by responsibility:

| Directory | Purpose |
| --- | --- |
| `chat/` | Conversation routes, streaming, request claims and persistence |
| `indexing/` | Content parsing, source fetch, index jobs, routes and workers |
| `search/` | Embedding providers, vector stores and retrieval |
| `generation/` | LLM providers, HTTP calls and circuit breaker |
| `operations/` | Retention, purge, re-embedding and usage tools |
| `evaluation/` | Offline and live evaluation commands |
| `migrations/` | M7-owned SQL migrations |

Run commands by their package path, for example `python -m oep_ai_tutor.indexing.worker` or `python -m oep_ai_tutor.evaluation.core`. The Compose worker commands and testing guide use these paths.

The chat API supports both completed JSON `POST .../messages` and SSE `POST .../messages/stream`. The stream sends provisional text deltas, then one committed `final` with validated citations or a terminal `error`. A disconnect before commitment leaves the same idempotency key retryable; a completed request replays its saved final result. Spring and the gateway pass SSE through, while React marks provisional text as unverified until `final`. See [the SSE contract](docs/sse-contract.md).

Wrong-choice quiz review uses the public `POST /api/courses/{courseId}/ai/attempts/{attemptId}/questions/{questionId}/review` route. Core LMS verifies attempt ownership, released answers, a wrong selected choice and the saved question fingerprint before forwarding the snapshot to M7. M7 retrieves current course documents, returns a cited explanation and one open review question, and caches the result across attempts with the same choice and question version. A completed enrollment or archived/ended course receives a restricted `ai:mistake:cache` assertion: it can read a still-current cached review, but a miss never calls the model. The first local public smoke passed active and completed-enrollment cache hits plus answer-release denial; Admin-authored explanations are not implemented. Twenty sequential public cache hits measured p95 329.74 ms on the local stack, above the 50 ms target.

For the verified Windows setup, demo accounts, service startup order and document upload checks, follow the [Vietnamese testing guide](TESTING_GUIDE.md).

The private `POST /internal/v1/ai/evaluation/trace` endpoint runs one diagnostic RAG turn without writing a conversation. It returns ranked chunks with scores and source IDs, the assembled prompt messages, raw model output, final answer/status/citations, decision reason, model/token usage and retrieval/generation/total timing. It requires a short-lived `ai:eval` service assertion and `X-Request-Id`, `AI_TUTOR_EVALUATION_API_ENABLED=true`, and an explicit comma-separated `AI_TUTOR_EVALUATION_COURSE_IDS` allowlist. It is not forwarded by Spring or the public gateway, and sends `Cache-Control: no-store`. Use only isolated evaluation courses: this trace does not enforce Student enrollment or persist chat; pass up to six prior `{ "role": "user|assistant", "content": "..." }` messages in `history` to reproduce a follow-up turn. Keep full chunk/prompt text in restricted evaluation artifacts. The request body is `{ "course_id": "uuid", "readable_lesson_ids": ["uuid"], "question": "...", "history": [] }`.

For a local isolated run, set the two evaluation environment variables and the shared service secret, then call `python evaluation/scripts/trace_client.py --course-id <uuid> --lesson-id <uuid> --question "..."`. The script signs a one-minute `ai:eval` assertion and prints the trace JSON; `--history-json` accepts prior messages for follow-up diagnostics. Never point its allowlist at a real Student course.

`oep_ai_tutor.search.embeddings` provides Jina, OpenAI and Gemini adapters behind a shared `EmbeddingProvider` interface. Jina `jina-embeddings-v5-text-small` at 1024 dimensions is the default; set `AI_TUTOR_EMBEDDING_PROVIDER` (`jina`, `openai`, `gemini`), `AI_TUTOR_EMBEDDING_MODEL`, `AI_TUTOR_EMBEDDING_DIMENSION` and the selected provider's `JINA_API_KEY`, `OPENAI_API_KEY` or `GEMINI_API_KEY`. Pass an `httpx.Client` with a bounded timeout to `embedding_provider_from_env`. The adapters reject missing, non-finite or wrong-dimension vectors and use passage/document versus query task modes. Keep `AI_TUTOR_EMBEDDING_SPACE_KEY` aligned with the selected provider, model, dimension and task settings; changing any of these requires re-indexing. The worker embeds passages and the send route embeds questions in the same configured space.

`oep_ai_tutor.generation.provider` provides DeepSeek, Groq, OpenAI and Gemini completed-response adapters. The default is DeepSeek `deepseek-flash` (DeepSeek-V4.1-Flash-1017); choose an adapter with `AI_TUTOR_GENERATION_PROVIDER` (`deepseek`, `groq`, `openai`, `gemini`), set `AI_TUTOR_GENERATION_MODEL` for alternate providers, `AI_TUTOR_MAX_OUTPUT_TOKENS` for the output cap, and the selected `DEEPSEEK_API_KEY`, `GROQ_API_KEY`, `OPENAI_API_KEY` or `GEMINI_API_KEY`. Pass a bounded-timeout `httpx.Client` to `generation_provider_from_env`. The send route supplies trusted instructions separately from untrusted retrieved excerpts, accepts only model answers citing numbered evidence, and rebuilds citations from current locked M7 rows. Adapters reject truncated, empty or malformed responses and normalize input/output token counts.

Generation tries DeepSeek first, then Groq `openai/gpt-oss-120b` (`AI_TUTOR_GROQ_FALLBACK_MODEL`), then Gemini (`AI_TUTOR_GEMINI_FALLBACK_MODEL`, default `gemini-2.5-flash`) when the corresponding keys are configured. Each provider has a bounded share of the 20-second generation budget. A successful fallback goes through the same citation checks and stores its actual model and token usage. SSE switches only before its first `delta`; once text was streamed, a failure ends with a terminal error so model output cannot be mixed in one displayed answer. If every configured provider fails before generation and current authorized evidence exists, JSON/SSE can return a citation-only `RETRIEVED` fallback with up to three source links and no raw excerpt. This does not resolve Jina embedding rate limits or source-access failures. The [paired provider comparison](evaluation/PROVIDER_COMPARISON_2026-12-11.md) explains the current default.

The send route normalizes Groq's bracket/line citation glyphs to `[n]` before validating numbers against current evidence. It persists a citation-free `ABSTAINED` turn when retrieval has no usable evidence, when the model explicitly refuses for lack of evidence, or when its output has no valid citation. For a materially ambiguous request the prompt asks one clarifying question; the server stores it as citation-free `CLARIFYING`, and the next turn can use that question and the Student's reply from history. When retrieval is empty or its best cosine match is below 0.15, a narrow model check can only ask for clarification or abstain; it never returns a factual answer. JSON and SSE use the same rule; SSE hides the internal control prefix from provisional text. This threshold is a conservative functional guard for the initial demo; measured tuning remains in Phase N. Core LMS permits a 90-second private AI response and the gateway gives the AI send route 100 seconds so sequential embedding/generation calls can complete.

JSON and SSE chat share a 75-second monotonic request budget. Each M2/provider HTTP call, chat SQL statement and pgvector query receives at most the remaining time; new answers are not committed after the budget expires. A timed-out claim can still be marked retryable. The generation stage has a separate 20-second total budget for both JSON and SSE, including retries and streamed chunks. Embedding and generation calls retry once after 250 ms for a timeout, network failure or HTTP 5xx when enough budget remains. HTTP 429, authentication and other rejections are not retried; the durable chat idempotency key remains retryable by the caller. A successful delayed public Gateway-to-M7 chat remains to be verified; see Phase N2 in the implementation plan.

`oep_ai_tutor.chat.requests` supplies durable idempotency claims and atomic persistence of `ANSWERED`, `ABSTAINED` or `CLARIFYING` turns; legacy `RETRIEVED` turns remain readable. Claims are tied to the signed student's conversation, key and normalized message/readable-lesson scope. New questions are limited to 20 per Student across courses in a rolling 24-hour window; same-key retry/replay does not consume another slot. Completed requests replay their saved assistant-message ID; in-progress requests conflict, failed retryable requests can resume, and a stale attempt cannot commit after a replacement claim. The send route uses an autocommit PostgreSQL connection so each claim and completion is independently durable. It rechecks the signed lesson scope, course and owner before every claim or replay; grounded citations are validated against current M7 rows and M2 source eligibility before they are returned.

If all configured generation providers fail, the current request returns only an error and keeps the idempotency key retryable. Saved legacy `RETRIEVED` turns from the former source-only behavior remain redacted when read, replayed or passed into chat history. Once SSE has emitted a provisional delta, a provider failure ends in a terminal error.
Generation has a process-local circuit breaker keyed by provider/model. Three consecutive transient failures open it for 30 seconds; after that, one probe is admitted. An open DeepSeek circuit tries Groq, then Gemini when configured. Other M7 replicas maintain independent breaker state.
DeepSeek, Groq and OpenAI chat requests carry an HMAC-SHA256 session pseudonym derived from the signed Student and conversation IDs; it rotates each UTC day and contains neither raw ID. DeepSeek receives it in `user_id`, Groq in `user`, and OpenAI in `safety_identifier`. Gemini's current adapter sends no session metadata. This does not remove personal information a learner might type into a question or an uploaded source document.

`oep_ai_tutor.indexing.jobs` records M2-shaped versioned UPSERT/DEACTIVATE events in `ai_index_jobs`. Its `event_id` is a durable deduplication key: exact redelivery returns the saved job; a different payload with the same ID conflicts. `superseded_event` detects an older version or an UPSERT revoked at the same version. The polling worker rechecks that condition before activating vectors. Private `POST /internal/v1/ai/index-jobs` and `GET /internal/v1/ai/index-jobs/{jobId}` require a short-lived `ai:index` assertion issued by Spring and reject Student assertions. M2's outbox row keeps its Hibernate-generated primary key; the RabbitMQ message ID for AI events comes from the payload's `event_id`, matching M7's consumer contract.

`oep_ai_tutor.indexing.source_client` requests the exact source version for an UPSERT job from M2's private `GET /internal/v1/ai/sources/{contentId}` route. Configure the private core LMS origin for the worker as `AI_TUTOR_M2_BASE_URL`; the client signs `ai:source:read` assertions with `AI_TUTOR_SERVICE_JWT_SECRET` and validates M2's response against the job. M2 returns eligible inline TEXT or file metadata and a short-lived download grant, never a raw object key. The executable contract is [m7-m2-source.yaml](openapi/m7-m2-source.yaml).

`POST /internal/v1/ai/sources/{contentId}/deactivate` requires the same index assertion and a body with `course_id`, `lesson_id`, and `version_number`. It stores a deterministic deactivation event, marks matching revisions inactive across embedding spaces, and clears pgvector evidence before returning 204. It then asks the configured store to clean up each revision; failure returns 503 so M2 can retry. A tombstone before a delayed UPSERT prevents that version from being accepted by the future worker. M2 now commits `DELETING` before calling this route and finalizes deletion after 204.

When M7 is enabled, Admin edits to AI-eligible inline TEXT or citation metadata commit `INVALIDATING` before the same deactivation call. M2 restores `AVAILABLE`, increments the version, writes history and enqueues a new UPSERT in one transaction only after M7 acknowledges. A failed call leaves the source unavailable and the PATCH can be retried. Eligible file replacement uses the same handshake before issuing a new upload grant. Completion verifies the new stored object, then commits the incremented version and UPSERT together. First file completion keeps version 1 for both the initial event and history.

`oep_ai_tutor.indexing.parsing` converts inline `TEXT`, text PDF, Markdown `.md`, JSON `.json` and DOCX `.docx` (`DOCUMENT` or `FILE`) into citation-aware passages and bounded chunks. PDF pages, Markdown/DOCX headings and JSON paths remain attached to chunks. Empty or image-only PDFs report `OCR_REQUIRED`; encrypted PDFs and malformed supported files are rejected. M2 validates AI-eligible Admin document uploads (20 MiB PDF/DOCX; 5 MiB Markdown/JSON) against the stored object's size and MIME type, and the Admin UI checks size before upload. WebVTT remains available to the video player but is excluded from the AI indexing outbox. Standalone subtitle parser helpers remain in M7 but are outside the current AI Tutor source scope. Parsing is connected to M7 indexing, and the Admin content tab shows processing state.

M7 owns its PostgreSQL tables and migrations in the `ai_tutor` schema. The historical `public.ai_*` tables from the Java baseline are unused; see [ADR 0015](adr/0015-ai-relational-ownership.md). Conversation, idempotency, index-job and source-chunk writes are connected.

## Database migrations

Provision a dedicated PostgreSQL database role for M7 with permission to create/use the `ai_tutor` schema and no write permission on LMS-owned `public` tables. Set `AI_TUTOR_DATABASE_URL` to that role's PostgreSQL URL, then run:

```powershell
uv run --locked python -m oep_ai_tutor.migrate
```

The runner applies numbered SQL files transactionally under an advisory lock, records SHA-256 checksums in `ai_tutor.schema_migrations`, and rejects edits to an already applied migration. Re-running it with no pending migration is safe. V1 creates relational metadata and constraints; V2 requires a PostgreSQL installation with the pgvector extension available and adds native vector storage, dimension validation and an initial 1024-dimensional HNSW index. V3 stores M2's versioned course-publication access state; V4 adds the retrieval-only message state; V5 adds provider token usage and model fields to assistant messages; V6 adds the daily quota setting; V7 adds retention indexes; V8 admits DOCX `DOCUMENT` sources; V9 adds the mistake-explanation cache; V10 adds the `CLARIFYING` message status. The database role applying V2 must be allowed to create the extension, or an administrator must install it first. These migrations do not alter Java Flyway history or the historical `public.ai_*` tables. Set `AI_TUTOR_DATABASE_URL` and run migrations before using the private routes. Without the URL, those routes return 503.

Completed JSON generation stores provider-reported input/output token counts and model on the assistant message, including evidence-based abstentions. Retrieval-only fallback and pre-generation abstentions have no generation usage. SSE usage remains nullable until the stream adapters collect provider usage events; no token estimate is stored as if it were billed usage.

`oep_ai_tutor.search.pgvector_store.PgvectorStore` writes vectors to existing M7 chunk rows and, by default, performs exact search after filtering by verified course, readable lessons, active embedding space, current `READY` revision and dimension. Deactivation hides a revision and clears its vectors in one PostgreSQL transaction. An experimental HNSW candidate path can be selected with `AI_TUTOR_PGVECTOR_SEARCH_MODE=hnsw` on pgvector 0.8.0 or newer; unset it or use `exact` for the default. The HNSW path requires 1,024-dimensional vectors, scans extra scoped candidates, revalidates source state/version/course before returning, and falls back to exact search if it finds fewer than the requested limit. It is approximate even when it returns enough results, so leave the default exact until relevance is independently reviewed. The N1 benchmark and its limits are in [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md).

## Index event consumer

Start the RabbitMQ consumer as a separate M7 process after migrations. Use the same `AI_TUTOR_DATABASE_URL` as the API and set `AI_TUTOR_RABBITMQ_URL` to the private broker URL. For the local Docker Compose broker exposed on port 5673, the URL is `amqp://oep:oep@127.0.0.1:5673/%2F`. Run `uv run --locked python -m oep_ai_tutor.indexing.consumer`. The consumer and Java worker both declare the durable `oep.ai-tutor.index` queue and its dead letter queue, so start at least one of them before the M2 outbox relay publishes events. Grant the M7 broker account access only to the AI queue/exchange where broker permissions permit.

The consumer accepts only the six versioned event fields in `application/json` messages with a matching RabbitMQ message ID. It acknowledges after the M7 job transaction commits. Duplicate delivery reuses the existing job, malformed/conflicting payloads go to `oep.ai-tutor.index.dlq`, and database/broker errors close the connection so the unacknowledged delivery is retried after reconnect. Investigate and replay dead letter events after correcting their cause. This process records jobs; run the indexing worker separately.

## Indexing worker

Set `AI_TUTOR_M2_BASE_URL` to the private core LMS origin, `AI_TUTOR_STORAGE_ORIGIN` to the exact scheme and host of its presigned file downloads, and `AI_TUTOR_EMBEDDING_SPACE_KEY` to the active embedding configuration. Also set `AI_TUTOR_DATABASE_URL`, `AI_TUTOR_SERVICE_JWT_SECRET`, embedding provider credentials and the vector-store settings described above. Start a separate process after migrations and the event consumer:

```powershell
uv run --locked python -m oep_ai_tutor.indexing.worker
```

The worker claims durable jobs, reclaims a stalled job after 15 minutes, and retries transient failures at most three times. It fetches a version-bound M2 snapshot, streams files without following redirects, enforces the declared size and format cap, and parses TEXT, text PDF, Markdown, JSON or DOCX. It persists source, lesson, version and page/heading/JSON-path provenance with embeddings. It checks M2 again before setting a revision `READY`; a removed or superseded source remains excluded from vector search. Scanned PDFs become `UNSUPPORTED` with `OCR_REQUIRED`. The local full-stack demo uploaded and indexed the original four formats through M2, MinIO, RabbitMQ, M7 and live Jina embeddings; Groq returned source-cited answers for each. M2's `STORAGE_ENDPOINT` must match M7's `AI_TUTOR_STORAGE_ORIGIN` exactly for signed file downloads.

When an Admin changes course lifecycle status, core LMS first commits its authoritative status, then calls the private versioned `PUT /internal/v1/ai/courses/{courseId}/access` route with an `ai:index` assertion. `active=false` blocks M7 student routes and excludes the course from both vector adapters and grounded citation validation. A failed acknowledgement leaves the M2 course status committed; retry the same Admin status request to resend the same or newer version. Old delivery cannot reopen a course. Workers keep queued jobs while the course is inactive and resume when M2 republishes it; unchanged current source revisions remain usable after reactivation, while modified content is re-indexed through M2's publication outbox.

When AI Tutor is enabled, Admins can inspect source processing state under the course's **Content** tab. The browser calls only M2's `GET /api/admin/courses/{courseId}/ai/index-status`; M2 checks the existing Admin security rule and forwards with an `ai:index` assertion to M7's private metadata-only `GET /internal/v1/ai/courses/{courseId}/index-status`. The list includes M7-known jobs and revisions. The **Äá»“ng bá»™ láº¡i tÃ i liá»‡u** button calls M2's `POST /api/admin/courses/{courseId}/ai/reconcile`: M2 compares current eligible source versions with M7's status and writes outbox events for missing, older or `FAILED` current versions. Recovery IDs are stable per content/version; retry IDs are stable per failed job timestamp, so repeated clicks deduplicate while a later failed attempt can be retried again. A ShedLock-protected M2 scheduler resends current course-access state for every course and audits published content daily at 04:00 (`oep.ai-tutor.reconcile-cron`), continuing after a course failure. `UNSUPPORTED` sources remain visible for investigation and are not retried automatically.

Admins can set the global new-question limit from the Admin course list. M2 exposes `GET/PUT /api/admin/ai/chat-quota` and forwards with a dedicated `ai:config` assertion to M7's private `/internal/v1/ai/config/chat-quota`; indexing and student tokens cannot change the limit. M7 stores a value from 1 to 1000, seeded at 20, and applies it to each Student's new keys across courses in a rolling 24-hour window. Existing keys retain replay/retry access.

For a content-free generation usage snapshot, run `uv run --locked python -m oep_ai_tutor.operations.usage --days 30` with `AI_TUTOR_DATABASE_URL` set. It groups saved assistant token totals by model and shows missing usage. Cost estimates require `--model MODEL --input-usd-per-million RATE --output-usd-per-million RATE`; use account-confirmed rates and treat turns without provider usage as unknown cost.

For a scheduler-compatible generation spend check, run `uv run --locked python -m oep_ai_tutor.operations.spend_alert --model MODEL --days 1 --input-usd-per-million RATE --output-usd-per-million RATE --budget-usd BUDGET` with account-confirmed prices. The output is counts and USD only; exit 0 means within budget, 2 means over budget, and 3 means fewer than 90% of assistant turns reported usage (adjustable with `--minimum-coverage`). The check covers only stored generation usage for the selected model; embedding spend, provider invoice reconciliation, scheduling and notification delivery still require operational configuration.

To expose the same daily check to the existing Prometheus scraper, set `AI_TUTOR_SPEND_MODEL`, `AI_TUTOR_SPEND_INPUT_USD_PER_MILLION`, `AI_TUTOR_SPEND_OUTPUT_USD_PER_MILLION` and `AI_TUTOR_SPEND_DAILY_BUDGET_USD` on the M7 API process. `/metrics` then exports sampled generation USD, budget USD and provider-usage coverage without model names or message content. The two `AiTutorGeneration*` rules alert in Prometheus on over-budget spend or coverage below 90%. Configure an Alertmanager receiver separately if notifications outside Prometheus are needed. Prices are never inferred from public lists.

`oep_ai_tutor.search.vector_store.vector_store_from_env` selects `VECTOR_STORE=pgvector` (default) or `VECTOR_STORE=pinecone`. Pinecone requires `PINECONE_INDEX_HOST` (the HTTPS origin of a dense cosine index with the configured dimension), `PINECONE_API_KEY`, optional `PINECONE_NAMESPACE` (default `ai-tutor`), and `AI_TUTOR_EMBEDDING_DIMENSION` (default 1024). Provision a separate compatible index when the embedding space or dimension changes. Pinecone queries include course, readable lessons, space, dimension and current revision IDs as metadata filters, then verify returned chunk IDs against current PostgreSQL source state. Retrieval independently revalidates every match against current PostgreSQL rows and newer jobs. Deactivation excludes the revision in PostgreSQL before requesting Pinecone deletion; a failed remote delete remains retryable and cannot make the old revision answerable. Both adapters pass the same isolation/version/deactivation tests with a Pinecone HTTP fake and disposable pgvector PostgreSQL. Live Pinecone validation remains open.

Set `AI_TUTOR_EMBEDDING_SPACE_KEY` to the active provider/model/dimension space before using the status route. Status counts latest revisions and queued/superseding jobs in that space and the asserted course. Missing database or space configuration returns 503. The key must match the one used by indexing and retrieval; switching embedding spaces requires re-indexing.

## Local setup

Requires Python 3.11+, `uv`, the Java backend and frontend. For a local pgvector database, run `docker compose --profile ai-tutor up -d ai-postgres` from `backend/`; the optional service uses port 5435 and a separate dev-only volume. Copy [.env.example](.env.example) to an ignored `.env.local`, fill a unique shared service secret and the selected embedding/generation API keys, and dot-source `scripts/load-local-env.ps1` in each M7 PowerShell terminal. The default local choice is Jina embeddings plus DeepSeek generation. Set the **same** `AI_TUTOR_SERVICE_JWT_SECRET` in core LMS, together with `AI_TUTOR_ENABLED=true` and `AI_TUTOR_BASE_URL=http://127.0.0.1:8000`. Start core LMS, its gateway/worker, RabbitMQ and MinIO using the [backend quick start](../backend/README.md); keep `AI_TUTOR_M2_BASE_URL` pointed at core LMS port 8081. Start the frontend with `npm run dev` from `frontend/` and open a Student course viewer, then select **AI Tutor**.

In `ai-tutor/`, run `. .\scripts\load-local-env.ps1` in each terminal, then start these M7 processes (the last three keep running in separate terminals):

```powershell
uv run --locked python -m oep_ai_tutor.migrate
uv run --locked python -m oep_ai_tutor.indexing.consumer
uv run --locked python -m oep_ai_tutor.indexing.worker
uv run --locked uvicorn oep_ai_tutor.app:create_app --factory --host 127.0.0.1 --port 8000
```

For the core LMS terminal, load the same `.env.local` file with `. ..\ai-tutor\scripts\load-local-env.ps1`, set `$env:AI_TUTOR_ENABLED='true'` and `$env:AI_TUTOR_BASE_URL='http://127.0.0.1:8000'`, then start core LMS from `backend/`. This keeps the shared secret identical without writing it to tracked backend configuration.

Run the consumer, worker and API in separate terminals. `GET /healthz` returns `{"status":"ok"}`. The service refuses to start when `AI_TUTOR_SERVICE_JWT_SECRET` is absent or shorter than 32 bytes. Do not reuse the public end-user JWT signing key. Keep the private service off public gateway routes. A course must be `PUBLISHED`, the Student must have active access, eligible content must finish indexing, and no active non-MINI quiz may be in progress across the Student's courses. JSON and SSE chat routes are available; the UI streams provisional text, then shows a committed answer with protected citations. The live Jina/Groq demo passed for TEXT, PDF, Markdown and JSON; a headless browser submitted a PDF question through the Student UI and displayed the cited answer. The full setup and reproduction steps are in the [testing guide](TESTING_GUIDE.md).

## Operations probes

See the [operations runbook](docs/operations-runbook.md) for readiness, queue,
provider-failure and dead-letter response steps.
The approved 30/7/14-day conversation/backup policy, dry-run commands and
optional local backup plus retention Compose services are in the
[retention guide](docs/retention-purge.md).

`GET /healthz` checks API liveness; `GET /readyz` returns 200 only when the
required configuration and vector backend are ready. Private `GET /metrics`
exports safe index-job, recent chat and Rabbit queue counts for Prometheus; it
returns 503 when its dependencies are unavailable. The index consumer routes
malformed/conflicting events to `oep.ai-tutor.index.dlq`; database failures
remain unacknowledged for redelivery. With `AI_TUTOR_DATABASE_URL` and
`AI_TUTOR_RABBITMQ_URL` set for the same environment, run:

```powershell
uv run --locked python -m oep_ai_tutor.operations.status
```

The command reports index-job states/error codes, chat-request states in the
last hour, pending queue depth and dead-letter queue depth. It never prints
questions, source text, user identifiers or credentials. A missing queue is an
operational error; start the consumer to declare its topology first.

## Tests

```powershell
uv run --locked pytest -q
```

See [the Java/Python contract](docs/java-python-api.md) for assertion claims and private paths. The test suite exercises FastAPI authentication, signed lesson scope, conversation ownership, indexing, scoped retrieval, grounded send/replay/refusal, SQL constraints, parsing and mocked provider HTTP contracts.

## Evaluation

The private benchmark now contains 30 pilot, 120 development and 150 held-out test cases across three courses and four source formats. See [evaluation/README.md](evaluation/README.md) for the validated dataset and repeatable runners. The [configuration evaluation](evaluation/CONFIG_OPTIMIZATION_2026-12-11.md) records dev comparisons, the locked test run, provider token usage and the reason the current RAG configuration was retained. Raw case outputs and source excerpts stay in ignored local `evaluation/results/`; public-path quality, load and operations gates remain open in the implementation plan.

The PostgreSQL migration integration test runs when `AI_TUTOR_TEST_DATABASE_URL` points to a **fresh, isolated, disposable** PostgreSQL database with pgvector installed (for example, the `pgvector/pgvector:0.8.7-pg17` Docker image). It verifies fresh/repeat migration, checksum drift, dimension rejection and the database constraints. Set `AI_TUTOR_TEST_RABBITMQ_URL` to a disposable broker URL as well to exercise the real queue, duplicate receipt and dead letter flow. Without those variables the corresponding integration tests are skipped.
