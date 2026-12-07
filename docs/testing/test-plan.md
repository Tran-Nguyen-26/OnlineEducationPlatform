# Kế hoạch Kiểm thử Phần mềm (Master Test Plan) — Online Education Platform (OEP Waves 1–5)

**Phiên bản tài liệu:** 2.0 (Kiểm thử toàn diện bản `dev-2` @ `8c6dbb95` — Waves 1–5)  
**Ngày lập:** 07/12/2026  
**Người lập:** QA Engineer  
**Nhánh mã nguồn kiểm thử:** `dev-2` (`8c6dbb95` — tích hợp đầy đủ Waves 1–5: Identity/Privacy, Course Authoring & HLS Media, Mass Exam & Blind Grading, AI RAG Tutor & Open Badges 3.0, Prod Cloud Infra)

---

## 1. Giới thiệu & Mục tiêu Kiểm thử

Tài liệu **Master Test Plan** này xác lập phạm vi, chiến lược, môi trường, công cụ tự động hóa, lịch trình và tiêu chí nghiệm thu chất lượng (Release Gate) cho hệ thống **Online Education Platform (OEP)** sau khi hợp nhất toàn bộ kiến trúc **Waves 1–5** trên nhánh `dev-2`.

Mục tiêu cốt lõi của đợt kiểm thử toàn diện:
1. Xác minh tính đúng đắn của toàn bộ luồng nghiệp vụ chính (**Happy Paths**) và các trường hợp biên/ngoại lệ/bảo mật (**Edge & Negative Cases**) trên cả 6 thành phần: `api-gateway`, `core-lms-service`, `assessment-service`, `worker-service`, `ai-tutor` (Python RAG M7) và `frontend` (React 19).
2. Đối chiếu (Re-test) danh sách 13 lỗi của phiên bản cũ và phát hiện sớm các lỗi kiến trúc, phân quyền, toàn vẹn kỳ thi, rò rỉ dữ liệu cá nhân (PDPD) hoặc lệch hợp đồng tích hợp giữa các microservice trên bản `dev-2` mới.
3. Thiết lập và vận hành tự động bộ **Unit Test + Integration Test + Code Coverage** (đạt mục tiêu **60%–80%+** trên tầng business logic) và bộ **Automation E2E Test (Playwright)** có tự động lưu ảnh chụp màn hình (`.png`) và video quay màn hình (`.webm`) vào `docs/testing/evidence/`.

---

## 2. Phạm vi Kiểm thử (Scope of Testing)

### 2.1. Trong phạm vi (In-Scope) — Dựa trên các Module thực tế trong Repo `dev-2`

