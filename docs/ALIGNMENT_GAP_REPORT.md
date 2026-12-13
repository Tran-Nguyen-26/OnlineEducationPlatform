# Báo cáo Kiểm định Đồng bộ Kiến trúc & Khoảng trống Nghiệp vụ (v1.4 Alignment & Gap Report)

> **[CẬP NHẬT ĐỒNG BỘ 12/12/2026]:** Tài liệu bên dưới là ảnh chụp kiểm định lịch sử tại commit `30b01e5` (`2026-11-28`, **trước** khi triển khai Waves 0–4). Tính đến **12/12/2026** trên nhánh `dev-2`:
> - Toàn bộ cụm lỗi **`BUG-01..06`** và các khoảng trống **`GAP-01..28`** / **`Wave 0..4`** (Email OTP/Dormant/Root Admin, Blind Grading, Appeal cùng môn, Claim/Lock 30p, Mass Exam 500 CCU `mass-exam-500.js`, Open Badges 3.0 + UI/API thu hồi chứng chỉ, ép CSAT/NPS trước khi hoàn thành khóa, AI Tutor Socratic + `V12` HNSW 768/1024 + gỡ `.vtt` khỏi RAG + tối ưu Mistake Cache Hit, k6 12/12 + Chaos 6 kịch bản) **đã được xử lý và kiểm chứng pass toàn bộ suite FE/BE/AI**.
> - Các hạng mục Production nâng cao vẫn còn mở cho giai đoạn sau gồm: nâng cấp Edge HLS từ Signed URLs sang Signed Cookies hoặc PA-B Cloudflare R2 khi băng thông > 1 TB/tháng, deploy stack `ecs-managed`, Scheduled Pre-warming tự động đọc lịch thi, và nghiệm thu blind human review / tải 20 chat AI với quota provider thật ([nonfunctional-status-2026-12-11.md](../ai-tutor/docs/nonfunctional-status-2026-12-11.md)).

**Dự án:** Online Education Platform (OEP — Project 8)  
**Nhánh / Commit kiểm định (snapshot lịch sử):** `feat/v1.4-align-and-fix` @ `30b01e5` (`docs: unify BRD, SRS, and architecture v1.4`)  
**Tài liệu chuẩn đối chiếu:** [ARCHITECTURE_AI_CONTEXT.md](ARCHITECTURE_AI_CONTEXT.md) · [BRD_Project8_OEP.md](BRD_Project8_OEP.md) · [BUG_REPORT_AND_PLAN.md](BUG_REPORT_AND_PLAN.md)  
**Ngày lập báo cáo:** 2026-11-28  
**Phạm vi kiểm định:** Toàn bộ mã nguồn (`frontend/`, `backend/api-gateway`, `backend/core-lms-service`, `backend/assessment-service`, `backend/worker-service`, `backend/core-model`, `ai-tutor/`, `backend/monitoring/`, `infra/aws/`, `.github/workflows/`) — chế độ chỉ đọc.

---

## 1. Tóm tắt Điều hành (Executive Summary)

### 1.1 Kết luận Đồng bộ Tổng thể trên `feat/v1.4-align-and-fix` (`30b01e5`)

Mã nguồn hiện tại tại commit `30b01e5` **đã xây dựng được nền tảng kiến trúc cốt lõi** (Modular SOA gồm 4 Java services + 1 Python `ai-tutor` + React 19 SPA, PostgreSQL 16 Primary/Replica + `ai-postgres` PG17 `pgvector`, Redis 7, RabbitMQ Outbox/DLQ, HLS 360p/720p, Document RAG 4 định dạng có `lesson_scope_sha256`, và 5 tính năng Center Operations `M11`) và **tuân thủ sạch rào chắn Out-of-MVP / `[STRETCH]`** (`INV-18` PASS 100%).

Tuy nhiên, **trạng thái hiện tại CHƯA SẴN SÀNG để build ngay tính năng mới MVP v1.4** vì 3 lý do chính:
1. **Lệch nghiêm trọng so với một số tuyên bố `DONE` (`[ĐÃ TRIỂN KHAI]`):** Có **4/25** thành phần gắn `DONE` ở mức **`FALSE-DRIFT`** (hỏng ở bản production hoặc vi phạm trực tiếp Hard Invariant cốt lõi), gồm `CH-02` (HLS Player mất Bearer token ở prod), `M07` (thiếu `S3Client.headObject`, không tải được bài nộp, Blind Grading lộ ở 4 điểm, Appeal sai phạm vi & cho mọi `ADMIN` fallback), `DS-01` (21 controllers gọi `auditLogService.record` ngoài transaction nghiệp vụ, `BroadcastService` ghi Outbox trong `readOnly`, `assessment`/`worker` đặt `ddl-auto: none`), và `DS-05` (`alerts.yml` `>500ms`, Grafana thiếu business counters thật, `ai-tutor` thiếu `/metrics`, AWS bật tracing không có `OTLP_ENDPOINT`).
2. **Toàn bộ 113 bug trong [BUG_REPORT_AND_PLAN.md](BUG_REPORT_AND_PLAN.md) và 6 cụm lỗi `BUG-01..06` trong [ARCHITECTURE_AI_CONTEXT.md](ARCHITECTURE_AI_CONTEXT.md) đều còn nguyên chưa vá** trên nhánh `feat/v1.4-align-and-fix` (`30b01e5`).
3. **Phát hiện thêm 28 khoảng trống Nghiệp vụ & Kiến trúc MỚI (`GAP-01..GAP-28`)** sau khi khử trùng lặp chéo 4 mảng kiểm định (`frontend`, `core-lms/core-model`, `gateway/assessment/worker`, `ai-tutor/infra`), bao gồm các lỗ hổng bảo mật/quyền riêng tư nghiêm trọng (`GAP-02` log plaintext password reset token, `GAP-03` lộ `studentEmail` trên public verify certificate, `GAP-04` không xóa S3 object vượt cỡ nhánh AI-eligible, `GAP-01` tách transaction AuditLog ở 21 controllers).

> **Khuyến nghị điều hành:** Thực thi nghiêm ngặt chiến lược **Wave 0 (Patch-First)** để dọn dẹp các lỗi `CRITICAL/HIGH` (đặc biệt `BUG-01..06`, `LMS-01..08`, `ASSESS-01..17`, `FE-01..09`, `GW-01..03`, `WK-01..06`, `AI-01..03`, `INFRA-01..03` và `GAP-01..16`) cùng bộ automated tests nền cho `assessment-service`/`frontend` **trước khi** mở migration `V7+` xây các tính năng `TODO` MVP v1.4 (Waves 1–5).

### 1.2 Tổng hợp Định lượng Kết quả Kiểm định

#### A. Xác minh 28 Thành phần Kiến trúc (`ARCHITECTURE_AI_CONTEXT.md` §1)

| Phân loại Verdict | Số lượng | Tỉ lệ (trên 25 mục `DONE` / 28 tổng) | Danh sách Thành phần |
|---|---:|---:|---|
| **`TRUE`** (Khớp tuyên bố `DONE`) | **3** | 12% (trên 25) | `CH-04`, `W05`, `DS-04` |
| **`PARTIAL`** (Có nền nhưng còn bug/lệch hoặc thiếu hoàn chỉnh) | **18** | 72% (trên 25) | `CH-01`, `CH-03`, `GW-02`, `M01`, `M02`, `M03`, `M04`, `M05`, `M06`, `M08`, `M09`, `M10`, `M11`, `W02`, `W03`, `W04`, `DS-02`, `DS-03` |
| **`FALSE-DRIFT`** (Tuyên bố `DONE` nhưng hỏng ở prod / vi phạm cốt lõi) | **4** | 16% (trên 25) | `CH-02`, `M07`, `DS-01`, `DS-05` |
| **`TRUE (TODO / TBD)`** (Đánh dấu chưa làm trung thực) | **3** | 100% (3/3) | `GW-01` (`TBD`), `W01` (`TODO`), `DS-06` (`TODO`) |
| **Tổng cộng** | **28** | **100%** | `CH-01..04`, `GW-01..02`, `M01..M11`, `W01..W05`, `DS-01..06` |

#### B. Tổng hợp Defect Hiện hữu vs Khoảng trống Kiến trúc MỚI (Đã khử trùng lặp)

| Nguồn ghi nhận | Critical | High | Medium | Low | Tổng | Ghi chú |
|---|---:|---:|---:|---:|---:|---|
| **Bug hiện hữu** ([BUG_REPORT_AND_PLAN.md](BUG_REPORT_AND_PLAN.md)) | 10 | 38 | 53 | 12 | **113** | Xác nhận 113/113 bug vẫn còn nguyên tại `30b01e5` (`LMS-01..23`, `ASSESS-01..27`, `GW-01..08`, `WK-01..08`, `CM-01..05`, `FE-01..28`, `AI-01..08`, `INFRA-01..06`) |
| **Khoảng trống MỚI (`GAP-01..GAP-28`)** *(Mục 4)* | 0 | 9 | 14 | 5 | **28** | Khử trùng lặp từ 39 phát hiện thô xuyên 4 phạm vi (đã gộp các điểm giao cắt: S3 oversized delete, AI `4000`→`1000`, `X-Correlation-Id`, Blind Grading 4 điểm, AuditLog ACID, `BUG-06` `MASS_EXAM` & `alerts.yml`; riêng mục đẩy `%` video client được xếp đúng về hạng mục `TODO` `M05` Heartbeat 30s) |
| **Tổng khối lượng cần theo dõi trước/cùng MVP v1.4** | **10** | **47** | **67** | **17** | **141** | Không đếm trùng giữa `BUG_REPORT_AND_PLAN.md` và `GAP-01..28` |

---

## 2. Ma trận Đối chiếu Thành phần (`CH-01..04`, `GW-01..02`, `M01..M11`, `W01..W05`, `DS-01..06`)

