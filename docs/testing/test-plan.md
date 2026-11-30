# Kế hoạch Kiểm thử (Test Plan) — Online Education Platform (OEP)

**Phiên bản:** 1.0  
**Ngày lập:** 28/11/2026  
**Vai trò phụ trách:** QA Engineer  
**Dự án:** Online Education Platform (`oep-backend` & `oep-frontend`)

---

## 1. Giới thiệu & Mục tiêu Kiểm thử

Tài liệu **Test Plan** này xác định phạm vi, chiến lược, môi trường, công cụ, lịch trình và tiêu chí nghiệm thu kiểm thử cho hệ thống **Online Education Platform (OEP)**. Mục tiêu trọng tâm gồm:
- Đảm bảo toàn bộ các luồng nghiệp vụ chính (Happy Path) hoạt động chính xác từ tầng giao diện người dùng (Frontend) qua API Gateway đến các Microservices, Database và hàng đợi bất đồng bộ (RabbitMQ / AWS SQS).
- Xác minh chặt chẽ các ràng buộc nghiệp vụ, phân quyền RBAC/IDOR (`STUDENT`, `INSTRUCTOR`, `OWNER`, `CO_INSTRUCTOR`, `ADMIN`), kiểm tra dữ liệu đầu vào, an toàn đồng thời (concurrency/pessimistic locking) và khả năng chịu lỗi (fault isolation, retry, DLQ).
- Thiết lập bộ **Unit Test** và **Integration Test** tự động kèm đo lường **Code Coverage đạt 60%–80%+** cho tầng business logic.
- Phát hiện sớm và ghi nhận đầy đủ các lỗi tiềm ẩn trong codebase vào Defect Log (`docs/testing/bug-report.md`) trước khi triển khai lên môi trường Staging/Production.

---

## 2. Phạm vi Kiểm thử (Scope)

### 2.1. Trong phạm vi kiểm thử (In-Scope)

Dựa trên kết quả phân tích mã nguồn thực tế trong repository:

| Mã Module | Thành phần / Dịch vụ | Nội dung kiểm thử chi tiết |
| :--- | :--- | :--- |
| **M1 — Auth & Identity** | `core-lms-service` (`AuthController`, `AuthService`, `ForgotPasswordService`, `OtpService`, `JwtService`, `PasswordGenerator`), Frontend (`/login`, `/choose-role`, `/register`, `/register-instructor`, `/forgot-password`) | Đăng ký học viên, nộp đơn đăng ký giảng viên, đăng nhập JWT RS256, xoay vòng Refresh Token, đăng xuất thu hồi token, đổi mật khẩu (thu hồi toàn bộ phiên), quên mật khẩu 3 bước qua OTP Redis (TTL 5 phút, cooldown 60s, giới hạn 10 lần/giờ, tối đa 5 lần nhập sai, chống dò email), JWKS endpoint. |
| **M1 — Admin Portal** | `core-lms-service` (`AdminUserController`, `AdminUserService`, `AdminInstructorApplicationController`, `InstructorApplicationService`), Frontend (`/admin/users`, `/admin/instructor-applications`) | Danh sách & bộ lọc người dùng, thống kê tài khoản, xem chi tiết, khóa/mở khóa tài khoản (chặn tự khóa và khóa Admin khác); danh sách & thống kê đơn giảng viên, phê duyệt (tạo user `INSTRUCTOR`, sinh mật khẩu tạm, đặt `mustChangePassword=true`, bắn sự kiện RabbitMQ sau commit) và từ chối kèm lý do. |
| **M2 — Course & Content Management** | `core-lms-service` (`CourseManagementController`, `CourseManagementService`, `LessonContentReferenceRepository`) | Danh mục khóa học công khai (`PUBLIC` + `PUBLISHED`), danh sách khóa học giảng dạy (`/api/v1/my/courses`), CRUD khóa học, chuyển trạng thái vòng đời (`DRAFT ↔ PUBLISHED`, `ARCHIVED ↔ DRAFT`, Admin `DISABLE ↔ ENABLE`), quản lý đồng giảng viên (`OWNER` / `CO_INSTRUCTOR`), CRUD & sắp xếp 2 pha cho Module và Lesson, quản lý Lesson Content (`TEXT`, `LINK` HTTP/HTTPS, kiểm tra tham chiếu trước khi xóa). |
| **M3 — Enrollment** | `core-lms-service` (`EnrollmentController`, `EnrollmentService`) | Học viên ghi danh khóa học công khai, kiểm soát giới hạn sĩ số (`capacity`) với khóa bi quan (`PESSIMISTIC_WRITE`), tính idempotent khi đăng ký lặp, học viên tự rút (`withdraw`) và đăng ký lại, giảng viên `OWNER` xóa học viên (`remove` — chặn ghi danh lại), xem danh sách khóa học đã đăng ký / danh sách lớp. |
| **M4 — Quiz & Question Bank Management** | `core-lms-service` (`QuizManagementController`, `AdminQuizController`, `QuizManagementService`), Frontend (`/assessment`, `/admin/quizzes`) | CRUD bài kiểm tra (Quiz), khóa chỉnh sửa khi `isLocked=true`, chặn xóa khi đã có lượt thi (`quiz_attempts`), CRUD ngân hàng câu hỏi (chặn xóa khi còn câu hỏi), CRUD câu hỏi & đáp án theo loại (`TRUE_FALSE`, `SINGLE_CHOICE`, `MULTIPLE_CHOICE`, `KEYWORD_FILL`), sắp xếp lại vị trí câu hỏi, xem kết quả và điều chỉnh điểm (`0 <= finalScore <= totalPoints`), Admin xem toàn bộ quiz. |
| **M6 — Notification, Outbox, Worker & Audit** | `core-lms-service` (`NotificationController`, `NotificationService`, `NotificationPublisher`, `AuditService`), `worker-service` (`OutboxPollingWorker`, `NotificationSqsConsumer`, `EmailService`, RabbitMQ Listeners, `DataRetentionCleanupJob`) | Hộp thư thông báo in-app (`list`, `unread-count`, `markAsRead`, `markAllAsRead`), Transactional Outbox Pattern (giới hạn SQS 256KB, `dedupe_key`), Worker quét Outbox đẩy lên SQS theo lô 10 bản ghi với backoff/retry, SQS Consumer xử lý bất biến (idempotent) và đẩy DLQ sau 5 lần lỗi, gửi email HTML chống XSS qua SMTP, dọn dẹp dữ liệu cũ định kỳ, ghi nhận Audit Trail độc lập giao dịch (`REQUIRES_NEW`). |
| **API Gateway & Kiến trúc** | `api-gateway` (`SecurityConfig`, `RateLimitConfig`), `ArchitectureBoundaryTest`, Frontend API Layer (`src/api/*.ts`) | Xác thực JWT tại biên WebFlux, phân giải khóa Rate Limiting theo Principal/IP trên Redis, kiểm tra định tuyến Gateway, kiểm tra ranh giới kiến trúc phân tầng bằng ArchUnit, chuẩn hóa xử lý lỗi và token phía client Frontend. |

### 2.2. Ngoài phạm vi kiểm thử hiện tại (Out-of-Scope)

Các tính năng mới dừng ở mức thiết kế/entity/mock hoặc thuộc giai đoạn phát triển tiếp theo:
- **`assessment-service` (`:8082`) & API làm bài/chấm điểm tự động cho Học viên:** Module `assessment-service` hiện mới có khung khởi tạo (`AssessmentApplication`, `MessagingConfig`), chưa có Controller/Service; `StudentQuizPlayer` trên Frontend đang chấm điểm tạm trên bộ nhớ trình duyệt.
- **M5 — Quản lý Bài tập & Chấm điểm (`Assignment`):** Đã có đặc tả `openapi/m5-assignment.yaml` và các JPA Entity nhưng chưa triển khai API Backend và giao diện.
- **M2.6 — Upload File/Media trực tiếp lên AWS S3 & CloudFront Presigned URL:** Các loại nội dung `VIDEO`, `PDF`, `SLIDE`, `DOCUMENT`, `FILE` hiện chủ động bị từ chối ở `CourseManagementService` để chờ bản tích hợp S3.
- **M3 — Theo dõi tiến độ học (`LessonProgress` / Heartbeat API):** Mới có bảng dữ liệu, đặc tả OpenAPI và kịch bản tải k6, chưa có Controller xử lý.
- **Các trang Frontend đang dùng dữ liệu Mock / Placeholder:** `/dashboard`, `/courses`, `/courses/:id`, `/enrollment` (đang hiển thị dữ liệu mẫu tĩnh); `/admin/dashboard`, `/admin/courses`, `/admin/settings` (placeholder); nút đăng nhập Google OAuth (`#lp-google` mới có giao diện).
- **Tính năng Mạng xã hội khóa học (Chat/Channel/Review) & AI Tutor (RAG/pgvector):** Mới định nghĩa Entity trong `core-model`, chưa có nghiệp vụ và API.