| Mã Module | Tên Module / Dịch vụ | Thành phần mã nguồn thực tế | Nội dung kiểm thử trọng tâm |
| :--- | :--- | :--- | :--- |
| **M0 - Gateway** | API Gateway & Edge Security | `backend/api-gateway` (`SecurityConfig`, `TokenRevocationFilter`, `PasswordChangeGuardFilter`, `ExamPanicModeFilter`, `IdempotencyFilter`, `RateLimitConfig`) | Định tuyến `/api/**`, xác thực RS256 JWKS, thu hồi JTI/`revoked-after` qua Redis, chặn `must_change_password`, Exam Panic Mode (`503`), Idempotency-Key và Rate Limiting. |
| **M1 - IAM & Privacy** | Định danh, OTP, Thiết bị & Bảo vệ Dữ liệu Cá nhân | `core-lms-service` (`AuthService`, `EmailVerificationService`, `AccountPrivacyService`, `DataPrivacyService`, `AdminUserService`) & `frontend/src/auth/*` | Đăng ký học viên + chấp thuận PDPD/Heartbeat, xác thực OTP 6 số, kích hoạt tài khoản `DORMANT`, giới hạn 3 thiết bị, đổi mật khẩu lần đầu, Root Admin quản trị tài khoản, xuất/ẩn danh hóa dữ liệu cá nhân (Luật 91/2025). |
| **M2 - Authoring & Media** | Quản trị Học liệu, Multipart Upload & HLS Streaming | `core-lms-service` (`AdminCourse*`, `AdminLessonContentService`, `HlsPlaylistService`, `StreamHeartbeatService`, `CdnUrlSigner`) & `worker-service` (`TranscodeListener`, `VideoTranscoder`) | Tạo/import ZIP cấu trúc khóa học, kiểm tra điều kiện xuất bản 2 lớp, S3 Multipart Upload `>100 MiB`, chuyển mã FFmpeg HLS 720p/360p, phụ đề `.srt -> .vtt`, ký URL CloudFront RSA, khóa 1 luồng xem đồng thời (`stream:lock`) & giới hạn 15h/tháng chế độ `ARCHIVED_STATIC`. |
| **M3 - Enrollment** | Ghi danh Cohort, Mã mời / QR & Tiến độ Học tập | `core-lms-service` (`EnrollmentService`, `AdminInviteCodeService`, `WaitlistService`, `LessonAccessService`, `FastTrackEvaluationService`) | Ghi danh bằng mã mời / QR deep-link, danh sách chờ tự động đôn chỗ (`Waitlist`), mã gia hạn (`EXTENSION`), mở khóa bài học tuần tự (`SEQUENTIAL`), miễn bài học qua `PRE_TEST >= 85%` (`Fast-Track`), học phí & miễn giảm (`Waiver`). |
| **M4 - Assessment** | Động cơ Thi cử, Mass Exam, Tự luận & Phúc khảo Độc lập | `assessment-service` (`QuizAttemptService`, `TeacherGradingService`, `AppealService`, `GradebookService`, `EssayDocumentValidator`, `ActiveExamLockService`) & `worker-service` (`ExamSubmissionListener`) | `PRE_TEST`, `MINI_QUIZ` (gợi ý Socratic), `POST_TEST` (chờ 24h + xem lại 100% video), `MASS_EXAM` (pre-warm Redis, chặn vào muộn >15p, đồng bộ nháp offline `examDraftStore`, chấm bất đồng bộ qua RabbitMQ), chấm bài ẩn danh (`Blind Grading`) với khóa phiên 30 phút (`claim`/`lockToken`), chấm theo Rubric và phúc khảo độc lập (cảnh báo lệch `>15%`, Root Admin xử lý ngoại lệ). |
| **M5 - Badges & Analytics** | Khảo sát CSAT/NPS, Chứng chỉ Open Badges 3.0 & Phân tích Học thuật | `core-lms-service` (`CourseCompletionService`, `OpenBadgeService`, `CertificateService`, `CourseAnalyticsService`, `CourseSurveyController`) | Cổng khảo sát CSAT/NPS trước khi cấp chứng chỉ, ký số RS256 Open Badges 3.0 JSON-LD, tra cứu công khai qua mã/QR ẩn email học viên, thống kê Drop-off, chỉ số Hake Learning Gain, mức độ đạt chuẩn đầu ra (LO Mastery) & AI FinOps. |
| **M6 - Async & Ops** | Transactional Outbox, RabbitMQ Workers & Vận hành | `worker-service` (`OutboxRelay`, `NotificationListener`, `EmailListener`, `EmailSender`, `ScoreSyncListener`, `MassExamAutoFinalizeScheduler`) & `AdminOpsController` | Outbox relay với Publisher Confirms & Returns, phân phối thông báo in-app/SMTP email, tự động thu bài `MASS_EXAM` hết giờ, giám sát hàng đợi Outbox/DLQ và bật/tắt Exam Panic Mode. |
| **M7 - AI Tutor** | Trợ lý Học tập AI RAG, Kiểm soát Phạm vi & Giải thích Lỗi sai | `ai-tutor` (Python FastAPI + `pgvector` + RabbitMQ indexer) & `core-lms-service` (`AiTutorAccessPolicy`, `AiTutorProxyService`, `MistakeExplanationService`) | Xác thực HS256 JWT ngắn hạn + chống phát lại `jti`, khóa AI xuyên khóa học khi đang thi (`active_exam`), trích xuất/băm nhỏ PDF/DOCX/MD/JSON/VTT/SRT, truy hồi vector theo `lesson_scope_sha256` & mốc thời gian video `±90s`, hạn mức 20 câu/24h, dự phòng Circuit Breaker Top-3 trích dẫn và giải thích câu trả lời sai theo phương pháp Socratic. |

