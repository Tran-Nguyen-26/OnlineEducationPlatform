# Multi-enrollment vector isolation audit — 05/12/2026

The local demo Student was actively enrolled in both the RAG course and the
Python introductory course. The repeatable
`oep_ai_tutor.evaluation.multi_enrollment` runner confirmed both enrollments
and their unlocked lesson IDs through the public gateway. It added one temporary
TEXT source to an unlocked Python lesson through the Admin gateway and waited
for M7 `READY`.

The runner selected one stored vector from each course and made 100 exact
pgvector queries. Targets alternated between the two courses; query vectors
alternated independently, so each course was searched with both its own and
the other course's vector. All matches were rechecked against current M7
source rows and the requested course/unlocked-lesson scope.

| Measure | Result |
| --- | ---: |
| Scoped queries | 100 |
| Foreign-course or invalid-current-source matches | 0 |
| Empty result sets | 0 |
| Temporary source after public deletion | `INACTIVE` |

The raw status-only report is ignored at
`evaluation/runs/multi-enrollment-100-2026-12-05.json`. To repeat against a
local stack, set `AI_TUTOR_EVAL_ADMIN_EMAIL`,
`AI_TUTOR_EVAL_ADMIN_PASSWORD`, `AI_TUTOR_EVAL_EMAIL`,
`AI_TUTOR_EVAL_PASSWORD`, `AI_TUTOR_DATABASE_URL` and
`AI_TUTOR_EMBEDDING_SPACE_KEY`, then run:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation.multi_enrollment --first-course RAG_COURSE_UUID --second-course PYTHON_COURSE_UUID --output evaluation/runs/multi-enrollment-new.json
```

This checks the production pgvector query and current-source revalidation with
real M2 enrollment/lesson scope. It does not make 100 public chat requests or
measure provider answer quality, availability or latency.
