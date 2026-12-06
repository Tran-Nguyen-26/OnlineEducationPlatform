# Báo cáo Tổng quan Tình trạng Bug & Kế hoạch Đề xuất Xử lý — OnlineEducationPlatform

**Ngày kiểm tra:** 2026-11-28  
**Workspace:** `/home/nhnam200512/Desktop/MyProject/OnlineEducationPlatform`  
**Nhánh / Commit kiểm tra:** `dev-2` @ `30b01e5976fa9ac4b82727a5fd8c12927c782dde` (`docs: unify BRD, SRS, and architecture v1.4`)  
**Ràng buộc thực hiện:** Chỉ đọc, kiểm thử không làm thay đổi mã nguồn (R3 — zero source modifications).

---

## 1. Tổng quan & Phạm vi Kiểm tra (Coverage Summary)

Quá trình kiểm tra bao quát toàn bộ các thành phần chính trong workspace hiện tại:

| Thành phần | Công nghệ | Phạm vi đã kiểm tra | Số lượng Test tự động hiện có |
|---|---|---|---|
| `backend/core-model` | Java 21 / Spring Data JPA | **85/85 files** (47 entities/IDs, 19 enums, 8 events, `RoutingDataSourceConfig`, `FinalGrade`, `ApiExceptionHandler`, `BaseEntity`, `PageResponse`, `MessagingConstants`) | **0 tests** |
| `backend/api-gateway` | Spring Cloud Gateway (WebFlux) | **18/18 files** (tất cả `WebFilter`/`GlobalFilter`, `RateLimitConfig`, `SecurityConfig`, `application*.yml`, 2 test files) | **2 test files (7 tests)** |
| `backend/core-lms-service` | Spring WebMVC + Flyway | **Toàn bộ 44 controllers, 62 services, 42 repositories, 10 security/auth classes, 3 schedulers, `V1`–`V6` SQL, configs, 23 test files** | **23 test files (86 tests)** (chủ yếu AI Tutor + migrations; 0 tests cho Enrollment/Finance/Auth/Waitlist/Broadcast/Schedulers) |
| `backend/assessment-service` | Spring WebMVC | **67/67 files** (6 controllers, 10 services, 17 repositories, 21 DTOs, 3 configs, 2 schedulers, security, exception handler, yml) | **0 tests** (`src/test` không tồn tại) |
| `backend/worker-service` | Spring WebMVC + RabbitMQ + FFmpeg | **23/23 files** (`OutboxRelay`, `NotificationListener`, `EmailSender`, `ScoreSyncListener`, `TranscodeListener`, `VideoTranscoder`, repos, configs, 3 test files) | **3 test files (4 tests)** |
| `frontend/` | React 19 + TypeScript 5.9 + Vite 8 + Nginx | **109/109 files trong `src/`** (tổng **120** tracked files trong `frontend/`: 36 routed `*Page.tsx`, 3 layouts, `auth/`, `lib/`, `types/api.ts`, 24 shared/UI components, toàn bộ subcomponents, `nginx.conf.template`, `Dockerfile`, `vite.config.ts`) | **0 unit/E2E tests, 0 linter scripts** |
| `ai-tutor/` | Python 3.11+ / FastAPI / pgvector / pika | **Toàn bộ `src/oep_ai_tutor/` (21 modules nghiệp vụ / 23 `.py` gồm `__init__.py`), `src/oep_ai_tutor/migrations/V1–V3`, `openapi/`, `scripts/`, 14 test files** | **14 test files (103 tests: 69 unit + 34 integration)** |
| `infra/`, `.github/workflows/`, Ops | Terraform, Docker Compose, GitHub Actions, Prometheus/Grafana, k6 | **`infra/aws/{ec2-demo,ecs-managed}`, `backend/docker-compose*.yml`, `backend/Dockerfile`, `backend/scripts/*`, `backend/monitoring/*`, `backend/loadtest/*`, `.github/workflows/*`, `openspec/`, `terraform/`** | N/A |

---

## 2. Kết quả Chạy thử Build / Test / Validation Thực tế

Mọi lệnh kiểm tra đều thực thi ở chế độ không sửa đổi mã nguồn (các phép thử cần tạo `.venv`/`.terraform` được chạy trên bản sao tạm trong `/tmp` hoặc scratch ngoài repo và dọn dẹp sau khi chạy; `git status --short` trước và sau không thay đổi).

| Thành phần | Lệnh thực thi | Kết quả quan sát | Ghi chú / Lỗi thực tế |
|---|---|---|---|
| **Git Baseline** | `git status --short` & `git log -n 5 --oneline` | Tracked files sạch (`0` modified); `6` untracked sẵn có (`.agents/`, `frontend/.openapi-mock-combined.yaml`, `frontend/coverage/`, `graphify-out/`, `openspec/`, `terraform/`) | Không có bất kỳ thay đổi nào do quá trình audit tạo ra |
| **Backend (incremental)** | `cd backend && mvn -B -ntp test` | **FAILED (exit 1)** — `api-gateway`: 7/7 pass; `core-lms-service`: `86 run, 0 fail, 1 error` (`MigrationsTest`); `assessment-service` & `worker-service`: skipped | `MigrationsTest` lỗi `FlywayException: Found more than one migration with version 1` do `core-model/target/classes/db/migration/V1__init_users_schema.sql` cũ còn sót xung đột với `V1__baseline.sql` |
| **Backend (ignore fail)** | `cd backend && mvn -B -ntp test -fn` | `assessment-service`: `No tests to run`; `worker-service`: `4 run, 0 fail, 1 skipped` | `VideoTranscoderTest` bị skip do môi trường thiếu `ffmpeg` (`which ffmpeg` không có) |
| **Backend (clean verify)** | `cd backend && mvn -B -ntp clean verify` | **PASS (exit 0)** — `core-model`: 0 tests; `api-gateway`: 7/7 pass; `core-lms-service`: 86/86 pass (Testcontainers Postgres 16.14 V1–V6); `assessment-service`: 0 tests; `worker-service`: 4 run, 3 pass, 1 skipped | Xác nhận build sạch & migration V1–V6 pass khi có Docker, nhưng `assessment-service` hoàn toàn không có test |
| **Frontend TypeScript** | `cd frontend && ./node_modules/.bin/tsc --noEmit` | **FAILED (exit 2)** — 5 lỗi TS tại `src/pages/student/learn/HlsVideo.tsx:2,25,32` (`TS2307: Cannot find module 'hls.js'`, 4x `TS7006`) | `package.json:16` & `package-lock.json:1376` khai báo `hls.js@^1.5.17` nhưng `frontend/node_modules/hls.js` chưa được sync (`node_modules` cũ từ Oct 26) |
| **AI Tutor (isolated)** | `uv sync --locked && uv run --locked pytest -v` (trên bản sao tạm) | **PASS (exit 0)** — `69 passed, 34 skipped, 1 warning in 1.38s` | 34 integration tests bị skip do thiếu `AI_TUTOR_TEST_DATABASE_URL` / `AI_TUTOR_TEST_RABBITMQ_URL`; workspace chưa có `.venv` |
| **Terraform** | `terraform -chdir=infra/aws/{ec2-demo,ecs-managed} fmt -check -recursive -diff` & `init -backend=false && validate` (bản sao tạm) | **PASS (exit 0)** — `Success! The configuration is valid.` | Cả `ec2-demo` và `ecs-managed` đều hợp lệ về mặt cú pháp HCL |
| **Docker Compose** | `docker compose -f backend/docker-compose.yml config -q`, `docker-compose.prod.yml`, `prod+aws+demo` | **PASS (exit 0)** | Hợp lệ schema Compose; `prod` cảnh báo biến env rỗng (`DB_NAME`, `PUBLIC_ORIGIN`, `STORAGE_PUBLIC_ORIGIN`) nếu dùng `.env.example` |

---

## 3. Thống kê Tổng hợp Bug Phát hiện được

Tổng số bug đã xác minh (sau khi loại trừ trùng lặp liên-module): **113 bug** (10 Critical, 38 High, 53 Medium, 12 Low).

| Nhóm thành phần | Critical | High | Medium | Low | Tổng |
|---|---:|---:|---:|---:|---:|
| 1. `core-lms-service` (`LMS-01`..`LMS-23`) | 1 | 7 | 13 | 2 | **23** |
| 2. `assessment-service` (`ASSESS-01`..`ASSESS-27`) | 5 | 12 | 10 | 0 | **27** |
| 3. `api-gateway` (`GW-01`..`GW-08`) | 0 | 3 | 3 | 2 | **8** |
| 4. `worker-service` & `core-model` (`WK-01`..`WK-08`, `CM-01`..`CM-05`) | 0 | 4 | 6 | 3 | **13** |
| 5. `frontend/` & FE–BE Contracts (`FE-01`..`FE-28`) | 3 | 7 | 14 | 4 | **28** |
| 6. `ai-tutor/` (`AI-01`..`AI-08`) | 0 | 3 | 4 | 1 | **8** |
| 7. `infra/`, CI/CD, Scripts, Repo Hygiene (`INFRA-01`..`INFRA-06`) | 1 | 2 | 3 | 0 | **6** |
| **Tổng cộng** | **10** | **38** | **53** | **12** | **113** |

*(Lưu ý: Các bug liên kết hai đầu FE–BE hoặc Gateway–AI Tutor như thiếu download file bài nộp `ASSESS-02`, khóa upload `maxSubmissions=1` `ASSESS-10`, khóa tiếp tục `IN_PROGRESS` `ASSESS-11`, hay timeout 60s Nginx–CloudFront–Gateway `AI-02` được gán một mã chính duy nhất và tham chiếu chéo để tránh đếm trùng.)*

---

## 4. Chi tiết Bug Phát hiện được & Kế hoạch Đề xuất Xử lý

### 4.1 `backend/core-lms-service` (23 Bugs: 1 Critical, 7 High, 13 Medium, 2 Low)

#### LMS-01 — `BroadcastService.broadcast` ghi `outbox_events` trong `@Transactional(readOnly = true)` khi Read/Write Routing bật
- **Mức độ:** CRITICAL | **Phân loại:** Transactional / Data Loss / Read-Write Routing
- **Vị trí:**
  - `backend/core-lms-service/src/main/java/com/oep/corelms/service/BroadcastService.java` — `broadcast(BroadcastRequest)` (dòng 28–42)
  - `backend/core-lms-service/src/main/java/com/oep/corelms/service/EventNotifier.java` — `publish(NotificationRequestedEvent)` (dòng 29–32)
  - `backend/core-lms-service/src/main/resources/application.yml` (`oep.datasource.routing-enabled: true`, dòng 48)
  - `backend/core-model/src/main/java/com/oep/coremodel/datasource/ReadWriteRoutingDataSource.java` (dòng 8–11)
- **Nguyên nhân & Luồng tái hiện:**
  1. `AdminBroadcastController.broadcast` gọi `BroadcastService.broadcast`, vốn được gắn `@Transactional(readOnly = true)` (dòng 28).
  2. Trong vòng lặp gửi cho từng người nhận (dòng 38), method gọi `eventNotifier.publish(...)` (dùng `Propagation.REQUIRED`), thực thi `em.persist(OutboxEvents.notification(...))`.
  3. Do `oep.datasource.routing-enabled: true`, `ReadWriteRoutingDataSource` điều hướng connection sang `DbRole.REPLICA` và đặt transaction ở chế độ read-only (`FlushMode.MANUAL` / `connection.setReadOnly(true)`).
  4. **Hệ quả:** Hibernate không flush `outbox_events` (làm mất 100% thông báo broadcast dù API trả về `{"recipients": N}` và ghi audit log) hoặc PostgreSQL ném lỗi `cannot execute INSERT in a read-only transaction`.
- **Kế hoạch đề xuất xử lý:**
  - Đổi `@Transactional(readOnly = true)` thành `@Transactional` tại `BroadcastService.java:28`.
  - Bổ sung integration test gọi `POST /api/admin/broadcast` và xác nhận số dòng ghi vào `outbox_events`.

#### LMS-02 — Không chuẩn hóa chữ hoa/thường và khoảng trắng Email nhất quán trong Auth & Quản trị tài khoản
- **Mức độ:** HIGH | **Phân loại:** Authentication / Identity Consistency
- **Vị trí:**
  - `backend/core-lms-service/src/main/java/com/oep/corelms/service/AuthService.java` — `register()` (dòng 58–65), `login()` (dòng 91–101), `forgotPassword()` (dòng 180–187)
  - `backend/core-lms-service/src/main/java/com/oep/corelms/service/AdminUserService.java` — `createAccount()` (dòng 52–59)
  - `backend/core-lms-service/src/main/java/com/oep/corelms/config/AdminSeeder.java` — `run()` (dòng 52–53)
  - `backend/core-lms-service/src/main/java/com/oep/corelms/repository/UserRepository.java` — `findByEmail()` (dòng 19)
- **Nguyên nhân & Luồng tái hiện:**
  1. `AuthService.register` và `AdminUserService.createAccount` lưu nguyên văn `email` không `.trim().toLowerCase(Locale.ROOT)`.
  2. `AuthService.login` chuẩn hóa `email = request.email().trim().toLowerCase()` tại dòng 92 cho `LoginAttemptService` (Redis lockout), nhưng dòng 98 lại truy vấn DB bằng `users.findByEmail(request.email())` chưa chuẩn hóa.
  3. **Hệ quả:** User tạo với `"User@School.edu"` không thể đăng nhập bằng `"user@school.edu"` (`401`); hai tài khoản trùng chữ khác hoa/thường có thể cùng tồn tại do `UNIQUE (email)` trên PostgreSQL phân biệt hoa/thường; khóa tài khoản brute-force trên email viết hoa bỏ qua `audit.recordIndependent("ACCOUNT_LOCKED")`.
- **Kế hoạch đề xuất xử lý:**
  - Chuẩn hóa `email.trim().toLowerCase(Locale.ROOT)` tại `AuthService` (`register`, `login`, `forgotPassword`), `AdminUserService.createAccount`, `AdminSeeder.run`.
  - Dùng `findByEmailIgnoreCase` hoặc thêm Flyway migration tạo `UNIQUE INDEX uq_users_email_lower ON users (lower(email))` (sau bước kiểm tra/dedupe dữ liệu cũ nếu có).

#### LMS-03 — Race condition khi xoay vòng `RefreshToken` và `PasswordResetToken`
- **Mức độ:** HIGH | **Phân loại:** Security / Concurrency
- **Vị trí:**
  - `backend/core-lms-service/src/main/java/com/oep/corelms/service/AuthService.java` — `refresh()` (dòng 126–145), `resetPassword()` (dòng 214–236)
  - `backend/core-lms-service/src/main/java/com/oep/corelms/repository/RefreshTokenRepository.java` — `findByTokenHash()` (dòng 11)
  - `backend/core-lms-service/src/main/java/com/oep/corelms/repository/PasswordResetTokenRepository.java` — `findByTokenHash()` (dòng 10)
- **Nguyên nhân & Luồng tái hiện:**
  1. Cả `RefreshToken` và `PasswordResetToken` đều không có `@Version` và đọc qua `findByTokenHash` không khóa dòng (`READ COMMITTED`).
  2. Hai request `POST /api/auth/refresh` (ví dụ 2 tab hoặc 2 API call song song khi access token vừa hết hạn) cùng gửi 1 refresh token đều đọc `isRevoked == false` và cùng phát hành cặp token mới. Tương tự cho 2 request `reset-password` song song.
- **Kế hoạch đề xuất xử lý:**
  - Dùng `@Lock(LockModeType.PESSIMISTIC_WRITE)` (`findByTokenHashForUpdate`) hoặc câu `UPDATE ... SET revoked = true WHERE token_hash = :hash AND revoked = false` kiểm tra `affectedRows == 1` trong `refresh()` và `resetPassword()`.

#### LMS-04 — Lỗ hổng IDOR & Thiếu kiểm tra S3 `headObject`/Size/MIME tại Avatar và Đính kèm Tin nhắn
- **Mức độ:** HIGH | **Phân loại:** Security / IDOR & Validation
- **Vị trí:**
  - `backend/core-lms-service/src/main/java/com/oep/corelms/controller/ProfileController.java` (dòng 45–53), `ProfileService.java` — `requestAvatarUpload()` (dòng 77–86), `confirmAvatar()` (dòng 88–97)
  - `backend/core-lms-service/src/main/java/com/oep/corelms/controller/CourseMessageController.java` (dòng 45–57), `CourseMessageService.java` — `requestAttachmentUpload()` (dòng 142–159), `confirmAttachment()` (dòng 161–179)
- **Nguyên nhân & Luồng tái hiện:**
  1. `ProfileService.confirmAvatar` chỉ kiểm tra `!objectKey.startsWith("avatars/")`. User B có thể gửi `avatars/<uuid-của-User-A>/...` để gắn ảnh của User A vào hồ sơ mình và lấy presigned GET URL đọc file đó.
  2. `CourseMessageService.confirmAttachment` chỉ kiểm tra `!objectKey.startsWith("message-attachments/")`, bỏ qua `storageService.inspectObject(objectKey)`, bỏ qua kiểm tra `fileSize` (`>0 && <=10MB`), `BLOCKED_EXT`, MIME, và không lock `Message` (cho phép race vượt giới hạn 3 file/tin nhắn).
- **Kế hoạch đề xuất xử lý:**
  - Định dạng key theo chủ sở hữu: `avatars/{userId}/{uuid}/{safeName}` và `message-attachments/{courseId}/{messageId}/{uuid}/{safeName}` và kiểm tra đúng prefix trong `confirm*`.
  - Gọi `storageService.inspectObject(objectKey)` để xác thực object tồn tại và lấy kích thước thật; thêm `@Valid` + validate size/MIME/extension; lock `Message` bằng `findByIdForUpdate`.