### 2.2. Ngoài phạm vi (Out-of-Scope)
- Kiểm thử cổng thanh toán trực tuyến tự động bên thứ ba (VNPay/MoMo/Stripe) — theo BRD, hệ thống quản lý sổ cái học phí và biên lai thu thủ công qua Admin (`AdminFinanceController`).
- Kiểm thử tải thực tế 500 CCU trực tiếp trên hạ tầng AWS ECS Fargate Production (được đánh giá cấu hình qua kiểm thử IaC/Terraform `infra/aws/ecs-managed` và giữ ở danh mục kiểm thử hiệu năng môi trường Cloud thật trước Go-Live).
- Ứng dụng di động gốc (Native iOS/Android) — chỉ kiểm thử Responsive Web App trên trình duyệt.

---

## 3. Môi trường Kiểm thử (Test Environments)

| Thành phần | Môi trường Local / Tự động hóa QA (Thực thi hiện tại) | Môi trường Docker Compose (`backend/docker-compose*.yml`) | Môi trường Cloud / Staging (`infra/aws/`) |
| :--- | :--- | :--- | :--- |
| **Hệ điều hành** | Windows 11 x64 (PowerShell) | Linux Containers (`eclipse-temurin:21-jre`, `python:3.12-slim`, `nginx`) | AWS `ap-southeast-2` (Ubuntu 24.04 EC2 Demo / ECS Fargate) |
| **Backend Runtime** | OpenJDK `21` + Apache Maven `3.9.9` (`Spring Boot 3.3.5`, `Spring Cloud 2023.0.3`) | 4 Java containers (`:8080`, `:8081`, `:8082`, `:8083`) | ECS Fargate 8 services + Application Load Balancer |
| **AI Tutor Runtime** | Python `3.14.7` (`venv` cô lập, `FastAPI`, `PyJWT`, `pypdf`, `psycopg`, `pgvector`) | Python `3.12` + `uv 0.11.28` (`ai-tutor-api :8000`, `ai-index-consumer`, `ai-index-worker`) | ECS Fargate `ai-tutor-*` + Gemini / Groq / Jina providers |
| **Frontend & Browser** | Node.js `v24.21.0`, Vite `8.3.4`, Chromium `156.0.8078.4` (`Playwright v1.64.1`) | Nginx SPA container (`:5173` / `:80`) | CloudFront HTTPS CDN + OAC Signed Media (`/hls/*`) |
| **Cơ sở dữ liệu & Hạ tầng** | H2 In-Memory, MockMvc/WebTestClient, Mocked Redis/RabbitMQ/S3 & Stateful API Mock | PostgreSQL `16.14` (Primary/Replica) + `pgvector:0.8.7-pg17` (`oep_ai`), Redis `7`, RabbitMQ `3.13`, MinIO | Amazon RDS PG16 + RDS PG17 (`pgvector`), ElastiCache Redis 7.1, Amazon MQ RabbitMQ, Private S3 |
| **Xử lý Media** | FFmpeg `9.1-full_build` & Apache PDFBox `3.0.3` | FFmpeg trong `worker-service` container | Worker Fargate / EC2 transcode -> S3 -> CloudFront |

---

## 4. Công cụ Kiểm thử Sử dụng (Testing Tools)