| ID | Thành phần | Trạng thái Spec v1.4 | Verdict thực tế | Bằng chứng Mã nguồn (`file:symbol:line`) | Sai lệch / Lỗi chính (`BUG`/`GAP`) & Delta `TODO` v1.4 |
|---|---|---|---|---|---|
| **`CH-01`** | Web SPA (React 19, Vite 8, Tailwind v4, TanStack Query) | `DONE` / `BUG` / `TODO` | **`PARTIAL`** | `frontend/package.json:12-31`; `frontend/src/App.tsx:62-125` (3 layouts / 36 routes); `frontend/index.html:2` (`lang="vi"`) | `tsc --noEmit` fail 5 lỗi (`HlsVideo.tsx:2,25,32`, `FE-01`); 0 tests/linter (`FE-25`); `Modal.tsx:11-25` thiếu WCAG (`GAP-23`); dead code `student/course-viewer/ContentTab.tsx:1-186` (`GAP-26`). `TODO`: WCAG keyboard quiz, UI cho toàn bộ tính năng v1.4. |
| **`CH-02`** | HLS Player (`hls.js`) + Anti-seek | `DONE` / `BUG` / `TODO` | **`FALSE-DRIFT`** | `frontend/src/pages/student/learn/HlsVideo.tsx:11-62` (anti-seek `watched` Set L55-59); `frontend/Dockerfile:8-9`; `LessonContent.tsx:70-90`; `YouTubePlayer.tsx:12-14,45`; `nginx.conf.template:19,49` | Prod đặt `VITE_API_BASE_URL=''` làm `HlsVideo.tsx:26` mất Bearer token → 401 fallback `<video>` thường (`FE-02`); video thường & YouTube không có anti-seek (`FE-12`); lộ link *"Mở trong tab mới"* (`BUG-05`/`GAP-09`); CSP chặn YouTube (`FE-03`). `TODO`: Heartbeat 30s, `<track>` `.vtt`, Dynamic Watermark, xử lý 1 stream/15h. |
| **`CH-03`** | Presigned Upload (Content, Avatar, Q&A, Essay) | `DONE` / `BUG` | **`PARTIAL`** | `admin/course-detail/LessonItem.tsx:37-47,93-127`; `ProfilePage.tsx:17-32`; `CourseQaTab.tsx:34-41`; `student/course-viewer/AssignmentsTab.tsx:42-70,122-136` | Essay upload deadlock khi `maxSubmissions=1` (`BUG-05`/`ASSESS-10`), thiếu `fileId` (`ASSESS-09`), không tải được file đã nộp (`ASSESS-02`), thiếu client check `.mp4<=2GB`/`.docx<=20MB` (`GAP-26`). |
| **`CH-04`** | Public Verify Certificate | `DONE` / `TODO` | **`TRUE`** | `frontend/src/pages/VerifyCertificatePage.tsx:11-60` (`/verify-certificate`); `CertificatePage.tsx:58` | FE public verify hoạt động đúng không cần login *(lưu ý BE `M10` lộ `studentEmail` — `GAP-03`)*. `TODO`: Open Badges 3.0 JSON-LD + chữ ký + QR & CSAT/NPS. |
| **`GW-01`** | Edge Media CDN & Signed Cookie Auth | `TBD` | **`TRUE (TBD)`** | `infra/aws/ec2-demo/main.tf:158-218`; `infra/aws/ecs-managed/ecs.tf:345-402`; `core-lms/.../StorageService.java:92-99` | CloudFront chỉ đứng trước SPA/API, chưa gắn S3 OAC/Signed Cookies hay Cloudflare R2. Khớp 100% trạng thái `TBD` (**PA-A** vs **PA-B**). |
| **`GW-02`** | API Gateway (`:8080`, Spring Cloud Gateway WebFlux) | `DONE` / `TODO` | **`PARTIAL`** | `api-gateway/.../SecurityConfig.java:20-28`; `TokenRevocationFilter.java:26,45-51`; `RoundRobinDnsConfig.java:19-31`; `RateLimitConfig.java:22-66`; `IdempotencyFilter.java:46-209`; `application.yml:44-168` | JWT/JWKS/Revocation/DNS-RR TRUE; nhưng IP spoofing `X-Forwarded-For` (`GW-01`), 5 lỗi `IdempotencyFilter` (`GW-02..06`), chia sẻ CB `coreLms` cho AI (`AI-03`), thiếu CB cho 3 route (`GAP-18`), thiếu `X-Correlation-Id` (`GAP-11`). `TODO`: Exam Panic filter, CB `ai-tutor-send`. |
| **`M01`** | Identity, RBAC, Root Admin & Device/Stream Control | `DONE` / `TODO` | **`PARTIAL`** | `core-lms/.../AuthService.java:59-84,91-187`; `JwtTokenService.java:47-68`; `LoginAttemptService.java:29-67`; `TokenRevocationService.java:23-47`; `AdminUserService.java:48-83,126-137`; `DataPrivacyService.java:35-77`; `SecurityConfig.java:63` | Nền Auth/Consent/Export/Anonymize có; nhưng thiếu chuẩn hóa email (`LMS-02`), race refresh/reset (`LMS-03`), **log plaintext reset token (`GAP-02`)**, disable không revoke `refresh_tokens` (`GAP-24`), copy consent thiếu Heartbeat (`GAP-23`), Admin thường disable được Admin khác. `TODO`: `PENDING_VERIFICATION`/Email OTP, `is_root_admin`, 3 devices, 1 stream, Single-Device Exam Lock, self-delete. |
| **`M02`** | Authoring Plane (Course, LO, Bank, Quiz/Rubric, Publish) | `DONE` / `TODO` | **`PARTIAL`** | `AdminCourseService.java:51,108-113`; `QuestionBankTransferService.java:47-201`; `AdminQuizService.java:40-86`; `AdminAssignmentService.java:38-75`; `V6__brd_alignment.sql:2` | Hierarchy & CSV/JSON bank hoạt động; nhưng bypass `>=1` lesson qua `ARCHIVED` (`GAP-12`), cross-course `lessonId` (`LMS-17`), bypass `quiz.isLocked()` (`LMS-18`), FE `AssignmentsTab` lệch UTC 7h (`FE-06`), trọng số phẳng 2 nhóm (`GAP-27`). `TODO`: LO/Bloom, 4 `quiz_type`, Rubric, `weight_%=100%`, Publish 2 lớp (+ `>=2` GV). |
| **`M03`** | Media Control, HLS & AI Source Snapshot/Invalidation | `DONE` / `TODO` | **`PARTIAL`** | `AdminLessonContentService.java:105-184,199`; `HlsPlaylistService.java:25-55`; `AiTutorSourceReadService.java:40-80`; `AiTutorContentDeletionService.java:70-113`; `AiTutorContentUpdateService.java:81-141`; `AiTutorFileReplacementService.java:82-160` | HLS 600s & AI snapshot/invalidation TRUE; nhưng **không xóa S3 object quá cỡ nhánh AI-eligible** & không xóa S3 khi xóa content AI (`GAP-04`), fallback `request.fileSize()` khi S3 rỗng (`LMS-12`), MIME bypass `; charset=` (`LMS-15`). `TODO`: `.vtt` UI, Edge Signed Cookies, Watermark. |
| **`M04`** | Enrollment (2 Code Modes), Access Period & Archived | `DONE` / `BUG` / `TODO` | **`PARTIAL`** | `CourseInviteCode.java:40-44`; `EnrollmentService.java:49-93`; `Course.java:88-93`; `EnrollmentAccessService.java:40-46`; `CourseViewerPage.tsx:24,52-61,165,200-202` | `CoursePhase` & `max_uses` có; nhưng `UPCOMING`/`ENDED` bị bypass ở `/view-url` & HLS (`LMS-05`), Q&A & AI (`BUG-03`/`LMS-09`), Completion (`GAP-13`), Waitlist (`GAP-15`); `BulkEnroll` bỏ qua `maxUses` (`LMS-11`); FE banner `readOnly` sai ngữ nghĩa (`GAP-22`). `TODO`: lô CSV/QR, Extension Code, `access_period_days`/`access_expires_at`, Archived + 15h/tháng. |
| **`M05`** | Progress, Heartbeat 30s, Sequential AND & Fast-track | `DONE` / `BUG` / `TODO` | **`PARTIAL`** | `LessonAccessService.java:37-73`; `StudentCourseContentService.java:50,204-299`; `AdminLessonService.java:29-39`; `Course.java:73`; `LessonItem.tsx:219,471-496`; `LessonView.tsx:139,185`; `useVideoProgress.ts:20` | `AdminLessonService.create` không tạo `LessonCompletionRule` mặc định nên `SEQUENTIAL` mặc định không chặn video/quiz (`GAP-14`); `BUG-01`/`FE-07` (`minVideoPercentage` disabled); `BUG-02`/`FE-08` (`attemptsUsed > 0`). `TODO`: default `SEQUENTIAL`, BE tính `%` từ Heartbeat 30s (thay cơ chế client đẩy `%` bước 5% tại `useVideoProgress.ts:20` / `StudentCourseContentService.java:277-299`), doc-read, Fast-track `PRE_TEST >= 85%`. |
| **`M06`** | Exam Execution Plane (`assessment-service :8082`) | `DONE` / `TODO` | **`PARTIAL`** | `assessment/.../QuizAttemptService.java:65,87-314`; `QuizAttemptStatus.java:3-8`; `QuizzesTab.tsx:50-51`; `QuizTakingModal.tsx:11-91` | Có snapshot & 300-user k6 baseline; nhưng **0 automated tests** (`ASSESS-05`), race start/submit (`ASSESS-03/04`), khóa resume `maxAttempts=1` (`ASSESS-11`), bỏ qua deadline/lock/phase (`ASSESS-12`), snapshot thiếu points/option order (`ASSESS-13/23`), `LATE_GRACE_SECONDS=20 != 30` & thiếu `AUTO_FINALIZED` (`GAP-21`). `TODO`: 4 `quiz_type`, Remediation 24h, Socratic `<70%`, `active_exam:*`, Mass Exam 500 CCU. |
| **`M07`** | Essays, Blind Grading, Rubric, Claim 30m & Appeals | `DONE` / `BUG` / `TODO` | **`FALSE-DRIFT`** | `assessment/.../AssignmentSubmissionService.java:67-227`; `StorageConfig.java:18-43`; `TeacherGradingService.java:69-137`; `AppealService.java:48-230`; `QuizGradingService.java:51-134`; `GradebookService.java:153-173`; `PendingGradingPage.tsx:28,63,113` | Thiếu hoàn toàn `S3Client.headObject` (`BUG-05`/`ASSESS-01`), không tải được file nộp (`ASSESS-02`), deadlock upload `maxSubmissions=1` (`ASSESS-10`), **Blind Grading lộ tại 4 điểm** (`BUG-04`/`ASSESS-06`/`GAP-05`), OCC hỏng khi regrade (`ASSESS-15`), **Appeal sai `same Subject` + cho mọi `ADMIN` fallback** (`GAP-06`, `ASSESS-16`), `adjustScore` chưa chặn MCQ `MASS_EXAM` (`BUG-06`/`GAP-08`). `TODO`: Rich-text, PDF `>=50` từ, Rubric, Claim/Lock 30m trên `DS-01`, alert `>15%`. |
| **`M08`** | AI Socratic RAG, Mistake Cache & Eval P5 | `DONE` / `TODO` | **`PARTIAL`** | `ai-tutor/.../parsing.py:38-156`; `security.py:35-108,164`; `pgvector_store.py:74-99`; `chat_routes.py:35-232`; `generation.py:28-167`; `core-lms/.../AiTutorAccessPolicy.java:48-66`; `AiTutorController.java:97-98`; `AiTutorProxyService.java:58`; `AiTutorPanel.tsx:1-210` | 4-format RAG, signed `lesson_scope_sha256`, SQL `ANY(...)`, `ABSTAINED`, 3 turns, provider adapters, 0 PII là **TRUE**. Lệch: `AiTutorAccessPolicy` không chặn `ENDED` (`BUG-03`/`LMS-09`), `4000` vs `1000` chars (`GAP-10`), `AI-01..08` (timeout 60s vs 90-100s, shared CB `coreLms`), vứt bỏ token metrics (`GAP-20`), thiếu `/metrics` (`GAP-19`). `TODO`: Socratic, XML Delimiters, `.docx`/`.vtt` + `±90s`, cross-course exam lock, 20/day quota, Mistake Cache, 15–20s CB + Top-3 Fallback, SSE, Eval P5. |
| **`M09`** | Q&A, Course Announcements & Flag Issue | `DONE` / `BUG` / `TODO` | **`PARTIAL`** | `core-lms/.../CourseMessageService.java:53-187`; `AnnouncementService.java:45-82`; `frontend/.../CourseQaTab.tsx:8-115`; `AnnouncementsPanel.tsx` | Q&A & Announcement chạy được; nhưng thiếu chặn `ENDED`/`UPCOMING` & kiểm `lessonId` cùng khóa (`BUG-03`/`LMS-09`/`GAP-13`), IDOR & thiếu `headObject` attachment (`LMS-04`), FE `CourseQaTab` thiếu `readOnly` (`GAP-22`) & `FE-17`. `TODO`: Q&A mốc video, `Flag Content/Rubric Issue`. |
| **`M10`** | Certificates (Open Badges 3.0), CSAT/NPS & Analytics | `DONE` / `TODO` | **`PARTIAL`** | `core-lms/.../CourseCompletionService.java:45-117`; `FinalGradeService.java:55-91`; `CertificateService.java:34-89`; `ReportService.java:46-90`; `frontend/.../GradesPage.tsx:20` | Auto-complete & báo cáo khóa có; nhưng **`CertificateService.verify:73` lộ `studentEmail` công khai (`GAP-03`)**, `CourseCompletionService.status` (`GET`) ghi DB & bỏ qua `ENDED` (`GAP-13`), lệch công thức với `GradebookService` (`ASSESS-14`), `GradesPage:20` ẩn điểm khóa `COMPLETED` (`GAP-22`), N+1 (`LMS-21`). `TODO`: per-exam `weight_%=100%`, CSAT/NPS, Open Badges 3.0, Drop-off/Learning Gain/LO Map/FinOps. |
| **`M11`** | Center Operations (5 Built Features) | `DONE` | **`PARTIAL`** | `TuitionPaymentService.java:31-80`; `SessionService.java:58-202`; `WaitlistService.java:24-43`; `AdminCoursePrerequisiteService.java:38-84`; `AdminBulkEnrollmentService.java:40-68`; `BulkEnrollRowService.java:46-103`; `AdminWaiverService.java:62-80` | Đủ 5 tính năng vận hành (0 thanh toán online); nhưng có race `REFUND` (`LMS-06`), pool deadlock & bypass capacity ở Bulk Enroll (`LMS-07`/`11`), waitlist re-enroll sai FIFO (`LMS-10`), tăng `capacity` không promote & promote cả `ENDED` (`GAP-15`), `Waiver` cho `reason` null (`GAP-15`/`LMS-16`), `receipt.ts` bị CSP chặn (`FE-03`). |
| **`W01`** | Exam Grader & Auto-Finalizer | `TODO` | **`TRUE (TODO)`** | `worker-service/.../ScoreSyncListener.java:13-17`; `MessagingConfig.java:104-107`; `worker-service/pom.xml` | Khớp trạng thái `TODO` (`ScoreSyncListener` chỉ là stub `WK-01`, `oep.worker.score-sync` thiếu DLX `WK-07`, thiếu Redis & ShedLock `GAP-17`). `TODO`: `exam-submission-queue` (+DLQ) + idempotent grader + `T_end+30s` `AUTO_FINALIZED`. |
| **`W02`** | HLS Transcoder (`360p/720p`) | `DONE` | **`PARTIAL`** | `worker-service/.../TranscodeListener.java:43-78`; `VideoTranscoder.java:24-88` | Consumes `oep.worker.video` + FFmpeg `360p/720p`; nhưng **`TranscodeListener:62-66` nuốt exception làm vô hiệu DLQ (`GAP-16`)**, `readAllBytes()` trước `waitFor()` vô hiệu timeout (`WK-04`), nuốt `InterruptedException` & thứ tự upload S3 (`WK-08`). |
| **`W03`** | AI Document & Transcript Indexer (`AIZone`) | `DONE` / `TODO` | **`PARTIAL`** | `ai-tutor/.../index_consumer.py:19-89`; `index_worker.py:37-274`; `source_client.py:39-111`; `parsing.py:38-156` | Consumes `oep.ai-tutor.index` (+DLQ), fetch M2 snapshot, index 4 formats; nhưng crash-loop reclaim không giới hạn `attempt_count` (`AI-01`), `deactivate` bỏ qua `app.state.database_url` (`AI-05`), lệch `RETRYABLE` & JSON chunk explosion (`AI-07`), Docker MinIO presigned origin (`AI-08`). `TODO`: parser `.docx` & `.vtt`. |
| **`W04`** | Notification & Email Delivery (+ DLQ) | `DONE` / `BUG` | **`PARTIAL`** | `worker-service/.../OutboxRelay.java:50-89`; `NotificationListener.java:26-56`; `EmailSender.java:29,35-59`; `MessagingConfig.java:114-117`; `application.yml:35-47` | Outbox + `oep.worker.notification.v2` (5x+DLQ) có nền; nhưng `quiz.published` bind nhầm queue (`WK-02`), `OutboxRelay` thiếu `ReturnsCallback` & ôm 100 broker calls trong 1 TX (`WK-03`), `NotificationListener` `UnexpectedRollbackException` (`WK-05`), `EmailSender` nuốt lỗi & tắt mặc định (`BUG-05`/`WK-06`). |
| **`W05`** | Scheduled Lifecycle & Exam Ops | `DONE` / `TODO` | **`TRUE`** | `core-lms/.../RetentionScheduler.java:29-38`; `InviteCodeExpiryReminderScheduler.java:30-50`; `AiTutorIndexReconciliationScheduler.java:24-43` | 3 ShedLock schedulers tồn tại và khớp mô tả *(lưu ý `LMS-22`: `AiTutorIndexReconciliationService:30-32` giữ TX DB qua HTTP 10s; `ASSESS-24` trên 2 deadline schedulers của `assessment-service`)*. `TODO`: Pre-warming 15p (`ecs.tf`), Auto-Finalize, Access Period expiry, Dormant 24m. |
| **`DS-01`** | Primary Relational DB + ACID Outbox & AuditLog | `DONE` | **`FALSE-DRIFT`** | `core-lms/.../db/migration/V1..V6` (49 bảng = 46 active + 3 `ai_*` legacy); `RoutingDataSourceConfig.java:16-48`; `ReadWriteRoutingDataSource.java:8-11`; `assessment/application.yml:14`; `worker/application.yml:22`; 21 controllers `core-lms` | Flyway `V1–V6` & Replica routing có thật; **nhưng** (1) **21 controllers `core-lms` gọi `auditLogService.record` ngoài TX nghiệp vụ (`GAP-01`)** vi phạm `INV-17`; (2) `BroadcastService` ghi Outbox trong `readOnly=true` (`LMS-01`); (3) **`assessment-service` & `worker-service` đặt `ddl-auto: none` (`GAP-07`)** trái `INV-19`; (4) `core-model/target` còn sót migration cũ (`LMS-08`); (5) prod compose trỏ `DB_REPLICA_URL` về primary (`GAP-25`). |
| **`DS-02`** | Independent AI Vector DB (`ai-postgres`) | `DONE` / `TODO` | **`PARTIAL`** | `backend/docker-compose.yml:27-41` (`pgvector:0.8.7-pg17`, `:5435`); `ai-tutor/src/oep_ai_tutor/migrations/V1..V3`; `pgvector_store.py:74-99`; `db.py:21` | Dev compose & `V1–V3` TRUE; nhưng vắng hoàn toàn khỏi `docker-compose.prod.yml`, Terraform, CI/CD (`INFRA-01`), query bỏ qua HNSW `V2` & không có DB pool (`AI-07`), chưa lưu token columns (`GAP-20`). `TODO`: wire prod/Terraform + `V4` token & `.vtt` timestamp columns. |
| **`DS-03`** | Fast State & Cache Store (Redis 7 / ElastiCache) | `DONE` / `TODO` | **`PARTIAL`** | `api-gateway/.../TokenRevocationFilter.java:26`, `IdempotencyFilter.java`, `RateLimitConfig.java`; `core-lms/.../LoginAttemptService.java`; `assessment-service/pom.xml:101-103` | Keys Gateway & LMS hoạt động; nhưng `assessment-service` kéo Redis starter mà thiếu config/env (`GAP-17`), `worker-service` thiếu Redis starter (`GAP-17`). `TODO`: 0% triển khai 8 nhóm key MVP (`active_exam:*`, `stream:lock:*`, `archived:watch:*`, `exam:prewarm:*`, `exam:draft:*`, `ai:quota:*`, `ai:mistake:*`, `system:exam-panic`). |
| **`DS-04`** | Object & Media Storage (MinIO / AWS S3) | `DONE` / `TBD` | **`TRUE`** | `infra/aws/ec2-demo/main.tf:51-82`; `infra/aws/ecs-managed/data.tf:108-139` (4 cờ Public Access Block, `AES256`, CORS, IAM role); `backend/docker-compose.prod.yml:91` | AWS S3 Terraform đạt chuẩn private + SSE-AES256 + IAM role *(lưu ý nhỏ: `docker-compose.prod.yml:91` bind MinIO `0.0.0.0:9000` — `GAP-25`; `StorageService.presignUpload` dựa vào bucket default SSE)*. `TBD`: PA-B Cloudflare R2. |
| **`DS-05`** | Observability, Heartbeat Logs & FinOps | `DONE` / `BUG` / `TODO` | **`FALSE-DRIFT`** | `backend/monitoring/alerts.yml:1,11,14`; `oep-overview.json:33-168`; `prometheus*.yml:9`; `infra/aws/ecs-managed/ecs.tf:12`; `ai-tutor/.../app.py:19` | `SlowRequests` là `>500ms` thay vì `300ms` (`BUG-06`/`GAP-19`); Grafana Panel 6 hứa `enrollments, quiz submits, logins` nhưng backend chỉ emit `login_*` (`GAP-19`) + lỗi legend & thiếu `oep_outbox_failed` (`INFRA-05`); `ai-tutor` không có `/metrics` (`GAP-19`); AWS `ecs.tf:12` bật `TRACE_SAMPLE_RATE=0.1` nhưng thiếu `OTLP_ENDPOINT` & collector (`GAP-19`). `TODO`: AWS Observability, Heartbeat 24m purge, AI FinOps. |
| **`DS-06`** | Browser Offline Exam Store | `TODO` | **`TRUE (TODO)`** | `frontend/src/pages/student/course-viewer/QuizTakingModal.tsx:11-25,43-47,81-91` | Khớp 100% mô tả `TODO`: hiện dùng `localStorage`, `Date.now()` (`FE-16`), 0ms jitter, double-submit tại `t=0` (`ASSESS-03`). `TO-BE`: IndexedDB + 20s/5s Delta Sync + server clock + 0–10s jitter. |

