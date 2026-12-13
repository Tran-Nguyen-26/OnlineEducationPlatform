# AI Tutor

AI Tutor is a private FastAPI service for course-grounded Student chat. React calls the public Spring API through Gateway; Spring checks course, enrollment, lesson and exam access before calling M7 with a short-lived signed assertion. M7 indexes current course documents, retrieves authorized passages and returns cited JSON or SSE answers. [Architecture](docs/architecture.md) · [OpenAPI](openapi/m7-ai-tutor.yaml) · [Java–Python contract](docs/java-python-api.md) · [Lecturer FAQ (Vietnamese)](docs/lecturer-faq.md).

## Current scope

- Sources: TEXT, text PDF, Markdown, JSON and DOCX. VTT subtitles belong to the video player and are not AI sources. OCR and open-domain answers are outside this release.
- Chat: own conversations and history, source-cited answers, abstention or clarification when evidence is insufficient, same-key replay and a 20-question rolling 24-hour M7 limit. SSE text is provisional until its cited `final` event.
- Providers: Jina embeddings and exact pgvector search by default; DeepSeek generation with configured Groq and Gemini fallbacks. OpenAI and Pinecone adapters are available by configuration. The [evaluation index](evaluation/README.md) explains the selected settings and their limits.
- Operations: versioned outbox indexing, source invalidation before update/delete, reconciliation, readiness checks, safe metrics, retention and backup tools. [Operations runbook](docs/operations-runbook.md) · [Retention guide](docs/retention-purge.md).

## Code map

| Path under `src/oep_ai_tutor/` | Responsibility |
| --- | --- |
| `chat/` | JSON/SSE routes, idempotency, prompts and cited answers |
| `indexing/` | Source parsing, events and worker |
| `search/` | Embeddings, retrieval and vector stores |
| `generation/` | Model adapters and circuit breaker |
| `operations/` | Retention, status, spend and migration tools |
| `migrations/` | M7-owned `ai_tutor` PostgreSQL schema |

The main entry point is `oep_ai_tutor.app:create_app`. Run migrations before starting the API, index consumer and index worker. The API uses `/healthz` for liveness, `/readyz` for database/vector readiness and private `/metrics` for content-free operations metrics.

## Local run and tests

For the local Compose stack, keep `backend/.env` and `ai-tutor/.env.local` outside Git. The historical demo database has an incompatible applied Flyway V9 checksum; on this machine use the fresh LMS test database in the same PowerShell session as Compose:

```powershell
Set-Location backend
$env:OEP_DEV_DB_NAME='oep_ai_tutor_flow_1212'
docker compose --profile ai-tutor up -d --build
docker compose --profile ai-tutor ps
```

At another installation, create a fresh LMS database and set its name instead. The local frontend is at <http://127.0.0.1:5173/>, Gateway at <http://127.0.0.1:8080/>, and M7 readiness at <http://127.0.0.1:8000/readyz>. Demo `hs01@oep.demo` / `Demo@12345` works only while that Student still has daily quota. For standalone M7 development, copy [.env.example](.env.example) to ignored `.env.local`, set a distinct `AI_TUTOR_SERVICE_JWT_SECRET` of at least 32 bytes and the selected provider credentials, then load it with `scripts/load-local-env.ps1`. From `ai-tutor/`:

```powershell
uv sync --locked
uv run python -m oep_ai_tutor.migrate
uv run python -m oep_ai_tutor.indexing.consumer
uv run python -m oep_ai_tutor.indexing.worker
uv run uvicorn oep_ai_tutor.app:create_app --factory --host 127.0.0.1 --port 8000
```

The last three commands are separate processes. Set `AI_TUTOR_DATABASE_URL`, `AI_TUTOR_RABBITMQ_URL`, `AI_TUTOR_M2_BASE_URL`, `AI_TUTOR_STORAGE_ORIGIN`, provider keys and `AI_TUTOR_EMBEDDING_SPACE_KEY` for the same environment. Core LMS needs the same service secret, `AI_TUTOR_ENABLED=true` and `AI_TUTOR_BASE_URL` pointing to M7. Keep M7 private and use distinct end-user and service JWT secrets.

```powershell
uv run python -m pytest -q
python scripts/check_docs_links.py
```

Set `AI_TUTOR_TEST_DATABASE_URL` to a fresh disposable pgvector database and `AI_TUTOR_TEST_RABBITMQ_URL` to a disposable broker for the full integration suite. Without them, those tests are skipped. The local Compose broker uses `amqp://oep:oep@127.0.0.1:5673/%2F`.

## Project status

The [implementation plan](IMPLEMENTATION_PLAN.md) is the single place for current verification, acceptance and remaining work. The SSE first delta measured 5.203 seconds in one public turn, accepted by the owner as approximately 5 seconds; this is not a p95 measurement. Operational procedures are in the linked runbooks, and model decisions are indexed in [evaluation/README.md](evaluation/README.md).