#### LMS-05 — Bypass trạng thái `CoursePhase.UPCOMING` & `CourseLifecycleStatus` tại `/view-url` và HLS Playlists
- **Mức độ:** HIGH | **Phân loại:** Authorization / State Enforcement
- **Vị trí:**
  - `backend/core-lms-service/src/main/java/com/oep/corelms/service/StudentCourseContentService.java` — `getOutline()` (dòng 77–81) vs `authorizeContent()` (dòng 139–155)
  - `backend/core-lms-service/src/main/java/com/oep/corelms/controller/HlsController.java` — `master()` (dòng 28–33), `variant()` (dòng 35–40)
- **Nguyên nhân & Luồng tái hiện:**
  1. `getOutline()` chặn `CoursePhase.UPCOMING` bằng `COURSE_NOT_OPEN`.
  2. `authorizeContent` (dùng bởi `GET /api/lesson-contents/{id}/view-url`, `/hls/master.m3u8`, `/hls/{variant}.m3u8`) chỉ kiểm tra `requireReadableEnrollment` và `requireUnlocked`, không kiểm tra `course.currentPhase() == CoursePhase.UPCOMING` hay `course.getLifecycleStatus()` (`DRAFT`/`DISABLED`).
  3. Sinh viên đã ghi danh có thể gọi thẳng API `/view-url` hoặc HLS playlist trước ngày mở khóa hoặc khi khóa học bị `DISABLED`.
- **Kế hoạch đề xuất xử lý:**
  - Trong `authorizeContent()`, với caller không phải `ADMIN`/giảng viên phụ trách, chặn `CoursePhase.UPCOMING` (`COURSE_NOT_OPEN`) và chặn `CourseLifecycleStatus.DRAFT`/`DISABLED`.

#### LMS-06 — Race condition kiểm tra số dư `REFUND` trong `TuitionPaymentService.record`
- **Mức độ:** HIGH | **Phân loại:** Concurrency / Financial Integrity
- **Vị trí:**
  - `backend/core-lms-service/src/main/java/com/oep/corelms/service/TuitionPaymentService.java` — `totalPaid()` (dòng 31–36), `record()` (dòng 49–64)
- **Nguyên nhân & Luồng tái hiện:**
  - `record()` load `Enrollment` bằng `enrollments.findById(enrollmentId)` (dòng 51, không khóa dòng), rồi kiểm tra `request.amount().compareTo(totalPaid(enrollmentId)) > 0`. Hai request `REFUND` toàn phần chạy đồng thời đều qua được kiểm tra, đẩy tổng đã đóng thực tế xuống số âm.
- **Kế hoạch đề xuất xử lý:**
  - Thêm `findByIdForUpdate(UUID)` (`@Lock(LockModeType.PESSIMISTIC_WRITE)`) trên `EnrollmentRepository` và sử dụng ở `TuitionPaymentService.record()`.

#### LMS-07 — `AdminBulkEnrollmentService` giữ transaction `readOnly` qua `REQUIRES_NEW` (nguy cơ deadlock pool) & `BulkEnrollRowService` thiếu khóa `Course` (bypass capacity)
- **Mức độ:** HIGH | **Phân loại:** Concurrency / Connection Pool Starvation & Capacity
- **Vị trí:**
  - `backend/core-lms-service/src/main/java/com/oep/corelms/service/AdminBulkEnrollmentService.java` — `bulkEnroll()` (dòng 40–68)
  - `backend/core-lms-service/src/main/java/com/oep/corelms/dto/admin/BulkEnrollRequest.java` (dòng 9)
  - `backend/core-lms-service/src/main/java/com/oep/corelms/service/BulkEnrollRowService.java` — `processRow()` (dòng 46–103, đặc biệt dòng 48, 88–98)
- **Nguyên nhân & Luồng tái hiện:**
  1. `AdminBulkEnrollmentService.bulkEnroll` gắn `@Transactional(readOnly = true)` (giữ 1 connection REPLICA mở suốt vòng lặp) trong khi gọi `BulkEnrollRowService.processRow` (`Propagation.REQUIRES_NEW`, mượn thêm connection PRIMARY thứ 2). Khi nhiều request chạy song song bằng kích thước Hikari pool -> deadlock cạn connection.
  2. `BulkEnrollRequest.emails` không có giới hạn `@Size(max = ...)`.
  3. `BulkEnrollRowService.processRow` dùng `courses.getReferenceById(courseId)` (dòng 48) thay vì `courses.findByIdForUpdate(courseId)`, nên có thể vượt `course.capacity` khi chạy song song với self-enroll hoặc waitlist promotion.
- **Kế hoạch đề xuất xử lý:**
  - Bỏ `@Transactional(readOnly = true)` khỏi `AdminBulkEnrollmentService.bulkEnroll`; thêm `@Size(max = 500)` cho `BulkEnrollRequest.emails`.
  - Dùng `courses.findByIdForUpdate(courseId)` trong `BulkEnrollRowService.processRow`.

#### LMS-08 — `mvn test` (non-clean) fail `MigrationsTest` do file migration cũ trong `core-model/target` + thiếu coverage test nghiệp vụ cốt lõi
- **Mức độ:** HIGH | **Phân loại:** Build / Test Infrastructure & Coverage Gap
- **Vị trí:**
  - `backend/core-lms-service/src/test/java/com/oep/corelms/db/MigrationsTest.java` (dòng 26–30)
  - `backend/core-model/target/classes/db/migration/` (chứa `V1__init_users_schema.sql`, `V2__...`, `V3__...`, `V6__...`, `explain_index_benchmark.sql` sót từ build cũ dù `core-model/src/main/resources` đã bị xóa)
  - `backend/core-lms-service/src/test/` (61/86 test là `AiTutor*` trên 17 files; 25/86 test ngoài AI Tutor gồm `StrongPasswordTest`, `HlsPlaylistServiceTest`, `LessonAccessServiceTest`, `QuestionBankTransferServiceTest`, `StudentCourseOutlineLessonAccessTest`, `MigrationsTest`; **0 test** cho Enrollment, BulkEnroll, InviteCode, Prerequisites, Finance/Refund, Waivers, Broadcast, Waitlist, Auth, Schedulers)
- **Kết quả chạy thực tế:**
  - `cd backend && mvn -B -ntp test` -> Exit `1`: `Found more than one migration with version 1 (core-lms-service/.../V1__baseline.sql vs core-model/.../V1__init_users_schema.sql)`.
  - `cd backend && mvn -B -ntp clean verify` -> Exit `0` (`api-gateway`: 7/7, `core-lms-service`: 86/86, `worker-service`: 3 pass / 1 skip, `assessment-service`: 0).
- **Kế hoạch đề xuất xử lý:**
  - Đổi `MigrationsTest` sang đọc rõ location hoặc cấu hình `maven-clean-plugin` / xóa stale resource khi `src/main/resources` trống, đồng thời viết bộ test Testcontainers cho các luồng nghiệp vụ trọng yếu ngoài AI Tutor.

#### LMS-09 — `CoursePhase.ENDED` không bị chặn khi ghi ở `CourseMessageService` & `AiTutorAccessPolicy`; thiếu kiểm tra `lessonId` cùng khóa học
- **Mức độ:** MEDIUM | **Phân loại:** Authorization / Business Logic (`STATUS.md` §6.1)
- **Vị trí:** `CourseMessageService.java` (`list:53-63`, `post:65-88`, `requireAccess:112-123`), `AiTutorAccessPolicy.java` (`requireCourseAccess:48-66`)
- **Nguyên nhân & Luồng tái hiện:** Học viên khóa học đã kết thúc (`ENDED`) vẫn có thể đăng tin nhắn, upload file đính kèm, và chat AI Tutor; đồng thời gửi `lessonId` thuộc khóa B trong API `/courses/{courseA}/messages` vẫn lưu thành công.
- **Kế hoạch đề xuất xử lý:** Xác thực `lesson.getModule().getCourse().getId().equals(courseId)` khi `lessonId != null`; chặn `UPCOMING` với học viên và chặn `ENDED` ở các thao tác ghi (`CourseMessageService`, `AiTutorAccessPolicy`).

#### LMS-10 — Tái ghi danh sau `WITHDRAWN`/`REMOVED` giữ nguyên `enrolledAt` cũ, phá vỡ thứ tự FIFO của Waitlist
- **Mức độ:** MEDIUM | **Phân loại:** State Transition / Fairness
- **Vị trí:** `EnrollmentService.java` (`enroll:84-91`), `BulkEnrollRowService.java` (`processRow:91-98`), `WaitlistService.java` (`promoteNext:33`)
- **Nguyên nhân & Luồng tái hiện:** Khi tái kích hoạt bản ghi `Enrollment` cũ có trạng thái `WITHDRAWN`/`REMOVED`, code xóa `withdrawnAt`/`removedAt` nhưng không cập nhật `e.setEnrolledAt(Instant.now())`. Khi khóa đầy và chuyển sang `WAITLISTED`, học viên đó giữ `enrolledAt` cũ nên được `promoteNext` ưu tiên trước người đã chờ lâu hơn.
- **Kế hoạch đề xuất xử lý:** Đặt lại `e.setEnrolledAt(Instant.now())` và `e.setCompletedAt(null)` khi tái kích hoạt enrollment cũ ở cả `EnrollmentService` và `BulkEnrollRowService`.

#### LMS-11 — `BulkEnrollRowService` bỏ qua `inviteCode.maxUses`/`usedCount` và crash `StringIndexOutOfBoundsException` khi email thiếu `@`
- **Mức độ:** MEDIUM | **Phân loại:** Business Logic / Validation
- **Vị trí:** `BulkEnrollRowService.java` (`processRow:49, 77, 91-98`), `BulkEnrollRequest.java:9`
- **Nguyên nhân & Luồng tái hiện:** `BulkEnrollRequest` không kiểm tra `@Email` trên phần tử; dòng 77 gọi `email.substring(0, email.indexOf('@'))` gây `StringIndexOutOfBoundsException` nếu thiếu `@`. Ngoài ra `processRow` gắn `inviteCode` nhưng không kiểm tra `maxUses` và không tăng `usedCount`.
- **Kế hoạch đề xuất xử lý:** Validate định dạng email rõ ràng từng dòng (`@Email` hoặc regex), bảo vệ `indexOf('@') > 0`, và thống nhất xử lý `usedCount`/`maxUses` cho `inviteCode`.

#### LMS-12 — `AdminLessonContentService.completeUpload`/`delete`/`retranscode` thiếu xác thực S3, dọn S3 & sai version log
- **Mức độ:** MEDIUM | **Phân loại:** Storage Integrity / Versioning / Audit
- **Vị trí:**
  - `AdminLessonContentService.java` (`delete:105-110`, `completeUpload:135-173`, `retranscode:176-184`)
  - `AdminLessonContentController.java` (`completeUpload:95-103`), `AdminAiTutorController.java` (`reconcile:31-34`)
- **Nguyên nhân & Luồng tái hiện:**
  1. Khi `maximumBytes == 0` (`VIDEO`/`SLIDE`/`DOCUMENT`/`FILE`), nếu object chưa upload lên MinIO (`objectSize` trả `null`), `completeUpload` fallback sang `request.fileSize()` và đánh dấu `AVAILABLE` (thậm chí trigger transcode cho S3 object chưa từng upload / không tồn tại dù `CompleteUploadRequest` đòi `@Positive fileSize`).
  2. `retranscode` không kiểm tra `uploadStatus == AVAILABLE`.
  3. `delete` không gọi `storageService.deleteObject` khi `aiTutorDeletion == null`.
  4. Khi `ai-tutor.enabled=false`, `AdminLessonContentController.completeUpload` gọi `changeLog.record(..., "FILE_REPLACED")` ở ngay lần upload đầu tiên (tăng `versionNumber` từ 1 lên 2), và cả `completeUpload` lẫn `AdminAiTutorController.reconcile` thiếu `auditLogService.record`.
- **Kế hoạch đề xuất xử lý:** Bắt buộc `storageService.inspectObject` cho mọi content dạng file; kiểm tra `AVAILABLE` trong `retranscode`; xóa object S3 khi xóa content; dùng `recordCurrentVersion` cho lần upload đầu và bổ sung `auditLogService.record`.

#### LMS-13 — Xóa `Lesson` hoặc `LessonContent` gây lỗi HTTP 500 FK Constraint Violation
- **Mức độ:** MEDIUM | **Phân loại:** Data Integrity / Error Handling
- **Vị trí:** `AdminLessonService.java` (`delete:56-63`), `AdminLessonContentService.java` (`delete:105-110`), `AiTutorContentDeletionService.java` (`delete:102-112`), `V1__baseline.sql` (`1143..1498`)
- **Nguyên nhân & Luồng tái hiện:** `AdminLessonService.delete` chỉ kiểm tra `lessonContents.countByLesson_Id > 0`, bỏ qua các FK không có `ON DELETE CASCADE` từ `lesson_completion_rules`, `lesson_progress`, `lesson_notes`, `quizzes`, `assignments`, `messages` (và `lesson_progress.last_content_id` trỏ tới `lesson_contents`). Gọi DELETE khi có bất kỳ bản ghi liên kết nào ném `DataIntegrityViolationException` (500/409 sai ngữ nghĩa).
- **Kế hoạch đề xuất xử lý:** Kiểm tra và từ chối xóa bằng `BusinessException` rõ ràng nếu đã có tiến độ/quiz/assignment/Q&A tham chiếu, hoặc dọn dẹp/set NULL các bảng phụ thuộc hợp lệ trong cùng transaction.

#### LMS-14 — `NullPointerException` (HTTP 500) khi JSON gửi giá trị `null` tường minh tới `LessonNoteController` & `StudentContentController`
- **Mức độ:** MEDIUM | **Phân loại:** Null-Safety / Input Validation
- **Vị trí:** `LessonNoteController.java` (`save:48-52`), `StudentContentController.java` (`videoProgress:38-41`)
- **Nguyên nhân & Luồng tái hiện:** `Map.getOrDefault(key, defaultVal)` trong Java trả về `null` nếu key tồn tại với giá trị `null`. Gửi `{"content": null}` hoặc `{"percent": null}` gây `NullPointerException` (HTTP 500).
- **Kế hoạch đề xuất xử lý:** Thay `Map<String, ...>` bằng typed DTO record có Bean Validation (`@NotNull`, `@Min`, `@Max`, `@Size`).

#### LMS-15 — `StorageService.presignUpload` (core-lms) bị bypass kiểm tra MIME khi có tham số `; charset=...`
- **Mức độ:** MEDIUM | **Phân loại:** Security / File Upload
- **Vị trí:** `backend/core-lms-service/src/main/java/com/oep/corelms/service/StorageService.java` (`presignUpload:47-52`)
- **Nguyên nhân & Luồng tái hiện:** `BLOCKED_TYPES.contains(ct)` so sánh chính xác chuỗi sau `.toLowerCase().trim()`; gửi `"text/html; charset=utf-8"` với tên file không đuôi `.html` vượt qua bộ lọc.
- **Kế hoạch đề xuất xử lý:** Tách lấy phần base MIME (`contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT)`) trước khi đối chiếu `BLOCKED_TYPES` (hoặc chuyển sang allowlist).

#### LMS-16 — `AdminWaiverService.waive` ném HTTP 500 NPE / `InvalidDataAccessApiUsageException` khi thiếu `targetType`/`targetId`
- **Mức độ:** MEDIUM | **Phân loại:** Input Validation / 500 Error
- **Vị trí:** `AdminWaiverController.java` (`WaiveRequest:20`, `waive:31`), `AdminWaiverService.java` (`waive:62-72`)
- **Nguyên nhân & Luồng tái hiện:** `WaiveRequest` không có `@NotBlank`/`@NotNull` và controller thiếu `@Valid`. `targetType = null` làm `switch (targetType)` ném `NullPointerException` (500); `targetId = null` làm `findById(null)` ném `InvalidDataAccessApiUsageException` (500).
- **Kế hoạch đề xuất xử lý:** Thêm `@Valid` ở `AdminWaiverController.waive` và `@NotBlank`, `@NotNull`, `@Size(max = 500)` trên `WaiveRequest`.

#### LMS-17 — Cho phép gán chéo `lessonId` thuộc khóa học khác trong `AdminAssignmentService` & `AdminQuizService`
- **Mức độ:** MEDIUM | **Phân loại:** Authorization / Data Integrity
- **Vị trí:** `AdminAssignmentService.java` (`create:38`, `update:54`, `resolveLesson:71-75`), `AdminQuizService.java` (`create:40`, `update:65`, `resolveLesson:93-97`)
- **Nguyên nhân & Luồng tái hiện:** `resolveLesson(lessonId)` chỉ kiểm tra `lessons.findById(lessonId)` mà không xác minh `lesson.getModule().getCourse().getId().equals(courseId)`.
- **Kế hoạch đề xuất xử lý:** Truyền `courseId` vào `resolveLesson(courseId, lessonId)` và từ chối bằng `VALIDATION_FAILED` nếu lesson không thuộc course đó.

#### LMS-18 — Bypass trạng thái khóa quiz (`quiz.isLocked()`) khi xóa & lỗ hổng validate câu hỏi trắc nghiệm
- **Mức độ:** MEDIUM | **Phân loại:** State Enforcement / Validation
- **Vị trí:** `AdminQuizQuestionService.java` (`removeQuestion:85-91`, `validate:174-186`), `AdminQuizService.java` (`delete:83-86`), `AddQuestionRequest.java` (`16`)
- **Nguyên nhân & Luồng tái hiện:** `removeQuestion` và `AdminQuizService.delete` không kiểm tra `quiz.isLocked()`; `AddQuestionRequest.options` thiếu `@Valid` (làm vô hiệu `@NotBlank` trên `OptionInput`); `validate()` không chặn `SINGLE_CHOICE`/`TRUE_FALSE` có >1 đáp án đúng hoặc chỉ 1 lựa chọn.
- **Kế hoạch đề xuất xử lý:** Chặn `removeQuestion` & `delete` khi `quiz.isLocked()`; thêm `@Valid` trên `AddQuestionRequest.options`; đồng bộ rule với `QuestionBankTransferService.problemWith`.