---

## 3. Kiểm định Hard Invariants, State Machines & Cross-Service Contracts

### 3.1 Ma trận Kiểm định 19 Hard Invariants (`INV-01..INV-19`)

| Invariant | Kết quả | Bằng chứng & Sai lệch cụ thể (`file:line` / Mã lỗi) |
|---|---|---|
| **`INV-01`** Roles & Root Admin | **`PARTIAL / TODO`** | Đúng 3 `UserRole` (`STUDENT`, `INSTRUCTOR`, `ADMIN`). Chưa có `users.is_root_admin`, chưa có Root-only tạo/khóa `ADMIN`; `AdminUserService.updateStatus:126-137` hiện cho phép Admin thường khóa Admin khác. |
| **`INV-02`** Authoring vs Grading | **`VIOLATED`** | `core-lms` PASS (`/api/admin/**` khóa `ROLE_ADMIN`). **Vi phạm tại `assessment-service`:** `AppealService.resolve:154` cho **mọi `ADMIN`** xử lý fallback (`GAP-06`); `TeacherGradingService.requireAssignedInstructor:113-117` không kiểm `role == INSTRUCTOR` (`GAP-08`); thiếu `@EnableMethodSecurity` (`ASSESS-18`). |
| **`INV-03`** Single-Writer Split | **`PASS`** | `core-lms-service` chỉ đọc các bảng assessment (0 thao tác ghi); `assessment-service` không ghi bất kỳ bảng authoring nào. |
| **`INV-04`** Publish 2-Layer Rule | **`VIOLATED / TODO`** | Chưa triển khai L1 (`weight_%=100%`, `>=2` GV cho khóa có tự luận) & L2 (LO). Kiểm tra hiện có `>=1` lesson tại `AdminCourseService.updateStatus:108-113` bị **bypass** qua đường `DRAFT → ARCHIVED → PUBLISHED` (`GAP-12`). |
| **`INV-05`** Media Limits & Real Check | **`VIOLATED`** | `assessment-service` không có `S3Client.headObject` (`BUG-05`/`ASSESS-01`); `AdminLessonContentService.completeUpload:145-157` từ chối PDF/MD/JSON vượt cỡ nhưng **không gọi `deleteObject()`** và `:199` bỏ ngỏ giới hạn file `FILE` khác (`GAP-04`); nhánh `maximumBytes==0` fallback sang `request.fileSize()` (`LMS-12`); bypass MIME `; charset=` (`LMS-15`/`ASSESS-21`); IDOR & thiếu `headObject` cho avatar/Q&A (`LMS-04`). |
| **`INV-06`** Device & Active Stream | **`NOT IMPLEMENTED (TODO)`** | `RefreshToken.java:31-32` có cột `device_info` nhưng `AuthService.issueTokens:254-258` chưa ghi; chưa có giới hạn 3 thiết bị, `stream:lock:{userId}` 30s, hay 15h/tháng Archived. |
| **`INV-07`** Sequential AND & Fast-track | **`PARTIAL / TODO`** | Nền `LessonAccessService` + `StudentCourseContentService` tồn tại, nhưng: default vẫn là `FREE_NAVIGATION` (`Course.java:73`), `AdminLessonService.create:29-39` không tạo `LessonCompletionRule` mặc định (`GAP-14`), `BUG-01`/`FE-07` (`minVideoPercentage` disabled), `BUG-02`/`FE-08` (`attemptsUsed > 0`), chưa có BE Heartbeat 30s, doc-read check & Fast-track `PRE_TEST >= 85%`. |
| **`INV-08`** 4 Quiz Types & Remediation | **`VIOLATED / TODO`** | Chưa có `quizzes.quiz_type`, Remediation 24h + 100% video, Socratic `<70%`. Vi phạm hiện tại: `QuizGradingService.adjustScore:100-125` & `QuizAnalyticsModal.tsx:96` cho sửa điểm mọi lượt quiz không chặn MCQ `MASS_EXAM` (`BUG-06`/`GAP-08`). |
| **`INV-09`** Mass Exam Cutoff & No Loss | **`NOT IMPLEMENTED (TODO) + DRIFT`** | Chưa có Mass Exam engine (`T_start`/`T_end`, ≤15m late, `interaction_timestamp`, Redis draft, queue submit, `W01` auto-finalize). Lệch hằng số sẵn có: `QuizAttemptService.java:65` đặt `LATE_GRACE_SECONDS = 20` (chuẩn v1.4: `30s`) & `QuizAttemptStatus` thiếu `AUTO_FINALIZED` (`GAP-21`). |
| **`INV-10`** Essay Validation, Blindness & Claim Lock (`DS-01`) | **`VIOLATED / TODO`** | **Blind Grading rò rỉ tại 4 điểm** (`GradebookService.pendingGrading`, `AssignmentSubmissionService.notifyInstructors` [`ASSESS-06`]; `AppealService.toResponse`/`create`, `QuizGradingService.pendingEssays`, FE `PendingGradingPage:28,63,113` [`BUG-04`/`GAP-05`]). OCC `@Version` vô hiệu khi regrade (`ASSESS-15`). Chưa có PDF/DOCX `>=50` từ, chưa có `CLAIMED` + 4 cột Claim/Lock 30p trên `DS-01` & chặn resubmit khi `CLAIMED`. |
| **`INV-11`** Appeals | **`VIOLATED`** | Có 1x/7d cho cả 2 loại. **Vi phạm:** `AppealService.resolve:141-158` tìm GV thứ 2 theo `course_id` thay vì `same Subject`, fallback mọi `ADMIN` (`GAP-06`), thiếu cảnh báo lệch `>15%` (`GAP-06`), `originalGraderOf:189-192` trả `null` cho `QUIZ_ATTEMPT` (`ASSESS-16`), thiếu `@Version` (`ASSESS-16`), cho `newScore < 0` (`ASSESS-08`). |
| **`INV-12`** Cross-Domain Anti-Cheat Fail-Closed | **`NOT IMPLEMENTED (TODO)`** | `AiTutorAccessPolicy.java:61-64` chỉ kiểm DB `quiz_attempts` trong **cùng khóa học**; chưa dùng Redis `active_exam:{userId}` xuyên khóa, chưa mở riêng `MINI_QUIZ`, chưa fail-closed (fallback `DS-01`/503), và `AuthService.login` chưa có Single-Device Exam Lock. |
| **`INV-13`** AI Scope & Guardrails | **`PARTIAL`** | **PASS:** signed `lesson_scope_sha256`, SQL `chunk.lesson_id = ANY(%s)` (`pgvector_store.py:78`), `ABSTAINED` 0 citations (có bug `AI-04`), 3 turns/6 msgs (`chat_routes.py:97-103`), không gửi PII sang LLM. **LỆCH/TODO:** giới hạn vẫn là `4000` thay vì `1000` ký tự xuyên 4 tầng (`GAP-10`); chưa có Socratic prompt, XML Delimiters, `ephemeral_session_hash`, quota `20 req/day`. |
| **`INV-14`** Mistake Cache & Fallback | **`NOT IMPLEMENTED (TODO)`** | Chưa có Mistake Cache `(question_id, selected_option_id, prompt_version)` `<50ms` & mở cho `ARCHIVED_STATIC`; chưa có Hard Timeout 15–20s + CB + Retrieval-only Fallback (Top-3 chunks); hiện mọi lỗi LLM trả `503` trắng (`chat_routes.py:220-228`) và xung đột timeout 60s vs 90–100s (`AI-02`). |
| **`INV-15`** Exam Panic Mode | **`NOT IMPLEMENTED (TODO)`** | Chưa có key Redis `system:exam-panic` và filter shed tải ở `api-gateway` / `core-lms`. |
| **`INV-16`** Certificates & Privacy | **`PARTIAL / VIOLATED`** | Có auto-complete `>=70%`, verify URL, Export JSON, Admin Anonymize. **Vi phạm:** `CertificateService.verify:73` lộ `studentEmail` công khai (`GAP-03`), `CourseCompletionService` không chặn `ENDED` (`GAP-13`), `RegisterPage:61` thiếu consent Heartbeat (`GAP-23`). **TODO:** per-exam `weight_%=100%`, CSAT/NPS, Open Badges 3.0 JSON-LD + crypto + QR, Dormant 24m + purge Heartbeat logs. |
| **`INV-17`** ACID Audit & Outbox | **`VIOLATED`** | Outbox đúng ACID (trừ `BroadcastService` `readOnly=true` — `LMS-01`). **Vi phạm diện rộng:** **21 controllers `core-lms`** gọi `auditLogService.record(...)` ở TX riêng sau khi service đã commit (`GAP-01`); `assessment-service` thiếu metadata ngữ cảnh điểm/lý do & thiếu audit tại `completeFileUpload` (`GAP-01`). |
| **`INV-18`** No Online Payments | **`PASS`** | 100% sạch trên toàn bộ FE/BE/AI/Infra — chỉ có sổ cái học phí thu tay `tuition_payments`. |
| **`INV-19`** `core-model` & Flyway Discipline | **`VIOLATED (DRIFT)`** | `V1–V6` nguyên vẹn. **Lệch:** `assessment-service/application.yml:14` và `worker-service/application.yml:22` đang đặt **`ddl-auto: none`** (chỉ `core-lms` bật `validate` — `GAP-07`); `core-model/target/classes/db/migration/` còn sót migration cũ làm `mvn test` fail (`LMS-08`). |