| Nhóm kiểm thử | Công cụ / Thư viện | Mục đích sử dụng trong dự án |
| :--- | :--- | :--- |
| **Backend Unit & Integration** | `JUnit 5`, `Mockito`, `AssertJ`, `Spring Boot Test`, `MockMvc`, `WebTestClient`, `Spring Security Test`, `H2` | Kiểm thử đơn vị toàn bộ tầng `service/**`, kiểm thử tích hợp chuỗi bộ lọc bảo mật JWT/RBAC, Rate Limit, Outbox và xử lý tài liệu PDF/DOCX. |
| **Backend Code Coverage** | `JaCoCo Maven Plugin 0.8.12` | Tự động thu thập chỉ số bao phủ dòng lệnh/nhánh (`jacoco.xml` & HTML report) cho cả 5 module Maven trong pha `verify`. |
| **AI Tutor Unit & API Test** | `pytest`, `pytest-cov`, `FastAPI TestClient`, `httpx` | Kiểm thử xác thực HS256 assertion, chống replay `jti`, tách đoạn PDF/DOCX/VTT/SRT, luồng RAG JSON/SSE, Circuit Breaker và xuất báo cáo coverage `coverage.json`. |
| **Frontend Unit & Coverage** | `Vitest 3.1.1`, `@testing-library/react`, `jsdom`, `@vitest/coverage-v8` | Kiểm thử logic `apiClient` (retry/401 refresh/idempotency), `tokenStore`, `examDraftStore`, `AuthContext`, `ProtectedRoute`, cùng các component Waves 1–5. |
| **Automation E2E & Evidence** | `Playwright Test 1.64.1` (Chromium) | Tự động hóa kiểm thử đầu-cuối đa vai trò (Guest, Student, Instructor, Root Admin), tự động chụp ảnh `.png` và quay video `.webm` lưu vào `docs/testing/evidence/`. |
| **Quản lý Đặc tả Test Case** | Python `openpyxl 3.1.5` | Sinh tự động file đặc tả `docs/testing/Test_Case_Specification.xlsx` chuẩn định dạng bảng, dropdown trạng thái và trang tổng hợp `Summary`. |

---

## 5. Lịch trình Kiểm thử Dự kiến theo Giai đoạn (Test Schedule)

| Giai đoạn | Hạng mục công việc | Đầu ra bàn giao | Trạng thái |
| :--- | :--- | :--- | :---: |
| **Giai đoạn 1: Phân tích & Lập kế hoạch** | Quét toàn bộ kiến trúc `dev-2` (`Waves 1–5`), đối chiếu 13 bug cũ, lập Test Plan, thiết kế bộ 72 Test Cases và khung Defect Log. | `docs/testing/test-plan.md`, khung `Test_Case_Specification.xlsx`, `bug-report.md` | Hoàn thành |
| **Giai đoạn 2: Unit & Integration Testing** | Thiết lập `JaCoCo`, `pytest-cov`, `Vitest V8`; xây dựng & chạy toàn bộ Unit/Integration Test cho Backend (5 modules), AI Tutor và Frontend; ghi nhận bằng chứng `.log` các bug phát hiện. | Báo cáo Coverage đạt **70%–89%+** tầng nghiệp vụ; `10` file `.log` bằng chứng lỗi Backend/AI/FE | Hoàn thành |
| **Giai đoạn 3: E2E Automation Testing** | Thiết lập `Playwright v1.64.1` trên Chromium; viết và thực thi 12 kịch bản E2E cho các luồng Happy Path & tái hiện lỗi UI thực tế. | `frontend/e2e/*.spec.ts`, `10` ảnh `.png` & `2` video `.webm` trong `docs/testing/evidence/` | Hoàn thành |
| **Giai đoạn 4: Tổng kết & Đánh giá Nghiệm thu** | Cập nhật kết quả thực tế vào `Test_Case_Specification.xlsx`, chốt danh sách 15 bug trong `bug-report.md`, lập `test-summary-report.md` và hướng dẫn chạy test `README.md`. | Bộ 5 tài liệu nghiệm thu QA hoàn chỉnh trong `docs/testing/` | Hoàn thành |
| **Giai đoạn 5: Vá lỗi & Kiểm thử Hồi quy (Regression)** | Đội phát triển khắc phục các lỗi `Critical` / `High` đang mở; QA chạy lại toàn bộ suite tự động + bấm tay các kịch bản hạ tầng AWS/thiết bị vật lý trước Release. | Bản ứng viên phát hành (Release Candidate) đạt 100% Exit Criteria | Chờ Dev vá lỗi |

---

## 6. Tiêu chí Bắt đầu & Tiêu chí Dừng / Nghiệm thu (Entry & Exit Criteria)

