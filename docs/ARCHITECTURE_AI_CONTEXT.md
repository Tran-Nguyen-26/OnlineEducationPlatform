# ARCHITECTURE_AI_CONTEXT.md — OEP v1.4 Machine-Actionable Architecture Spec

> **Purpose:** Compact, zero-duplication architecture reference for AI coding agents and developers.
> **Human-readable specs:** [BRD_Project8_OEP.md](BRD_Project8_OEP.md) · [srs_project8_oep.md](srs_project8_oep.md) · [architecture_logical_project8_oep.md](architecture_logical_project8_oep.md) · [backend/BUSINESS.md](../backend/BUSINESS.md) · [backend/STATUS.md](../backend/STATUS.md)
> **Status tags:** `DONE` = implemented & aligned · `BUG` = implemented with defect to patch · `TODO` = planned MVP v1.4 · `TBD` = pending decision · `STRETCH` = do not implement in MVP.

---

## 1. Logical → Physical Codebase Map & Implementation Status

| ID | Logical Component | Physical Location (Repo Path / Runtime) | Status | Key Delta (`AS-IS` → `TO-BE`) |
|---|---|---|---|---|
| `CH-01..04` | Web SPA, HLS Player, Presigned Upload, Public Verify | `frontend/src/` (React 19, Vite 8, Axios, TanStack Query, Tailwind v4, `hls.js`, `fflate`, `qrcode`) | `DONE` | `DONE`: SPA + `hls.js` + anti-seek + verify page + Dynamic Watermark + `.vtt` `<track>` + Wave 1 Identity/Device/Privacy UI + Wave 2 Authoring UX + Wave 3 Exam/Essay UI (`useFocusTrap` WCAG modal/quiz keys `ArrowLeft`/`ArrowRight`/`1-9`/`Escape`, `examDraftStore` IndexedDB + `localStorage` fallback + 20s/5s delta sync + `0–10s` jitter + server clock + `202`/`/status` poll, `?tab=...&lessonId=` `CH-03` quick-links, `MarkdownEditor` `>=50` words/`>=300` chars, 30m claim/heartbeat/release + rubric UI, `OpsPage` Exam Panic toggle) + Wave 4 (`AiTutorPanel` quota pill/SSE stream/`FALLBACK` Top-3 banner/clickable `MM:SS` seek, `Hỏi AI đoạn này (±90s)` + `?t=` seek, `MistakeExplanationCard`, Open Badges 3.0 `CertificatePage`/`VerifyCertificatePage` (QR + RS256 badge + JSON-LD, zero PII), CSAT/NPS `CompletionPanel`, `AnalyticsTab` + `MistakeCachePanel`). |
| `GW-01` | Edge Media CDN & Signed Cookie Auth | `infra/aws/*` (`CloudFront` currently fronts SPA/API only, NOT S3 media) | `TBD` | `AS-IS`: S3 presigned playlist 600s (`HlsPlaylistService`). `TBD`: **PA-A** CloudFront OAC + Signed Cookies vs **PA-B** Hybrid Cloudflare R2 + Worker HMAC. |
| `GW-02` | API Gateway | `backend/api-gateway/` (`:8080`, Spring Cloud Gateway WebFlux) | `DONE` | `DONE`: JWT RS256/JWKS, Redis revocation (`oep:revoked-after` + `oep:revoked-jti`), `/api/media/**` route, per-route rate limits, `Idempotency-Key`, Resilience4j CB, DNS round-robin, `ExamPanicModeFilter` (`Ordered.HIGHEST_PRECEDENCE + 15`, 1s cached `system:exam-panic` fail-open, allows auth/quizzes/attempts/ops/actuator & sheds rest with `503 EXAM_PANIC_MODE`; allows `/mistakes/explain`), `ai-tutor-stream` SSE route (`IdempotencyFilter` bypass, `100s`/`120s` TimeLimiter). |
| `M01` | Identity, RBAC, Root Admin & Device/Stream Control | `backend/core-lms-service/.../AuthService`, `AdminUserService`, `EmailVerificationService`, `StreamHeartbeatService`, `AccountPrivacyService`, `SecurityConfig` | `DONE` | Self-reg + `consent_at` + `PENDING_VERIFICATION` OTP/Link (15m), `DORMANT` OTP reactivate, `is_root_admin` governance + Appeal fallback, Admin creates `ADMIN` (Root only) & `ACCOUNT_PROVISIONED` email, 3-device LRU limit, 1 Active Stream (`stream:lock`), Single-Device Exam Lock + Handover log, Self-Lock/Delete Privacy Requests. |
| `M02` | Authoring Plane: Course, LO, Question Bank, Quiz/Rubric, Publish | `backend/core-lms-service/.../Admin*Service`, `CoursePublishValidationService`, `AdminCourseImportService`, `QuestionBankTransferService` | `DONE` | Optional LO/Bloom (`AdminLearningOutcomeService`), Rubric (`AdminRubricService`), 4 `QuizType` (`PRE_TEST`/`POST_TEST`/`MINI_QUIZ`/`MASS_EXAM`) + `weightPercent`, CSV/JSON question bank, Folder/ZIP structure import + reorder, 2-layer Publish Validation (`weight_% == 100%`, `>=2` instructors when essay exists, LO content + `>=3` mini-quiz + `>=1` official exam question). |
| `M03` | Media Control, HLS & AI Source Snapshot/Invalidation | `backend/core-lms-service/.../AdminLessonContentService`, `HlsPlaylistService`, `StreamHeartbeatService`, `AiTutorSourceReadService`, `StorageService` | `DONE` / `TBD` | `DONE`: Presigned PUT, real S3 size check (2GB/5MB/20MB), HLS signed playlist, versioned `hls/{contentId}/{runId}/` + post-commit old `objectKey`/`hlsPrefix` cleanup on replace/delete, `.vtt/.srt` upload + WebVTT conversion, Dynamic Watermark, 1-stream Heartbeat (`stream:lock`), AI sync invalidation & source snapshot. `TBD`: Edge Signed Cookies. |
| `M04` | Enrollment (2 Code Modes), Hybrid Access Period & Archived | `backend/core-lms-service/.../EnrollmentService`, `AdminInviteCodeService`, `EnrollmentAccessService`, `BulkEnrollRowService` | `DONE` | `DONE`: `max_uses`/`used_count`, Batch/CSV/QR codes, revoke, atomic `FOR UPDATE` reissue, `EXTENSION` codes (`POST /api/enrollments/{id}/extend`), `access_period_days` / `access_expires_at`, `ARCHIVED_STATIC` mode (read-only + `MINI_QUIZ` + 15h/mo `54000s` Fair-Use cap), `CoursePhase` (`startAt/endAt`), Mistake Cache Hit `<50ms` in `ARCHIVED_STATIC` (miss → `403`, 0 LLM calls; Wave 4). |
| `M05` | Progress, Heartbeat 30s, Sequential AND & Fast-track | `backend/core-lms-service/.../StudentCourseContentService`, `LessonAccessService`, `StreamHeartbeatService`, `FastTrackEvaluationService`, `FinalGradeService` | `DONE` | Default `SEQUENTIAL` (`ARCHIVED_STATIC` keeps sequential enforced), tamper-proof 10s-bucketed `watchedPercent` from 30s Heartbeat (spoofed `/video-progress` blocked on uploaded `VIDEO`), `requireDocRead` + `POST /api/lessons/{id}/doc-read`, `PRE_TEST >= 85%` Fast-Track (LO or course fallback), weighted official grade (`FinalGrade.computeWeighted`, excluding `PRE_TEST`/`MINI_QUIZ`). |
| `M06` | Exam Execution Plane (4 Quiz Types & 500 CCU Mass Exam) | `backend/assessment-service/.../QuizAttemptService`, `core-lms-service/.../ExamPrewarmService` (`:8082`) | `DONE` | 4 `QuizType` (`PRE_TEST`/`MASS_EXAM` `maxAttempts=1`; `POST_TEST` dynamic answer hiding + `<70%` 24h cooldown & 100% module video remediation gate; `MINI_QUIZ` unlimited, no `active_exam` lock, `<70%` Socratic hints without leaked answers), Mass Exam (`T_start`/`T_end`, `<=15m` late entry, `POST /api/admin/quizzes/{id}/prewarm` `exam:prewarm:*`, `PUT /api/attempts/{id}/draft` `exam:draft:*` + `interaction_timestamp`, `202` async submit + `GET /api/attempts/{id}/status`, `T_end+30s` grace), `backend/loadtest/mass-exam-500.js`. |
| `M07` | Essays, Blind Grading, Rubric, Claim 30m & Appeals | `backend/assessment-service/.../AssignmentSubmissionService`, `EssayDocumentValidator`, `TeacherGradingService`, `ClaimExpiryScheduler`, `AppealService`, `QuizGradingService` | `DONE` | 20 MB cap + S3 `headObject`, `EssayDocumentValidator` (PDFBox 3.0.3 + XXE-safe DOCX `>=50` Unicode words & `>=300` non-whitespace chars outside DB TX, auto-deletes invalid S3 objects), `blind_grading`, snapshot rubric scores (`assignment_grade_rubric_scores`), atomic 30m `DS-01` Claim/Lock (`claimed_by`, `claimed_at`, `claim_expires_at`, `lock_token` + 5m heartbeat + release + `ClaimExpiryScheduler`), resubmit blocked while `CLAIMED`, `GAP-06` same-Subject appeals (Root Admin fallback only, `>15%` Admin delta alert). |
| `M08` | AI Socratic RAG, Mistake Cache & Eval P5 | `ai-tutor/src/oep_ai_tutor/` (`chat_routes.py`, `retrieval.py`, `generation.py`, `security.py`) + `core-lms` proxy (`AiTutorProxyService`, `AiTutorAccessPolicy`) | `DONE` | `DONE`: 4-format Doc RAG (`TEXT/PDF/MD/JSON`), signed `lesson_scope_sha256`, `ABSTAINED`, 3 turns (6 msgs), provider adapters (`Groq/Gemini/OpenAI`, `Jina/OpenAI/Gemini`). Wave 4: Socratic Vietnamese prompt + XML delimiters + `ephemeral_session_hash`, `.docx`/`.vtt`/`.srt` parsers + `±90s` Timestamp boost, `AiQuotaService` 20/day, `<=1,000` chars, `MistakeExplanationService` Mistake Cache (`ACTIVE` lazy-generate, `ARCHIVED_STATIC` hit-only), 15–20s timeout + `LlmCircuitBreaker` + Top-3 `FALLBACK`, SSE `/messages/stream`, b? ??nh gi? RAG (`ai-tutor/evaluation/`), token FinOps persistence (`oep_ai V4`). `TODO`: wire into prod compose/Terraform |
| `M09` | Q&A, Course Announcements & Flag Issue | `backend/core-lms-service/.../CourseMessageService`, `AnnouncementService`, `ContentIssueFlagService` | `DONE` | Course + `lesson_id` Q&A w/ attachments & optional `videoTimestampSeconds`, `Announcement`, `ENDED`/`ARCHIVED_STATIC` write locks, Instructor `Flag Content/Rubric Issue` + Admin review/resolve workflow. |
| `M10` | Certificates (Open Badges 3.0), CSAT/NPS & Analytics | `backend/core-lms-service/.../CourseCompletionService`, `CertificateService`, `ReportService` | `DONE` | `DONE`: Auto-complete `>=70%` (weighted official exams via `FinalGrade.computeWeighted`), public verify URL, course-level reports. Wave 4: `CourseSurveyService` CSAT 1–5/NPS 0–10, `OpenBadgeService` (OB3.0 JSON-LD + RS256 JWS via `JwtKeyService`, zero-PII public verify/`badge.json`/issuer/JWKS, QR), `CourseAnalyticsService` (per-lesson drop-off, Learning Gain, LO Map, CSAT/NPS, AI FinOps) |
| `M11` | Center Operations (5 Built Features) | `backend/core-lms-service/.../TuitionPaymentService`, `SessionService`, `WaitlistService`, `CoursePrerequisiteService`, `AdminBulkEnrollmentService`, `WaiverService` | `DONE` | All 5 built: Offline tuition ledger/receipts (NO online payment), optional live sessions/attendance, FIFO `WAITLISTED`, BFS prerequisites, `REQUIRES_NEW` bulk enroll (`ACCOUNT_PROVISIONED` email + `accessExpiresAt`) & `Waiver`. |
| `W01` | Exam Grader & Auto-Finalizer | `backend/worker-service/.../ExamSubmissionListener`, `MassExamAutoFinalizeScheduler` | `DONE` | Consumes `oep.worker.exam-submission` (+ DLQ `oep.worker.exam-submission.dlq`, 4–8 concurrent consumers) for idempotent ACID grading from `exam:draft:{attemptId}` / DB fallback; ShedLock `MassExamAutoFinalizeScheduler` (`T_end + 30s` -> `AUTO_FINALIZED`) + lock cleanup. |
| `W02` | HLS Transcoder (`360p/720p`) | `backend/worker-service/.../TranscodeListener`, `VideoTranscoder` | `DONE` | Consumes `oep.worker.video` (+ DLQ), FFmpeg `360p/720p`, `ffprobe` real `durationSeconds` probing, stale-job guard, versioned `hls/{contentId}/{runId}/` upload & post-commit old `hlsPrefix` cleanup. |
| `W03` | AI Document & Transcript Indexer (`AIZone`) | `ai-tutor/src/oep_ai_tutor/index_consumer.py`, `index_worker.py`, `parsing.py` | `DONE` | `DONE`: Consumes `oep.ai-tutor.index` (+ DLQ), fetches M2 snapshot, indexes 4 formats + `.docx` + `.vtt/.srt` (cue `start_seconds`/`end_seconds`) into `DS-02`. |
| `W04` | Notification & Email Delivery (+ DLQ) | `backend/worker-service/.../OutboxRelay`, `NotificationListener`, `EmailSender` | `DONE` / `BUG` | `DONE`: Outbox → `oep.worker.notification.v2` → In-app (5x retry + DLQ). `BUG`: `EmailSender` swallows exceptions (0 retries, no DLQ) & disabled by default; fix to 3x retry + DLQ. |
| `W05` | Scheduled Lifecycle & Exam Ops | `backend/core-lms-service/.../RetentionScheduler`, `DormantAccountScheduler`, `EnrollmentAccessExpiryScheduler`, `InviteCodeExpiryReminderScheduler`, `AiTutorIndexReconciliationScheduler`; `assessment-service/.../ClaimExpiryScheduler`; `worker-service/.../MassExamAutoFinalizeScheduler` | `DONE` / `TODO` | `DONE`: ShedLock reminders, retention, AI audit, Dormant 24m + Heartbeat purge (Wave 1), `EnrollmentAccessExpiryScheduler` (`ACTIVE -> ARCHIVED_STATIC`, Wave 2), `ClaimExpiryScheduler` (60s sweep) & `MassExamAutoFinalizeScheduler` (15s sweep, `T_end+30s`, Wave 3) + manual `POST /api/admin/quizzes/{id}/prewarm`. `TODO`: Scheduled automatic Pre-warming (15m before `T_start`) & AWS Terraform deploy. |
| `DS-01` | Primary Relational DB + ACID Outbox & AuditLog | PostgreSQL 16 (`oep`, Primary `:5432` + Replica `:5433`, Flyway `V1–V11`) | `DONE` | Both `core-lms` & `assessment` route `@Transactional(readOnly=true)` to replica. Flyway owned by `core-lms` (`V8` Wave 1 identity/privacy; `V9` Wave 2 authoring/access/mastery/flags; `V10` Wave 3 exam/essay/claim/rubric scores; `V11` Wave 4 `course_surveys`, `ai_mistake_explanations`, `certificates` Open Badge columns). |
| `DS-02` | Independent AI Vector DB | `ai-postgres` PG17 + `pgvector` (`oep_ai`, `:5435`, schema `ai_tutor`, ADR-0015) | `DONE` / `TODO` | `DONE` in dev compose (`profile: ai-tutor`); `oep_ai V4` adds token/model/latency/`prompt_version`/`ephemeral_session_hash`/`video_timestamp_seconds` to `ai_messages`, `start_seconds`/`end_seconds` to chunks/citations, `FALLBACK` status. `TODO`: add to `infra/aws/*`. |
| `DS-03` | Fast State & Cache Store | Redis 7 (`:6379`) / ElastiCache Redis 7.1 | `DONE` | `DONE`: Gateway rate limit/revocation/idempotency, login lockout, cache, `stream:lock`, `active_exam:{userId}`, `archived:watch:{userId}:{yyyyMM}` (15h/mo cap), `exam:prewarm:{quizId}` / `exam:prewarm:key:{quizId}`, `exam:draft:{attemptId}`, `system:exam-panic`, `ai:quota:{userId}:{yyyyMMdd}`, `ai:mistake:*`. |
| `DS-04` | Object & Media Storage | MinIO (dev `:9000`) / AWS S3 (prod) `[TBD PA-B: Cloudflare R2]` | `DONE` / `TBD` | Private bucket, SSE-AES256, Presigned PUT/GET. |
| `DS-05` | Observability, Heartbeat Logs & FinOps | `backend/monitoring/` (Prometheus, Grafana, Jaeger OTLP) | `DONE` / `BUG` / `TODO` | `BUG`: `alerts.yml` `SlowRequests` is `>500ms` (must tighten to `>300ms`). `TODO`: deploy to AWS, Heartbeat 24m purge, AI FinOps panels. |
| `DS-06` | Browser Offline Exam Store | `frontend/src/lib/examDraftStore.ts` & `QuizTakingModal.tsx` | `DONE` | IndexedDB (`oep-exam-drafts`) + `localStorage` fallback, 20s/5s delta sync (`PUT /api/attempts/{id}/draft`), server clock skew sync, `0–10s` submit jitter, `202` `QUEUED`/`AUTO_FINALIZED` status polling. |