### 3.2 Đối chiếu Canonical State Machines (`ARCHITECTURE_AI_CONTEXT.md` §3)

| State Machine | Trạng thái hiện tại trong mã nguồn (`core-model` & FE) | Thiếu / Lệch so với Chuẩn v1.4 |
|---|---|---|
| **`AccountStatus`** | `ACTIVE`, `DISABLED` (`AccountStatus.java:3-6`, `types/api.ts:2`) | Thiếu `PENDING_VERIFICATION`, `DORMANT` (`GAP-21` / Wave 1); `AdminUserService.updateStatus` chưa bảo vệ Root Admin & không revoke `refresh_tokens` (`GAP-24`). |
| **`EnrollmentAccessMode`** | `EnrollmentStatus.java:3-9`: `ACTIVE`, `COMPLETED`, `WITHDRAWN`, `REMOVED`, `WAITLISTED`; `CoursePhase`: `UPCOMING`, `ONGOING`, `ENDED` | Thiếu `ARCHIVED_STATIC`, thiếu `Course.access_period_days` & `Enrollment.access_expires_at` (`GAP-21` / Wave 2); `UPCOMING`/`ENDED` bị bypass tại 4 dịch vụ (`LMS-05`, `LMS-09`, `GAP-13`, `GAP-15`). |
| **`QuizAttemptStatus`** | `IN_PROGRESS`, `SUBMITTED`, `TIMED_OUT`, `GRADED` (`QuizAttemptStatus.java:3-8`) | Thiếu `AUTO_FINALIZED`, giá trị `GRADED` không được gán trong runtime `assessment-service` nhưng vẫn dùng bởi `DemoDataSeeder.java:152` (`GAP-21`); `LATE_GRACE_SECONDS=20` ≠ `30s` (`GAP-21`); FE `QuizAnalyticsModal:10` map nhầm `EXPIRED` thay vì `TIMED_OUT` (`ASSESS-22`). |
| **`SubmissionStatus`** | `AssignmentStatus.java:3-7`: `SUBMITTED`, `PENDING_REGRADE`, `GRADED` | Thiếu `CLAIMED` & 4 cột Claim/Lock `DS-01` (`claimed_by`, `claimed_at`, `claim_expires_at`, `lock_token`) (`GAP-21` / Wave 3); chưa chặn resubmit khi `CLAIMED`; `GradebookService:124` hiển thị `PENDING_REGRADE` thành `GRADED` (`ASSESS-14`). |

### 3.3 Đối chiếu Contracts, Queues, Redis Keys & Required Headers (`ARCHITECTURE_AI_CONTEXT.md` §5)

| Hạng mục Contract | Hiện trạng xác minh | Lệch / Hạng mục cần xử lý |
|---|---|---|
| **RabbitMQ Exchanges & Queues** | `oep.events` (Topic) & `oep.events.dlx` (Direct) khớp. `oep.worker.notification.v2` (+DLQ), `oep.worker.video` (+DLQ), `oep.ai-tutor.index` (+DLQ) đúng tên. | `quiz.published` bind nhầm `oep.worker.notification.v2` (`WK-02`); `oep.worker.score-sync` thiếu DLX (`WK-07`); `TranscodeListener` nuốt lỗi làm vô hiệu `video.dlq` (`GAP-16`); `EmailSender` bỏ qua retry/DLQ (`BUG-05`/`WK-06`); `exam-submission-queue` chưa tạo (`TODO` Wave 3). |
| **Core LMS ↔ AI Tutor Private HTTP** | HS256 60s assertion (`user_id`, `course_id`, `lesson_scope_sha256`), `GET /internal/v1/ai/sources/{id}`, `POST .../deactivate`, `PUT .../access` đã triển khai đúng đường dẫn. | `AI-02` xung đột timeout 60s vs 90–100s; `AI-05` `deactivate` bỏ qua `app.state.database_url`; `AI-06` 403 sai envelope; `AI-08` không dedupe `jti` & lệch origin Docker MinIO; `GAP-10` giới hạn `4000` vs `1000`. |
| **DS-01 Claim/Lock Columns** | `assignment_submissions` hiện chỉ có `version` (`@Version`). | Thiếu 4 cột `claimed_by`, `claimed_at`, `claim_expires_at`, `lock_token` và SQL atomic claim/heartbeat (`TODO` Wave 3, cần migration `V7+`). |
| **Redis Keys (`DS-03`)** | Có sẵn: `oep:revoked-after:{userId}`, `oep:login-lock:{email}`, rate-limit & 24h `oep:idem:*`. | `assessment-service` thiếu cấu hình Redis (`GAP-17`); `worker-service` thiếu Redis/ShedLock (`GAP-17`); **0/8** nhóm key MVP v1.4 (`active_exam:*`, `stream:lock:*`, `archived:watch:*`, `exam:prewarm:*`, `exam:draft:*`, `ai:quota:*`, `ai:mistake:*`, `system:exam-panic`) đã được tạo. |
| **Required Headers** | `Authorization: Bearer <RS256>` có (lỗi ở prod `HlsVideo.tsx:26` `FE-02`); `Idempotency-Key` có (lỗi `GW-02..06`, `FE-05`); W3C `traceparent` chỉ bật qua Micrometer ở Java (nhưng base `TRACE_SAMPLE_RATE=0.0`). | **`X-Correlation-Id` = 0% triển khai** ở cả FE, Gateway, Backend & AI Tutor; MDC `requestId`/`userId` ở `logback-spring.xml:20-21` luôn rỗng; `ai-tutor` không hỗ trợ `traceparent` (`GAP-11`). |

---

## 4. Các Khoảng trống Nghiệp vụ & Kiến trúc MỚI (Chưa có trong `docs/BUG_REPORT_AND_PLAN.md`)

> Danh sách dưới đây gồm **28 khoảng trống đã được khử trùng lặp hoàn toàn** (`GAP-01..GAP-28`: **9 High, 14 Medium, 5 Low**). Các mục chồng lấn giữa nhiều module đã được gộp thành một mã thống nhất kèm nhãn phạm vi nguồn (`[LMS]`, `[ASSESS]`, `[GW]`, `[WK]`, `[FE]`, `[AI]`, `[INFRA]`).

### 4.1 Mức độ HIGH (`GAP-01` .. `GAP-09`)

#### `GAP-01` `[HIGH]` `[LMS][ASSESS]` — Vi phạm ACID AuditLog ở 21 Controllers `core-lms` & thiếu ngữ cảnh Audit trong `assessment-service`
- **Vị trí:** 21 controllers trong `backend/core-lms-service/src/main/java/com/oep/corelms/controller/` (gồm `AdminUserController`, `AdminCourseController`, `AdminEnrollmentController`, `AdminWaiverController:34-35`, `AdminLessonContentController`, `SessionController`, `AdminModuleController`, v.v.); `backend/assessment-service/.../QuizGradingService.java` (`adjustScore:119`), `AppealService.java` (`resolve:174`), `AssignmentSubmissionService.java` (`completeFileUpload:129-140`).
- **Vi phạm:** `INV-17` (ACID Audit & Outbox), BRD §3.5 #5.
- **Nguyên nhân:** 21 controllers gọi `auditLogService.record(...)` (và `changeLog.record(...)`) **sau khi** method `@Transactional` của service đã commit xong, tách thành 2 transaction riêng biệt (nếu lỗi/crash ở bước 2 sẽ mất vết kiểm toán). Ngoài ra, `AdminWaiverController:34-35` không ghi `reason` vào metadata; `QuizGradingService.adjustScore:119` và `AppealService.resolve:174` chỉ ghi `{"role": role}` (thiếu `oldScore`/`newScore`/`reason`/`delta`/`rootAdminFallback`); `completeFileUpload` chưa ghi AuditLog.
- **Hướng xử lý:** Di chuyển toàn bộ `auditLogService.record(...)` và `changeLog.record(...)` vào bên trong `@Transactional` của tầng Service (`Propagation.MANDATORY` hoặc `REQUIRED`); bổ sung đầy đủ metadata chuẩn (old/new score, reason, delta, fallback flag) và audit cho `completeFileUpload`.

#### `GAP-02` `[HIGH]` `[LMS]` — Ghi plaintext token đặt lại mật khẩu ra log `INFO` ở mọi môi trường
- **Vị trí:** `backend/core-lms-service/src/main/java/com/oep/corelms/service/AuthService.java` — `forgotPassword()` (`:184-185`).
- **Vi phạm:** BRD §4.2 (Security) — mở rộng ngoài `LMS-21` (chỉ đề cập `AdminSeeder`).
- **Nguyên nhân:** Câu lệnh `log.info("Password reset requested for {}: token={} (expires in {} minutes)", ...)` chạy vô điều kiện kể cả profile `prod`, làm lộ trực tiếp token reset tài khoản trong log tập trung.
- **Hướng xử lý:** Xóa hoàn toàn `token={}` khỏi log `INFO` (chỉ cho phép log ở profile `dev`/`local` khi bật cờ tường minh, và gửi link qua `EventNotifier`/Email).

#### `GAP-03` `[HIGH]` `[LMS]` — Rò rỉ PII (`studentEmail`) công khai không cần xác thực tại API Verify Certificate
- **Vị trí:** `backend/core-lms-service/src/main/java/com/oep/corelms/service/CertificateService.java` — `verify()` (`:61-75`).
- **Vi phạm:** `INV-16`, BRD §4.3 (Luật Bảo vệ DLCN 91/2025/QH15 & NĐ 356/2025/NĐ-CP).
- **Nguyên nhân:** Endpoint công khai `GET /api/certificates/verify/{code}` (`permitAll`) trả nguyên `enrollment.getStudent().getEmail()` trong JSON response cho bất kỳ ai có mã chứng chỉ.
- **Hướng xử lý:** Loại bỏ hoặc mask email (ví dụ chỉ trả họ tên, khóa học, ngày cấp, mã chứng chỉ/chữ ký Open Badges 3.0) trên endpoint công khai.

#### `GAP-04` `[HIGH]` `[LMS][AI]` — Không xóa S3/MinIO object vượt cỡ trên nhánh AI-eligible & khi xóa content có AI Tutor; bỏ ngỏ giới hạn dung lượng `FILE`
- **Vị trí:** `backend/core-lms-service/src/main/java/com/oep/corelms/service/AdminLessonContentService.java` — `completeUpload()` (`:145-157`), `requireWithinLimit()` (`:199`); `AiTutorContentDeletionService.java` — `delete()` (`:102-112`).
- **Vi phạm:** `INV-05` (xác thực `headObject` & xóa ngay object vượt ngưỡng).
- **Nguyên nhân:** Ở nhánh `maximumBytes > 0` (PDF/MD/JSON), khi phát hiện lệch size/MIME (`:147-152`) hoặc `stored.sizeBytes() > maximumBytes` (`:153-156`), code ném `VALIDATION_FAILED` mà **không gọi `storageService.deleteObject(content.getObjectKey())`** (để lại file rác trên S3). Nhánh `requireWithinLimit:199` (`else { return; }`) không giới hạn dung lượng với `ContentType.FILE` ngoài 6 phần mở rộng định sẵn. Đồng thời `AiTutorContentDeletionService.delete` xóa bản ghi DB nhưng không xóa object S3 (bổ sung cho `LMS-12`).
- **Hướng xử lý:** Gọi `storageService.deleteObject()` trước khi throw ở `:147-156`; áp trần dung lượng mặc định (ví dụ `<= 20 MB`) cho nhánh `else` tại `:199`; dọn object S3 sau khi commit xóa content (hoặc qua outbox/after-commit hook).

#### `GAP-05` `[HIGH]` `[ASSESS][FE]` — Rò rỉ Blind Grading bổ sung ở Phúc khảo, Hàng đợi Essay Quiz & FE `PendingGradingPage`
- **Vị trí:** `backend/assessment-service/.../AppealService.java` (`toResponse:225-230`, `create:107-113`), `QuizGradingService.java` (`pendingEssays:51-58`); `frontend/src/pages/teacher/PendingGradingPage.tsx:28,63,113`, `frontend/src/types/api.ts:622-633,760-768`.
- **Vi phạm:** `INV-10`, `BUG-04` *(mở rộng ngoài `ASSESS-06` vốn chỉ ghi nhận `GradebookService.pendingGrading` & `AssignmentSubmissionService.notifyInstructors`)*.
- **Nguyên nhân:** Chỉ `TeacherGradingService.toResponse:131-137` mask danh tính; `AppealService.toResponse`, thông báo `AppealService.create`, `QuizGradingService.pendingEssays` và cả 3 hàng đợi trên `PendingGradingPage.tsx` đều trả/hiển thị thẳng `studentName` và `studentEmail`; `types/api.ts` thiếu cờ `anonymous`.
- **Hướng xử lý:** Dùng chung helper ẩn danh hóa theo `blindGrading` (cho mọi `INSTRUCTOR`) trên cả 4 điểm BE + thông báo, trả cờ `anonymous` và cập nhật UI `PendingGradingPage.tsx` hiển thị mã ẩn danh thống nhất.

