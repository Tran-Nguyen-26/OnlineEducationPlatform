# Public retrieval-only fallback smoke — 05/12/2026

The rebuilt local M7 API reached `/readyz` HTTP 200 with the citation-only
fallback code. `evaluation_fallback_smoke.py` then logged in as the documented
demo Student, created one conversation in the indexed RAG course, and
temporarily mapped `api.groq.com` to loopback **inside the M7 container only**.
This forced a generation network error after live query embedding and retrieval.
The script sent a question through the public Gateway → core LMS → M7 JSON
route, retried the same idempotency key, read message history, and cleaned up.

| Check | Result |
| --- | --- |
| Public send | HTTP 201, `RETRIEVED` |
| Sources | 3 current citations, all excerpts empty |
| Display | Neutral fallback notice, no raw source content |
| Same-key replay | HTTP 201, same assistant result |
| Conversation history | HTTP 200, neutral notice and empty excerpts |
| Cleanup | M7 container recreated; `/readyz` 200; provider host override absent; exact test conversation count 0 |

The one-case probe used an ordinary indexed RAG question, not an adversarial
source. It verifies the public fallback contract under a controlled generation
network failure; it does not establish broad prompt-injection safety or latency
under load. The fault and test conversation were removed, so the demo Student's
rolling quota was restored.

To repeat on the local Compose stack, set `AI_TUTOR_SMOKE_EMAIL` and
`AI_TUTOR_SMOKE_PASSWORD` for an enrolled demo Student and run:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation_fallback_smoke --course-id COURSE_UUID --question 'A question answerable from indexed material'
```

The script uses only `127.0.0.1` public endpoints and the named local M7
container. It recreates that container in `finally` to remove the temporary
provider fault, then deletes and purges only its exact test conversation.
