# Local DOCX/VTT upload-to-index smoke — 05/12/2026

The repeatable `oep_ai_tutor.evaluation.format_smoke` runner created a temporary
published course under the existing local IT subject. It uploaded a small DOCX
as `DOCUMENT` and a WebVTT file as `FILE` through the Admin gateway and MinIO,
completed each upload, and polled the M7 index status. The normal M2 outbox,
RabbitMQ consumer, M7 worker, live embedding provider and pgvector path ran.

| Source | Index state | Stored location |
| --- | --- | --- |
| DOCX | `READY` | `Temporary AI Tutor DOCX smoke source` heading |
| VTT | `READY` | `00:01:30.000` cue heading |

The runner archived the temporary course and deleted both contents. A read-only
M7 query confirmed both source revisions `INACTIVE`, and their chunk vectors
were cleared. The raw local report is ignored at
`evaluation/runs/format-smoke-2026-12-05.json`.

Run again only against a local gateway with a fully activated Admin account:

```powershell
$env:AI_TUTOR_EVAL_ADMIN_EMAIL='<local admin email>'
$env:AI_TUTOR_EVAL_ADMIN_PASSWORD='<local admin password>'
uv run --locked python -m oep_ai_tutor.evaluation.format_smoke --subject-id SUBJECT_UUID --output evaluation/runs/format-smoke-new.json
```

This checks indexing, stored location metadata and revocation. It does not
check a Student answer or browser navigation from a VTT citation into a READY
HLS lesson. Those require a suitable video and an enrolled Student.