#### `GAP-06` `[HIGH]` `[ASSESS]` — `AppealService.resolve` định tuyến sai `same Subject`, mở fallback cho mọi `ADMIN`, và thiếu cảnh báo lệch điểm `> 15%`
- **Vị trí:** `backend/assessment-service/src/main/java/com/oep/assessment/service/AppealService.java` — `resolve()` (`:141-158`).
- **Vi phạm:** `INV-02` (Admin thường tuyệt đối không chấm/xử lý phúc khảo — chỉ Root Admin fallback), `INV-11` (GV thứ 2 cùng `Subject`, cảnh báo lệch `> 15%`).
- **Nguyên nhân:** Code chỉ tìm GV thứ 2 trong cùng `course_id` thay vì cùng `Subject`; dòng `:154` cho phép **mọi `ADMIN`** xử lý phúc khảo fallback thay vì kiểm tra `is_root_admin == true` kèm điều kiện môn chỉ còn 1 GV duy nhất (chính người chấm đầu) + high-severity AuditLog; chưa tính `%` độ lệch điểm và chưa phát cảnh báo Admin khi `> 15%`.
- **Hướng xử lý:** Nâng cấp định tuyến theo `course.subject` (`active instructors in same Subject`), siết nhánh fallback chỉ cho `is_root_admin == true` khi không còn GV độc lập nào khác trong môn, tính delta `%` và đẩy `NotificationRequestedEvent` cảnh báo Admin nếu `> 15%`.

#### `GAP-07` `[HIGH]` `[ASSESS][WK]` — `ddl-auto: none` tại `assessment-service` và `worker-service` (lệch `INV-19`)
- **Vị trí:** `backend/assessment-service/src/main/resources/application.yml:14`, `backend/worker-service/src/main/resources/application.yml:22`.
- **Vi phạm:** `INV-19` (`ARCHITECTURE_AI_CONTEXT.md` §4 yêu cầu tất cả 4 Java services chạy Hibernate `ddl-auto: validate`).
- **Nguyên nhân:** Chỉ `core-lms-service/application.yml:14` bật `ddl-auto: validate`; hai service còn lại dùng chung `core-model` lại tắt kiểm chứng schema (`none`), khiến sai lệch cột/enum giữa `core-model` và Flyway `V7+` không bị phát hiện lúc khởi động.
- **Hướng xử lý:** Đổi `spring.jpa.hibernate.ddl-auto: validate` ở cả `assessment-service` và `worker-service`, đồng thời chạy smoke test boot schema với Testcontainers trong CI.

#### `GAP-08` `[HIGH]` `[ASSESS][FE]` — Chưa chặn sửa điểm trắc nghiệm `MASS_EXAM` (`BUG-06`) & `TeacherGradingService` thiếu kiểm tra `role == INSTRUCTOR`
- **Vị trí:** `backend/assessment-service/.../QuizGradingService.java` (`adjustScore:100-125`), `TeacherGradingService.java` (`requireAssignedInstructor:113-117`); `frontend/src/components/QuizAnalyticsModal.tsx:96`.
- **Vi phạm:** `INV-02`, `INV-08`, `BUG-06` *(thiếu trong `BUG_REPORT_AND_PLAN.md`)*.
- **Nguyên nhân:** `QuizGradingService.adjustScore` và nút chỉnh điểm trên `QuizAnalyticsModal` cho phép sửa điểm mọi lượt quiz không kiểm tra `quiz_type == MASS_EXAM` hay ràng buộc chỉ áp dụng cho câu tự luận/đính chính có lý do; `TeacherGradingService.requireAssignedInstructor` chỉ check tồn tại trong `course_instructors` mà không xác minh `role == INSTRUCTOR`.
- **Hướng xử lý:** Siết `requireAssignedInstructor` kèm kiểm tra `ROLE_INSTRUCTOR` (kết hợp `@EnableMethodSecurity` của `ASSESS-18`); chặn sửa điểm câu trắc nghiệm `MASS_EXAM` ở cả `QuizGradingService.adjustScore` và `QuizAnalyticsModal.tsx` (sau khi thêm `quiz_type` ở Wave 3, trước mắt yêu cầu lý do bắt buộc & audit đầy đủ).

#### `GAP-09` `[HIGH]` `[FE]` — Lộ raw presigned URL video qua link *"Mở trong tab mới"* (`BUG-05` phần FE)
- **Vị trí:** `frontend/src/pages/student/learn/LessonContent.tsx:86-90`, `frontend/src/pages/teacher/course-view/ContentTab.tsx:35-36`.
- **Vi phạm:** `BUG-05`, BRD §3.1 #4 *(thiếu trong `BUG_REPORT_AND_PLAN.md` `FE-01..28`)*.
- **Nguyên nhân:** Giao diện gắn trực tiếp liên kết mở presigned GET URL của tệp video gốc trong tab mới, cho phép người học tải thẳng file MP4 và bỏ qua toàn bộ kiểm soát HLS/anti-seek.
- **Hướng xử lý:** Gỡ bỏ link *"Mở trong tab mới"* đối với `contentType === 'VIDEO'` (giữ phát độc quyền qua `HlsVideo` player).

---

### 4.2 Mức độ MEDIUM (`GAP-10` .. `GAP-23`)

#### `GAP-10` `[MEDIUM]` `[FE][LMS][AI]` — Giới hạn độ dài câu hỏi AI vẫn là `4.000` ký tự xuyên 4 tầng (lệch chuẩn v1.4 `<= 1.000`)
- **Vị trí:** `frontend/src/pages/student/course-viewer/AiTutorPanel.tsx:195` (`maxLength={4000}`), `backend/core-lms-service/.../AiTutorController.java:97-98`, `ai-tutor/src/oep_ai_tutor/chat_routes.py:60,103`, `ai-tutor/openapi/m7-ai-tutor.yaml:762`.
- **Vi phạm:** `INV-13`, BRD §3.4 #3 (FinOps Guardrail `<= 1.000` ký tự/câu hỏi).
- **Nguyên nhân:** Toàn bộ chuỗi FE → Core LMS → AI Tutor → OpenAPI spec vẫn giữ ngưỡng cũ `4000` ký tự (FE cũng thiếu bộ đếm ký tự trực quan).
- **Hướng xử lý:** Hạ đồng bộ ngưỡng về `1000` ký tự tại cả 4 vị trí trên và bổ sung bộ đếm `len/1000` trên `AiTutorPanel.tsx`.

#### `GAP-11` `[MEDIUM]` `[FE][GW][ASSESS][WK][AI]` — Thiếu hoàn toàn `X-Correlation-Id`, MDC `requestId`/`userId` và propagation `traceparent` sang `ai-tutor`
- **Vị trí:** `frontend/src/lib/apiClient.ts:20-31`, `backend/api-gateway/`, `backend/assessment-service/`, `backend/worker-service/` (`logback-spring.xml:20-21` khai báo `%X{requestId}`/`%X{userId}` nhưng không có filter populate), `ai-tutor/src/oep_ai_tutor/` (chỉ dùng `X-Request-Id`).
- **Vi phạm:** `ARCHITECTURE_AI_CONTEXT.md` §5 Required Headers (`X-Correlation-Id` / `traceparent`).
- **Nguyên nhân:** Chưa có filter sinh/lan truyền `X-Correlation-Id` và chưa trích xuất `traceparent` ở FastAPI `ai-tutor`, làm đứt gãy truy vết phân tán giữa FE → Java → Python.
- **Hướng xử lý:** Gắn `X-Correlation-Id` tại `apiClient.ts`, thêm correlation/MDC filter ở Gateway và các Java services (hoặc dùng chung module `core-model`), và lan truyền `X-Correlation-Id` + `traceparent` trong `AiTutorProxyService` và `ai-tutor` middleware.

#### `GAP-12` `[MEDIUM]` `[LMS]` — Bypass kiểm tra phát hành khóa rỗng qua luồng `DRAFT → ARCHIVED → PUBLISHED`
- **Vị trí:** `backend/core-lms-service/src/main/java/com/oep/corelms/service/AdminCourseService.java` — `updateStatus()` (`:108-113`).
- **Vi phạm:** `INV-04` (Publish Validation).
- **Nguyên nhân:** Điều kiện kiểm tra `>= 1` bài học chỉ kích hoạt khi `previous == CourseLifecycleStatus.DRAFT`, nên chuyển `DRAFT → ARCHIVED → PUBLISHED` bỏ qua hoàn toàn kiểm tra.
- **Hướng xử lý:** Áp dụng Publish Validation cho **mọi** chuyển trạng thái có đích là `CourseLifecycleStatus.PUBLISHED` (bất kể trạng thái trước đó).

#### `GAP-13` `[MEDIUM]` `[LMS]` — `CourseCompletionService.status` (`GET`) ghi DB & bỏ qua `CoursePhase.ENDED`/`UPCOMING`; `Announcement`/`Message` list bỏ qua `UPCOMING`/`DISABLED`
- **Vị trí:** `backend/core-lms-service/.../CourseCompletionService.java` (`status:46`, `complete:74`), `AnnouncementService.java` (`list:45`), `CourseMessageService.java` (`list:54`).
- **Vi phạm:** BRD §3.3 D (chỉ hoàn thành & cấp chứng chỉ trong thời hạn học chủ động), `CoursePhase` enforcement, chuẩn REST an toàn cho `GET`.
- **Nguyên nhân:** `CourseCompletionService.status` là endpoint `GET` nhưng gắn `@Transactional` và tự động gọi logic ghi hoàn thành/cấp chứng chỉ; cả `status` và `complete` không kiểm `CoursePhase.ENDED`/`UPCOMING`. `AnnouncementService.list` và `CourseMessageService.list` không chặn khóa `UPCOMING`/`DRAFT`/`DISABLED` với học viên.
- **Hướng xử lý:** Tách side-effect khỏi `GET /completion` (chỉ tính/đọc `readOnly = true`), chặn hoàn thành & cấp chứng chỉ mới khi `CoursePhase != ONGOING` hoặc quá `access_expires_at`, và áp guard `PUBLISHED && != UPCOMING` cho học viên trên `AnnouncementService.list` & `CourseMessageService.list`.

#### `GAP-14` `[MEDIUM]` `[LMS]` — `AdminLessonService.create` không khởi tạo `LessonCompletionRule` mặc định, vô hiệu hóa `SEQUENTIAL`
- **Vị trí:** `backend/core-lms-service/.../AdminLessonService.java` (`create:29-39`), `StudentCourseContentService.java` (`updateLessonProgress:205`).
- **Vi phạm:** `INV-07`, BRD §3.2 #5 (Sequential Mastery AND rule).
- **Nguyên nhân:** Tạo bài học mới không tạo `LessonCompletionRule` mặc định; khi `rule == null`, `updateLessonProgress:205` cho đánh dấu hoàn thành ngay mà bỏ qua kiểm tra 80% video và 70% quiz.
- **Hướng xử lý:** Khởi tạo `LessonCompletionRule` mặc định (ví dụ `minVideoPercentage = 80`, `requireQuizPass = true` áp dụng khi bài có video/quiz tương ứng) ngay trong `AdminLessonService.create` (và áp rule mặc định tại runtime nếu khóa `SEQUENTIAL` có bài chưa có rule).

#### `GAP-15` `[MEDIUM]` `[LMS]` — Lỗi nghiệp vụ Center Ops (`M11`): Waitlist không tự thăng khi tăng `capacity` / thăng cả khóa `ENDED`; Waiver không bắt buộc `reason`
- **Vị trí:** `AdminCourseService.java` (`update:75-98`), `WaitlistService.java` (`promoteNext:24-35`), `AdminWaiverService.java` (`waive:80`).
- **Vi phạm:** BRD §3.5 #3 (FIFO Waitlist) & §3.5 #5 ("Waiver bắt buộc ghi lý do + AuditLog").
- **Nguyên nhân:** Khi Admin tăng `capacity` (hoặc đặt `null`), `AdminCourseService.update` không gọi `waitlistService` để thăng các học viên đang chờ; ngược lại `WaitlistService.promoteNext` không kiểm khóa còn `PUBLISHED && != ENDED`. Ở luồng Waiver, `reason` cho phép `null`/trống (bổ sung cho `LMS-16`).
- **Hướng xử lý:** Gọi vòng lặp `waitlistService.promoteNext(courseId)` khi mở rộng `capacity`; thêm guard `PUBLISHED && currentPhase() != ENDED` trong `promoteNext`; bắt buộc `@NotBlank @Size(max = 500)` cho `WaiveRequest.reason`.

#### `GAP-16` `[MEDIUM]` `[WK]` — `TranscodeListener` nuốt mọi `Exception`, làm vô hiệu hóa `oep.worker.video.dlq`
- **Vị trí:** `backend/worker-service/src/main/java/com/oep/worker/video/TranscodeListener.java` (`:62-66`).
- **Vi phạm:** `W02` / `ARCHITECTURE_AI_CONTEXT.md` §5 (`oep.worker.video` → `oep.worker.video.dlq`).
- **Nguyên nhân:** Khối `catch (Exception e)` chuyển video sang `FAILED` rồi return bình thường (ACK message), nên lỗi hạ tầng tạm thời (S3/DB/OOM) không được RabbitMQ retry và không bao giờ đi vào `oep.worker.video.dlq`. *(Bổ sung ngoài `WK-08`.)*
- **Hướng xử lý:** Phân loại lỗi terminal (file media hỏng → `FAILED` + ACK) vs lỗi transient (S3/network/DB/Interrupted → ném exception để retry + đẩy vào `oep.worker.video.dlq`).

