# AI Tutor architecture

AI Tutor answers Student questions from currently authorized course documents. The public path is **React → Gateway → core LMS → private FastAPI (M7)**. Core LMS owns enrollment, course, lesson and exam access; M7 owns conversations, RAG, citations and indexing. [OpenAPI](../openapi/m7-ai-tutor.yaml) defines the public and private routes, while the [Java–Python contract](java-python-api.md) defines the signed boundary.

## Scope and access

- Live chat requires a Student with an `ACTIVE` enrollment in a `PUBLISHED`, open course. Core LMS checks access on every request and blocks chat during an active non-mini exam across the Student's courses. `SEQUENTIAL` courses expose only unlocked lessons.
- M7 verifies a short-lived service assertion and the signed readable-lesson scope. It filters retrieval by course, lesson, embedding space and current source revision before generation, then validates cited chunks again before committing. A foreign conversation returns 404. Missing evidence produces an abstention or clarification.
- Admins manage source content and index status through core LMS. Instructors and Admins cannot use Student chat. Archived or completed learners may read only a still-current cached wrong-answer explanation; a cache miss cannot call a model.
- Supported AI sources are TEXT, text PDF, Markdown, JSON and DOCX. VTT subtitles are for video playback, outside AI retrieval. OCR, open-domain answers and AI Quiz Generator are outside the current release.

## Indexing and invalidation

Core LMS writes versioned UPSERT events to its outbox. RabbitMQ delivers them to M7's durable job table; a separate worker fetches the exact current source from M2, parses it, embeds passages and marks the revision `READY` only after a second eligibility check. Replayed events are idempotent.

For an edit or deletion, M2 first makes the content unavailable, then waits for M7's signed deactivation acknowledgement before publishing a new version or completing deletion. M7 excludes the old revision before acknowledging. A daily reconciliation job repairs missing index events and resends course publication state. [ADR 0010](../adr/0010-content-invalidation-handshake.md) records the consistency decision.

## Chat and storage

M7 stores conversations and idempotency requests in its own `ai_tutor` PostgreSQL schema. JSON and SSE use the same authorization, evidence and citation checks. SSE deltas are provisional; only the final event commits an answer. A retry with the same idempotency key replays the saved final result without creating another M7 question. [SSE contract](sse-contract.md).

Jina embeddings and exact pgvector search are the current defaults. DeepSeek is the primary generation provider, with configured Groq and Gemini fallbacks. The alternate provider and Pinecone adapters are behind shared interfaces. See the [evaluation decision](../evaluation/README.md) before changing a default. Conversation retention, backup and purge rules are in the [retention guide](retention-purge.md).

## Code map

| Location | Responsibility |
| --- | --- |
| `backend/core-lms-service` | Public AI proxy, access checks, source lifecycle and Admin controls |
| `backend/api-gateway` | Public routing and time limits |
| `ai-tutor/src/oep_ai_tutor/chat` | Conversation, SSE, idempotency and cited answers |
| `ai-tutor/src/oep_ai_tutor/indexing` | Events, source parsing and worker |
| `ai-tutor/src/oep_ai_tutor/search` | Embeddings, retrieval and vector stores |
| `ai-tutor/src/oep_ai_tutor/generation` | Model providers and circuit breaker |
| `ai-tutor/src/oep_ai_tutor/operations` | Retention, status and migration tools |

Run the local stack and tests with the [testing guide](../TESTING_GUIDE.md). Current evidence and open checks are in the [flow status](verification.md) and [implementation plan](../IMPLEMENTATION_PLAN.md).