---

## 3. Môi trường Kiểm thử (Test Environments)

### 3.1. Môi trường Local & Unit/Slice Test
- **Hệ điều hành:** Windows 10/11, macOS hoặc Linux (Ubuntu 22.04/24.04 trên CI).
- **Backend Runtime:** Java 21 (Eclipse Temurin JDK 21), Apache Maven 3.9.x, Spring Boot `3.3.5`, Spring Cloud `2023.0.3`.
- **Frontend Runtime:** Node.js `22.x` / `24.x`, npm `10+`, Vite `8.3.0`, React `19.2.8`, TypeScript `~5.9.3`.
- **Cô lập dữ liệu kiểm thử:**
  - Unit Test sử dụng Mockito in-memory mocks.
  - Web/Security Integration Test sử dụng `MockMvc` / `WebTestClient` kèm `JwtService` RSA2048 tạm thời.
  - JPA / Database Integration Test sử dụng cơ sở dữ liệu H2 in-memory chế độ tương thích PostgreSQL (`MODE=PostgreSQL`) hoặc schema tạm thời tách biệt (`EnrollmentPostgresTest` với biến `OEP_TEST_DB_URL`), đảm bảo **tuyệt đối không tác động dữ liệu thật**.

### 3.2. Môi trường Docker Compose tích hợp (`backend/docker-compose.yml`)
- **PostgreSQL Primary:** `postgres:16.14` (cổng `5434:5432`) + **PostgreSQL Read Replica** (`5435:5432`) kiểm thử `ReadWriteRoutingDataSource`.
- **Redis:** `redis:7` (cổng `6379:6379`) lưu trữ OTP, cooldown, rate-limit counter và Gateway token bucket.
- **RabbitMQ:** `rabbitmq:3-management` (AMQP `5673:5672`, UI `15673:15672`) cho hàng đợi sự kiện nội bộ (`oep.events`).
- **LocalStack (AWS Emulator):** `localstack/localstack:3.4` (cổng `4566:4566`, dịch vụ `sqs`, vùng `ap-southeast-1`) kiểm thử tích hợp SQS Queue & Dead-Letter Queue (`oep-notification-queue`, `oep-notification-dlq`).
- **API Mock Server (Frontend):** Stoplight Prism (`@stoplight/prism-cli`) giả lập hợp đồng OpenAPI từ thư mục `openapi/`.

### 3.3. Môi trường Cloud / Staging (`terraform/` & GitHub Actions)
- **Hạ tầng AWS (`ap-southeast-1`):**
  - **Compute:** Amazon ECS Fargate Spot (`256 CPU / 512 MiB`, 5 dịch vụ: `frontend`, `api-gateway`, `core-lms`, `assessment`, `worker`) sau Application Load Balancer (ALB).
  - **Database:** Amazon RDS PostgreSQL `16.4` (`db.t4g.micro`, `gp3` mã hóa KMS, bật `rds.force_ssl=1` và extension `vector`).
  - **Messaging & Storage:** Amazon SQS (`oep-staging-notification-queue` + DLQ `maxReceiveCount=5`), Amazon S3 Private Bucket + CloudFront OAC, AWS Secrets Manager & KMS.
- **CI/CD Runner (`.github/workflows/`):** Ubuntu Latest chạy kiểm thử tự động trên mỗi PR/push vào nhánh `dev` và `main` với các service containers `pgvector/pgvector:pg16`, `redis:7-alpine`, `rabbitmq:3-alpine`.

