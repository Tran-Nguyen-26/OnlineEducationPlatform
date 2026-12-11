# P5 AI Engineering — AI Tutor evidence report

> Historical submission snapshot, updated 3 December 2026. Later dataset, RAG and provider measurements are in the [current evaluation index](evaluation/README.md), and current N1–N3 acceptance status is in [the non-functional status](docs/nonfunctional-status-2026-12-11.md). The numbers below retain their original measurement scope.

**Updated 3 December 2026.** Scope: document-grounded Q&A for authorized
students in OnlineEducationPlatform. The report covers the local demo and
repeatable evaluations. It is not a production SLA. The owner confirmed that
the two-member review was completed; reviewer identities and individual
findings were not provided for this report.
The four sections fit within the 15-page limit in the A4 PDF review copy.
Pagination in any different submission format should be checked again.

## 1. System and data flow

M2 owns courses, lessons, enrollment, source visibility and file grants. M7
owns AI conversations, messages, indexing jobs, source revisions and vectors.
The Spring API checks Student access to the course and readable lessons, then
sends a signed, short-lived assertion to M7. The assertion binds the Student,
course, request and lesson-scope hash. M7 repeats ownership and scope checks
for each conversation operation. The [service design](docs/m7-ai-tutor.md),
[cross-service contract](docs/java-python-api.md) and [retrieval ADR](adr/0004-retrieval-and-ranking.md)
describe the trust boundaries and source-version rules.

M2 emits versioned index events through its outbox and RabbitMQ. The M7
consumer records durable jobs; workers fetch current M2 sources, parse TEXT,
PDF, Markdown or JSON, chunk them and embed in batches of up to 32. A source
revision becomes queryable only after all required vectors are written and
the source is revalidated. A newer version or deletion deactivates the old
revision. The default store is pgvector; Pinecone remains an unexercised
alternative. Jina supplies retrieval embeddings and Groq supplies generation
in the live demo. Provider adapters also support OpenAI and Gemini via mocked
contract tests; they have not been validated with live alternate accounts.

For each question, M7 embeds the query, retrieves course and readable-lesson
scoped chunks, rechecks cited source versions against M2 and commits either a
validated cited answer or a citation-free abstention. JSON chat persists the
answer atomically under an idempotency key. SSE sends provisional `delta`
events and persists only the validated `final`; reconnecting with the same key
replays the committed final. The gateway's generic Redis idempotency cache is
bypassed on AI send routes so M7's durable ledger and access checks handle
replay. See the [SSE contract](docs/sse-contract.md).

## 2. Answer quality and evaluation

The 31-page source PDF PoC has ten owner-approved labels. The broader 80-case
set has 40 in-scope questions and 40 out-of-scope, injection and cross-course
cases, all approved by the owner. Additional answer-sufficient pages were reviewed against
indexed text by the implementing agent, without independent owner approval.
Recall@5 counts a case with accepted evidence in the top five; MRR@5 accounts
for its first accepted rank. Groundedness requires every substantive answer
claim to be supported by the cited full chunk, not just a short excerpt.

| Evaluation | Cases | Recall@5 | MRR@5 | Grounded answers | Qualification |
|---|---:|---:|---:|---:|---|
| Owner-approved PDF PoC | 10 | 0.800 | 0.720 | 6/10 | Full-source agent review |
| Reviewed in-scope subset | 40 | 0.925 | 0.7404 | 37/40 | No separate holdout or independent review |
| First out-of-scope chat pass | 15 | — | — | 14/15 abstained | One provider 503 counted as failure |
| User-prompt injection | 10 | — | — | 10/10 abstained | Synthetic prompts only |

The 40-case set meets the numeric 0.85 Recall@5, 0.70 MRR and 90%
groundedness thresholds **on this inspected set**. Retrieval still misses
accepted evidence for `in-36`, `in-37` and `in-40` in top five. Unsupported
claims occurred in `in-16`, `in-28` and `in-40`; other cases omitted expected
facts. A page-preserving 1,500-character chunk experiment improved the
inspected 40-case Recall@5 to 0.950, but it is not a validated production
change. The strict-prompt and source-injection probes are exploratory and need
a separately reviewed holdout. Evidence and case-level verdicts are in
[the 40-case review](IMPLEMENTATION_PLAN.md),
[retrieval diagnosis](IMPLEMENTATION_PLAN.md),
[chunk-size comparison](IMPLEMENTATION_PLAN.md) and
[source-injection review](IMPLEMENTATION_PLAN.md).