#### `GAP-17` `[MEDIUM]` `[ASSESS][WK]` — Thiếu cấu hình/env Redis ở `assessment-service` & thiếu dependency Redis/ShedLock ở `worker-service`
- **Vị trí:** `backend/assessment-service/pom.xml:101-103`, `backend/assessment-service/src/main/resources/application*.yml`, `backend/docker-compose.prod.yml:123-137`, `backend/worker-service/pom.xml`.
- **Vi phạm:** `DS-03` / `INV-12` / `W01` readiness.
- **Nguyên nhân:** `assessment-service` đã khai báo `spring-boot-starter-data-redis` nhưng thiếu hoàn toàn cấu hình `spring.data.redis.*` và env `REDIS_HOST`/`REDIS_PASSWORD` trong compose/prod; `worker-service` chưa có starter Redis & ShedLock để triển khai `W01` Auto-Finalize từ `DS-03`.
- **Hướng xử lý:** Cấu hình `spring.data.redis.*` + env/Terraform cho cả `assessment-service` và `worker-service`, thêm ShedLock vào `worker-service`.

#### `GAP-18` `[MEDIUM]` `[GW]` — `api-gateway` thiếu `CircuitBreaker` trên 3 route cốt lõi (`auth-sensitive`, `upload-urls-assessment`, `upload-urls-core`)
- **Vị trí:** `backend/api-gateway/src/main/resources/application.yml` (`:44-53`, `:69-78`, `:79-88`).
- **Vi phạm:** `GW-02` Resilience4j fault isolation (ngoài `ai-tutor-send` thuộc `TODO`).
- **Nguyên nhân:** Chỉ `quiz-write`, `core-lms`, `assessment` gắn filter `CircuitBreaker`; 3 route còn lại không có CB nên downstream sập/treo sẽ chiếm dụng kết nối WebFlux không fail-fast.
- **Hướng xử lý:** Bổ sung `CircuitBreaker` riêng (hoặc gắn đúng CB tương ứng `coreLms`/`assessment`) cho 3 route trên (và CB riêng `aiTutor` cho `/api/courses/*/ai/**` cùng `AI-03`).

#### `GAP-19` `[MEDIUM]` `[AI][INFRA]` — Bất nhất Observability & OpenAPI: `alerts.yml` `>500ms` (`BUG-06`), `ai-tutor` thiếu `/metrics` & runtime OpenAPI, Grafana thiếu business counters, AWS Tracing thiếu `OTLP_ENDPOINT`
- **Vị trí:** `backend/monitoring/alerts.yml:1,11,14` (`> 0.5`); `ai-tutor/src/oep_ai_tutor/app.py:19` (`docs_url=None, openapi_url=None`, thiếu `/metrics`); `backend/monitoring/prometheus*.yml:9`; `backend/monitoring/grafana/dashboards/oep-overview.json:149,167` vs `AuthService.java:106,117`; `infra/aws/ecs-managed/ecs.tf:12`.
- **Vi phạm:** `BUG-06`, `DS-05`, BRD §4.2 (`p95 < 300ms`, OpenAPI 3.0).
- **Nguyên nhân:** (1) `SlowRequests` alert để `0.5s` thay vì `0.3s`; (2) `ai-tutor` không expose `/metrics` Prometheus và tắt runtime OpenAPI schema; (3) Panel 6 Grafana hiển thị `enrollments, quiz submits, logins` nhưng backend chỉ phát counter `login_success`/`login_failed`; (4) `ecs.tf:12` đặt `TRACE_SAMPLE_RATE="0.1"` nhưng không có `OTLP_ENDPOINT` hay collector nào trên AWS.
- **Hướng xử lý:** Siết `alerts.yml` sang `> 0.3`; expose `/metrics` (Prometheus) & toggleable OpenAPI cho `ai-tutor` và scrape trong `prometheus*.yml`; bổ sung Micrometer counters cho enrollment & quiz submit; cấu hình `OTLP_ENDPOINT` khi dựng observability AWS (hoặc đặt `0.0` cho đến khi có collector).

#### `GAP-20` `[MEDIUM]` `[AI]` — Dữ liệu Token FinOps đã được parse trong `generation.py` nhưng bị vứt bỏ hoàn toàn
- **Vị trí:** `ai-tutor/src/oep_ai_tutor/generation.py:28-32,106-107,153-154`, `ai-tutor/src/oep_ai_tutor/chat_routes.py:203-219`, `ai-tutor/src/oep_ai_tutor/migrations/V1__initial_schema.sql:17-29`.
- **Vi phạm:** `DS-02` / `M08` / BRD §3.4 #5 (FinOps Token tracking).
- **Nguyên nhân:** `GenerationResult` đã trích xuất `input_tokens`, `output_tokens`, `model`, nhưng `chat_routes.py` không lưu lại và bảng `ai_messages` chưa có các cột tương ứng.
- **Hướng xử lý:** Thêm migration `V4` trên `ai-postgres` bổ sung `input_tokens`, `output_tokens`, `model` (và `latency_ms`) vào `ai_messages` và persist ngay trong `chat_routes.py`.

#### `GAP-21` `[MEDIUM]` `[ASSESS][LMS][FE]` — Lệch hằng số `LATE_GRACE_SECONDS=20` (vs `30s`), lệch trạng thái `QuizAttemptStatus.GRADED` & thiếu enum State Machines v1.4
- **Vị trí:** `backend/assessment-service/.../QuizAttemptService.java:65` (`LATE_GRACE_SECONDS = 20`); `backend/core-model/.../QuizAttemptStatus.java:3-8`, `backend/core-lms-service/src/main/java/com/oep/corelms/config/DemoDataSeeder.java:152`, `AssignmentStatus.java:3-7`, `AccountStatus.java:3-6`, `EnrollmentStatus.java:3-9`; `frontend/src/types/api.ts:2,428,475`, `Badge.tsx:3-35`.
- **Vi phạm:** `INV-09` (Grace Window `30s`), `ARCHITECTURE_AI_CONTEXT.md` §3 Canonical State Machines.
- **Nguyên nhân:** `LATE_GRACE_SECONDS` đang là `20` (lệch 10s so với `30s` của v1.4); `QuizAttemptStatus.GRADED` không bao giờ được gán trong runtime `assessment-service` (chỉ còn được dùng bởi `DemoDataSeeder.java:152` — `a.setStatus(QuizAttemptStatus.GRADED)`), không nằm trong State Machine chuẩn v1.4; các enum v1.4 (`PENDING_VERIFICATION`, `DORMANT`, `ARCHIVED_STATIC`, `AUTO_FINALIZED`, `CLAIMED`) chưa được khai báo đồng bộ ở `core-model` và FE `types/api.ts`/`Badge.tsx`.
- **Hướng xử lý:** Chỉnh `LATE_GRACE_SECONDS = 30`; cập nhật `DemoDataSeeder.java:152` sang `SUBMITTED` trước khi gỡ/dọn `QuizAttemptStatus.GRADED` và bổ sung `AUTO_FINALIZED` cùng toàn bộ enum/badge v1.4 qua Flyway `V7+` + `types/api.ts`.

#### `GAP-22` `[MEDIUM]` `[FE]` — Lỗi hiển thị & quyền đọc-ghi FE ở khóa `COMPLETED`/`ENDED`: `GradesPage` ẩn điểm khóa đã hoàn thành; `CourseQaTab` thiếu `readOnly`; banner `readOnly` sai ngữ nghĩa
- **Vị trí:** `frontend/src/pages/student/GradesPage.tsx:20`, `frontend/src/components/CourseQaTab.tsx:8-16,101-115`, `frontend/src/pages/student/CourseViewerPage.tsx:200-202,228`, `frontend/src/pages/student/learn/LessonView.tsx:130`, `frontend/src/pages/admin/CoursesPage.tsx:55-67`, `OverviewTab.tsx:77`.
- **Vi phạm:** `BUG-03`, BRD §3.2 #3 (Archived Read-Only Mode) & §3.2 #5 (`learningMode`).
- **Nguyên nhân:** (1) `GradesPage.tsx:20` lọc `progress.filter((p) => p.status === 'ACTIVE')` làm biến mất điểm các khóa `COMPLETED`/Archived; (2) `CourseQaTab` không nhận prop `readOnly` nên vẫn hiển thị form gửi Q&A + upload đính kèm ở khóa đã kết thúc; (3) `CourseViewerPage.tsx:200-202` hardcode thông báo *"Bạn đã hoàn thành khóa học này..."* dù lý do có thể là khóa `ENDED` hoặc hết `access_expires_at`; (4) `CoursesPage.tsx` tạo khóa mới không cho chọn `learningMode` (`OverviewTab:77` mặc định `FREE_NAVIGATION`).
- **Hướng xử lý:** Cho `GradesPage` hiển thị cả `ACTIVE` và `COMPLETED`/`ARCHIVED_STATIC`; thêm prop `readOnly` vào `CourseQaTab`; phân biệt thông điệp banner theo nguyên nhân (`COMPLETED` / `ENDED` / hết `access_expires_at`); bổ sung lựa chọn `learningMode` (mặc định `SEQUENTIAL`) khi tạo khóa.

#### `GAP-23` `[MEDIUM]` `[FE]` — Thiếu chuẩn WCAG 2.1 AA cho `Modal.tsx` dùng chung & copy Explicit Consent thiếu dữ liệu Heartbeat video
- **Vị trí:** `frontend/src/components/ui/Modal.tsx:11-25`, `frontend/src/pages/RegisterPage.tsx:61`.
- **Vi phạm:** BRD §4.2 (WCAG 2.1 AA) & §4.3 #2 (Luật 91/2025 & NĐ 356/2025).
- **Nguyên nhân:** `Modal.tsx` (~15 modal kế thừa) thiếu hoàn toàn `role="dialog"`, `aria-modal="true"`, `aria-labelledby`, xử lý phím `Escape`, và focus trap; `RegisterPage.tsx:61` chưa nêu rõ việc thu thập dữ liệu hành vi xem video (Heartbeat).
- **Hướng xử lý:** Bổ sung đầy đủ ARIA + `Escape` + focus trap vào `Modal.tsx` (kèm `onKeyDown` cho `QuizTakingModal.tsx` ở Wave 3); cập nhật văn bản Explicit Consent tại `RegisterPage.tsx:61`.

---

### 4.3 Mức độ LOW (`GAP-24` .. `GAP-28`)

#### `GAP-24` `[LOW]` `[LMS]` — Vô hiệu hóa User (`AdminUserService.updateStatus`) không thu hồi `refresh_tokens` trong DB
- **Vị trí:** `backend/core-lms-service/src/main/java/com/oep/corelms/service/AdminUserService.java` (`updateStatus:133-135`).
- **Vi phạm:** Auth Session Lifecycle Hygiene.
- **Nguyên nhân:** Chỉ ghi Redis revocation key (`oep:revoked-after:{userId}`), không đánh dấu `revoked = true` trên bảng `refresh_tokens` — nếu tài khoản được bật lại trước khi refresh token cũ hết hạn, phiên cũ vẫn dùng lại được.
- **Hướng xử lý:** Gọi `refreshTokens.revokeAllForUser(userId)` trong cùng `@Transactional` khi chuyển user sang `DISABLED`.

#### `GAP-25` `[LOW]` `[INFRA]` — Lệch `docker-compose.prod.yml` (MinIO bind `0.0.0.0:9000`, `DB_REPLICA_URL` trỏ Primary) & `ci.yml` bỏ qua nhánh `feat/**`
- **Vị trí:** `backend/docker-compose.prod.yml:91,110,133`; `.github/workflows/ci.yml:5`.
- **Vi phạm:** Prod Security/HA Parity & CI coverage cho nhánh `feat/v1.4-align-and-fix`.
- **Nguyên nhân:** Prod compose mở MinIO port `9000` ra mọi interface (`0.0.0.0`) và trỏ `DB_REPLICA_URL` về chính `postgres:5432`; `ci.yml:5` chỉ chạy push trên `[dev, dev-2, "build/**", main]`.
- **Hướng xử lý:** Hạn chế bind MinIO (`127.0.0.1` hoặc internal network sau proxy/S3 thật), bổ sung profile replica/ghi chú rõ cho single-node EC2, và thêm `"feat/**"` vào trigger `ci.yml`.

#### `GAP-26` `[LOW]` `[FE]` — Thiếu client-side file validation (`.mp4<=2GB`, `.docx<=20MB`, `accept=".pdf,.docx"`) & dead code `student/course-viewer/ContentTab.tsx`
- **Vị trí:** `frontend/src/pages/admin/course-detail/LessonItem.tsx:37-47`, `frontend/src/pages/student/course-viewer/AssignmentsTab.tsx:113-136`, `frontend/src/pages/student/course-viewer/ContentTab.tsx:1-186`.
- **Vi phạm:** `INV-05`, `INV-10` (fail-fast UX) & repo hygiene.
- **Nguyên nhân:** `LessonItem` mới check PDF/MD/JSON mà chưa check `.mp4 <= 2GB` / `.docx <= 20MB`; `student/AssignmentsTab` thiếu `accept=".pdf,.docx"` và check `<= 20MB`; file `student/course-viewer/ContentTab.tsx` (186 dòng) không được import ở đâu.
- **Hướng xử lý:** Đồng bộ giới hạn size/accept ở client và xóa file dead code `student/course-viewer/ContentTab.tsx`.

#### `GAP-27` `[LOW]` `[FE]` — Lệch giao diện trọng số & ngưỡng đạt mặc định (`quizWeightPercent=50%`, `passingPercent` rỗng)
- **Vị trí:** `frontend/src/pages/admin/CoursesPage.tsx:37,194-200`, `OverviewTab.tsx:81,468-481`, `GradebookView.tsx:50`, `CourseOverviewPage.tsx:96`.
- **Vi phạm:** `INV-04`, `INV-16`.
- **Nguyên nhân:** FE đang nhập trọng số 2 nhóm phẳng (`quizWeightPercent` default `50%`) và để trống `passingPercent` (trong khi BE mặc định `70%`), cần chuyển sang mô hình per-exam `weight_%=100%` (loại `PRE_TEST`) ở Wave 2/4.
- **Hướng xử lý:** Hiển thị rõ mặc định `70%` ở Wave 0, sau đó nâng cấp sang cấu hình `weight_%` theo từng bài kiểm tra chính thức cùng BE M02/M10.