---

## 2. Known Codebase Defects to Patch First (`BUG-01..BUG-06`)

> **Maintenance Rule:** Identify defects by file + symbol (never brittle line numbers). When a `BUG-xx` is fixed and verified, **delete its bullet in the same PR/commit** so future AI sessions never re-apply stale patches.

*All `BUG-01..BUG-06` items resolved and verified in Wave 0.*

---

## 3. Canonical State Machines

```yaml
AccountStatus:
  PENDING_VERIFICATION -> ACTIVE        # self-registered STUDENT verifies Email OTP/Link (15-30m)
  ACTIVE <-> DORMANT                    # 24m inactivity -> DORMANT (purge Heartbeat logs); OTP reactivates
  ACTIVE | DORMANT <-> DISABLED         # Admin toggle (FORBIDDEN if is_root_admin == true)

EnrollmentAccessMode:
  ACTIVE (now <= access_expires_at AND course != ENDED) -> ARCHIVED_STATIC (read-only + Mini-quiz + Mistake Cache Hit + 15h/mo cap)
  WAITLISTED -> ACTIVE                  # FIFO auto-promotion when capacity frees
  # access_expires_at = min(activated_at + access_period_days, course.endAt); Extension Code adds +K days directly

QuizAttemptStatus:
  IN_PROGRESS -> SUBMITTED              # FINAL_SUBMIT (non-mass or synchronous) within deadline/grace
  IN_PROGRESS -> QUEUED                 # MASS_EXAM FINAL_SUBMIT enqueued via Outbox -> W01 (202 Accepted)
  QUEUED | IN_PROGRESS -> GRADED        # Sync grading or W01 ExamSubmissionListener ACID completion
  IN_PROGRESS -> AUTO_FINALIZED         # W01 MassExamAutoFinalizeScheduler grades DS-03 draft after T_end + 30s

SubmissionStatus:
  SUBMITTED -> CLAIMED                  # Instructor claims (30m lease + auto-extend heartbeat + lock_token)
  CLAIMED -> GRADED                     # Saved with lock_token + @Version OCC
  SUBMITTED | GRADED -> PENDING_REGRADE # Student resubmits before deadline & within max_submissions (BLOCKED if CLAIMED)
```