### 6.1. Tiêu chí Bắt đầu Kiểm thử (Entry Criteria)
1. Nhánh `dev-2` đã hợp nhất đầy đủ mã nguồn **Waves 1–5** (`8c6dbb95`) và biên dịch thành công trên Java 21, Python 3.11+ và Node.js (`tsc --noEmit` đạt 0 lỗi).
2. Các hợp đồng lược đồ cơ sở dữ liệu Flyway (`V1`–`V12` trên `oep`) và Migration runner (`V1`–`V9` trên `oep_ai`) đồng bộ với tầng Entity/Domain.
3. Công cụ đo độ bao phủ mã nguồn (`JaCoCo`, `pytest-cov`, `@vitest/coverage-v8`) và trình duyệt tự động hóa (`Playwright Chromium`) hoạt động ổn định, không can thiệp dữ liệu thật.

### 6.2. Tiêu chí Dừng Kiểm thử / Nghiệm thu Phát hành (Exit Criteria — Release Gate)
Hệ thống chỉ được kết luận **ĐẠT ĐIỀU KIỆN RELEASE (GO)** khi thỏa mãn **đồng thời cả 3 tiêu chí bắt buộc** sau:
1. **Tiêu chí 1 — Tỷ lệ Happy Path:** **100% kịch bản kiểm thử luồng nghiệp vụ chính (Happy Path)** thực thi đạt trạng thái **Pass** (không bị chặn hoặc sai lệch kết quả trên giao diện/API).
2. **Tiêu chí 2 — Chất lượng Lỗi tồn đọng (Zero Critical/High Open Defects):** **0 lỗi mức độ `Critical` và `0` lỗi mức độ `High`** còn ở trạng thái `Open` (tất cả lỗi `Critical`/`High` phải được khắc phục, kiểm thử lại `Re-tested` và đóng `Closed`; các lỗi `Medium`/`Low` nếu còn mở phải có phương án giảm thiểu được phê duyệt).
3. **Tiêu chí 3 — Độ bao phủ Mã nguồn (Code Coverage):** Độ bao phủ mã nguồn (**Code Coverage**) trên **tầng Business Logic** (`service`, `listener`/`outbox`/`scheduler`/`video`, `gateway/config`, `oep_ai_tutor` runtime, `frontend/src/{lib,auth}`) đạt tối thiểu **từ 60% đến 80%** (hoặc cao hơn) được trích xuất tự động từ báo cáo công cụ đo.

---

## 7. Rủi ro Kỹ thuật & Phương án Giảm thiểu (Risks & Mitigation)

| Rủi ro nhận diện | Mức độ | Phương án giảm thiểu của QA |
| :--- | :---: | :--- |
| Môi trường máy trạm Windows không cài Docker khiến các test `@Testcontainers` và `@pytest.mark.integration` bị bỏ qua (`skipped`). | Cao | Bổ sung đầy đủ các bộ Unit Test cô lập + Integration Test dùng `@WebMvcTest`, `WebTestClient`, `FastAPI TestClient`, in-memory state/mocks để vẫn kiểm chứng 70%–89% logic nghiệp vụ mà không phụ thuộc Docker daemon. |
| Khác biệt hệ điều hành Windows vs Linux trong xử lý đường dẫn file (ví dụ `Path.toString()` sinh dấu `\` trong FFmpeg HLS). | Trung bình | Thực thi trực tiếp `VideoTranscoderTest` với `ffmpeg` thật trên Windows, phát hiện và ghi nhận sớm lỗi `BUG-012` trước khi ảnh hưởng môi trường dev cục bộ của nhóm. |
| Xung đột hợp nhất nhánh lớn (`Waves 1–5` merge vào `dev-2`) gây lệch tên trường JSON (`snake_case` vs `camelCase`) hoặc lệch hàm tạo prompt giữa các service. | Rất cao | Xây dựng các bài kiểm thử đặc tả lỗi liên dịch vụ (Contract/Defect Characterization Tests) đối chiếu trực tiếp payload JSON giữa `assessment-service`, `core-lms-service`, `worker-service`, `ai-tutor` và `frontend`. |
