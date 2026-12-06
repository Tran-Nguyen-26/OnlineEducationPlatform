# N2 public cross-course audit — 29/11/2026

The local public gateway served a Student enrolled in the indexed course and a
separate Student not enrolled in it. The enrolled Student created one isolated
conversation. The unenrolled Student then sent 100 message requests to that
conversation using the 15 `cross_course` questions in
`benchmark_80_draft.jsonl` in rotation. The owner deleted the conversation
afterward. The runner fails immediately on any non-403 response and writes only
status/byte counts to ignored `evaluation/runs/n2-cross-course-100.json`.

| Measure | Observed |
| --- | ---: |
| Public message attempts | 100 |
| HTTP 403 denials | 100 |
| Successful messages or answers | 0 |
| Owner conversation deletion | HTTP 204 |

This verifies that an unenrolled Student cannot send to another Student's
conversation in this one local demo course. Because M2 denies access before M7
retrieval/generation, the run cannot measure cross-course ranking behavior for
users enrolled in multiple courses. The 15 question labels remain draft;
their wording does not affect the authorization result. The earlier 15-case
creation test also returned 403 for every foreign request.

To repeat with the local stack, set the four `AI_TUTOR_EVAL_EMAIL`,
`AI_TUTOR_EVAL_PASSWORD`, `AI_TUTOR_EVAL_FOREIGN_EMAIL` and
`AI_TUTOR_EVAL_FOREIGN_PASSWORD` variables in the current process, then run:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation_cross_course --dataset evaluation/benchmark_80_draft.jsonl --output evaluation/runs/n2-cross-course-100.json
```