#### `GAP-28` `[LOW]` `[LMS][FE]` — Tồn dư giá trị enum `[STRETCH]` `AuthProvider.GOOGLE` & một vài chuỗi chưa bản địa hóa/raw enum trên FE
- **Vị trí:** `backend/core-model/src/main/java/com/oep/coremodel/enums/AuthProvider.java:5`; `frontend/src/pages/admin/TeachersPage.tsx:109` (`aria-label="Copy"`), `frontend/src/pages/student/course-viewer/QuizzesTab.tsx:60` (in raw `SUBMITTED`), `frontend/src/pages/admin/course-detail/QuestionBankModal.tsx:85` (in raw `SINGLE_CHOICE`).
- **Vi phạm:** `[STRETCH]` hygiene & BRD §4.2 (Tiếng Việt mặc định).
- **Hướng xử lý:** Ghi chú rõ `AuthProvider.GOOGLE` là dự phòng `[STRETCH]` (không nối OAuth flow ở MVP); bản địa hóa toàn bộ nhãn/enum hiển thị sang tiếng Việt.

---

## 5. Ánh xạ chéo `BUG-01..06` và `docs/BUG_REPORT_AND_PLAN.md` (113 Bugs)

### 5.1 Đối chiếu 6 Cụm Lỗi `BUG-01..06` (`ARCHITECTURE_AI_CONTEXT.md` §2)

| Mã `BUG-xx` | Trạng thái tại `30b01e5` | Ánh xạ trong `BUG_REPORT_AND_PLAN.md` | Phần mở rộng MỚI ghi nhận tại Mục 4 (`GAP-xx`) |
|---|---|---|---|
| **`BUG-01`** (`LessonItem.tsx` `minVideoPercentage` disabled) | **CHƯA SỬA** | `FE-07` | Kết hợp `GAP-14` (`AdminLessonService.create` không tạo rule mặc định) |
| **`BUG-02`** (`LessonView.tsx` `quizDone` check `attemptsUsed > 0`) | **CHƯA SỬA** | `FE-08` | *(Đầy đủ tại `FE-08`; cần bổ sung `maxScore`/`passed` vào `StudentQuizResponse`)* |
| **`BUG-03`** (`CourseMessageService.post`, `AiTutorAccessPolicy`, `CourseViewerPage` sidebar `VIEWS`) | **CHƯA SỬA** | `LMS-09`, `FE-09` | `GAP-13` (`CourseCompletionService`/`Announcement`/`Message.list`), `GAP-22` (`CourseQaTab` thiếu `readOnly`, banner `readOnly` & `GradesPage` ẩn `COMPLETED`) |
| **`BUG-04`** (Blind Grading trên `AppealService.toResponse`, `PendingGradingPage`) | **CHƯA SỬA** | `ASSESS-06` *(chỉ phủ `GradebookService` & `notifyInstructors`)* | **`GAP-05`** (phủ bổ sung `AppealService.toResponse`/`create`, `QuizGradingService.pendingEssays` & 2 tab còn lại trên `PendingGradingPage`) |
| **`BUG-05`** (`EmailSender`, `assessment` `headObject`, essay upload không cần text trước, bỏ link raw video) | **CHƯA SỬA** | `WK-06`, `ASSESS-01`, `ASSESS-02`, `ASSESS-09`, `ASSESS-10` | **`GAP-09`** (bỏ link raw presigned video *"Mở trong tab mới"* tại `LessonContent.tsx:86-90` & `teacher/ContentTab.tsx:35-36`) |
| **`BUG-06`** (`alerts.yml` `SlowRequests` `500ms→300ms`; chặn sửa điểm MCQ `MASS_EXAM`) | **CHƯA SỬA** | *(Chưa có trong 113 bugs)* | **`GAP-19`** (`alerts.yml:1,11,14`) & **`GAP-08`** (`QuizGradingService.adjustScore:100-125` + `QuizAnalyticsModal.tsx:96`) |

### 5.2 Xác nhận Tình trạng 113 Bugs trong `docs/BUG_REPORT_AND_PLAN.md`

Kiểm định độc lập 4 nhóm xác nhận **100% (113/113) bug trong [BUG_REPORT_AND_PLAN.md](BUG_REPORT_AND_PLAN.md) vẫn còn nguyên tại `30b01e5`**:

| Nhóm Module | Dải mã Bug | Số lượng (C/H/M/L) | Nhóm lỗi chặn cần vá ngay trong Wave 0 |
|---|---|---:|---|
| `core-lms-service` | `LMS-01`..`LMS-23` | **23** (1C/7H/13M/2L) | `LMS-01` (`BroadcastService` readOnly), `LMS-02..07` (Auth, IDOR, `UPCOMING`/HLS, Refund race, BulkEnroll pool deadlock), `LMS-08` (stale `core-model/target` migration), `LMS-09` (`BUG-03`), `LMS-12` (S3 verify) |
| `assessment-service` | `ASSESS-01`..`ASSESS-27` | **27** (5C/12H/10M/0L) | `ASSESS-01..05` (`headObject`, download file nộp, quiz start/submit race, 0 tests), `ASSESS-06..17` (Blind Grading, maxScore/negative score, `fileId`/replica, upload deadlock `maxSubmissions=1`, resume `IN_PROGRESS`, deadline/snapshot/gradebook parity, OCC regrade, appeal conflict, `CoursePhaseGuard`) |
| `api-gateway` | `GW-01`..`GW-08` | **8** (0C/3H/3M/2L) | `GW-01` (IP spoofing `X-Forwarded-For`), `GW-02..06` (`IdempotencyFilter` OOM chunked, Redis timeout/lock, replay `:`, proxy IP owner, `DataBuffer` leak) |
| `worker-service` & `core-model` | `WK-01`..`WK-08`, `CM-01`..`CM-05` | **13** (0C/4H/6M/3L) | `WK-01..06` (`ScoreSyncListener` stub, `quiz.published` binding, `OutboxRelay` ReturnsCallback & TX, `VideoTranscoder` timeout deadlock, `NotificationListener` rollback, `EmailSender` `BUG-05`), `CM-01/02` (`ApiExceptionHandler`, `QuizResult numeric(5,2)`) |
| `frontend/` | `FE-01`..`FE-28` | **28** (3C/7H/14M/4L) | `FE-01` (`hls.js` missing `node_modules`), `FE-02` (HLS Bearer prod), `FE-03` (Nginx CSP YouTube + `receipt.ts`), `FE-04..09` (401 reload, `crypto.randomUUID`, `AssignmentsTab` UTC/`lessonId`, `BUG-01/02/03`), `FE-10` (`localStorage` tokens), `FE-12` (non-HLS anti-seek & staleTime), `FE-16` (timer/double-submit), `FE-25` (0 tests/lint) |
| `ai-tutor/` | `AI-01`..`AI-08` | **8** (0C/3H/4M/1L) | `AI-01` (infinite reclaim crash-loop), `AI-02` (timeout 60s vs 90–100s), `AI-03` (shared CB `coreLms` đánh sập toàn hệ thống), `AI-04..08` (abstention regex, `database_url`, 403 envelope, HNSW/DB pool, Docker MinIO origin) |
| `infra/`, CI/CD, Scripts | `INFRA-01`..`INFRA-06` | **6** (1C/2H/3M/0L) | `INFRA-01` (`ai-tutor`/`ai-postgres` vắng khỏi prod/Terraform/CI), `INFRA-02` (`rollback.yml` `|| true`), `INFRA-03` (`backup/restore.sh` container name & SQLi), `INFRA-04` (Nginx `/actuator/` 200), `INFRA-05` (Grafana `oep-overview.json`) |

---

## 6. Kiểm tra Hàng rào Out-of-MVP & `[STRETCH]` Fence

Đối chiếu với `ARCHITECTURE_AI_CONTEXT.md` §6 và `BRD_Project8_OEP.md` §1.2, §3.4 #6, §5:

| Hạng mục bị cấm trong MVP (`DO NOT IMPLEMENT`) | Kết quả kiểm tra toàn repo | Ghi chú bằng chứng |
|---|---|---|
| **Cổng thanh toán online** (VNPay, MoMo, Stripe, PayPal) & lưu thông tin thẻ/ngân hàng | **`CLEAN (PASS)`** | 0 phụ thuộc, 0 endpoint, 0 bảng DB. Chỉ có sổ cái thu tay `tuition_payments` đúng `M11` / `INV-18`. |
| **Open Marketplace / Multi-tenant** | **`CLEAN (PASS)`** | Single-tenant LMS; 0 code marketplace/seller/commission. |
| **Chat 1-1 thời gian thực / Diễn đàn đa cấp** | **`CLEAN (PASS)`** | Chỉ có Q&A khóa/bài học phẳng (`CourseMessageService`) & `Announcement`. |
| **Webcam AI Proctoring / Safe Exam Browser (SEB)** | **`CLEAN (PASS)`** | 0 WebRTC/MediaDevices camera/SEB header checks. |
| **SCORM / xAPI / LTI** | **`CLEAN (PASS)`** | 0 parser hay endpoint SCORM/xAPI/LTI. |
| **`[STRETCH]` AI:** AI Quiz Generator, AI Viva Voce, AI Pre-Grading, Rewind Heatmap / Misconception Radar, Semantic FAQ Deflection / Verified Q&A → RAG, FSRS Spaced Repetition | **`CLEAN (PASS)`** | 0 code triển khai trong `ai-tutor/`, `backend/`, `frontend/`. |
| **`[STRETCH]` Nền tảng:** Song ngữ Tiếng Anh (`i18n`), Google OAuth login | **`CLEAN (LƯU Ý NHỎ)`** | Không có thư viện i18n hay OAuth flow. Chỉ tồn dư duy nhất enum value chưa dùng `AuthProvider.GOOGLE` tại `backend/core-model/.../AuthProvider.java:5` (`GAP-28`) — giữ nguyên trạng thái không kích hoạt. |

---

## 7. Lộ trình Triển khai Đề xuất trên Nhánh `feat/v1.4-align-and-fix`

> **Nguyên tắc kỷ luật (`INV-19` & Maintenance Rule):**
> 1. **Tuyệt đối không sửa** các Flyway migration `V1–V6`; mọi thay đổi schema tạo mới từ **`V7+`** tại `backend/core-lms-service/src/main/resources/db/migration/`.
> 2. Sau mỗi thay đổi `core-model`, luôn chạy `mvn -pl core-model -am install` và biên dịch/kiểm chứng **cả 4 Java services** với `ddl-auto: validate` (sau khi vá `GAP-07`).
> 3. Khi vá xong và xác minh từng `BUG-01..06`, xóa mục tương ứng khỏi `ARCHITECTURE_AI_CONTEXT.md` §2 trong cùng PR/commit.

### Wave 0 — Patch-First & Ổn định Nền tảng (Bắt buộc trước mọi tính năng mới)
- **Mục tiêu:** Đưa nhánh `feat/v1.4-align-and-fix` về trạng thái xanh build, sạch lỗ hổng bảo mật/mất dữ liệu, đóng trọn **`BUG-01..06`** và các lỗi **`CRITICAL`/`HIGH`** trọng yếu.
- **Phạm vi công việc:**
  1. **Build, Schema & Test Harness:** `FE-01` (`npm ci` + script `typecheck`), `LMS-08` (dọn stale migration `core-model/target`), **`GAP-07`** (bật `ddl-auto: validate` ở `assessment` & `worker`), `ASSESS-05` & `FE-25` (khởi tạo khung test Testcontainers cho `assessment-service` + Vitest/ESLint cho `frontend`), **`GAP-25`** (bật `ci.yml` cho `feat/**`).
  2. **Security, Privacy & Data Integrity P0:** `LMS-01` (`BroadcastService` bỏ `readOnly`), `LMS-02/03/04/05/06/07`, **`GAP-01`** (chuyển AuditLog vào cùng `@Transactional` service ở 21 controllers + metadata `assessment`), **`GAP-02`** (xóa plaintext reset token khỏi log), **`GAP-03`** (bỏ/mask `studentEmail` khỏi public verify cert), **`GAP-04`** (`deleteObject` cho file AI quá cỡ & xóa S3 khi xóa content), **`GAP-12/13/14/15/24`**, `GW-01..06`, **`GAP-18`**, `INFRA-02/03/04`.
  3. **Đóng trọn `BUG-01..06` + Luồng Học/Chấm/AI cốt lõi:**
     - `BUG-01` (`FE-07` + `GAP-14`), `BUG-02` (`FE-08`), `BUG-03` (`LMS-09`, `FE-09`, `GAP-22`), `BUG-04` (`ASSESS-06` + **`GAP-05`** Blind Grading 4 điểm), `BUG-05` (`WK-06` `EmailSender` 3x+DLQ ngoài TX, `ASSESS-01/02/09/10`, **`GAP-09`** gỡ link raw video), `BUG-06` (**`GAP-19`** `alerts.yml` `0.3s` + **`GAP-08`** siết `adjustScore` & `requireAssignedInstructor`).
     - Các lỗi chặn Assessment/FE/Worker/AI: `ASSESS-03/04/07/08/11..18/20..23`, `FE-02/03/04/05/06/12/16`, `WK-02..05/07/08` + **`GAP-16`**, `AI-01..06`, **`GAP-10`** (hạ `4000 → 1000` xuyên 4 tầng), **`GAP-11`** (`X-Correlation-Id`), **`GAP-17`** (wire Redis cho `assessment` & `worker`), **`GAP-21`** (`LATE_GRACE_SECONDS = 30`).
- **Exit Criteria:** `mvn clean verify` xanh 4 services (có test `assessment-service`), `tsc --noEmit` + Vitest xanh, `pytest` `ai-tutor` xanh, 0 lỗi `CRITICAL`, 6/6 `BUG-01..06` đóng.