---

## 4. Công cụ Kiểm thử Sử dụng (Testing Tools)

| Nhóm công cụ | Backend (`backend/`) | Frontend (`frontend/`) & Hệ thống |
| :--- | :--- | :--- |
| **Unit Test Framework** | **JUnit 5 (Jupiter)**, **Mockito**, **AssertJ** | **Vitest `5.0.5`** (`vi.fn`, `vi.spyOn`, `vi.stubGlobal`) |
| **Integration & API Test** | **Spring Boot Test**, **Spring Security Test** (`MockMvc`, `WebTestClient`), **H2 Database** (PostgreSQL mode), **LocalStack AWS SDK v2 SQS** | **Stoplight Prism** (OpenAPI Mock), kiểm thử tích hợp client `openapi-fetch` / `axios` / `fetch` |
| **Architecture & Static Gate** | **ArchUnit `1.3.0`** (`ArchitectureBoundaryTest`) | **TypeScript `tsc --noEmit`**, **Oxlint `1.81.0`**, **Prettier** |
| **Code Coverage Tool** | **JaCoCo Maven Plugin `0.8.12`** (HTML/XML/CSV report & rule check) | **`@vitest/coverage-v8` `5.0.5`** (Text/HTML/JSON-summary) |
| **End-to-End (E2E) Tool** | — | **Playwright `1.64.1`** (Chromium) |
| **Performance / Load Test** | Node.js concurrency harness (`backend/performance/enrollments.mjs`) | **Grafana k6 `v0.55.0`** (`tests/load/k6-heartbeat.js`, `k6-quiz-concurrency.js`) |
| **Security Scanning** | **Trivy** (FS & Docker image), **Gitleaks** (Secret scan) | **Trivy** (FS & Nginx image) |
| **Quản lý Test Case & Bug** | Markdown (`test-plan.md`, `bug-report.md`) & Excel (`Test_Case_Specification.xlsx`) | Thư mục bằng chứng lỗi `docs/testing/evidence/` |

---

## 5. Chiến lược & Lịch trình Kiểm thử Dự kiến

| Giai đoạn | Hạng mục công việc | Thời lượng dự kiến | Đầu ra (Deliverables) |
| :--- | :--- | :--- | :--- |
| **Giai đoạn 1: Phân tích & Lập kế hoạch** | Rà soát kiến trúc codebase, OpenAPI contracts, phân tích luồng nghiệp vụ, xác định rủi ro và thiết kế Test Cases. | Ngày 1 – Ngày 2 | `docs/testing/test-plan.md`, `docs/testing/Test_Case_Specification.xlsx`, khung `bug-report.md`. |
| **Giai đoạn 2: Thiết lập Framework & Unit Testing** | Chuẩn hóa cấu hình JaCoCo (Backend) và Vitest V8 Coverage (Frontend); viết Unit Tests cho toàn bộ tầng Services, Validators, Utils, Listeners và Frontend API modules. | Ngày 3 – Ngày 5 | Bộ Unit Tests đạt độ bao phủ tầng business logic **60% – 80%+**. |
| **Giai đoạn 3: Integration Testing (API, DB, Queue/Cloud)** | Viết Integration Tests cho các REST Controllers + Security RBAC, JPA Repository/DB transactions, Gateway filters, và luồng Outbox → SQS → Consumer / RabbitMQ Email. | Ngày 6 – Ngày 8 | Bộ Integration Tests tự động chạy độc lập không ảnh hưởng dữ liệu thật. |
| **Giai đoạn 4: Thực thi Test Suite, Ghi nhận & Xử lý Lỗi** | Chạy toàn bộ test suite, xuất báo cáo Coverage, phân loại lỗi code test và bug thật của sản phẩm, cập nhật Defect Log và kiểm thử hồi quy (Re-test). | Ngày 9 – Ngày 10 | `docs/testing/bug-report.md`, `docs/testing/README.md`, báo cáo JaCoCo & Vitest HTML/CLI. |
| **Giai đoạn 5: Kiểm thử E2E, Tải & Nghiệm thu Staging** | Chạy Playwright E2E smoke tests và k6 load tests trên môi trường tích hợp/Staging trước khi phát hành Production. | Ngày 11 – Ngày 12 | Báo cáo nghiệm thu chất lượng (Sign-off) phục vụ Release. |