---

## 4. Hard Invariants (`INV-01..INV-19` — MUST / MUST NOT)

* **`INV-01` (Roles & Root Admin):** Exactly 3 RBAC roles (`STUDENT`, `INSTRUCTOR`, `ADMIN`) + `users.is_root_admin` boolean for 1 Root Admin. Root Admin **MUST NOT** be deleted, disabled, demoted, or anonymized. **ONLY** Root Admin may create/disable `ADMIN` accounts.
* **`INV-02` (Authoring vs Grading):** `INSTRUCTOR` **MUST NOT** write to courses, modules, lessons, contents, LOs, quizzes, assignments, question banks, or rubrics. Ordinary `ADMIN` **MUST NOT** grade essays or resolve appeals; **ONLY** Root Admin may resolve an appeal as last-resort fallback (with high-severity `AuditLog`) when the Subject has only 1 active instructor (the original grader).
* **`INV-03` (Single-Writer Split):** `M02` (`core-lms-service`) owns authoring writes (`quizzes`, `questions`, `question_banks`, `assignments`, `rubrics`); `M06`/`M07` (`assessment-service`) owns execution/grading writes (`quiz_attempts`, `assignment_submissions`, `grades`, `grade_appeals`).
* **`INV-04` (Publish 2-Layer Rule):** A course **MUST NOT** publish unless: (L1) `>=1` Module/Lesson/material, sum of official assessment `weight_% == 100%`, and `>=2` assigned instructors (or `>=2` active instructors in same `Subject`) if course has essays; (L2, only if LOs declared) every LO has `>=1` material, `>=3` Mini-quiz questions, `>=1` official exam question.
* **`INV-05` (Media Limits & Real Check):** Enforce `.mp4 <= 2 GB`, `.vtt/.srt <= 5 MB` (optional), `PDF/DOCX <= 20 MB` (`MD/JSON <= 5 MiB` for AI), verified against actual S3/MinIO object size (`headObject`); delete oversized objects immediately. HLS outputs `360p/720p`.
* **`INV-06` (Device & Active Stream):** Active learner: max **3 devices** (evict oldest), max **1 active HLS stream** (30s Redis heartbeat). Archived learner: max **1 session/1 stream** + **15h/month (54,000s)** video cap.
* **`INV-07` (Sequential AND & Fast-track):** New courses default to `SEQUENTIAL` (allow `FREE_NAVIGATION`). `SEQUENTIAL` unlocks next lesson only on **AND**: `>=80%` video (computed server-side from valid 30s heartbeats + client anti-seek) + doc-read **AND** `>=70%` Mini-quiz. `PRE_TEST >= 85%` bypasses 80% video for matching LO (or Module if no LO) but **MUST NOT** replace `POST_TEST`.
* **`INV-08` (4 Quiz Types & Remediation):** `PRE_TEST` and `MASS_EXAM` lock `max_attempts = 1`. `POST_TEST` hides correct answers & Mistake Explanation until passed (`>=70%`) or attempts exhausted; exhausting attempts triggers `REMEDIATION_REQUIRED` (+1 attempt after 100% Module video rewatch + 24h cooldown). `MINI_QUIZ` is `Unlimited` and shows Socratic hints only when `<70%`.
* **`INV-09` (Mass Exam Cutoff & No Loss):** Late entry `<= 15m`; reject answers with `interaction_timestamp > T_end`; accept `FINAL_SUBMIT` in `[T_end, T_end + 30s]` (client jitter `0–10s`); `W01` auto-finalizes from `DS-03` after `T_end + 30s`; never send correct answers to client before exam closes.
* **`INV-10` (Essay Validation, Blindness & Claim Lock on `DS-01`):** Essay files must be PDF/DOCX `<= 20 MB` extracting `>= 50` words (`>= 300` letters) — reject scanned-only PDFs. Learner identity **MUST** be masked across assignment queue, quiz essays, and appeals. Claim/Lock 30m (`claimed_by`, `claimed_at`, `claim_expires_at`, `lock_token`) **MUST** persist atomically in `DS-01` (`assignment_submissions`) alongside `@Version` (NOT in Redis), allowing expired claims (`claim_expires_at < now()`) to be atomically re-claimed. Resubmit is allowed up to `max_submissions` before deadline (`PENDING_REGRADE`) but **MUST BE BLOCKED** while `CLAIMED` and unexpired.
* **`INV-11` (Appeals):** Allowed for `ASSIGNMENT_SUBMISSION` and `QUIZ_ATTEMPT`, max **1x per item within 7 days**, routed to independent 2nd instructor in **same Subject** (fallback: Root Admin only). Log & alert Admin if score delta `> 15%`.
* **`INV-12` (Cross-Domain Anti-Cheat Fail-Closed):** `M06` writes `active_exam:{userId}` to `DS-03` for `PRE_TEST`/`POST_TEST`/`MASS_EXAM` (NOT `MINI_QUIZ`). `M01` (Single-Device Exam Lock) and AI Proxy **MUST** check it and **MUST FAIL-CLOSED** (fallback to `DS-01` or return `503`) if `DS-03` is down — never fail-open for anti-cheat.
* **`INV-13` (AI Scope & Guardrails):** `M08` **MUST** verify signed `lesson_scope_sha256` and filter `lesson_id = ANY(...)` inside SQL/vector query (`DS-02`); abstain (`ABSTAINED`, 0 citations) when evidence missing; enforce `20 req/day`, `<= 1,000 chars`, `3 turns (6 msgs)`, Socratic prompt, `ephemeral_session_hash` (0 PII to LLM), XML Delimiters.
* **`INV-14` (Mistake Cache & Fallback):** Mistake Cache key `(question_id, selected_option_id, prompt_version)` serves Cache Hit `< 50 ms` (0 tokens) to **both `ACTIVE` and `ARCHIVED_STATIC`** even during LLM outage or Exam Panic Mode; Cache Miss lazy-generates for `ACTIVE` only and **MUST DENY** LLM calls for `ARCHIVED_STATIC`. On LLM failure (`15–20s` timeout / 429 / 503), AI Tutor **MUST** return Top-3 retrieved chunks (Retrieval-only Fallback).
* **`INV-15` (Exam Panic Mode):** When CPU or DB connections `> 80%` during an exam, Redis panic flag sheds AI Tutor live chat & heavy analytics to protect `M06`.
* **`INV-16` (Certificates & Privacy):** Certificate requires 100% required modules (excluding `Waiver`), weighted official exam avg `>= 70%` (excluding `PRE_TEST`), and CSAT/NPS → 1EdTech Open Badges 3.0 (JSON-LD + crypto signature + QR/public verify URL). Dormant 24m purges/anonymizes Heartbeat logs (Law 91/2025 & Decree 356/2025).
* **`INV-17` (ACID Audit & Outbox):** `AuditLog` and `outbox_events` **MUST** commit in the same `DS-01` ACID transaction as the business mutation.
* **`INV-18` (No Online Payments):** `M11` tuition ledger is offline manual accounting only — **NEVER** add payment gateways or store card/bank credentials.
* **`INV-19` (`core-model` & Flyway Discipline):** **NEVER** edit already-applied Flyway migrations `V1–V6`. Every Entity/Enum/schema change in `core-model` **MUST** add a new `V7+` migration in `backend/core-lms-service/src/main/resources/db/migration/`, install `core-model` (`mvn -pl core-model -am install`), and compile/verify all 4 Java services (`api-gateway`, `core-lms-service`, `assessment-service`, `worker-service`) since Hibernate runs `ddl-auto: validate`.