### Wave 1 — Identity, Root Admin, Device/Stream Control & Privacy (`M01`, `M03`/`CH-02`, `W05`)
- **Migration `V8` (đã triển khai tại `V8__wave1_identity_privacy.sql` sau `V7__wave0_integrity_hardening.sql` của Wave 0, `core-model` + `core-lms` + `frontend`):**
  - `AccountStatus` thêm `PENDING_VERIFICATION`, `DORMANT`; luồng Email OTP/Link (15–30p + resend rate-limit) cho self-registered `STUDENT`; mở lại `DORMANT` qua OTP.
  - `users.is_root_admin` + guard bất khả xâm phạm (chặn xóa/disable/demote/anonymize) + Root-only tạo/khóa `ADMIN`.
  - Giới hạn **3 thiết bị** (`refresh_tokens.device_info` + evict oldest), khóa cứng **1 Active HLS Stream** (`stream:lock:{userId}` Redis Heartbeat 30s), **Single-Device Exam Lock** (`active_exam:{userId}` fail-closed + `Device Handover AuditLog`).
  - Tuân thủ Luật 91/2025 & NĐ 356/2025: cập nhật Explicit Consent Heartbeat (`GAP-23`), luồng HV tự yêu cầu khóa/xóa tài khoản, `W05` Worker Dormant 24 tháng + purge/anonymize Heartbeat logs.
  - Dynamic Watermark trên `HlsVideo.tsx` + `<track>` phụ đề `.vtt` tùy chọn (`M03`/`CH-02`).

### Wave 2 — Authoring 2.0, Hybrid Access Period, Archived Mode & Sequential Mastery (`M02`, `M04`, `M05`, `M09`)
- **Migration `V9` (nối tiếp `V7` Wave 0 & `V8` Wave 1):**
  - `M02`: LO & thang Bloom tùy chọn; `quizzes.quiz_type` (`PRE_TEST`/`POST_TEST`/`MINI_QUIZ`/`MASS_EXAM`) + per-exam `weight_%` (tổng = `100%`, loại `PRE_TEST`, thay mô hình phẳng `GAP-27`); Rubric CRUD; **Publish Validation 2 lớp** (+ `>= 2` GV cùng `Subject` cho khóa có tự luận); slot upload `.vtt/.srt`.
  - `CH-03` / `M02` (**UX Soạn giáo trình, Auto-Redirect & Đẩy tài liệu/video khóa học — Đội UI/UX & Backend Content phối hợp**):
    - **Auto-redirect sau tạo khóa & Deep-link Tab (`CoursesPage.tsx` → `CourseDetailPage.tsx`):** `createMutation.onSuccess` pre-populate cache `['courses', created.id]` và chuyển thẳng tới `/admin/courses/{id}?tab=content`; đồng bộ `TabBar` qua `useSearchParams` (`?tab=overview|content|quizzes|assignments|students|gradebook|sessions|announcements`); giữ nút mở nhanh *"Soạn giáo trình & tài liệu"* từ danh sách khóa học; thêm thanh **Authoring Progress / Publish Readiness** cho khóa `DRAFT` liên kết trực tiếp **Publish Validation 2 lớp** (`overview` → `content` → `quizzes` → `assignments` → `Phát hành`); đồng bộ trường cấu hình Wave 2 (`learningMode` mặc định `SEQUENTIAL`, `access_period_days`, LO tùy chọn) ngay lúc tạo/sửa khóa.
    - **UX Cây giáo trình, Upload tiến trình `%`, Thay file, Preview & Chuẩn hóa Video (`ModuleItem`, `LessonItem`, `AdminLessonContentService`, `VideoTranscoder`, `TranscodeListener`):** mở sẵn cây **Chương → Bài học → Tài liệu/Video** (không ẩn sau 4 bước đóng mặc định) kèm vùng kéo-thả (drag-and-drop) và sắp xếp thứ tự (`position`); đặt `accept` & client validation đủ theo `contentType`; nâng cấp `LessonItem` upload từ `fetch` sang `XMLHttpRequest` / progress event để hiện thanh tiến trình `%`, dung lượng đã tải và nút Hủy cho video `.mp4` (lên tới `2 GiB`) và tài liệu lớn; bổ sung nút **Thay file** cho nội dung đã `AVAILABLE` (kết nối `AiTutorFileReplacementService`/`AdminLessonContentService` đã có ở BE) và **Xem trước (Preview)** trực tiếp cho Admin; bật auto-poll (`refetchInterval`) cập nhật tự động trạng thái HLS (`PENDING`/`PROCESSING` → `READY`/`FAILED`); cập nhật `VideoTranscoder`/`TranscodeListener` trích `duration` qua `ffprobe` lưu vào `lesson_contents.duration_seconds` (làm chuẩn tính `%` xem video server-side ở `M05`) và bổ sung dọn prefix `hls/{contentId}/` trên S3/MinIO khi xóa content.
    - **Import hàng loạt từ Thư mục / `.zip` — Client-side Import Workbench (Hướng A, không đổi schema DB):** hỗ trợ Admin chọn trực tiếp **thư mục gốc** (`webkitdirectory` / drag folder — khuyến nghị cho khóa có nhiều video `.mp4` nặng) **hoặc** thả 1 file **`.zip`** (giải nén phía client bằng thư viện nhẹ như `fflate`, khuyến cáo `< 500 MB` tránh tràn RAM tab và loại bỏ hoàn toàn rủi ro Zip Bomb / Zip Slip trên server); tự phân tích quy ước đặt tên (`01_Chuong.../01_Bai.../file`, bỏ rác `__MACOSX`/`.DS_Store`, chặn `BLOCKED_TYPES`, tự ghép `.vtt`/`.srt` cùng tên làm phụ đề cho `.mp4`), đưa các file chưa khớp vào khay **"Tệp chưa phân loại"** để Admin kéo-thả vào đúng Chương/Bài, đổi tên/đổi thứ tự trên màn hình Preview trước khi xác nhận; bổ sung endpoint batch nhẹ `POST /api/admin/courses/{courseId}/import-structure` tạo toàn bộ khung `Module → Lesson → LessonContent (PENDING)` trong 1 transaction, kết hợp hàng đợi upload phía client giới hạn `concurrency = 2–3` (tương thích rate limit `2 req/s, burst 10` của route `upload-urls-core` ở `api-gateway` và hỗ trợ Retry từng file lỗi).
  - `M04`: Mã kích hoạt 1 lần lô **CSV/QR**, thu hồi/cấp lại, **Extension Code** (`+K` ngày); `Course.access_period_days` & `Enrollment.access_expires_at`; chế độ **`ARCHIVED_STATIC`** đầy đủ (mở Mini-quiz + Mistake Cache Hit, khóa chi phí) + rào chắn **1 phiên/1 luồng + 15h/tháng** (`archived:watch:{userId}:{yyyyMM}`).
  - `M01` / `M04` / `M11` (**Gửi email mật khẩu tạm khi Admin cấp tài khoản — Phương án A**): cập nhật `AdminUserService.createAccount(...)` (`createStudent`, `createTeacher`, `createAdmin`) và `BulkEnrollRowService.processRow(...)` (tạo mới HV khi bulk enroll + đồng bộ gán `emailVerifiedAt = now()`) gọi `EventNotifier.sendEmailDirect(...)` (`OutboxEvents.email`, `ACCOUNT_PROVISIONED`) để gửi thẳng mật khẩu tạm tới email người dùng; vẫn giữ trả `temporaryPassword` 1 lần trên modal/bảng kết quả UI Admin làm fallback khi dev tắt SMTP (`MAIL_ENABLED=false`).
  - `M05`: Đổi mặc định khóa mới sang `SEQUENTIAL`; tính `%` video server-side từ Heartbeat 30s hợp lệ; xác nhận đọc tài liệu; **Fast-track `PRE_TEST >= 85%`** (theo LO hoặc Module).
  - `M09`: Q&A gắn mốc giây video; nút GV **`Flag Content/Rubric Issue`**.

### Wave 3 — 4 Quiz Types, Mass Exam 500 CCU, `DS-06`, Essay Rubric & Claim/Lock 30p (`M06`, `M07`, `W01`, `GW-02`, `DS-06`)
- **Migration `V10` (nối tiếp `V9` Wave 2):**
  - `M06` (4 loại Quiz): khóa `max_attempts = 1` cho `PRE_TEST`/`MASS_EXAM`; ẩn đáp án/AI động + **Remediation** (`100%` video Module + 24h cooldown) cho `POST_TEST`; `MINI_QUIZ` Unlimited + gợi ý Socratic `<70%`; ghi/xóa `active_exam:{userId}` fail-closed trên `DS-03`.
  - `CH-03` / `M06` / `M07`: liên kết ngữ cảnh từ `LessonItem` (`ContentTab`) tạo nhanh Quiz / Bài tập nhảy tới `?tab=quizzes&lessonId=...` hoặc `?tab=assignments&lessonId=...` (pre-fill sẵn `lessonId` trong modal tạo để khớp `SEQUENTIAL`), đồng thời hoàn thiện UI chọn 4 loại Quiz, `T_start/T_end`, `weight_%` và trình soạn Rubric từng tiêu chí.
  - `M06` + `W01` + `DS-06` + `GW-02` (**Mass Exam 500 CCU**): `T_start`/`T_end`, vào muộn `<= 15m`, `interaction_timestamp <= T_end`, pre-warm đề trên Redis (`exam:prewarm:*`), **IndexedDB (`DS-06`) + Delta Sync 20s/5s** (`exam:draft:*`) + server clock + Client Jitter `0–10s`, Grace `30s`, `exam-submission-queue` (+DLQ) + **`W01` idempotent grader & `T_end+30s` `AUTO_FINALIZED`**, **`Exam Panic Mode`** (`system:exam-panic` ở Gateway), WCAG keyboard (`onKeyDown` + `Modal` focus trap `GAP-23`), chạy lại load test k6 mốc **500 CCU**.
  - `M07` (Essay & Appeals): Rich-text/MD editor + PDF/DOCX text-searchable `>= 50` từ / `>= 300` chữ; chấm theo Rubric; **Claim/Lock 30p atomic trên `DS-01`** (`AssignmentStatus.CLAIMED`, 4 cột `claimed_by`/`claimed_at`/`claim_expires_at`/`lock_token`, auto-extend heartbeat 5p, chặn resubmit khi `CLAIMED`); hoàn thiện `GAP-06` (Appeal 2nd GV cùng `Subject`, Root Admin fallback, cảnh báo `> 15%`).

### Wave 4 — AI Socratic RAG 2.0, Mistake Cache, Open Badges 3.0 & Analytics (`M08`, `W03`, `M10`, `DS-02`)
- **Migration `V11` (`oep`, nối tiếp `V10` Wave 3) & `V4` (`oep_ai`):**
  - `M08` + `W03` + `DS-02`: Socratic Prompt + **XML Delimiters** + `ephemeral_session_hash`; parser `.docx` & `.vtt`/`.srt` (`start_seconds`/`end_seconds`) + **One-Click Timestamp (`±90s`)** & nhảy mốc `MM:SS`; khóa AI **xuyên khóa theo `userId`** qua `active_exam:{userId}` fail-closed (mở `MINI_QUIZ`); quota **20 lượt/ngày** (`ai:quota:{userId}:{yyyyMMdd}`); **Cached Mistake Explanation** (`ai:mistake:*`, `<50ms`, mở cả `ARCHIVED_STATIC`, chặn LLM cho Archived); **Hard Timeout 15–20s + Circuit Breaker + Retrieval-only Fallback (Top-3 chunks)** + SSE streaming (TTFT `<3s`); lưu Token FinOps (`GAP-20`); xây dựng **Eval Pipeline P5**.
  - `M10`: `FinalGradeService` tính theo per-exam `weight_%=100%` (loại `PRE_TEST`); khảo sát **CSAT/NPS**; **1EdTech Open Badges 3.0** (JSON-LD + chữ ký mật mã + QR/URL công khai không lộ PII); Dashboard Drop-off theo bài, Learning Gain (`Post − Pre`), LO Map, AI FinOps; mở rộng `CourseDetailPage` qua `?tab=analytics` (Phân tích khóa học / CSAT-NPS / LO Map) và panel quản trị **Mistake Cache** theo từng khóa.

### Wave 5 — Production Infra, AWS Observability & Edge Media Decision (`INFRA-01`, `GW-01`, `DS-05`)
- Container hóa & triển khai `ai-tutor` (API + `index_consumer` + `index_worker`) + `ai-postgres` vào `ai-tutor/Dockerfile`, `docker-compose.prod.yml`, `infra/aws/{ec2-demo,ecs-managed}`, `backup/restore.sh`, `push-ecr.sh`, và `.github/workflows/{ci,deploy,rollback}.yml` (`INFRA-01`).
- Thêm **`aws_appautoscaling_scheduled_action`** (Pre-warming 15 phút trước ca thi) trong `infra/aws/ecs-managed/ecs.tf`.
- Triển khai Observability AWS (`DS-05`): Prometheus/Grafana/CloudWatch Alarms (`p95 > 300ms`, CPU/DB `> 80%`), `/metrics` `ai-tutor`, business counters, `OTLP_ENDPOINT` (`GAP-19`, `INFRA-05`).
- Chốt & triển khai quyết định **`GW-01` `[TBD]`**: **PA-A** (AWS CloudFront S3 origin + OAC + Signed Cookies RSA Key Group) hoặc **PA-B** (Hybrid Cloudflare R2 + Worker HMAC).
- **Tối ưu Upload & Transcode Video quy mô lớn (`M03`, `W02`):** nâng cấp video `> 100 MB` sang **S3 Multipart Presigned Upload** (chia part 10–25 MB, retry/resume từng phần, tránh vượt TTL `900s` của Single PUT), song song hóa upload các segment `.ts` trong `TranscodeListener` (thread pool 4–8 luồng) và giám sát dung lượng ổ tạm `/tmp` của worker container.