#### LMS-19 — Lỗ hổng CSV Formula Injection trong `AdminEnrollmentService.exportCsv` & thiếu `\t`/`\r` trong `QuestionBankTransferService`
- **Mức độ:** MEDIUM | **Phân loại:** Security / Export Injection
- **Vị trí:** `AdminEnrollmentService.java` (`csvField:54-57`, `exportCsv:39-52`), `QuestionBankTransferService.java` (`csv:175`)
- **Nguyên nhân & Luồng tái hiện:** `AdminEnrollmentService.csvField` không chèn `'` trước các ký tự `=`, `+`, `-`, `@`, `\t`, `\r` (trong khi `fullName` do người dùng tự đặt); `QuestionBankTransferService.csv` thiếu `\t`, `\r`.
- **Kế hoạch đề xuất xử lý:** Chuẩn hóa hàm sanitize CSV dùng chung cho mọi export backend (chèn `'` nếu ký tự đầu là `=`, `+`, `-`, `@`, `\t`, `\r`).

#### LMS-20 — `AdminOpsController.replay` auto-ack message DLQ trước khi `rabbit.send`, có nguy cơ mất dữ liệu
- **Mức độ:** MEDIUM | **Phân loại:** Reliability / Messaging
- **Vị trí:** `AdminOpsController.java` (`replay:62-74`)
- **Nguyên nhân & Luồng tái hiện:** `rabbit.receive(QUEUE_NOTIFICATION_DLQ, 200)` tiêu thụ và ack ngay khỏi broker trước khi `rabbit.send` thực thi; nếu gửi lại lỗi hoặc service crash giữa chừng, message bị mất vĩnh viễn. Ngoài ra tham số `max` chưa bị giới hạn biên trên/dưới.
- **Kế hoạch đề xuất xử lý:** Dùng channel `basicGet(..., false)` kết hợp manual `basicAck` sau publisher confirm (hoặc `basicNack(requeue=true)` khi lỗi) và validate `1 <= max <= 1000`.

#### LMS-21 — `AdminSeeder` ghi plaintext password ra log (kể cả `prod`) & N+1 / full-table `findAll()` ở nhiều service đọc
- **Mức độ:** MEDIUM | **Phân loại:** Security Logging & Performance/Scalability
- **Vị trí:**
  - `AdminSeeder.java` (`70-71`)
  - `FinanceService.java` (`58-85, 102-104`), `ReportService.java` (`46-76`), `AdminEnrollmentService.java` (`96-104`)
  - `TeacherCourseService.java` (`77-90, 96-118`), `StudentCourseContentService.java` (`107-119, 159-180`), `NotificationService.java` (`23-27, 44-54`), `CourseMessageService.java` (`125-133`), `CourseOverviewService.java` (`52-64`)
- **Nguyên nhân & Luồng tái hiện:** `AdminSeeder` log `seedPassword` rõ ràng ở mọi profile; các service danh sách/báo cáo/roster/thông báo gọi `findAll()` không phân trang hoặc query `UserProfile`, `LessonContent`, `LessonCompletionRule`, `LessonProgress`, `MessageAttachment` trong vòng lặp N+1 (thậm chí gọi `userProfiles.findById` 2 lần cho cùng 1 user).
- **Kế hoạch đề xuất xử lý:** Tắt log mật khẩu tại `prod` (hoặc không log mật khẩu ở bất kỳ môi trường nào ngoài hướng dẫn dev); dùng batch `findAllById`/`IN` queries, aggregate SQL/JPQL projections, bulk `@Modifying UPDATE` cho `markAllRead()`, và phân trang `NotificationService.list()`.

#### LMS-22 — Các lỗi edge-case về Transaction, State & Concurrency phụ (`AiTutorIndexReconciliationService`, `updateLessonProgress`, `HlsPlaylistService`, `AdminCoursePrerequisiteService`)
- **Mức độ:** LOW | **Phân loại:** Reliability / Edge Cases
- **Vị trí:**
  - `AiTutorIndexReconciliationService.java` (`reconcile:30-32`) — giữ `@Transactional` DB connection qua HTTP call 10s tới M7.
  - `StudentCourseContentService.java` (`updateLessonProgress:204-211`) — cho phép hạ trạng thái bài đã `COMPLETED` xuống `IN_PROGRESS`/`NOT_STARTED`.
  - `HlsPlaylistService.java` (`master:31`) — `line.substring(0, line.indexOf('/'))` không check `slash > 0`.
  - `AdminCoursePrerequisiteService.java` (`add:38-59`) — hai request `add(A, B)` và `add(B, A)` đồng thời tạo chu trình vòng.
- **Kế hoạch đề xuất xử lý:** Dùng `TransactionTemplate` cho phần DB trong `reconcile`; chặn downgrade từ `COMPLETED`; kiểm tra `slash <= 0` ở `HlsPlaylistService.master`; lock cặp course theo thứ tự UUID tăng dần trong `AdminCoursePrerequisiteService.add`.

#### LMS-23 — Bảng legacy `public.ai_*` không sử dụng còn tồn tại trong `V1__baseline.sql`
- **Mức độ:** LOW | **Phân loại:** Database Schema Hygiene
- **Vị trí:** `backend/core-lms-service/src/main/resources/db/migration/V1__baseline.sql` (dòng 8, 18, 32: `ai_conversations`, `ai_document_chunks`, `ai_messages`)
- **Nguyên nhân & Luồng tái hiện:** AI Tutor lưu toàn bộ dữ liệu trong schema `ai_tutor.*` trên DB `ai-postgres` riêng (`ai-tutor/migrations/V1__initial_schema.sql`), nhưng 3 bảng `public.ai_*` vẫn tồn tại trong baseline của `core-lms-service` và vẫn có FK không cascade tới `lessons`/`lesson_contents`.
- **Kế hoạch đề xuất xử lý:** Tạo Flyway migration (V7+) dọn bỏ 3 bảng legacy nếu không còn code tham chiếu để tránh nhầm lẫn schema và lỗi FK khi xóa lesson.

---

### 4.2 `backend/assessment-service` (27 Bugs: 5 Critical, 12 High, 10 Medium)

#### ASSESS-01 — Thiếu `S3Client.headObject` xác thực upload & tin tưởng `fileSize` do client gửi
- **Mức độ:** CRITICAL | **Phân loại:** File Upload Security & Integrity
- **Vị trí:** `backend/assessment-service/src/main/java/com/oep/assessment/config/StorageConfig.java:18-43`, `service/StorageService.java:16-52`, `service/AssignmentSubmissionService.java:112-149`, `dto/RequestFileUploadRequest.java:5`
- **Nguyên nhân & Luồng tái hiện:** `StorageConfig` chỉ tạo bean `S3Presigner`, không có `S3Client` để kiểm tra `headObject`. `RequestFileUploadRequest` cho phép `fileSize == null`, và `completeFileUpload` không kiểm tra object thực trên S3 mà tin tuyệt đối `request.fileSize()` (<= 20 MB), cho phép đánh dấu `AVAILABLE` cho file chưa từng upload hoặc upload file khổng lồ rồi khai báo `fileSize = 100`.
- **Kế hoạch đề xuất xử lý:** Thêm `S3Client` + `inspectObject(objectKey)` vào `StorageConfig`/`StorageService`; bắt buộc `file.getUploadStatus() == PENDING`, kiểm tra `actualSize` từ `headObject` (`0 < actualSize <= 20MB`), lưu `actualSize` vào DB và bắt buộc `@NotNull @Positive` trên `RequestFileUploadRequest.fileSize`.

#### ASSESS-02 — Giảng viên và học viên không thể xem/tải file bài tập đã nộp (Thiếu `presignView` & endpoint download)
- **Mức độ:** CRITICAL | **Phân loại:** Missing Functionality / FE–BE Contract
- **Vị trí:** `backend/assessment-service/src/main/java/com/oep/assessment/service/StorageService.java:16-53`, `controller/TeacherGradingController.java:22-41`, `controller/AssignmentSubmissionController.java:23-56`, `dto/SubmissionFileResponse.java:8`, `frontend/src/pages/teacher/course-view/GradingTab.tsx:57-65`, `frontend/src/pages/student/course-viewer/AssignmentsTab.tsx:95-101`
- **Nguyên nhân & Luồng tái hiện:** `StorageService` chỉ có `presignUpload`, không có `presignView`; `SubmissionFileResponse` không trả URL và không có endpoint `/view-url` nào cho `SubmissionFile`. Giao diện `GradingTab` chỉ hiện tên file dạng text tĩnh không bấm được.
- **Kế hoạch đề xuất xử lý:** Bổ sung `presignView(objectKey)` vào `StorageService`, thêm endpoint `GET /api/submission-files/{fileId}/view-url` (phân quyền cho giảng viên khóa học, admin, hoặc chủ sở hữu bài nộp khi `AVAILABLE`), và gắn nút xem/tải trên `GradingTab.tsx` + `AssignmentsTab.tsx`.

#### ASSESS-03 — Race condition khi nộp bài quiz đồng thời (`QuizAttemptService.submitAttempt`)
- **Mức độ:** CRITICAL | **Phân loại:** Concurrency / Quiz Lifecycle
- **Vị trí:** `QuizAttemptService.java` (`submitAttempt:120-213`), `QuizAttempt.java:23-52`, `ApiExceptionHandler.java:46-49`, `frontend/src/pages/student/course-viewer/QuizTakingModal.tsx:85-89,152`, `frontend/src/lib/apiClient.ts:23-25`
- **Nguyên nhân & Luồng tái hiện:** `QuizAttempt` không có `@Version` và `submitAttempt` không dùng `PESSIMISTIC_WRITE`. Ở frontend, đồng hồ hết giờ (`QuizTakingModal.tsx:88`) gọi `submitRef.current()` mà không check `submitMutation.isPending`, trong khi `apiClient.ts` tạo `Idempotency-Key` khác nhau cho mỗi lần gọi. Nếu bấm nộp ngay lúc hết giờ (hoặc mở 2 tab), cả 2 request đều đọc `IN_PROGRESS` và cùng insert `QuizAnswer`, va chạm `uq_quiz_answers_attempt_id_question_id` và trả 409 với thông báo FK sai nghĩa.
- **Kế hoạch đề xuất xử lý:** Thêm `findByIdForUpdate` (`@Lock(LockModeType.PESSIMISTIC_WRITE)`) trên `QuizAttemptRepository` cho `submitAttempt` (và `gradeEssay`/`adjustScore`); chặn gọi trùng trên `QuizTakingModal.tsx` khi `submitMutation.isPending`.

#### ASSESS-04 — Race condition khi bắt đầu lượt làm quiz (`QuizAttemptService.startAttempt`)
- **Mức độ:** CRITICAL | **Phân loại:** Concurrency / Quiz Lifecycle
- **Vị trí:** `QuizAttemptService.java` (`startAttempt:87-118`), `V1__baseline.sql:988`
- **Nguyên nhân & Luồng tái hiện:** `startAttempt` truy vấn danh sách attempt mà không lock dòng `Enrollment`. Hai request `POST /api/quizzes/{quizId}/attempts` song song cùng tính `attemptNumber = 1` và va chạm unique index `uq_quiz_attempts_quiz_id_enrollment_id_attempt_number`, gây lỗi 409 giả FK.
- **Kế hoạch đề xuất xử lý:** Lock `Enrollment` bằng `PESSIMISTIC_WRITE` trước khi kiểm tra `inProgress` / `maxAttempts`, và thêm partial unique index `WHERE status = 'IN_PROGRESS'` trên `(quiz_id, enrollment_id)`.

#### ASSESS-05 — Hoàn toàn không có Automated Tests trong `backend/assessment-service`
- **Mức độ:** CRITICAL | **Phân loại:** Test Coverage Gap
- **Vị trí:** `backend/assessment-service/src/test` (không tồn tại)
- **Kết quả kiểm tra:** `mvn -B -ntp test -fn` báo `No tests to run` cho toàn bộ 6 controllers, 10 services, 17 repositories, 2 schedulers, `StorageService`, `SecurityConfig`.
- **Kế hoạch đề xuất xử lý:** Tạo bộ unit + integration test (`@SpringBootTest` + Testcontainers) bao phủ concurrency start/submit quiz, upload/headObject/blind grading, gradebook vs `FinalGradeService`, appeal state machine, và phân quyền IDOR.

#### ASSESS-06 — Lộ danh tính học viên trong chế độ Chấm ẩn danh (Blind Grading Leakage)
- **Mức độ:** HIGH | **Phân loại:** Privacy / Authorization
- **Vị trí:** `GradebookService.java` (`pendingGrading:153-173`), `AssignmentSubmissionService.java` (`notifyInstructors:216-227`), `frontend/src/pages/teacher/PendingGradingPage.tsx:112-119`
- **Nguyên nhân & Luồng tái hiện:** `TeacherGradingService` ẩn tên/email khi `blindGrading=true`, nhưng `GradebookService.pendingGrading` trả nguyên `studentName` và `studentEmail` kèm `submissionId` và `submittedAt` trên `PendingGradingPage`. Đồng thời `notifyInstructors` ghi tên thật học viên vào thông báo `ASSIGNMENT_SUBMITTED`.
- **Kế hoạch đề xuất xử lý:** Áp dụng mask danh tính ẩn danh tại `GradebookService.pendingGrading` (khi `a.isBlindGrading() && !"ADMIN".equals(role)`) và bỏ tên học viên khỏi thông báo `ASSIGNMENT_SUBMITTED` khi `blindGrading=true`.

#### ASSESS-07 — `TeacherGradingService.grade` cho phép chấm điểm vượt `maxScore`
- **Mức độ:** HIGH | **Phân loại:** Data Integrity
- **Vị trí:** `TeacherGradingService.java` (`grade:69-97`), `GradeSubmissionRequest.java:9`
- **Nguyên nhân & Luồng tái hiện:** Chỉ kiểm tra `@PositiveOrZero`, không so sánh `request.score()` với `assignment.getMaxScore()`, cho phép nhập điểm `500` trên thang `10` (5000%).
- **Kế hoạch đề xuất xử lý:** Từ chối bằng `BusinessException(VALIDATION_FAILED)` nếu `request.score().compareTo(assignment.getMaxScore()) > 0`.

#### ASSESS-08 — `AppealController.resolve` thiếu `@Valid` và cho phép `newScore` âm
- **Mức độ:** HIGH | **Phân loại:** Validation / Data Integrity
- **Vị trí:** `AppealController.java:40`, `AppealDtos.java:16` (`ResolveRequest`), `AppealService.java` (`applyNewScore:194-223`)
- **Nguyên nhân & Luồng tái hiện:** `resolve` thiếu `@Valid`, `ResolveRequest.newScore` không có `@DecimalMin("0.00")`, và `applyNewScore` chỉ kiểm tra `newScore > max` mà không kiểm tra `< 0`.
- **Kế hoạch đề xuất xử lý:** Thêm `@Valid` ở `AppealController.resolve`, `@DecimalMin("0.00")` ở `ResolveRequest.newScore`, và kiểm tra `newScore.signum() < 0` trong `AppealService.applyNewScore`.

#### ASSESS-09 — `UploadUrlResponse` thiếu `fileId` + `GET /my-submission` định tuyến sang Read Replica gây kẹt trạng thái `PENDING`
- **Mức độ:** HIGH | **Phân loại:** FE–BE Contract / Replica Staleness
- **Vị trí:** `UploadUrlResponse.java:3`, `AssignmentSubmissionService.java:60,115-127`, `ReadWriteRoutingDataSource.java:8-11`, `frontend/src/pages/student/course-viewer/AssignmentsTab.tsx:52-63`
- **Nguyên nhân & Luồng tái hiện:** `requestFileUploadUrl` không trả `fileId`, buộc frontend gọi `GET /my-submission` (`@Transactional(readOnly = true)` -> `REPLICA`) để tìm `fileId` theo `fileName`. Khi có replica lag, bản ghi mới chưa kịp đồng bộ nên bước `complete-upload` bị bỏ qua (hoặc chọn nhầm file nếu trùng tên).
- **Kế hoạch đề xuất xử lý:** Trả `UUID fileId` ngay trong `UploadUrlResponse` và cập nhật `AssignmentsTab.tsx` dùng thẳng `data.fileId` để gọi `complete-upload`.

#### ASSESS-10 — Deadlock quy trình nộp file bài tập khi `maxSubmissions = 1` & Endpoint upload bỏ qua toàn bộ kiểm tra bảo vệ
- **Mức độ:** HIGH | **Phân loại:** Business Logic / FE–BE Contract
- **Vị trí:** `AssignmentSubmissionService.java:67-140,177-182`, `frontend/src/pages/student/course-viewer/AssignmentsTab.tsx:42-47,111-136`, `frontend/src/pages/admin/course-detail/AssignmentsTab.tsx:40`
- **Nguyên nhân & Luồng tái hiện:**
  1. **Khóa upload ở UI:** `AssignmentsTab.tsx:122` chỉ hiện input chọn file khi đã có `mySubmissionQuery.data`. Nhưng ngay sau khi bấm tạo bài nộp ở bài tập mặc định `maxSubmissions = 1`, `submissionCount` lên `1` -> `canSubmit` thành `false` -> giao diện ẩn toàn bộ khung upload file trước khi học viên kịp đính kèm file!
  2. **Lỗ hổng BE:** Ngược lại, `requestFileUploadUrl` và `completeFileUpload` không kiểm tra `CoursePhaseGuard.requireOpen`, `EnrollmentStatus.ACTIVE`, `deadline`/`allowLateSubmission`, hay `submission.status` (`GRADED`).