---

## 5. Cross-Service Contracts, Queues, Redis Keys & Headers

* **RabbitMQ Exchange:** `oep.events` (Topic) · DLX: `oep.events.dlx` (Direct)
  * `oep.worker.notification.v2` → `oep.worker.notification.dlq` (In-app 5x; Email 3x backoff + DLQ)
  * `oep.worker.video` → `oep.worker.video.dlq` (`video.transcode`)
  * `oep.ai-tutor.index` → `oep.ai-tutor.index.dlq` (`ai.index.requested`)
  * `oep.worker.exam-submission` → `oep.worker.exam-submission.dlq` (`exam.submission`, 4–8 concurrent consumers in `W01`)
* **Core LMS ↔ AI Tutor Private HTTP:**
  * Student assertion JWT (HS256, 60s): `user_id`, `course_id`, `lesson_scope_sha256` (no PII)
  * `GET /internal/v1/ai/sources/{contentId}` (signed `ai:source:read` snapshot + short-lived storage grant)
  * `POST /internal/v1/ai/sources/{contentId}/deactivate` (synchronous invalidation before edit/delete)
  * `PUT /internal/v1/ai/courses/{courseId}/access` (versioned publication state sync)
* **DS-01 Claim/Lock Columns (`assignment_submissions`, atomic SQL):**
  * Columns: `claimed_by UUID`, `claimed_at TIMESTAMPTZ`, `claim_expires_at TIMESTAMPTZ`, `lock_token UUID`, `version BIGINT (@Version)`.
  * Atomic claim condition: `WHERE id = :id AND (status IN ('SUBMITTED','PENDING_REGRADE') OR (status = 'CLAIMED' AND claim_expires_at <= now()))`.
  * Auto-extend lease heartbeat (~every 5m while typing): `UPDATE ... SET claim_expires_at = :exp WHERE id = :id AND status = 'CLAIMED' AND claimed_by = :tid AND lock_token = :tok AND claim_expires_at > :now` (preserves `@Version`).
