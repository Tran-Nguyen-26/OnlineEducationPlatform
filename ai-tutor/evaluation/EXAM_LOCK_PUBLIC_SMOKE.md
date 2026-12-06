# Cross-course active exam lock smoke — 06/12/2026

After rebuilding the local core LMS and Assessment images, an enrolled demo
Student started one new `LEGACY` quiz attempt in the Python course. Assessment
published `active_exam:{student_id}` with that exact attempt ID after commit.
While it was `IN_PROGRESS`, the public AI Tutor status request for the same
Student in the separate RAG course returned HTTP 409. This confirms the
cross-course lock through the running Assessment → Redis → core LMS path.

The test created no answers or grade. It removed the exact new `IN_PROGRESS`
attempt from the local demo database and deleted the Redis key only after
checking its attempt ID. The same public AI status then returned HTTP 200.
The original completed quiz attempt was left intact.

Focused writer/guard tests cover `MINI_QUIZ` exclusion, after-commit publish,
Redis failure with DB fallback, DB failure with fail-closed AI unavailability,
and stale-key cleanup. The full core LMS/Assessment run passed 112 tests with
no failures or skips. This smoke does not verify device-bound exam handover or
the public submit/timeout cleanup path; those remain separate work.