- **Kế hoạch đề xuất xử lý:** Cho phép học viên chọn file trước khi bấm nộp (hoặc tạo `DRAFT` trước khi finalize) và upload tuần tự cùng flow nộp bài; đồng thời bổ sung đầy đủ kiểm tra phase/enrollment/deadline/status ở `requestFileUploadUrl` và `completeFileUpload`.

#### ASSESS-11 — Học viên bị khóa không thể tiếp tục lượt quiz `IN_PROGRESS` khi `maxAttempts = 1`
- **Mức độ:** HIGH | **Phân loại:** FE–BE Contract / Quiz Lifecycle
- **Vị trí:** `QuizAttemptService.java` (`startAttempt:103-105`, `toResponse:304-314`), `frontend/src/pages/student/course-viewer/QuizzesTab.tsx:50-51`
- **Nguyên nhân & Luồng tái hiện:** `startAttempt` cho phép resume attempt `IN_PROGRESS`, nhưng `toResponse` (`GET /api/quizzes`) tính `canAttempt` bằng `used < maxAttempts` (`1 < 1 = false`) mà không tính trường hợp đang có `IN_PROGRESS`. `QuizzesTab` khóa nút làm bài thành `"Hết lượt"` nếu user đóng modal giữa chừng hoặc F5.
- **Kế hoạch đề xuất xử lý:** Cập nhật `QuizAttemptService.toResponse` để `canAttempt = true` khi có `IN_PROGRESS` (kèm course mở & chưa locked), và hiển thị `"Tiếp tục làm"` ở `QuizzesTab.tsx`.

#### ASSESS-12 — `QuizAttemptService.submitAttempt` bỏ qua deadline/lock/course phase/enrollment status & `startAttempt` resume vô hạn bài quá hạn
- **Mức độ:** HIGH | **Phân loại:** Quiz Time-Limit & Deadline Enforcement
- **Vị trí:** `QuizAttemptService.java:87-108,121-130,141-142`, `GradebookService.java:108-115`
- **Nguyên nhân & Luồng tái hiện:** `submitAttempt` không kiểm tra `deadline`, `isLocked`, `CoursePhaseGuard`, hay `EnrollmentStatus.ACTIVE`. Học viên có thể mở attempt trước hạn rồi nộp sau nhiều ngày; ngược lại các attempt `IN_PROGRESS` bị bỏ dở không bao giờ tự chốt `TIMED_OUT`.
- **Kế hoạch đề xuất xử lý:** Xác thực enrollment/lock/phase/deadline (có grace period) trong `submitAttempt`, và tự động chốt `TIMED_OUT` (0 điểm) khi `startAttempt` gặp attempt đã quá hạn thời gian hoặc có scheduler quét quá hạn.

#### ASSESS-13 — `recomputeScore()` tính sai thang điểm khi pool thay đổi & lệch hiển thị trong `AttemptResultResponse`
- **Mức độ:** HIGH | **Phân loại:** Quiz Scoring Integrity
- **Vị trí:** `QuizAttemptService.java` (`questionsFor:216-228`, `recomputeScore:249-260`), `QuizGradingService.java:70-75`, `frontend/src/pages/student/course-viewer/QuizTakingModal.tsx:120,137`
- **Nguyên nhân & Luồng tái hiện:** Khi xóa câu hỏi khỏi `quiz_questions`, `earned` vẫn cộng điểm câu cũ trong khi `drawnMax` giảm -> nhân hệ số `poolMax / drawnMax` đẩy điểm vượt trần hoặc tràn `numeric(5,2)`. Khi thêm câu vào quiz thường (`randomQuestionCount == null`), lần chấm essay sau đó làm `drawn.size() < pool.size()`, tự động nhân khống điểm bài cũ. Ngoài ra `AttemptResultResponse` trả `score` đã scale còn `questionResults[].awardedScore` không scale, và `gradeEssay` fallback `BigDecimal.ONE` nếu câu bị xóa.
- **Kế hoạch đề xuất xử lý:** Lưu snapshot đầy đủ (`questionId`, `points`, `poolMax`, `isRandom`) vào `QuizAttempt.snapshotPayload` lúc bắt đầu làm bài để lịch sử bất biến với thay đổi đề sau này.

#### ASSESS-14 — `GradebookService` lệch công thức với `FinalGradeService` (quiz bị khóa, final null, `PENDING_REGRADE`)
- **Mức độ:** HIGH | **Phân loại:** Gradebook / Business Logic Parity
- **Vị trí:** `GradebookService.java:85-140`, `backend/core-lms-service/src/main/java/com/oep/corelms/service/FinalGradeService.java:61-91`
- **Nguyên nhân & Luồng tái hiện:** `FinalGradeService` bỏ qua quiz `isLocked()`, còn `GradebookService` vẫn tính quiz bị khóa là `0%` (gây nghịch lý Sổ điểm báo trượt nhưng hệ thống cấp chứng chỉ đậu). Ngoài ra `finalPercent == null` ở Gradebook trả `passed = null` (vs `true` ở `FinalGradeService`), và bài `PENDING_REGRADE` vẫn hiển thị `GRADED` với điểm cũ ở cả hai service.
- **Kế hoạch đề xuất xử lý:** Đồng bộ logic bỏ qua `q.isLocked()`, coi `PENDING_REGRADE` là đang chờ chấm (`pending = true`), và thống nhất quy tắc `finalPercent == null` giữa `GradebookService` và `FinalGradeService`.

#### ASSESS-15 — Optimistic Locking bị vô hiệu trong `TeacherGradingService.grade` (Lost Update khi chấm lại)
- **Mức độ:** HIGH | **Phân loại:** Concurrency / Optimistic Locking
- **Vị trí:** `TeacherGradingService.java:69-97`, `AssignmentSubmission.java:50-52`, `AssignmentGrade.java:23-27`
- **Nguyên nhân & Luồng tái hiện:** Khi chấm lại bài đã `GRADED`, `submission.setStatus(GRADED)` không làm đổi cột nào trên `AssignmentSubmission`, nên Hibernate không chạy `UPDATE` và `@Version` không tăng! Hai giảng viên chấm lại đồng thời cùng ghi đè âm thầm điểm của nhau. Khi chấm lần đầu đồng thời, `assignmentGrades.saveAndFlush` xảy ra trước update `submission`, ném `DataIntegrityViolationException` (sai thông báo FK) thay vì `STALE_VERSION`. Ngoài ra truyền `version = null` bỏ qua hoàn toàn kiểm tra.
- **Kế hoạch đề xuất xử lý:** Thêm `@Version` cho `AssignmentGrade`, dùng `PESSIMISTIC_WRITE` trên `AssignmentSubmission` trong `grade()`, và bắt buộc `request.version()`.

#### ASSESS-16 — Xung đột lợi ích (Conflict of Interest) khi giải quyết phúc khảo quiz, thiếu `@Version` trên `GradeAppeal`, và lỗi cửa sổ 7 ngày cho bài luận
- **Mức độ:** HIGH | **Phân loại:** Appeals / State Machine & Authorization
- **Vị trí:** `AppealService.java:77-85,137-223`, `GradeAppeal.java:23-61`
- **Nguyên nhân & Luồng tái hiện:**
  1. `originalGraderOf` (dòng 189–192) trả `null` với mọi `QUIZ_ATTEMPT`, cho phép giảng viên tự giải quyết phúc khảo cho điểm mình vừa chỉnh (`adjustedBy`) hoặc tự chấm essay.
  2. `GradeAppeal` thiếu `@Version` và lock -> 2 người xử lý đồng thời ghi đè lẫn nhau.
  3. Phúc khảo quiz tính hạn 7 ngày từ `submittedAt` thay vì lúc công bố điểm essay (chấm essay muộn >7 ngày khiến học viên mất quyền phúc khảo); ngược lại lại cho phúc khảo ngay khi essay chưa chấm; và cập nhật điểm phúc khảo không reset `PENDING_REGRADE`.
- **Kế hoạch đề xuất xử lý:** Lưu `gradedBy` trên `QuizAnswer`/kiểm tra `adjustedBy`; thêm `@Version`/`PESSIMISTIC_WRITE` cho `GradeAppeal`; chặn phúc khảo khi còn essay chưa chấm và tính hạn 7 ngày từ thời điểm có điểm cuối.

#### ASSESS-17 — `CoursePhaseGuard` bỏ qua `Course.lifecycleStatus` & Assessment bỏ qua khóa học tuần tự (`SEQUENTIAL`)
- **Mức độ:** HIGH | **Phân loại:** Authorization / Course Lifecycle
- **Vị trí:** `CoursePhaseGuard.java:12-18`, `QuizAttemptService.java:87-98`, `AssignmentSubmissionService.java:67-71`, `LessonAccessService.java:37-50`
- **Nguyên nhân & Luồng tái hiện:** `CoursePhaseGuard` chỉ kiểm tra `currentPhase()`, không kiểm tra `lifecycleStatus == PUBLISHED` (khóa `DRAFT`/`ARCHIVED`/`DISABLED` vẫn nộp bài/làm quiz được). Ngoài ra `assessment-service` không kiểm tra điều kiện mở khóa `SEQUENTIAL` cho quiz/assignment gắn với bài học.
- **Kế hoạch đề xuất xử lý:** Kiểm tra `CourseLifecycleStatus.PUBLISHED` trong `CoursePhaseGuard` và áp dụng quy tắc mở khóa `SEQUENTIAL` cho quiz/assignment gắn `lessonId`.

#### ASSESS-18 — Thiếu `@EnableMethodSecurity` và kiểm tra role trên các endpoint hàng đợi của giảng viên/admin
- **Mức độ:** MEDIUM | **Phân loại:** Security / Authorization
- **Vị trí:** `backend/assessment-service/src/main/java/com/oep/assessment/security/SecurityConfig.java:18-42`, `AppealService.java:125-134`, `GradebookService.java:153-165`, `QuizGradingService.java:45-48,128-134` (so sánh `TeacherGradingService.java:113-117` đã chặn `FORBIDDEN`)
- **Nguyên nhân & Luồng tái hiện:** `SecurityConfig` chỉ có `anyRequest().authenticated()`, không có `@EnableMethodSecurity`. Tài khoản `STUDENT` gọi `GET /api/appeals`, `GET /api/gradebook/pending-grading`, `GET /api/attempts/pending-essays` nhận `200 OK []` thay vì `403` (khác với `TeacherGradingService` đã từ chối `FORBIDDEN`).
- **Kế hoạch đề xuất xử lý:** Bật `@EnableMethodSecurity`, bổ sung `@PreAuthorize` và kiểm tra role rõ ràng ở tầng service cho `AppealService.forStaff`, `GradebookService.pendingGrading`, `QuizGradingService.pendingEssays`.

#### ASSESS-19 — `QuizGradingService.gradeEssay` cho phép sửa điểm câu trắc nghiệm, bỏ qua bài đã chỉnh tay & làm mất thông báo chấm lại
- **Mức độ:** MEDIUM | **Phân loại:** Quiz Grading & Notifications
- **Vị trí:** `QuizGradingService.java:63-125`
- **Nguyên nhân & Luồng tái hiện:** `gradeEssay` không kiểm tra `questionType == ESSAY` hay `attempt.status != IN_PROGRESS`; bỏ qua tính lại `autoScore`/`finalScore` nếu `adjustedBy != null` nhưng vẫn gửi notification điểm cũ; dùng `dedupeKey = "quiz-graded:" + attemptId` nên lần chấm lại bị `NotificationListener` bỏ qua (trong khi `adjustScore` dùng `System.currentTimeMillis()` gây mất idempotency).
- **Kế hoạch đề xuất xử lý:** Chỉ cho phép chấm `ESSAY` trên attempt đã nộp; luôn cập nhật `autoScore`; gắn revision/counter vào `dedupeKey` khi regrade.

#### ASSESS-20 — `QuizAttemptService.review()` làm lộ điểm từng câu khi `Quiz.showScore == false`
- **Mức độ:** MEDIUM | **Phân loại:** Visibility Enforcement
- **Vị trí:** `QuizAttemptService.java:287-302` (`review`)
- **Nguyên nhân & Luồng tái hiện:** Khi `showScore == false`, danh sách và submit ẩn điểm, nhưng `GET /api/attempts/{id}/review` vẫn trả nguyên `awardedScore`.
- **Kế hoạch đề xuất xử lý:** Ẩn `awardedScore` (trả `null`) hoặc từ chối review khi `Boolean.FALSE.equals(quiz.getShowScore())`.

#### ASSESS-21 — `StorageService.presignUpload` (assessment-service) bị bypass kiểm tra MIME & đuôi file
- **Mức độ:** MEDIUM | **Phân loại:** File Upload Security
- **Vị trí:** `backend/assessment-service/src/main/java/com/oep/assessment/service/StorageService.java:26-41`
- **Nguyên nhân & Luồng tái hiện:** Kiểm tra `BLOCKED_TYPES.contains(ct)` không tách tham số `; charset=...`, đồng thời blacklist phần mở rộng thiếu `.xhtml`, `.mjs`, `.ps1`, `.vbs`, `.php`, `.jsp`, `.xml` và bị hỏng nếu tên file có khoảng trắng cuối (bị sanitize thành `.html_`).
- **Kế hoạch đề xuất xử lý:** Tách base MIME, trim tên file trước sanitize, và chuyển sang allowlist MIME/extension an toàn.

#### ASSESS-22 — `QuizAnalytics` tính cả bài `IN_PROGRESS`/essay chưa chấm & FE map sai enum `'EXPIRED'` thay vì `'TIMED_OUT'`
- **Mức độ:** MEDIUM | **Phân loại:** Analytics / FE–BE Enum Mismatch
- **Vị trí:** `GradebookService.java` (`quizAnalytics:205-242`), `frontend/src/components/QuizAnalyticsModal.tsx:10`, `frontend/src/pages/student/course-viewer/QuizzesTab.tsx:60`, `QuizAttemptStatus.java:6`
- **Nguyên nhân & Luồng tái hiện:** Backend đưa cả attempt `IN_PROGRESS` và essay chưa chấm (`correct == null`) vào thống kê độ khó/tỉ lệ đúng; Frontend `QuizAnalyticsModal` map `EXPIRED` thay vì `TIMED_OUT`, còn `QuizzesTab` hiển thị raw enum string.
- **Kế hoạch đề xuất xử lý:** Loại `IN_PROGRESS` và essay chưa chấm khỏi tỉ lệ đúng trong `quizAnalytics`; sửa `QuizAnalyticsModal.tsx` thành `TIMED_OUT: 'Hết giờ'` và dùng map chung cho `QuizzesTab.tsx`.

#### ASSESS-23 — Cho phép bắt đầu quiz có pool câu hỏi rỗng, không validate `selectedOptionIds`, & xáo lại thứ tự option khi resume
- **Mức độ:** MEDIUM | **Phân loại:** Quiz Attempt Lifecycle
- **Vị trí:** `backend/assessment-service/src/main/java/com/oep/assessment/service/QuizAttemptService.java:101-118,170-177,272-280`
- **Nguyên nhân & Luồng tái hiện:** `startAttempt` không chặn `pool.isEmpty()`, làm mất lượt quiz 0 câu hỏi. `submitAttempt` không kiểm tra `selectedOptionIds` có thuộc `question.getId()` hay chứa `null` / >1 lựa chọn cho `SINGLE_CHOICE`/`TRUE_FALSE`. `buildStartResponse` xáo lại thứ tự đáp án mỗi lần resume và lộ `o.getPosition()` gốc.
- **Kế hoạch đề xuất xử lý:** Từ chối `pool.isEmpty()` trong `startAttempt`; xác thực `selectedOptionIds` thuộc đúng câu hỏi và số lượng hợp lệ theo loại câu hỏi; lưu cố định thứ tự/seed option theo attempt.

#### ASSESS-24 — Schedulers nhắc hạn bỏ qua trạng thái vòng đời khóa học và `CompletionWaiver`
- **Mức độ:** MEDIUM | **Phân loại:** Schedulers & Notifications
- **Vị trí:** `backend/assessment-service/src/main/java/com/oep/assessment/scheduler/AssignmentDeadlineReminderScheduler.java:35-49`, `QuizDeadlineReminderScheduler.java:40-62`
- **Nguyên nhân & Luồng tái hiện:** Cả hai scheduler gửi thông báo nhắc hạn mà không kiểm tra `course.getLifecycleStatus() == PUBLISHED` và không loại trừ học viên đã có `CompletionWaiver` cho quiz/assignment đó.
- **Kế hoạch đề xuất xử lý:** Lọc `CourseLifecycleStatus.PUBLISHED` và kiểm tra `CompletionWaiverRepository` trước khi đẩy sự kiện nhắc hạn.

#### ASSESS-25 — Quét toàn bảng `courseInstructors.findAll()` và mẫu N+1 query nghiêm trọng
- **Mức độ:** MEDIUM | **Phân loại:** Performance / Scalability
- **Vị trí:** `AppealService.java:108`, `AssignmentSubmissionService.java:219`, `GradebookService.java:99-141,166-172,212-233`, `TeacherGradingService.java:53-56,124-138`, `QuizGradingService.java:46-59`
- **Nguyên nhân & Luồng tái hiện:** `AppealService.create` và `AssignmentSubmissionService.notifyInstructors` gọi `courseInstructors.findAll()` quét toàn bảng hệ thống thay vì `findByCourse_Id(courseId)`; `GradebookService.gradebook` chạy `O(students * (quizzes * attempts + assignments))` query tuần tự dễ chạm ngưỡng timeout 30s của gateway.
- **Kế hoạch đề xuất xử lý:** Thay bằng `findByCourse_Id(courseId)` và batch-fetch theo tập ID / JOIN FETCH cho `GradebookService`, `TeacherGradingService`, `QuizGradingService`.

