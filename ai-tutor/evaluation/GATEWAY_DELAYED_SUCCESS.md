# Delayed public AI chat success — 06/12/2026

The local Compose stack was used to verify the successful JSON path beyond the
Gateway's old 35-second circuit-breaker limit. A temporary proxy on the Compose
network forwarded the signed M2 request to the unchanged M7 API, waited until
M7 had completed its response, and then held only that response for 38 seconds.
The Student request still traversed public Gateway → core LMS → M7; the proxy
made the return path deliberately slow without pausing or faulting M7.

| Check | Observed |
| --- | --- |
| Public Student send | HTTP 201 after 44.69 seconds |
| Committed answer status | `ABSTAINED` |
| Old 35-second boundary | Crossed without Gateway timeout |
| Test conversation | Soft-deleted through the public API and physically purged by exact ID |
| Cleanup | Core LMS restored to `http://ai-tutor-api:8000`; temporary proxy removed; core LMS healthy |

The Student used the indexed RAG demo course and an ordinary question. This
checks successful completion and response forwarding; it does not establish
answer quality, normal latency, a 75-second hard wall-clock guarantee, or a
streaming first-token result. The earlier 37-second Spring test isolates the
Gateway timer; this run adds the public Student/M2/M7 path.
