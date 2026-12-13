# AI Tutor SSE contract (F7)

The existing JSON `POST .../messages` remains available. SSE uses a separate
`POST .../messages/stream` route with the same JSON request, `Idempotency-Key`,
course authorization, lesson scope, readiness and durable request ledger.
Spring exposes the public `/api/courses/{courseId}/ai/conversations/{conversationId}/messages/stream`
route and forwards to the private M7 route at
`/internal/v1/ai/courses/{courseId}/conversations/{conversationId}/messages/stream`.
Only Spring receives the browser JWT; the private call uses the short-lived signed
student assertion and bound readable-lesson list.

The response is UTF-8 `text/event-stream`. Frames have `event:` and a single
JSON `data:` line, terminated by a blank line. There are no resumable event IDs:
clients must retry the POST with the same `Idempotency-Key` after a disconnect.
The server emits these events in order:

| Event | Data | Meaning |
| --- | --- | --- |
| `start` | `{ "request_id": "uuid" }` | Authorization, conversation and idempotency checks passed. |
| `delta` | `{ "text": "..." }` | Provisional assistant text. It is never a citation or final answer. Clients must visibly treat it as pending. |
| `final` | Full `ChatTurnResponse` JSON | The answer or abstention and validated citations were committed atomically. This terminates the stream. The client replaces all provisional text with this result. |
| `error` | `{ "code": "...", "message": "...", "request_id": "uuid" }` | Safe terminal error after streaming began. The client discards provisional text. No partial turn is committed. |

Pre-stream validation failures use the same HTTP status and public error envelope
as the JSON route; no SSE frame is sent. Once `start` has been sent, the HTTP
status stays 200, so all later failures use `error`. No event may include raw
storage keys, provider bodies, credentials or unvalidated citation metadata.
For `ABSTAINED` and `CLARIFYING`, `final` has an empty citation list; any provisional text is
discarded. A normal replay emits `start` then the saved `final` and no `delta`.
`CLARIFYING` contains one question for the Student; the internal `CLARIFY:` control
prefix is never sent in a `delta` or saved in the final message.
The server rechecks course, lesson, source and citation eligibility before replay.

Generation/provider retries are permitted only before the first SSE event.
After `start`, a provider error ends with `error`; the caller may retry the same
idempotency key. A disconnect cancels in-flight generation and releases the
retryable claim if no turn was committed. If commitment already happened, the
same-key retry replays that turn. Duplicate concurrent requests receive the
existing `AI_REQUEST_IN_PROGRESS` conflict before `start`. The `final` event
is the only signal that a turn was committed; clients must not infer commitment
from `delta` or a closed connection.

Spring and the gateway must pass SSE bytes without buffering and disable any
automatic retry after headers have been sent. They must not transform private
`error` frames into a second HTTP response. Their existing 90/100-second
budgets apply to the whole stream. The client uses `fetch` with a streaming
reader because browser `EventSource` cannot POST the request body and key.