#### ASSESS-26 — Thiếu validate `@Size`/`@Valid` trên DTO & thông báo lỗi `DataIntegrityViolationException` sai ngữ nghĩa
- **Mức độ:** MEDIUM | **Phân loại:** Validation & Error Handling
- **Vị trí:** `RequestFileUploadRequest.java:5`, `AssignmentSubmissionController.java:40-41`, `AssignmentSubmissionService.java:72-74`, `backend/core-model/src/main/java/com/oep/coremodel/web/ApiExceptionHandler.java:46-49`
- **Nguyên nhân & Luồng tái hiện:** `RequestFileUploadRequest` thiếu `@Size(max = 255)`/`@Size(max = 100)`/`@Positive`; `AssignmentSubmissionController.submit` thiếu `@Valid` và chấp nhận `textContent` rỗng khi `allowText && !allowFiles`. Mọi lỗi unique/truncation bị `ApiExceptionHandler` trả message `"Bản ghi này vẫn đang được tham chiếu..."`.
- **Kế hoạch đề xuất xử lý:** Bổ sung Bean Validation, chặn text trắng khi chỉ cho nộp text, và phân biệt SQLState `23505`/`22001` trong `ApiExceptionHandler`.

#### ASSESS-27 — Định tuyến `@Transactional(readOnly = true)` sang Read Replica gây stale read-after-write
- **Mức độ:** MEDIUM | **Phân loại:** Transactions & Data Routing
- **Vị trí:** `backend/assessment-service/src/main/resources/application.yml:36-37`, `ReadWriteRoutingDataSource.java:8-11`, các method `@Transactional(readOnly = true)` trong `AssignmentSubmissionService`, `QuizAttemptService`, `GradebookService`, `TeacherGradingService`, `QuizGradingService`, `AppealService`
- **Nguyên nhân & Luồng tái hiện:** Mọi endpoint GET ngay sau mutation (như `my-submission`, `listMyAttempts`, `listSubmissions`) đều chạy trên `REPLICA`, dễ đọc dữ liệu cũ nếu có replication lag.
- **Kế hoạch đề xuất xử lý:** Trả đầy đủ dữ liệu cần thiết ngay trong response mutation (ví dụ `fileId` ở `ASSESS-09`), và trỏ các endpoint read-after-write trọng yếu về `PRIMARY` (hoặc sticky primary ngắn hạn theo session sau khi ghi).

---

### 4.3 `backend/api-gateway` (8 Bugs: 3 High, 3 Medium, 2 Low)

#### GW-01 — Rate-limit IP Spoofing qua nhiều header `X-Forwarded-For`
- **Mức độ:** HIGH | **Phân loại:** Security / Rate Limiting
- **Vị trí:** `backend/api-gateway/src/main/java/com/oep/gateway/config/RateLimitConfig.java` — `clientIp(ServerWebExchange)` (dòng 22–30)
- **Nguyên nhân & Luồng tái hiện:** `getFirst("X-Forwarded-For")` chỉ đọc header đầu tiên. Nếu client gửi `X-Forwarded-For: 10.99.99.1` và proxy nối thêm header `X-Forwarded-For: <real-ip>` thứ hai (thay vì gộp dấu phẩy vào header đầu), `getFirst` lấy giá trị giả mạo, giúp attacker xoay IP để vượt giới hạn rate limit trên `/api/auth/login` và `/api/auth/register`. Ngoài ra chuỗi dấu phẩy rỗng ở cuối tạo key `""`.
- **Kế hoạch đề xuất xử lý:** Đọc toàn bộ list `headers.get("X-Forwarded-For")`, tách theo `,`, trim và lọc rỗng trước khi lấy phần tử theo `trustedProxyHops` (fallback về `getRemoteAddress()`).

#### GW-02 — Unbounded body buffering gây OOM DoS trên request chunked trong `IdempotencyFilter`
- **Mức độ:** HIGH | **Phân loại:** Availability / DoS
- **Vị trí:** `backend/api-gateway/src/main/java/com/oep/gateway/config/IdempotencyFilter.java` — `filter()` (dòng 70–79)
- **Nguyên nhân & Luồng tái hiện:** Khi client gửi `Transfer-Encoding: chunked` (không có `Content-Length`), `getContentLength()` trả `-1`, bỏ qua kiểm tra `> MAX_BODY` (`1 MB`) và gọi `DataBufferUtils.join(req.getBody())` bản 1 tham số không giới hạn bộ nhớ, cho phép làm tràn heap gateway bằng stream lớn kèm `Idempotency-Key`.
- **Kế hoạch đề xuất xử lý:** Dùng `DataBufferUtils.join(req.getBody(), MAX_BODY)` và bắt `DataBufferLimitException` trả về `413 PAYLOAD_TOO_LARGE`.

#### GW-03 — `IdempotencyFilter` thiếu timeout/fallback cho Redis `get`/`delete` và khóa key 60s khi `set` thất bại
- **Mức độ:** HIGH | **Phân loại:** Reliability / Fail-Open
- **Vị trí:** `backend/api-gateway/src/main/java/com/oep/gateway/config/IdempotencyFilter.java` — `filter()` (dòng 84–92), `execute()` (dòng 134–138, 150)
- **Nguyên nhân & Luồng tái hiện:** `setIfAbsent` có `.timeout(800ms)` + `.onErrorResume(...)`, nhưng `redis.opsForValue().get(redisKey)` (dòng 91) và `redis.delete(redisKey)` (dòng 150) không có timeout/fallback -> Redis treo/lỗi gây unhandled `500`. Đồng thời `stored.set(true)` đặt trước khi lệnh `set` kết quả hoàn tất và `.onErrorReturn(false)` nuốt lỗi ghi, để lại khóa `"P:"` trong 60s khiến các lần retry nhận `409 IDEMPOTENCY_IN_PROGRESS`.
- **Kế hoạch đề xuất xử lý:** Thêm `.timeout(800ms)` + `.onErrorResume` cho `get`/`delete`; chỉ đánh dấu `stored` khi ghi thành công hoặc xóa khóa `"P:"` (best-effort) nếu ghi response thất bại.

#### GW-04 — `IdempotencyFilter` hỏng dữ liệu replay khi `Content-Type` chứa dấu `:`
- **Mức độ:** MEDIUM | **Phân loại:** Correctness
- **Vị trí:** `backend/api-gateway/src/main/java/com/oep/gateway/config/IdempotencyFilter.java` — `execute()` (dòng 135), `replay()` (dòng 159–166)
- **Nguyên nhân & Luồng tái hiện:** Format lưu Redis nối `"D:" + hash + ":" + status + ":" + ctype + ":" + base64` và parse bằng `split(":", 5)`. Nếu `Content-Type` chứa `:` (ví dụ profile URI hoặc boundary), `split` cắt nhầm giữa `ctype` gây lỗi `InvalidMediaTypeException`/`IllegalArgumentException` (`500`) khi replay.
- **Kế hoạch đề xuất xử lý:** Serialize trạng thái replay bằng JSON hoặc Base64-encode riêng `ctype`.

#### GW-05 — `IdempotencyFilter.owner()` dùng IP của proxy (`getRemoteAddress`) cho request ẩn danh
- **Mức độ:** MEDIUM | **Phân loại:** Security / Correctness
- **Vị trí:** `backend/api-gateway/src/main/java/com/oep/gateway/config/IdempotencyFilter.java` — `owner()` (dòng 177–183)
- **Nguyên nhân & Luồng tái hiện:** Các endpoint công khai (`/api/auth/login`, `/register`, `/forgot-password`) không có `Principal`, nên `owner()` lấy `getRemoteAddress()` (chính là IP của nginx/ALB). Mọi user đi qua proxy dùng chung namespace `oep:idem:<proxy-ip>:<key>`, gây xung đột `422` hoặc replay nhầm response nếu key trùng.
- **Kế hoạch đề xuất xử lý:** Dùng chung helper trích xuất IP thực có xét `trustedProxyHops`, và tránh replay response chứa thông tin đăng nhập nhạy cảm trên endpoint auth ẩn danh.

#### GW-06 — `IdempotencyFilter` bỏ sót `writeAndFlushWith`, request body không re-readable, và leak Netty `DataBuffer` khi lỗi
- **Mức độ:** MEDIUM | **Phân loại:** Reactive / Memory Leak
- **Vị trí:** `backend/api-gateway/src/main/java/com/oep/gateway/config/IdempotencyFilter.java` — `withoutIdempotency()` (dòng 99–104), `execute()` (dòng 113–141)
- **Nguyên nhân & Luồng tái hiện:** Decorator chỉ override `writeWith` chứ không override `writeAndFlushWith` (gây ghi đè body rỗng trong `Mono.defer` dòng 147); `Flux.just(bf.wrap(body))` không dùng `Flux.defer` nên lần subscribe thứ hai đọc buffer đã cạn; và `collectList()` không release buffer đã nhận nếu stream hủy/lỗi giữa chừng.
- **Kế hoạch đề xuất xử lý:** Dùng `Flux.defer(...)`, override/xử lý `writeAndFlushWith`, và gắn `doOnDiscard(DataBuffer.class, DataBufferUtils::release)`.

#### GW-07 — `SecurityHeadersFilter` là `GlobalFilter`, bỏ sót security headers trên phản hồi 401/403/404
- **Mức độ:** LOW | **Phân loại:** Security Headers
- **Vị trí:** `backend/api-gateway/src/main/java/com/oep/gateway/config/SecurityHeadersFilter.java` (dòng 12–33)
- **Nguyên nhân & Luồng tái hiện:** `GlobalFilter` chỉ chạy sau `SecurityWebFilterChain` và routing match, nên các response 401/403 từ Spring Security hoặc 404 không có `X-Frame-Options`, `CSP`, `HSTS`.
- **Kế hoạch đề xuất xử lý:** Chuyển `SecurityHeadersFilter` sang `WebFilter` với thứ tự ưu tiên cao (`HIGHEST_PRECEDENCE + 1`).

#### GW-08 — `/actuator/info` được mở trong config nhưng bị `SecurityConfig` chặn (`denyAll`), còn `/actuator/prometheus` `permitAll()`
- **Mức độ:** LOW | **Phân loại:** Configuration / Security
- **Vị trí:** `backend/api-gateway/src/main/resources/application.yml` (178), `application-prod.yml` (28), `SecurityConfig.java` (24–26)
- **Nguyên nhân & Luồng tái hiện:** `exposure.include` bật `health,info,prometheus` nhưng `SecurityConfig` `denyAll()` với `/actuator/info` và `permitAll()` với `/actuator/prometheus` (ở profile `dev` không tách management port 9090, Prometheus metrics bị public).
- **Kế hoạch đề xuất xử lý:** Chỉ expose những endpoint cần thiết và ràng buộc `/actuator/prometheus` theo internal port/network hoặc xác thực.

---

### 4.4 `backend/worker-service` & `backend/core-model` (13 Bugs: 4 High, 6 Medium, 3 Low)

#### WK-01 — `ScoreSyncListener` chỉ là TODO stub rỗng, nuốt và mất hoàn toàn `ExamScoreSyncEvent`
- **Mức độ:** HIGH | **Phân loại:** Data Loss / Unimplemented Handler
- **Vị trí:** `backend/worker-service/src/main/java/com/oep/worker/listener/ScoreSyncListener.java` — `onScoreSync()` (dòng 13–17)
- **Nguyên nhân & Luồng tái hiện:** Listener nhận `ExamScoreSyncEvent`, chỉ log `Sync score for attempt {}` kèm `// TODO` rồi ACK message, không ghi gì vào DB.
- **Kế hoạch đề xuất xử lý:** Cài đặt logic upsert idempotent vào `quiz_attempts`/`quiz_results`, hoặc gỡ bỏ hàng đợi/event thừa nếu `assessment-service` đã ghi đồng bộ.

#### WK-02 — `quiz.published` bind nhầm `QuizPublishedEvent` vào `QUEUE_NOTIFICATION` sai schema
- **Mức độ:** HIGH | **Phân loại:** Messaging / Serialization Contract
- **Vị trí:** `backend/worker-service/src/main/java/com/oep/worker/config/MessagingConfig.java` — `quizPublishedBinding()` (dòng 114–117); `NotificationListener.java` — `onNotification()` (dòng 27–39)
- **Nguyên nhân & Luồng tái hiện:** `RK_QUIZ_PUBLISHED` (`"quiz.published"`) trỏ vào `oep.worker.notification.v2`, nơi `NotificationListener` kỳ vọng `NotificationRequestedEvent` có `userId`. `QuizPublishedEvent` không có `userId`, khiến `users.getReferenceById(null)` ném lỗi, retry 5 lần rồi đẩy vào DLQ.
- **Kế hoạch đề xuất xử lý:** Tách queue + listener riêng cho `quiz.published` (fan-out thông báo tới học viên) hoặc gỡ binding sai nếu thông báo được phát trực tiếp qua `NotificationRequestedEvent`.

#### WK-03 — `OutboxRelay` làm mất event không định tuyến được, không dừng batch khi NACK, và giữ transaction DB qua 100 lời gọi broker
- **Mức độ:** HIGH | **Phân loại:** Reliability / Concurrency
- **Vị trí:** `backend/worker-service/src/main/java/com/oep/worker/outbox/OutboxRelay.java` — `relay()` (dòng 50–89); `backend/worker-service/src/main/resources/application.yml` (dòng 35–38)
- **Nguyên nhân & Luồng tái hiện:**
  1. Bật `publisher-returns: true` + `mandatory: true`, nhưng không đăng ký `ReturnsCallback` và chỉ gọi `ops.waitForConfirms(5000)`. Khi routing key không khớp queue nào, RabbitMQ gửi `basic.return` rồi vẫn `basic.ack`, nên `OutboxRelay` đánh dấu `PROCESSED` và đánh mất event.
  2. Dòng 67 ném `IllegalStateException` khi broker không confirm, nhưng dòng 84 chỉ `break` với `AmqpException` -> tiếp tục lặp hết 100 bản ghi (tối đa 500s).
  3. Một `@Transactional` bọc cả `lockDueBatch(100)`, 100 lần gọi `waitForConfirms`, và `saveAll`, giữ connection pool lâu và rollback trạng thái `PROCESSED` của các message đã gửi thành công nếu gặp lỗi ở phần tử cuối.
- **Kế hoạch đề xuất xử lý:** Kiểm tra `CorrelationData.getReturned()` / `ReturnsCallback`; `break` batch ngay khi confirm fail/timeout; tách commit cập nhật trạng thái theo từng event (hoặc claim -> publish -> update ngắn).

#### WK-04 — `VideoTranscoder` gọi `readAllBytes()` trước `waitFor()`, vô hiệu hóa timeout và rò rỉ tiến trình `ffprobe`
- **Mức độ:** HIGH | **Phân loại:** Reliability / Resource Leak
- **Vị trí:** `backend/worker-service/src/main/java/com/oep/worker/video/VideoTranscoder.java` — `capture()` (dòng 72–77), `run()` (dòng 79–88)
- **Nguyên nhân & Luồng tái hiện:** `p.getInputStream().readAllBytes()` chặn luồng đến khi EOF; nếu `ffmpeg`/`ffprobe` treo khi xử lý video lỗi, `p.waitFor(...)` không bao giờ được gọi, làm treo vĩnh viễn consumer video duy nhất (`concurrentConsumers=1`). Ngoài ra `capture()` không gọi `p.destroyForcibly()` khi `waitFor(60s)` timeout.
- **Kế hoạch đề xuất xử lý:** Đọc stream đầu ra song song bằng thread phụ với buffer giới hạn kích thước (ví dụ 64 KB cuối) trong khi main thread chờ `p.waitFor(timeout)`, và luôn `destroyForcibly()` trong `finally`/timeout.

#### WK-05 — `NotificationListener` gây `UnexpectedRollbackException` khi race `dedupeKey`, nuốt nhầm lỗi constraint khác và query preference 2 lần
- **Mức độ:** MEDIUM | **Phân loại:** Transactions / Messaging
- **Vị trí:** `backend/worker-service/src/main/java/com/oep/worker/listener/NotificationListener.java` — `onNotification()` (dòng 26–56)
- **Nguyên nhân & Luồng tái hiện:** Bắt `DataIntegrityViolationException` trong `@Transactional` làm PostgreSQL đánh dấu TX rollback-only, nên khi hàm return bình thường Spring ném `UnexpectedRollbackException` và retry 5 lần vào DLQ. Khối `try/catch` còn bọc cả `emailSender.send()`, che giấu các lỗi FK/NOT NULL thành log duplicate, và truy vấn `preferences` 2 lần cho cùng `(userId, category)`.
- **Kế hoạch đề xuất xử lý:** Tách insert notification sang `REQUIRES_NEW` (hoặc `INSERT ... ON CONFLICT DO NOTHING`), tách `emailSender.send()` ra ngoài khối dedupe, và cache biến `preference`.