---

## 6. Tiêu chí Bắt đầu & Tiêu chí Dừng / Nghiệm thu

### 6.1. Tiêu chí Bắt đầu Kiểm thử (Entry Criteria)
1. Mã nguồn của các module trong phạm vi (`core-model`, `api-gateway`, `core-lms-service`, `worker-service`, `frontend`) biên dịch thành công (`mvn test-compile` và `npm run type-check` không lỗi).
2. Tài liệu đặc tả API (`openapi/*.yaml`), lược đồ CSDL (`V1`–`V6` SQL / JPA Entities) và quy tắc nghiệp vụ đã được xác định rõ ràng.
3. Môi trường kiểm thử và công cụ đo độ bao phủ (**JUnit 5 + JaCoCo** cho Backend, **Vitest + Coverage V8** cho Frontend) sẵn sàng kích hoạt bằng dòng lệnh.
4. Dữ liệu kiểm thử được cô lập hoàn toàn bằng Mock / In-memory DB / LocalStack, không kết nối tới CSDL Production.

### 6.2. Tiêu chí Dừng Kiểm thử / Nghiệm thu (Exit Criteria)
1. **Tỷ lệ thực thi & Happy Path:** **100% các kịch bản luồng chính (Happy Path) đạt trạng thái Pass**; toàn bộ bộ Unit Test & Integration Test trong test suite thực thi xanh (0 failed tests).
2. **Chất lượng lỗi (Defect Threshold):** **0 lỗi mức độ `Critical` hoặc `High` còn ở trạng thái mở (`Open`)** khi nghiệm thu phát hành; mọi lỗi phát hiện trong quá trình kiểm thử đều được ghi nhận đầy đủ vào `docs/testing/bug-report.md` kèm mức độ nghiêm trọng và các bước tái hiện, có xác nhận phương án xử lý trước khi chỉnh sửa mã nguồn chính.
3. **Độ bao phủ mã nguồn (Code Coverage):** Đạt **từ 60% đến 80% (hoặc cao hơn)** trên tầng **business logic** ở cả Backend (`service`, `util`, `controller`, `listener` đo bằng JaCoCo) và Frontend (`src/api`, `src/lib` đo bằng Vitest V8).
4. **Tài liệu bàn giao hoàn chỉnh:** Đầy đủ `test-plan.md`, `Test_Case_Specification.xlsx`, `bug-report.md` (kèm thư mục `evidence/`) và hướng dẫn thực thi kiểm thử + xuất báo cáo coverage trong `docs/testing/README.md`.

---

## 7. Rủi ro Kỹ thuật & Biện pháp Giảm thiểu

| Rủi ro | Mức độ | Biện pháp giảm thiểu của QA |
| :--- | :--- | :--- |
| Môi trường CI/Local không phải lúc nào cũng bật sẵn Docker (PostgreSQL, Redis, RabbitMQ, LocalStack). | Cao | Thiết kế bộ test tự động chạy bằng H2 PostgreSQL-compatibility mode, in-memory TransactionManager và mock/stub cho SQS/Redis/SMTP; các test cần Docker thật (`EnrollmentPostgresTest`, `LocalStackSqsIntegrationTest`) tự động kiểm tra điều kiện môi trường (`@EnabledIfEnvironmentVariable` / `Assumptions.assumeTrue`). |
| Sai lệch hợp đồng API giữa Frontend và Backend (mã lỗi, enum, route qua API Gateway). | Cao | Viết test kiểm tra sát từng mã lỗi (`ErrorCode`), enum và route predicate của `api-gateway`; ghi nhận ngay các điểm lệch hợp đồng vào `bug-report.md`. |
| Xung đột dữ liệu khi nhiều học viên ghi danh cùng lúc vào khóa học giới hạn chỗ (`capacity`). | Trung bình | Kiểm thử khóa bi quan (`findByIdForUpdate`) trong Unit/Integration test và sử dụng script bắn tải đồng thời `backend/performance/enrollments.mjs` ở giai đoạn kiểm thử tải. |