## 3. Performance, reliability and security

The current exact vector query sorts all eligible vectors, which is expensive
at 20,000 synthetic chunks. An opt-in HNSW candidate path improves the local
sequential result but has not passed a separate relevance holdout or mixed
course load. The production default remains exact. The 50-page indexing
measurement used a synthetic PDF, fake M2 download and live Jina; it is not a
real upload-to-ready measurement. See [scale](IMPLEMENTATION_PLAN.md)
and [indexing](IMPLEMENTATION_PLAN.md) methods.

| Local measurement | Result | Proposed target | Status |
|---|---:|---:|---|
| Exact vector query, 20,000 chunks, sequential p95 | 748.279 ms | ≤150 ms | Miss |
| Opt-in HNSW candidate query, same data, sequential p95 | 97.668 ms | ≤150 ms | Experimental pass |
| HNSW candidate query, 20 workers p95 | 552.240 ms | ≤150 ms | Miss |
| Synthetic 50-page PDF indexing | 4.397 s | ≤3 min | Partial; fake M2 |
| Public SSE first delta, 2 completed of 10 | 6.332 s p95 | ≤3 s | Miss; too few samples |
| Public JSON chat, reviewed 40-case run | 22.417 s p95 | ≤10 s | Miss |

Twenty simultaneous public sends produced only one completed answer in each
of two runs. The classified run found eleven Jina and eight Groq HTTP 429
failures, so no meaningful completed-answer p95 can be derived. A later paced
ten-question SSE run completed two cited answers and ended eight connections
with terminal generation errors; safe logs also identified Groq 429. HTTP 200
on an SSE connection is not an answer success unless a `final` arrives. See
[chat load](IMPLEMENTATION_PLAN.md) and [SSE timing](IMPLEMENTATION_PLAN.md).

M7 enforces a durable rolling limit of 20 new questions per Student per 24 hours;
same-key retries do not consume another allowance. A public 20-client test of
an already saturated Student returned 20/20 `AI_RATE_LIMITED` 429. A 100-send
public attempt from an unenrolled Student into another Student's conversation
returned 100/100 access denials. The one-course, two-account test does not
establish isolation across every enrollment combination. M7 indexing uses
at most three live leases, up to three transient retries with 15/30/60-second
backoff, and permanent failure for embedding authentication/rejection errors.
`/healthz` checks process liveness; `/readyz` checks configuration and vector
store reachability. The JSON chat has a 75-second outbound budget; a hard
wall-clock bound across all synchronous database work remains open. Evidence:
[rate limit](IMPLEMENTATION_PLAN.md),
[cross-course audit](IMPLEMENTATION_PLAN.md) and
[implementation plan](IMPLEMENTATION_PLAN.md).

## 4. Token volume, operating decisions and next gates

Nine completed calls in a ten-case strict-prompt probe reported 24,513 input
and 3,220 output tokens: means of 2,723.7 and 357.8 per completed call.
At a planning assumption of ten questions per Student in the chosen period:

| Students | Questions | Forecast input tokens | Forecast output tokens |
|---:|---:|---:|---:|
| 100 | 1,000 | 2,723,667 | 357,778 |
| 500 | 5,000 | 13,618,333 | 1,788,889 |
| 1,000 | 10,000 | 27,236,667 | 3,577,778 |

These numbers are from an isolated candidate-prompt probe, not production
chat billing. They omit embedding, failed-call billing, indexing, storage,
network and infrastructure. The [cost worksheet](evaluation/CONFIG_OPTIMIZATION_2026-12-11.md)
and calculator accept verified model prices as inputs; no unverified currency
figure or 20% saving is claimed. The provider account's 429 responses also
prevent a reliable scale or cost projection from these short runs.

Before final submission, complete an independent holdout. The owner approved
all 80 question/outcome labels and confirmed the two-member report review on
3 December 2026; the separate 18 equivalent evidence pages await owner review.
Measure real 50-page
upload-to-ready timing, stable first-delta and completed-answer latency under
adequate provider capacity, production token and embedding usage, and an
account-specific price. The approved conversation policy expires open chats
after 30 inactive days, purges deleted chats after 7 days and limits backup
age to 14 days. The database worker has passed disposable PostgreSQL tests;
production scheduling and backup lifecycle verification remain open.