#### WK-06 — `EmailSender` nuốt lỗi SMTP (bỏ qua cơ chế retry/DLQ RabbitMQ lẫn DB retry job)
- **Mức độ:** MEDIUM | **Phân loại:** Reliability / Messaging
- **Vị trí:** `backend/worker-service/src/main/java/com/oep/worker/listener/EmailSender.java` — `send()` (dòng 35–59)
- **Nguyên nhân & Luồng tái hiện:** Bắt `RuntimeException`, lưu trạng thái `FAILED` rồi return bình thường -> RabbitMQ nghĩ xử lý xong (không retry 5 lần, không đẩy DLQ), trong khi toàn bộ backend không có job nào quét lại bản ghi `FAILED` trong `email_notification_events`. Ngoài ra SMTP I/O chạy trong cùng DB transaction của `NotificationListener`.
- **Kế hoạch đề xuất xử lý:** Tách gửi email thành hàng đợi/job bất đồng bộ có retry exponential backoff cho bản ghi `PENDING`/`FAILED` (dưới ngưỡng max retry) ngoài DB transaction của notification.

#### WK-07 — `scoreSyncQueue` thiếu cấu hình Dead-Letter Exchange
- **Mức độ:** MEDIUM | **Phân loại:** Messaging / DLQ
- **Vị trí:** `backend/worker-service/src/main/java/com/oep/worker/config/MessagingConfig.java` — `scoreSyncQueue()` (dòng 104–107); `application.yml:41`
- **Nguyên nhân & Luồng tái hiện:** Với `default-requeue-rejected: false`, queue không có `x-dead-letter-exchange` sẽ làm mất message vĩnh viễn sau khi hết số lần retry.
- **Kế hoạch đề xuất xử lý:** Bổ sung `deadLetterExchange(MessagingConstants.DLX)` và queue DLQ tương ứng.

#### WK-08 — `TranscodeListener` nuốt cờ `InterruptedException`, kẹt `PROCESSING` khi crash, và upload S3 không nguyên tử
- **Mức độ:** MEDIUM | **Phân loại:** Reliability / Storage
- **Vị trí:** `backend/worker-service/src/main/java/com/oep/worker/video/TranscodeListener.java` (`43-78`)
- **Nguyên nhân & Luồng tái hiện:** `catch (Exception e)` bắt luôn `InterruptedException` mà không gọi `Thread.currentThread().interrupt()` (làm tắt graceful shutdown biến video thành `FAILED`). Ngoài ra `Files.walk` upload theo thứ tự bất kỳ (có thể đẩy `master.m3u8` trước khi các segment `.ts` lên xong).
- **Kế hoạch đề xuất xử lý:** Bắt riêng `InterruptedException` để restore interrupt flag và ném lại (requeue); luôn upload `master.m3u8` sau cùng và dọn prefix S3 nếu lỗi giữa chừng.

#### CM-01 — `ApiExceptionHandler` thiếu handler cho `ConstraintViolationException`, thiếu header, vượt dung lượng file, và bỏ qua `getGlobalErrors()`
- **Mức độ:** MEDIUM | **Phân loại:** Web / Error Contract (`core-model`)
- **Vị trí:** `backend/core-model/src/main/java/com/oep/coremodel/web/ApiExceptionHandler.java` (dòng 25–65)
- **Nguyên nhân & Luồng tái hiện:** Cả `core-lms-service` và `assessment-service` kế thừa trực tiếp class này. Các lỗi `ConstraintViolationException`, `MissingRequestHeaderException`, `MaxUploadSizeExceededException` rơi xuống `/error` mặc định thay vì JSON chuẩn `ErrorCode`, và `handleValidation` bỏ qua `getGlobalErrors()`.
- **Kế hoạch đề xuất xử lý:** Bổ sung đầy đủ `@ExceptionHandler` tương ứng và gộp cả `getGlobalErrors()` vào message.

#### CM-02 — `QuizResult` `numeric(5,2)` bị tràn số nếu tổng điểm quiz > `999.99`
- **Mức độ:** MEDIUM | **Phân loại:** Database Schema Precision (`core-model`)
- **Vị trí:** `backend/core-model/src/main/java/com/oep/coremodel/entity/quiz/QuizResult.java` (29–33), `QuizQuestion.java` (31), `V1__baseline.sql` (535, 537)
- **Nguyên nhân & Luồng tái hiện:** Mỗi câu hỏi cho phép tối đa `999.99` điểm (`numeric(5,2)`), nhưng tổng điểm `auto_score`/`final_score` cũng chỉ là `numeric(5,2)`. Quiz có tổng điểm >= `1000` gây lỗi tràn số DB khi nộp bài.
- **Kế hoạch đề xuất xử lý:** Tạo migration mở rộng lên `numeric(8,2)` và cập nhật `@Column(precision = 8, scale = 2)`.

#### CM-03 — `UserProfile`, `CourseInstructor`, `QuizQuestion` thiếu `equals`/`hashCode`; `BaseEntity.equals` dùng `this.id` không đồng nhất với `other.getId()`
- **Mức độ:** LOW | **Phân loại:** JPA Identity (`core-model`)
- **Vị trí:** `UserProfile.java:17-26`, `CourseInstructor.java:14-28`, `QuizQuestion.java:13-27`, `BaseEntity.java:24-29`
- **Nguyên nhân & Luồng tái hiện:** 3 entity không kế thừa `BaseEntity` thiếu `equals`/`hashCode` nên rơi về so sánh tham chiếu `Object` giữa các instance detached/proxy. Ngoài ra `BaseEntity.equals` đã gọi `((BaseEntity) o).getId()` cho `otherId` (dòng 27) nhưng lại đọc trực tiếp `this.id` cho `this` (tuy Hibernate proxy chuẩn ủy quyền `equals` tới target đã khởi tạo, việc dùng `this.getId()` vẫn nên đồng bộ để an toàn khi bytecode-enhancement/subclassing).
- **Kế hoạch đề xuất xử lý:** Cài đặt `equals`/`hashCode` theo ID cho `UserProfile`, `CourseInstructor`, `QuizQuestion` và dùng `getId()` cho `this` trong `BaseEntity.equals`.

#### CM-04 — `FinalGrade` dùng `double` với `Math.round` (dễ lệch do sai số tính toán trung gian) và NPE khi phần tử list là `null`
- **Mức độ:** LOW | **Phân loại:** Math Precision (`core-model`)
- **Vị trí:** `backend/core-model/src/main/java/com/oep/coremodel/grading/FinalGrade.java` — `average()` (32–34), `round()` (36–38)
- **Nguyên nhân & Luồng tái hiện:** `average()` chạy `values.stream().mapToDouble(Double::doubleValue)` nên ném `NullPointerException` ngay nếu list chứa phần tử `null`. Ngoài ra `round()` dùng `Math.round(v * 10.0) / 10.0` trên phép tính trung gian `double` (có thể trôi nhẹ dưới ngưỡng `.x5` như `X.x49999999999994` khi cộng/nhân nhiều thành phần, làm tròn xuống thay vì `HALF_UP` thập phân chuẩn).
- **Kế hoạch đề xuất xử lý:** Chuyển tính toán và `round()` sang `BigDecimal` với `RoundingMode.HALF_UP` (scale 1), và lọc `Objects::nonNull` (hoặc kiểm tra `null`) trong `average()`.

#### CM-05 — `OutboxEvent.nextAttemptAt` trộn `Instant.now()` của JVM với `now()` của PostgreSQL
- **Mức độ:** LOW | **Phân loại:** Distributed Clock Skew (`core-model`)
- **Vị trí:** `OutboxEvent.java` (49–50), `OutboxEventRepository.java` (13)
- **Nguyên nhân & Luồng tái hiện:** Producer gán `Instant.now()` theo đồng hồ container app, trong khi `lockDueBatch` so sánh `next_attempt_at <= now()` theo đồng hồ Postgres -> lệch đồng hồ khiến event bị trễ hoặc ưu tiên sai.
- **Kế hoạch đề xuất xử lý:** Dùng `DEFAULT now()` ở DB hoặc đồng bộ NTP chặt chẽ.

---

### 4.5 `frontend/` & Hợp đồng FE–BE (28 Bugs Frontend + Liên kết `ASSESS-02/09/10/11/22` & `AI-02`)

*(Lưu ý: Các bug liên kết hai đầu đã có mã chính tại `assessment-service` hoặc `ai-tutor` gồm: thiếu download file bài nộp `ASSESS-02`, thiếu `fileId` & replica lag `ASSESS-09`, khóa upload ở `maxSubmissions=1` `ASSESS-10`, khóa tiếp tục `IN_PROGRESS` `ASSESS-11`, `EXPIRED` vs `TIMED_OUT` `ASSESS-22`, và `nginx.conf.template` timeout 60s `AI-02`.)*

#### FE-01 — TypeScript typecheck thất bại (`hls.js` thiếu trong `frontend/node_modules`)
- **Mức độ:** CRITICAL | **Phân loại:** Build / Dependencies
- **Vị trí:** `frontend/src/pages/student/learn/HlsVideo.tsx:2,25,32`, `frontend/package.json:16`, `frontend/package-lock.json:15,1376`
- **Kết quả chạy thực tế:** `./node_modules/.bin/tsc --noEmit` thoát mã `2` với 5 lỗi (`TS2307: Cannot find module 'hls.js'` + 4 `TS7006`).
- **Nguyên nhân & Luồng tái hiện:** `node_modules/` cục bộ cũ hơn thời điểm thêm `hls.js@^1.5.17` vào `package.json`/`package-lock.json`.
- **Kế hoạch đề xuất xử lý:** Đồng bộ môi trường bằng `npm ci` (ngoài phạm vi read-only hiện tại) và bổ sung script `"typecheck": "tsc --noEmit"` vào `package.json`.

#### FE-02 — `HlsVideo.tsx` bỏ sót header `Authorization` khi phát HLS trong bản build production
- **Mức độ:** CRITICAL | **Phân loại:** Auth / Media Playback
- **Vị trí:** `frontend/src/pages/student/learn/HlsVideo.tsx:22-30`, `frontend/Dockerfile:8-9`, `frontend/src/lib/apiClient.ts:8-13`
- **Nguyên nhân & Luồng tái hiện:** Build production đặt `VITE_API_BASE_URL=''`. `HlsVideo.tsx:22` truyền `'/api/lesson-contents/{id}/hls/master.m3u8'`, `hls.js` tự phân giải thành `https://host/api/...` trước khi gọi `xhrSetup(xhr, url)`. Dòng 26 kiểm tra `url.startsWith('/api/')` luôn trả `false` -> `HlsController` trả `401`, rơi về fallback không transcode.
- **Kế hoạch đề xuất xử lý:** Dùng `new URL(url, window.location.origin)` để so khớp `origin === apiOrigin && pathname.startsWith('/api/')` trước khi gắn Bearer token.

#### FE-03 — `nginx.conf.template` CSP (`script-src 'self'`) chặn `YouTubePlayer` & in hóa đơn `receipt.ts`
- **Mức độ:** CRITICAL | **Phân loại:** Security / CSP / Media & Printing
- **Vị trí:** `frontend/nginx.conf.template:19,49`, `frontend/src/pages/student/learn/YouTubePlayer.tsx:12-14`, `frontend/src/lib/receipt.ts:38`
- **Nguyên nhân & Luồng tái hiện:** `script-src 'self'` chặn `<script src="https://www.youtube.com/iframe_api">` (và script `s.ytimg.com`), làm hỏng toàn bộ bài học YouTube trong Nginx production. Tương tự, `receipt.ts:38` chèn inline `<script>window.onload=()=>window.print()</script>` vào cửa sổ `about:blank` cùng origin nên bị CSP chặn.
- **Kế hoạch đề xuất xử lý:** Bổ sung `https://www.youtube.com https://s.ytimg.com` vào `script-src` trong `nginx.conf.template` (dòng 19, 49); bỏ inline `<script>` ở `receipt.ts` và gọi `w.addEventListener('load', () => w.print())` từ JS của ứng dụng.

#### FE-04 — Interceptor 401 trong `apiClient.ts` reload cả trang `/login` khi đăng nhập sai mật khẩu
- **Mức độ:** HIGH | **Phân loại:** Auth / Error Handling
- **Vị trí:** `frontend/src/lib/apiClient.ts:81-92`
- **Nguyên nhân & Luồng tái hiện:** Bộ lọc 401 chỉ loại trừ `/api/auth/refresh`, không loại trừ `/api/auth/login`, `/change-password`, `/reset-password`. Khi đăng nhập sai (`401`) mà không có refresh token, dòng 91 chạy `window.location.href = '/login'`, reload trang xóa sạch thông báo lỗi.
- **Kế hoạch đề xuất xử lý:** Loại trừ toàn bộ `/api/auth/` khỏi luồng refresh/redirect 401; gọi `tokenStore.clear()` và chỉ redirect khi không đang ở `/login`.

#### FE-05 — `crypto.randomUUID()` crash trên HTTP LAN (non-Secure Context)
- **Mức độ:** HIGH | **Phân loại:** Runtime Crash / Compatibility
- **Vị trí:** `frontend/src/lib/apiClient.ts:13,24`, `frontend/src/pages/student/course-viewer/AiTutorPanel.tsx:86`
- **Nguyên nhân & Luồng tái hiện:** `apiClient` và CORS gateway hỗ trợ truy cập qua IP LAN HTTP (`http://192.168.x.x:5173`), nhưng `crypto.randomUUID()` không tồn tại ngoài HTTPS/`localhost`, gây `TypeError` trên mọi request `POST/PUT/PATCH` và chat AI Tutor.
- **Kế hoạch đề xuất xử lý:** Tạo helper `uuidV4()` fallback sang `crypto.getRandomValues(new Uint8Array(16))` (đúng chuẩn UUID v4 mà `AiTutorController.java:100-103` kiểm tra).

#### FE-06 — Admin `AssignmentsTab.tsx` lệch deadline 7 giờ (UTC), xóa `lessonId` khi sửa, và không reset `blindGrading`
- **Mức độ:** HIGH | **Phân loại:** FE–BE Contract / Data Corruption
- **Vị trí:** `frontend/src/pages/admin/course-detail/AssignmentsTab.tsx:10-13,34-45,61-71`, `backend/core-lms-service/.../AdminAssignmentService.java:54`
- **Nguyên nhân & Luồng tái hiện:** `toDatetimeLocal` dùng `toISOString().slice(0, 16)` (UTC) đưa vào `<input type="datetime-local">` (giờ địa phương), khiến mỗi lần mở sửa-lưu bị lùi 7 giờ (UTC+7). Form cũng thiếu trường chọn `lessonId` (khiến sửa bài tập đã gắn bài học gửi `lessonId: null` và bị BE gỡ liên kết), và `openCreate()` quên `setBlindGrading(true)`.
- **Kế hoạch đề xuất xử lý:** Format giờ địa phương như `OverviewTab.tsx:20-25`, thêm dropdown `lessonId` từ outline, và reset `blindGrading` trong `openCreate()`.

#### FE-07 — `LessonItem.tsx` khóa cứng (`disabled`) ô nhập `minVideoPercentage` với ghi chú lỗi thời
- **Mức độ:** HIGH | **Phân loại:** FE–BE Contract / Broken Admin Config
- **Vị trí:** `frontend/src/pages/admin/course-detail/LessonItem.tsx:219,471-496`, `StudentCourseContentService.java:228-233`
- **Nguyên nhân & Luồng tái hiện:** BE đang kiểm tra thực sự `minVideoPercentage` khi hoàn thành bài học, nhưng UI khóa `disabled` kèm chú thích cũ và khởi tạo mặc định `80`.
- **Kế hoạch đề xuất xử lý:** Mở khóa input `minVideoPercentage` (0–100), khởi tạo `0` đồng bộ từ `ruleQuery.data`, và cập nhật lại mô tả.

#### FE-08 — `LessonView.tsx` báo xanh hoàn thành quiz chỉ với `attemptsUsed > 0` dù BE đòi `>= 70%`
- **Mức độ:** HIGH | **Phân loại:** FE–BE Contract / Misleading UX
- **Vị trí:** `frontend/src/pages/student/learn/LessonView.tsx:139,185`, `StudentCourseContentService.java:50,234-256`
- **Nguyên nhân & Luồng tái hiện:** Học viên làm quiz 0% vẫn thấy dấu tích xanh `'Làm quiz của bài học'`, nhưng bấm hoàn thành bài học bị BE từ chối với lỗi yêu cầu `>= 70%`.
- **Kế hoạch đề xuất xử lý:** Trả thêm trạng thái đạt/điểm cao nhất của quiz bài học từ `CourseOutlineResponse` để FE hiển thị đúng điều kiện `>= 70%`.

#### FE-09 — `CourseViewerPage.tsx` gọi endpoint chỉ dành cho `ACTIVE` khi học viên đã `COMPLETED` (`readOnly`)
- **Mức độ:** HIGH | **Phân loại:** FE–BE Contract / Error on Completed Courses
- **Vị trí:** `frontend/src/pages/student/CourseViewerPage.tsx:24,52-61,165,224-225`, `QuizAttemptService.java:339`, `AssignmentSubmissionService.java:209`
- **Nguyên nhân & Luồng tái hiện:** Học viên hoàn thành khóa học (`readOnly = true`) mở `CourseViewerPage` vẫn kích hoạt `GET /api/quizzes` và `/api/assignments`, bị BE từ chối `NOT_ENROLLED`, đồng thời sidebar `VIEWS` vẫn cho phép bấm vào tab `ai`.
- **Kế hoạch đề xuất xử lý:** Ẩn tab `ai` khi `readOnly`, và mở quyền đọc lịch sử điểm/bài làm cho `COMPLETED` ở `assessment-service` (hoặc điều chỉnh guard trên FE).