* **Redis Keys (`DS-03`):**
  * Existing: `oep:revoked-after:{userId}`, `oep:revoked-jti:{jti}`, `oep:email-otp-resend:{purpose}:{userId}` (cooldown 60s / max 5/h), `oep:login-lock:{email}`, `stream:lock:{userId}` (TTL 45s, Last-wins JSON), `active_exam:{userId}` (JSON `{"attemptId":"<uuid>","quizId":"<uuid>","courseId":"<uuid>","deviceId":"<string>","expiresAt":"<ISO-8601 UTC>"}`, TTL `timeLimitSeconds + 30s` aligned with `T_end + 30s`, deleted on submit), `archived:watch:{userId}:{yyyyMM}` (UTC month integer seconds, TTL 40 days, 54000s/15h fair-use cap), `exam:prewarm:{quizId}` & `exam:prewarm:key:{quizId}` (TTL 24h), `exam:draft:{attemptId}` (TTL `timeLimitSeconds + 3600s` or 24h), `system:exam-panic` (JSON `{enabled, reason, since}`), `ai:quota:{userId}:{yyyyMMdd}` (20/day), `ai:mistake:{questionId}:{optionId}:{promptVersion}` (Mistake Cache), gateway rate-limit & 24h `Idempotency-Key`
* **Required Headers:** `Authorization: Bearer <RS256>`, `Idempotency-Key` (mutations), `X-Device-Id`, `X-Device-Info`, `X-Stream-Session-Id` (HLS/heartbeat), `X-Correlation-Id` / traceparent.

---

## 6. Out-of-MVP Fence (`DO NOT IMPLEMENT` Unless Explicitly Requested)

* **Out-of-Scope:** Online payment gateways, card/bank storage, open marketplace, 1-1 live chat, multi-level forums, webcam AI proctoring / SEB, SCORM/xAPI/LTI.
* **`[STRETCH]` (Post-MVP):** AI Quiz Generator (Admin-in-the-loop), English i18n (Vietnamese is default), Google OAuth login, AI Viva Voce, AI Pre-Grading, Rewind Heatmap & Misconception Radar, Semantic FAQ Deflection & Verified Q&A → RAG, FSRS Spaced Repetition & Adaptive Remediation Playlist.