#### FE-10 — `tokenStore.ts` lưu access & refresh token trong `localStorage`
- **Mức độ:** HIGH | **Phân loại:** Security (XSS Token Exposure)
- **Vị trí:** `frontend/src/lib/tokenStore.ts:1-19`
- **Nguyên nhân & Luồng tái hiện:** Toàn bộ JWT access/refresh nằm ở `localStorage`, dễ bị đánh cắp nếu có lỗ hổng XSS.
- **Kế hoạch đề xuất xử lý:** Giữ access token trong bộ nhớ JS và chuyển refresh token sang cookie `HttpOnly; Secure; SameSite=Lax`.

#### FE-11 — `NotesPanel.tsx` hủy debounced autosave khi unmount/đổi bài gây mất ghi chú
- **Mức độ:** MEDIUM | **Phân loại:** React Bug / Data Loss
- **Vị trí:** `frontend/src/pages/student/learn/NotesPanel.tsx:25,30-34`
- **Nguyên nhân & Luồng tái hiện:** `clearTimeout` khi đổi `lessonId`/unmount hủy yêu cầu lưu 800ms chưa kịp gửi.
- **Kế hoạch đề xuất xử lý:** Theo dõi `dirty` ref và flush `PUT /api/lessons/${lessonId}/note` ngay trong cleanup nếu còn dữ liệu chưa lưu.

#### FE-12 — `LessonContent.tsx` cho phép tua video thường để đạt 100% & `useViewUrl` `staleTime` bằng đúng TTL 10 phút
- **Mức độ:** MEDIUM | **Phân loại:** Logic / Presigned URL Expiry
- **Vị trí:** `frontend/src/pages/student/learn/LessonContent.tsx:18,74`, `core-lms-service/.../StorageService.java:33`
- **Nguyên nhân & Luồng tái hiện:** `<video>` thường dùng `currentTime / duration` (tua thẳng cuối video qua mặt `minVideoPercentage`), và `staleTime` = 10 phút trùng với `view-url-ttl-seconds: 600` gây lỗi URL hết hạn.
- **Kế hoạch đề xuất xử lý:** Dùng bộ đếm giây xem thực chống tua (tương tự `HlsVideo.tsx`) và giảm `staleTime` xuống `5 * 60 * 1000`.

#### FE-13 — `UserDetailPage.tsx` invalidate sai query key sau `anonymize`
- **Mức độ:** MEDIUM | **Phân loại:** React Query Cache
- **Vị trí:** `frontend/src/pages/admin/UserDetailPage.tsx:16,39`
- **Nguyên nhân & Luồng tái hiện:** Query dùng `['users', 'detail', userId]` nhưng `anonymize.onSuccess` invalidate `['admin', 'user', userId]`.
- **Kế hoạch đề xuất xử lý:** Đổi thành invalidate `['users']`.

#### FE-14 — `StudentsTab.tsx` thiếu `courseTitle` khi vào thẳng URL & `exportCsv` nuốt lỗi
- **Mức độ:** MEDIUM | **Phân loại:** React Query Cache / Error Handling
- **Vị trí:** `frontend/src/pages/admin/course-detail/StudentsTab.tsx:28,87,240-255`
- **Nguyên nhân & Luồng tái hiện:** `PaymentModal` đọc cache `['courses']` (rỗng nếu mở thẳng `/admin/courses/:id` vốn chỉ fetch `['courses', courseId]`), và `exportCsv` thiếu `catch`.
- **Kế hoạch đề xuất xử lý:** Truyền `courseTitle` qua prop (hoặc đọc `['courses', courseId]`) và thêm `catch` hiển thị lỗi.

#### FE-15 — `admin/CourseDetailPage.tsx` treo loading khi lỗi/bỏ qua `?tab=`; `teacher/CourseViewPage.tsx` không sync `?tab=`
- **Mức độ:** MEDIUM | **Phân loại:** Routing / Error State
- **Vị trí:** `frontend/src/pages/admin/CourseDetailPage.tsx:33,41-43`, `frontend/src/pages/teacher/CourseViewPage.tsx:31-32`
- **Nguyên nhân & Luồng tái hiện:** `CourseDetailPage` không check `courseQuery.isError`; `CourseViewPage` chỉ đọc `searchParams.get('tab')` lúc mount.
- **Kế hoạch đề xuất xử lý:** Render fallback lỗi ở `CourseDetailPage` và đồng bộ tab trực tiếp từ `useSearchParams`.

#### FE-16 — `QuizTakingModal.tsx` lệ thuộc đồng hồ client khi đếm ngược & có thể double-submit tại `t = 0`
- **Mức độ:** MEDIUM | **Phân loại:** Timer / Concurrency
- **Vị trí:** `frontend/src/pages/student/course-viewer/QuizTakingModal.tsx:44,47,81-91`
- **Nguyên nhân & Luồng tái hiện:** So sánh `startedAt` (server) với `Date.now()` (client) bị lệch múi/clock skew; interval auto-submit không check `submitMutation.isPending`.
- **Kế hoạch đề xuất xử lý:** Dùng `remainingSeconds` từ BE kết hợp `performance.now()` và kiểm tra cờ pending trước khi auto-submit.

#### FE-17 — `getApiErrorMessage` ẩn thông báo lỗi non-Axios & `CourseQaTab` giữ nguyên form khi upload file đính kèm lỗi
- **Mức độ:** MEDIUM | **Phân loại:** Error Handling / UX
- **Vị trí:** `frontend/src/lib/apiClient.ts:97-102`, `frontend/src/components/CourseQaTab.tsx:32-50,104`
- **Nguyên nhân & Luồng tái hiện:** `getApiErrorMessage` bỏ qua `Error.message` thường; trong `CourseQaTab`, nếu gửi tin nhắn xong nhưng upload đính kèm lỗi, ô nhập giữ nguyên nội dung khiến user bấm gửi lại tạo tin trùng lặp; chưa check giới hạn 10MB ở client.
- **Kế hoạch đề xuất xử lý:** Fallback về `err instanceof Error ? err.message : ...`; xóa nội dung + invalidate danh sách ngay sau khi tạo tin nhắn thành công; kiểm tra dung lượng `<= 10MB` trước upload.

#### FE-18 — `vite.config.ts` thiếu proxy `/api` ở dev & hardcode `/tmp/oep-vite-cache`
- **Mức độ:** MEDIUM | **Phân loại:** Dev Config
- **Vị trí:** `frontend/vite.config.ts:7-11`
- **Nguyên nhân & Luồng tái hiện:** Thiếu `server.proxy` khiến gọi `/api/*` tương đối trên port `5173` trả 404; `cacheDir` trỏ cứng `/tmp/oep-vite-cache`.
- **Kế hoạch đề xuất xử lý:** Thêm `server.proxy: { '/api': 'http://localhost:8080' }` và cấu hình `cacheDir` hợp lý.

#### FE-19 — `RegisterPage.tsx` điều hướng nhầm `INSTRUCTOR` đã đăng nhập sang `/student`
- **Mức độ:** MEDIUM | **Phân loại:** Routing / Auth Guard
- **Vị trí:** `frontend/src/pages/RegisterPage.tsx:20`
- **Nguyên nhân & Luồng tái hiện:** Chỉ rẽ nhánh `'ADMIN' ? '/admin' : '/student'`, thiếu nhánh `INSTRUCTOR -> '/teacher'`.
- **Kế hoạch đề xuất xử lý:** Dùng chung helper `homeFor(user.role)` với `App.tsx`/`LoginPage.tsx`.

#### FE-20 — `YouTubePlayer.tsx` kẹt vĩnh viễn `apiPromise` khi tải script lỗi & rò rỉ DOM khi unmount nhanh
- **Mức độ:** MEDIUM | **Phân loại:** React Effect Cleanup
- **Vị trí:** `frontend/src/pages/student/learn/YouTubePlayer.tsx:8-18,30-58`
- **Nguyên nhân & Luồng tái hiện:** Thiếu `tag.onerror` để reset `apiPromise = null`; unmount trước khi `YT` resolve để lại thẻ `<div>` con trong `host.current`.
- **Kế hoạch đề xuất xử lý:** Reset `apiPromise = null` khi `onerror` và gọi `host.current.replaceChildren()` khi cleanup.

#### FE-21 — `CourseViewerPage.tsx` mở trích dẫn AI thiếu `opener = null` (Reverse Tabnabbing)
- **Mức độ:** MEDIUM | **Phân loại:** Security
- **Vị trí:** `frontend/src/pages/student/CourseViewerPage.tsx:232`
- **Nguyên nhân & Luồng tái hiện:** `window.open('', '_blank')` giữ nguyên `window.opener`.
- **Kế hoạch đề xuất xử lý:** Gán `if (opened) { opened.opener = null; ... }`.

#### FE-22 — `AiTutorPanel.tsx` poll `/status` mỗi 10s vô hạn ngay cả khi `READY` hoặc lỗi
- **Mức độ:** MEDIUM | **Phân loại:** Network / Performance
- **Vị trí:** `frontend/src/pages/student/course-viewer/AiTutorPanel.tsx:55-60`
- **Nguyên nhân & Luồng tái hiện:** `refetchInterval: 10000` chạy cố định không dừng.
- **Kế hoạch đề xuất xử lý:** Dùng callback `refetchInterval: (q) => (q.state.status === 'error' || q.state.data?.status === 'READY' ? false : 10000)`.

#### FE-23 — `CompletionPanel.tsx` hiển thị chưa đạt khi `requiredLessons === 0`
- **Mức độ:** MEDIUM | **Phân loại:** UI Logic
- **Vị trí:** `frontend/src/pages/student/learn/CompletionPanel.tsx:26`
- **Nguyên nhân & Luồng tái hiện:** Điều kiện `&& d.requiredLessons > 0` trả `false` cho `0/0`.
- **Kế hoạch đề xuất xử lý:** Đổi sang `d.completedRequiredLessons >= d.requiredLessons`.

#### FE-24 — `SessionsPanel.tsx` không invalidate `['attendance', session.id]` sau khi lưu điểm danh
- **Mức độ:** MEDIUM | **Phân loại:** React Query Cache
- **Vị trí:** `frontend/src/components/SessionsPanel.tsx:39-42,156-170`
- **Nguyên nhân & Luồng tái hiện:** Mở lại modal trong vòng 15s (`staleTime`) hiển thị trạng thái điểm danh cũ.
- **Kế hoạch đề xuất xử lý:** Thêm `qc.invalidateQueries({ queryKey: ['attendance', session.id] })`.

#### FE-25 — Thiếu hoàn toàn Frontend tests & linter scripts; tồn dư tệp untracked cũ
- **Mức độ:** LOW | **Phân loại:** Quality / Tooling
- **Vị trí:** `frontend/package.json:6-10`, `frontend/coverage/`, `frontend/.openapi-mock-combined.yaml`, thư mục rỗng `frontend/src/hooks/`, `frontend/src/features/*`
- **Nguyên nhân & Luồng tái hiện:** Không có script `test` hay `lint` (trái với mục tiêu Vitest/Playwright trong `openspec/`); còn sót báo cáo coverage cũ và spec mock.
- **Kế hoạch đề xuất xử lý:** Thiết lập `vitest` + `@testing-library/react` + `eslint` và dọn các thư mục/tệp rác không dùng.

#### FE-26 — `AdminLayout.tsx` & `TeacherLayout.tsx` thiếu `overflow-y-auto` ở sidebar
- **Mức độ:** LOW | **Phân loại:** Layout / Accessibility
- **Vị trí:** `frontend/src/layouts/AdminLayout.tsx:35`, `frontend/src/layouts/TeacherLayout.tsx:41`
- **Nguyên nhân & Luồng tái hiện:** Menu 13 mục ở Admin bị cắt mất nút cuối/đăng xuất trên màn hình chiều cao thấp.
- **Kế hoạch đề xuất xử lý:** Bổ sung `scroll-thin overflow-y-auto` vào `<nav>`.

#### FE-27 — Thiếu bắt lỗi / thông báo rỗng khi lọc ở nhiều màn hình Admin & Profile
- **Mức độ:** LOW | **Phân loại:** Error Handling / UX
- **Vị trí:** `TeachersPage.tsx:107`, `CoursesPage.tsx:145`, `ProfilePage.tsx:34-37,69,133-137`, `OverviewTab.tsx:158-196`, `QuizItem.tsx:39-42,155`, `LessonItem.tsx:310`, `UsersPage.tsx:43,143`
- **Nguyên nhân & Luồng tái hiện:** Nhiều mutation thiếu `onError`, `ProfilePage.save` không invalidate `['profile']` (avatar sidebar cũ), `clipboard.writeText` thiếu catch trên HTTP, `deleteQuiz` không confirm, thiếu empty state sau filter.
- **Kế hoạch đề xuất xử lý:** Bổ sung `onError`, confirm dialog, invalidate `['profile']`, và trạng thái rỗng theo dữ liệu đã lọc.

#### FE-28 — Các edge-case nhỏ ở `csv.ts`, `markdown.tsx`, và `HlsVideo.tsx` cleanup
- **Mức độ:** LOW | **Phân loại:** Security / Parsing / Cleanup
- **Vị trí:** `frontend/src/lib/csv.ts:3`, `frontend/src/lib/markdown.tsx:20-22,86,115,146`, `frontend/src/pages/student/learn/HlsVideo.tsx:33-41`
- **Nguyên nhân & Luồng tái hiện:** `csv.ts` thiếu chống formula injection; `markdown.tsx` trả `'#'` cho URL không hợp lệ (gây request thừa ở `<img src="#">`), regex link lỗi với URL chứa ngoặc, `CodeBlock` leak timeout; `HlsVideo` có thể gọi `hls.destroy()` 2 lần và không reset `video.src`.
- **Kế hoạch đề xuất xử lý:** Prefix `'` cho cell CSV bắt đầu bằng `[=+\-@\t\r]`; bỏ render ảnh khi URL rỗng/không hợp lệ và dọn timeout/src sạch sẽ.

---

### 4.6 `ai-tutor/` (8 Bugs: 3 High, 4 Medium, 1 Low)

#### AI-01 — Reclaim `PROCESSING` không giới hạn `attempt_count` + ngoại lệ `pypdf` không bắt gây crash-loop vô hạn
- **Mức độ:** HIGH | **Phân loại:** Reliability / Worker Crash Recovery
- **Vị trí:** `ai-tutor/src/oep_ai_tutor/index_worker.py` (`claim_next_job:37-60`, `run_once:110-129`, `main:307-328`), `parsing.py` (`parse_pdf:78-92`)
- **Nguyên nhân & Luồng tái hiện:** `claim_next_job` dòng 46 lấy lại job `PROCESSING` quá 15 phút **không có** `AND attempt_count < %s`. Nếu một PDF hỏng gây ra ngoại lệ ngoài `(PdfReadError, ValueError, KeyError)` (như `TypeError`, `IndexError`, `RecursionError`, `zlib.error`), worker thoát và job kẹt `PROCESSING`, rồi cứ sau 15 phút lại bị claim và crash lặp vô hạn (`attempt_count` tăng mãi).
- **Kế hoạch đề xuất xử lý:** Thêm `AND attempt_count < %s` vào nhánh reclaim `PROCESSING` (kèm reaper chốt `FAILED` nếu vượt ngưỡng); bắt rộng hơn các lỗi parser trong `parse_pdf` chuyển thành `UnsupportedSource("INVALID_PDF")` và bắt `Exception` trong `run_once`.

#### AI-02 — Xung đột timeout 60s (Nginx / CloudFront / ALB / M7 stale lease) với ngân sách 90s–100s của Java Proxy & Gateway
- **Mức độ:** HIGH | **Phân loại:** Cross-Service Timeout & Idempotency Race
- **Vị trí:**
  - `frontend/nginx.conf.template:36` (`proxy_read_timeout 60s`), `infra/aws/ec2-demo/main.tf:172`, `infra/aws/ecs-managed/ecs.tf:306,359` (`idle_timeout = 60`, `origin_read_timeout = 60`)
  - `backend/core-lms-service/.../AiTutorProxyService.java:58` (`90_000ms`), `backend/api-gateway/.../application.yml:95` (`100000ms`)
  - `ai-tutor/src/oep_ai_tutor/chat_requests.py:61` (`interval '60 seconds' AS stale`), `chat_routes.py:151,201,213` (tối đa 16 lần gọi HTTP tuần tự)
- **Nguyên nhân & Luồng tái hiện:** Proxy tầng ngoài cắt kết nối ở 60s -> FE nhận `504` và retry 3x (`apiClient.ts:68`), đúng lúc M7 coi bản ghi `PROCESSING` là stale sau 60s (`chat_requests.py:61`), cướp khóa của request cũ đang chạy LLM (gây tốn chi phí kép và lỗi `409 AI_REQUEST_IN_PROGRESS`).
- **Kế hoạch đề xuất xử lý:** Tăng `proxy_read_timeout` lên `105s` cho route chat messages trong Nginx và `idle_timeout = 120` ở ALB; tăng stale threshold trong `chat_requests.py` lên `>= 120s` (hoặc heartbeat); gộp batch/endpoint kiểm tra nguồn thay cho 16 HTTP call tuần tự.

#### AI-03 — Các route AI Tutor khác chia sẻ `CircuitBreaker: coreLms` & `Retry` trên `api-gateway` (Lây lan sập toàn hệ thống)
- **Mức độ:** HIGH *(ghi nhận ở AI Tutor/Gateway routing)* | **Phân loại:** Gateway Resilience / Blast Radius
- **Vị trí:** `backend/api-gateway/src/main/resources/application.yml` (`ai-tutor-send:89-101`, `core-lms:103-125`, `resilience4j:155-168`)
- **Nguyên nhân & Luồng tái hiện:** Chỉ `POST .../messages` tách route riêng; mọi endpoint AI khác (`GET /status`, `conversations`, `GET /messages`) đi vào route `core-lms` dùng chung `CircuitBreaker: coreLms` + `Retry x2`. Khi `ai-tutor` tắt/lỗi `503`, chỉ cần 4 học viên tải trang gọi `/status` (= 12 lượt `503`) là mở circuit breaker `coreLms`, **đánh sập cả đăng nhập, khóa học và admin trên toàn hệ thống**.
- **Kế hoạch đề xuất xử lý:** Tách route `/api/courses/*/ai/**` trước `core-lms` với `CircuitBreaker` riêng (hoặc bỏ retry/CB dùng chung).

#### AI-04 — Regex trích dẫn `[0-9]{1,2}` và khớp chuỗi từ chối làm vứt bỏ câu trả lời hợp lệ
- **Mức độ:** MEDIUM | **Phân loại:** RAG Grounding / Abstention Logic
- **Vị trí:** `ai-tutor/src/oep_ai_tutor/chat_routes.py` (`REFUSAL_PHRASES:37-44`, `MARKER:54`, `_cited_chunks:116-120`, `_looks_like_refusal:129-131`, `send_message:205-212`)
- **Nguyên nhân & Luồng tái hiện:** Ví dụ code trong câu trả lời như `arr[0]` hay `matrix[10]` khớp regex `\[(\d{1,2})\]` vượt ngoài phạm vi `len(evidence)` làm toàn bộ câu trả lời hợp lệ bị hủy thành `ABSTENTION`; hoặc cụm `"không tìm thấy"` trong giải thích hàm `find()` kích hoạt nhầm `_looks_like_refusal`.
- **Kế hoạch đề xuất xử lý:** Bỏ qua `[n]` nằm trong code block hoặc dính liền định danh; chỉ xem là refusal tự nhiên khi không có trích dẫn hợp lệ (trừ marker `INSUFFICIENT_EVIDENCE`).

#### AI-05 — `index_routes.py:deactivate` bỏ qua `app.state.database_url` & rò rỉ `httpx.Client` với Pinecone
- **Mức độ:** MEDIUM | **Phân loại:** Config & Resource Leak
- **Vị trí:** `ai-tutor/src/oep_ai_tutor/index_routes.py:120-133`, `vector_store.py:40-59`
- **Nguyên nhân & Luồng tái hiện:** `deactivate` gọi `vector_store_from_env()` không truyền `app.state.database_url` và không đóng `httpx.Client` khi dùng Pinecone; với pgvector thì update lặp lại các dòng đã deactivate.
- **Kế hoạch đề xuất xử lý:** Truyền `AI_TUTOR_DATABASE_URL` từ `app.state.database_url` và bọc `with httpx.Client(timeout=10.0) as client:`.

#### AI-06 — Sai chuẩn envelope 403 ở `security.py` & gán nhầm `retryable=True` cho lỗi terminal trong `chat_routes.py`
- **Mức độ:** MEDIUM | **Phân loại:** API Contract & Idempotency
- **Vị trí:** `ai-tutor/src/oep_ai_tutor/security.py:163-164`, `chat_routes.py:229-232`
- **Nguyên nhân & Luồng tái hiện:** `security.py:164` ném `HTTPException` (`{"detail": ...}`) thay vì `AiTutorError`; `chat_routes.py:229-232` gọi `fail_chat_request(..., retryable=True)` ngay cả với lỗi `404` và có thể ghi đè lỗi gốc bằng `409 AI_REQUEST_IN_PROGRESS`.
- **Kế hoạch đề xuất xử lý:** Dùng `AiTutorError("AI_COURSE_ACCESS_DENIED", 403, ...)` ở `security.py`; đặt `retryable=False` cho lỗi 4xx terminal và không để lỗi phụ ở `fail_chat_request` che mất lỗi gốc.

#### AI-07 — Bất nhất trạng thái `RETRYABLE` trước revision & vấn đề hiệu năng (DB không pool, HNSW bị bỏ qua, JSON chunking)
- **Mức độ:** MEDIUM | **Phân loại:** State Consistency & Performance
- **Vị trí:**
  - `ai-tutor/src/oep_ai_tutor/status.py:36-47`, `index_routes.py:100-111`, `index_worker.py:110-138`, `backend/core-lms-service/.../AiTutorIndexReconciliationService.java:59-62`
  - `ai-tutor/src/oep_ai_tutor/security.py:156`, `db.py:21`, `migrations/V2__pgvector_embeddings.sql:13-16`, `pgvector_store.py:74-99`, `parsing.py:130-156`
- **Nguyên nhân & Luồng tái hiện:**
  1. Job thất bại tạm thời ở `fetch_source` (chưa tạo `ai_source_revisions`) báo state `'FAILED'` thay vì `'PROCESSING'`, kích hoạt M2 tạo duplicate retry event.
  2. Mỗi request mở 2 kết nối DB không pool; CTE `MATERIALIZED` + untyped `embedding` bỏ qua index HNSW `vector(1024)`; `parse_json` tạo 1 chunk cho mỗi lá scalar (gây bùng nổ API embedding với JSON lớn).
- **Kế hoạch đề xuất xử lý:** Quy ước `FAILED + RETRYABLE` là `PROCESSING`; dùng `psycopg_pool.ConnectionPool`, gom các lá JSON nhỏ thành chunk giới hạn, và thêm nhánh `vector(1024)` khi `dimension == 1024`.

#### AI-08 — Không kiểm tra replay `jti` trong 60s & `StorageConfig` presigned URL hỏng khi `ai-tutor` chạy trong Docker cùng MinIO
- **Mức độ:** LOW | **Phân loại:** Security / Container Networking
- **Vị trí:** `ai-tutor/src/oep_ai_tutor/security.py:96,130`, `backend/core-lms-service/src/main/java/com/oep/corelms/config/StorageConfig.java:43-50`, `ai-tutor/src/oep_ai_tutor/index_worker.py:68-71`
- **Nguyên nhân & Luồng tái hiện:** `security.py` không deduplicate `jti` trong cửa sổ 60s; đồng thời `S3Presigner` ký URL bằng `STORAGE_PUBLIC_ENDPOINT` (`http://localhost:9000` trong `docker-compose.prod.yml`), nên `ai-tutor` trong Docker dùng `AI_TUTOR_STORAGE_ORIGIN=http://minio:9000` sẽ từ chối tải hoặc không kết nối được `localhost`.
- **Kế hoạch đề xuất xử lý:** Deduplicate `jti` trong Redis/LRU 65s nếu cần single-use tuyệt đối, và bổ sung `S3Presigner` nội bộ dùng `oep.storage.endpoint` cho `AiTutorSourceReadService`.

---

### 4.7 `infra/`, CI/CD, Scripts & Repo Hygiene (6 Bugs: 1 Critical, 2 High, 3 Medium)

#### INFRA-01 — `ai-tutor` & `ai-postgres` hoàn toàn vắng mặt khỏi Dockerfile, Prod Compose, Terraform và CI/CD
- **Mức độ:** CRITICAL | **Phân loại:** Deployment / Infrastructure Gap
- **Vị trí:** `ai-tutor/` (không có `Dockerfile`, chỉ có script `.ps1` Windows với path cứng `E:\Caches\...` tại `run-local-backend.ps1:58`), `backend/docker-compose.prod.yml`, `backend/scripts/push-ecr.sh`, `infra/aws/{ec2-demo/main.tf,ecs-managed/ecs.tf,ecs-managed/network.tf:119-125}`, `.github/workflows/{ci,deploy,rollback}.yml`
- **Nguyên nhân & Luồng tái hiện:** Không thể kiểm thử tự động (`pytest`), đóng gói image hay triển khai M7 AI Tutor lên staging/production; SG ECS chỉ mở cổng `8080-8083`.
- **Kế hoạch đề xuất xử lý:** Tạo `ai-tutor/Dockerfile`, bổ sung job `ai-tutor` pytest & build image trong `ci.yml`, và tích hợp `ai-tutor` + `ai-postgres` vào compose/Terraform/deploy khi sẵn sàng bật M7 ở prod.

#### INFRA-02 — `rollback.yml` nuốt lỗi khi thiếu tag ECR (`|| true`) và nội suy input không an toàn
- **Mức độ:** HIGH | **Phân loại:** CI/CD Safety & Security
- **Vị trí:** `.github/workflows/rollback.yml:38-40`, `.github/workflows/deploy.yml:64`
- **Nguyên nhân & Luồng tái hiện:** Nếu `inputs.tag` không tồn tại trên ECR, `batch-get-image` trả `"None"` (exit 0), `put-image --image-manifest "None"` lỗi nhưng `|| true` nuốt lỗi, rồi ECS vẫn force-deploy lại image `:latest` đang hỏng trong khi workflow báo xanh.
- **Kế hoạch đề xuất xử lý:** Truyền input qua `env:`, validate format `^[A-Za-z0-9._-]+$`, fail ngay nếu `manifest` rỗng hoặc `"None"`, và ưu tiên deploy theo immutable image tag.

#### INFRA-03 — `backup.sh` & `restore.sh` trỏ nhầm container `oep-postgres-1`, thiếu backup `ai-postgres`/S3, và lỗi SQL injection ở `restore.sh`
- **Mức độ:** HIGH | **Phân loại:** Disaster Recovery / Script Security
- **Vị trí:** `backend/scripts/backup.sh:2,6-7`, `backend/scripts/restore.sh:4-8`
- **Nguyên nhân & Luồng tái hiện:** Stack prod compose đặt `name: oep-prod` nên container là `oep-prod-postgres-1`, nhưng script mặc định `oep-postgres-1` gây lỗi ngay khi chạy backup. Thiếu backup S3/MinIO & `ai-postgres`, và `restore.sh:5` nối trực tiếp `$DB` vào `psql -c`.
- **Kế hoạch đề xuất xử lý:** Mặc định/tự dò container `oep-prod-postgres-1`, bổ sung backup `ai-postgres` + đồng bộ S3/MinIO, validate `$DB` và escape identifier trong `psql`.

#### INFRA-04 — Nginx SPA fallback trả `200 OK` HTML cho `/actuator/health` & `/actuator/prometheus` (false-positive health check)
- **Mức độ:** MEDIUM | **Phân loại:** Operations / Monitoring
- **Vị trí:** `frontend/nginx.conf.template:41-42`, `backend/scripts/smoke.sh:18`, `infra/aws/DEPLOY_FREE_PLAN.md:78`
- **Nguyên nhân & Luồng tái hiện:** `try_files $uri /index.html;` biến mọi request `/actuator/*` thành `200 OK` (trả `index.html`) ngay cả khi backend chết.
- **Kế hoạch đề xuất xử lý:** Thêm `location /actuator/ { return 404; }` vào `nginx.conf.template` và sửa `smoke.sh`/`DEPLOY_FREE_PLAN.md` kiểm tra `/actuator/prometheus` phải trả `404` và health qua `/healthz` / `/api/public/overview`.

#### INFRA-05 — Dashboard Grafana `oep-overview.json` thiếu metric `oep_outbox_failed` và sai `legendFormat`
- **Mức độ:** MEDIUM | **Phân loại:** Observability
- **Vị trí:** `backend/monitoring/grafana/dashboards/oep-overview.json:33,60,87,114,122,139-144,167-168`
- **Nguyên nhân & Luồng tái hiện:** Panel 5 thiếu query `oep_outbox_failed` (dù `alerts.yml:26` có alert); Panel 1–4 & 6 dùng `{{application}} {{status}}` dù PromQL `sum by (application)` / `sum by (type)` đã bỏ label `status`/`application`.
- **Kế hoạch đề xuất xử lý:** Thêm target `oep_outbox_failed` vào Panel 5 và sửa `legendFormat` thành `"{{application}}"` / `"{{type}}"`.

#### INFRA-06 — Trôi lệch `openspec/` CI/CD, dư thừa thư mục `terraform/` rỗng ở root, `graphify-out/` lỗi thời, `ec2-demo` trỏ nhánh cũ & `ci.yml` bỏ sót `docker-compose.yml`/`demo`
- **Mức độ:** MEDIUM | **Phân loại:** Governance / Repo Hygiene
- **Vị trí:** `openspec/`, `terraform/` (untracked, rỗng `.tf`), `graphify-out/GRAPH_REPORT.md:1,13` (từ commit `e5d87cf0` trước `30b01e5`), `infra/aws/ec2-demo/variables.tf:23-26` (`default = "build/deploy-prep"`), `.github/workflows/ci.yml:87-92`
- **Nguyên nhân & Luồng tái hiện:** Gây nhầm lẫn về workflow thật vs spec, thư mục Terraform thật (`infra/aws/`) vs rỗng (`terraform/`), và không validate `docker-compose.yml`/`docker-compose.demo.yml` trong CI.
- **Kế hoạch đề xuất xử lý:** Dọn hoặc cập nhật `terraform/` untracked, cập nhật `graphify-out/`, đối chiếu lại `openspec/`, cập nhật default `repo_branch` khi merge `dev-2`, và thêm kiểm tra `docker-compose.yml` + `demo` trong `ci.yml`.

---

## 5. Lộ trình Đề xuất Khắc phục Tổng thể (Remediation Roadmap)

1. **Ưu tiên 1 — Chặn lỗi nghiêm trọng (Build, Data-Loss, Bảo mật & Workflow tắc nghẽn):**
   - Sửa `LMS-01` (`BroadcastService` bỏ `readOnly = true`), `LMS-08` (dọn stale migration `core-model/target` / cố định `MigrationsTest`), `FE-01` (`npm ci` khôi phục `hls.js`), `FE-02` (`HlsVideo.tsx` Bearer token trên relative URL), `FE-03` (Nginx CSP cho YouTube & `receipt.ts`).
   - Xử lý lỗ hổng bảo mật & khóa đồng thời: `LMS-02` (chuẩn hóa email), `LMS-03` (lock `RefreshToken`/`PasswordResetToken`), `LMS-04` (IDOR & `headObject` avatar/attachment), `LMS-05` (`UPCOMING`/`lifecycle` trên `/view-url` & HLS), `ASSESS-01`/`02` (`S3Client.headObject` + endpoint `view-url` cho bài nộp), `ASSESS-03`/`04` (lock `QuizAttempt` & `Enrollment` khi start/submit quiz), `GW-01`/`02`/`03` (`X-Forwarded-For`, giới hạn chunked body, Redis timeout).
   - Mở thông luồng bài tập/AI: `ASSESS-10` (upload file với `maxSubmissions=1`), `AI-02` (cân chỉnh timeout 60s Nginx/ALB/stale lease vs 90s-100s), `AI-03` (tách route/CircuitBreaker cho `/api/courses/*/ai/**`), `AI-01` (giới hạn reclaim & bắt lỗi PDF), `INFRA-02`/`03` (`rollback.yml`, `backup.sh`/`restore.sh`).
2. **Ưu tiên 2 — Sửa lỗi nghiệp vụ, chấm điểm, FE–BE contracts & Worker reliability:**
   - `ASSESS-06`..`ASSESS-17` (blind grading ở `pendingGrading`, giới hạn điểm `<= maxScore` & `>= 0`, trả `fileId` trong `UploadUrlResponse`, resume quiz `IN_PROGRESS`, deadline/phase/sequential check, snapshot điểm quiz, đồng bộ `GradebookService` vs `FinalGradeService`, optimistic lock `TeacherGradingService`, phúc khảo conflict-of-interest).
   - `LMS-06`, `LMS-07`, `LMS-09`..`LMS-20` (refund lock, bulk enroll lock & pool deadlock, `ENDED`/`lessonId`, waitlist `enrolledAt`, `completeUpload`/`delete` S3 & FK, `Map.getOrDefault`, MIME parameter, waiver `@Valid`, quiz lock delete, CSV injection, DLQ replay).
   - `WK-01`..`WK-08` (`ScoreSyncListener`, `quiz.published` binding, `OutboxRelay` `ReturnsCallback` & per-item commit, `VideoTranscoder` async drain, `NotificationListener` `REQUIRES_NEW`, `EmailSender` retry).
   - `FE-04`..`FE-24` (`apiClient` 401 login, `uuidV4`, Admin `AssignmentsTab` UTC+`lessonId`, `LessonItem` `minVideoPercentage`, `LessonView` 70%, `CourseViewerPage` `COMPLETED`, autosave notes, query invalidation).
3. **Ưu tiên 3 — Phủ Test tự động, Hiệu năng & Hạ tầng M7 (`ai-tutor`):**
   - `ASSESS-05` & `LMS-08` & `FE-25`: Xây dựng test cho `assessment-service` (hiện 0 test), bổ sung test nghiệp vụ `core-lms-service`, thiết lập Vitest + ESLint cho `frontend`.
   - `LMS-21`, `ASSESS-25`, `AI-07`: Tối ưu N+1 query, batch-fetch `GradebookService`, connection pool cho `ai-tutor`, tắt log mật khẩu `AdminSeeder` ở prod.
   - `INFRA-01`, `INFRA-04`..`06`: Container hóa và tích hợp `ai-tutor` vào CI/CD/Compose/Terraform; sửa Nginx `/actuator/`, Grafana `oep-overview.json`, và dọn `terraform/`/`graphify-out/`/`openspec/`.

---

## 6. Xác nhận Tuân thủ Ràng buộc R3 (Không chỉnh sửa mã nguồn)

Toàn bộ quá trình khảo sát, chạy kiểm thử và tổng hợp báo cáo tuân thủ nghiêm ngặt ràng buộc **R3**: không chỉnh sửa, tạo mới hay xóa bất kỳ file mã nguồn nào trong `/home/nhnam200512/Desktop/MyProject/OnlineEducationPlatform` (bao gồm không tạo `.agents/teamwork/` bên trong workspace). Báo cáo này sẵn sàng cho bước kiểm chứng độc lập của Reviewer.
