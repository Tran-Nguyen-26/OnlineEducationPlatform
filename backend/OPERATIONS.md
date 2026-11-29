# OPERATIONS.md — Sổ tay vận hành

Dành cho người chạy hệ thống (local prod-like hoặc AWS). Cấu hình/triển khai xem `DEPLOYMENT.md`. Quy chuẩn nghiệp vụ & SLO mục tiêu xem [BRD v1.4](../docs/BRD_Project8_OEP.md).

## 1. Cổng và endpoint vận hành

| Thành phần | Dev | Prod (container) |
|---|---|---|
| Ứng dụng (nginx → gateway) | 5173 (Vite) → 8080 | 8088 (local) / 80 sau CloudFront |
| Health / readiness | `:808x/actuator/health` | **`:9090`** `/actuator/health/{liveness,readiness}` (chỉ trong mạng nội bộ) |
| Metrics Prometheus | `:808x/actuator/prometheus` | `:9090/actuator/prometheus` |
| OpenAPI / Swagger | `:8081`, `:8082` `/v3/api-docs`, `/swagger-ui.html` | tắt |
| RabbitMQ UI | 15673 | 127.0.0.1:15674 |
| Grafana / Prometheus / Jaeger | `--profile observability` | cùng profile: 3000 / 9091 / 16686 |

API công khai có thêm tiền tố phiên bản: `/api/v1/...` ≡ `/api/...` (gateway viết lại đường dẫn).

## 2. Đường truyền thông báo (outbox → RabbitMQ → worker)

1. Service ghi `outbox_events` **trong cùng transaction** với thay đổi nghiệp vụ (RabbitMQ chết không làm hỏng nghiệp vụ).
2. `worker-service` (`OutboxRelay`, mỗi 1 s, `FOR UPDATE SKIP LOCKED`) gửi lên RabbitMQ có publisher confirm; lỗi → thử lại với backoff, sau 10 lần → `FAILED`.
3. Consumer in-app thử 5 lần; hỏng nữa → hàng đợi chết `oep.worker.notification.dlq` *(riêng kênh gửi Email SMTP sẽ được nâng cấp theo BRD v1.4 để không nuốt lỗi và thực hiện Retry 3 lần + DLQ; hàng đợi AI Tutor cũng có DLQ riêng `oep.ai-tutor.index.dlq`)*.

Theo dõi và xử lý: **Admin → Vận hành** (`/admin/ops`, tự làm mới 5 s).

| Việc | Cách làm |
|---|---|
| Xem tồn đọng | `GET /api/admin/ops/status` → outbox pending/failed, độ tuổi cũ nhất, độ sâu hàng đợi (`notificationQueue`, `deadLetterQueue`, `examSubmissionQueue`), trạng thái `examPanicMode` |
| Gửi lại outbox lỗi | nút "Gửi lại" hoặc `POST /api/admin/ops/outbox/retry-failed` |
| Phát lại DLQ | nút "Phát lại" hoặc `POST /api/admin/ops/dlq/replay?max=200` (sau khi đã sửa nguyên nhân) |
| Cảnh báo | `monitoring/alerts.yml`: `OutboxBacklog` (>100 trong 5 phút), `DeadLetterQueueNotEmpty` |

### 2b. Vận hành Kỳ thi Đồng loạt (`MASS_EXAM`), Pre-warm, `W01` & Exam Panic Mode (Wave 3)

| Thành phần / Runbook | Chi tiết vận hành |
|---|---|
| Pre-warm đề thi (`exam:prewarm:*`) | Trước giờ thi `T_start`, Admin bấm Pre-warm hoặc gọi `POST /api/admin/quizzes/{quizId}/prewarm` để nạp đề công khai (`exam:prewarm:{quizId}`) và đáp án chấm (`exam:prewarm:key:{quizId}`, TTL 24h) vào Redis, giảm tải đọc DB khi 500 CCU vào phòng thi đồng loạt. |
| Hàng đợi chấm thi `W01` (`oep.worker.exam-submission`) | `QuizAttemptService` đẩy `ExamSubmissionQueuedEvent` qua Outbox khi nộp `MASS_EXAM` (`202 Accepted`); `ExamSubmissionListener` (`4–8` consumer, prefetch `10`, Hikari pool `20`) chấm idempotent từ `exam:draft:{attemptId}` (fallback DB), dọn `active_exam:{userId}` và đẩy tin lỗi vào `oep.worker.exam-submission.dlq`. `MassExamAutoFinalizeScheduler` (`@SchedulerLock`, mỗi 15s) tự chốt các bài còn `IN_PROGRESS` sau `T_end + 30s` sang `AUTO_FINALIZED`. |
| Exam Panic Mode (`system:exam-panic`) | Khi CPU/DB căng thẳng trong kỳ thi, Admin bật qua **Admin → Vận hành** (`/admin/ops`) hoặc `PUT /api/admin/ops/exam-panic` (`{ enabled, reason, ttlMinutes? }`, ghi `AuditLog(TOGGLE_EXAM_PANIC_MODE)`). `ExamPanicModeFilter` (`Ordered.HIGHEST_PRECEDENCE + 15`, cache 1s, fail-open nếu Redis lỗi) chỉ cho qua `/api/auth/**`, `/api/quizzes/**`, `/api/attempts/**`, `/api/admin/ops/**`, `/actuator/**` và `OPTIONS`; các route khác trả `503 EXAM_PANIC_MODE` + `Retry-After: 15`. |
| Khóa chấm bài (`ClaimExpiryScheduler`) | `ClaimExpiryScheduler` (`@SchedulerLock`, mỗi 60s trong `assessment-service`) tự giải phóng các bản ghi `assignment_submissions` có `status = CLAIMED` đã quá `claim_expires_at` (30 phút không có heartbeat 5m) về `PENDING_REGRADE` hoặc `SUBMITTED`. |
| Kiểm thử tải 500 CCU (`k6`) | Kịch bản `backend/loadtest/mass-exam-500.js`: nạp 500 tài khoản (`seed-users.sql -v n=500`), chạy `USERS=500 STUDENTS=500 loadtest/run.sh mass-exam-500` (login warmup → đồng loạt start trúng prewarm → `PUT /draft` → `0–10s` jitter → `200`/`202` submit + poll `/status`). Ngưỡng đạt: start/submit `p95 < 1.5s`, draft/status `p95 < 500ms`, `>= 99%` chấm xong, tỷ lệ lỗi `< 1%`. |

## 3. Sao lưu và phục hồi

```bash
scripts/backup.sh ./backups                         # pg_dump nén, giữ 14 bản mới nhất
scripts/restore.sh backups/oep-<time>.sql.gz         # khôi phục vào DB mới oep_restore để kiểm tra (restore drill)
```
Nên diễn tập khôi phục trước buổi demo. Trên AWS dùng thêm snapshot RDS tự động (7 ngày, đã bật trong Terraform).

## 4. Khóa JWT và thu hồi token

- Khóa ký RS256: `JWT_PRIVATE_KEY_FILE` (hoặc `JWT_PRIVATE_KEY_PEM` từ secret manager). `kid` = thumbprint, JWKS tại `/.well-known/jwks.json` (nội bộ).
- **Xoay khóa:** tạo khóa mới → đặt làm `JWT_PRIVATE_KEY_FILE`, đưa **public key cũ** vào `JWT_PREVIOUS_PUBLIC_KEY_FILES` trong ≥15 phút (TTL access token) → gỡ khóa cũ.
- **Thu hồi:** vô hiệu hóa user, đổi/đặt lại mật khẩu, ẩn danh → Redis `oep:revoked-after:{userId}`; đá thiết bị cũ khi vượt 3 thiết bị hoặc thu hồi thiết bị lẻ → `oep:revoked-jti:{jti}`; gateway trả 401 `TOKEN_REVOKED` ngay lập tức.
- **Khóa đăng nhập:** 5 lần sai liên tiếp → khóa 15 phút (429 `TOO_MANY_ATTEMPTS`), ghi `LOGIN_FAILED` / `ACCOUNT_LOCKED` vào nhật ký. Mở khóa sớm: xóa key `oep:login-lock:<email>` trong Redis.
- **Dev OTP / Mailpit & Email cấp tài khoản:** Trong profile `dev` cho phép `oep.auth.dev-otp-log-enabled=true` (tự động bị `ProdSecretsGuard` chặn khởi động nếu bật ở `prod`). Dùng `docker compose --profile mail up -d` để bật Mailpit UI (`:8025`, SMTP `:1025`) kiểm tra email OTP/Dormant và email `ACCOUNT_PROVISIONED` (gửi trực tiếp qua `EventNotifier.sendEmailDirect` khi Admin tạo tài khoản ở `AdminUserService.createAccount` hoặc ghi danh hàng loạt `BulkEnrollRowService.processRow`).
- **Giới hạn Fair-Use `ARCHIVED_STATIC`:** Học viên ở trạng thái `ARCHIVED_STATIC` (hoặc `ACTIVE` đã quá `access_expires_at`) bị giới hạn 15 giờ xem video/tháng (**54.000 giây**) theo key Redis `archived:watch:{userId}:{yyyyMM}` (tháng UTC, TTL 40 ngày). Hệ thống cảnh báo từ 12 giờ (`43.200s`, `archivedQuotaWarning=true`) và trả `429 ARCHIVED_FAIR_USE_EXCEEDED` khi chạm ngưỡng 54.000s (kiểm tra cả trước khi cấp HLS/video URL lẫn khi nhận heartbeat).

## 5. Giới hạn tốc độ và idempotency (gateway)

| Nhóm | Giới hạn |
|---|---|
| Mặc định (mỗi route chính) | 20 req/s/người dùng (burst 40); người chưa đăng nhập tính theo IP **thật** của máy khách |
| `/api/auth/login,register,forgot-password,reset-password,refresh,verify-email,resend-verification,dormant/**` | 5 req/s/IP, burst 60 (`AUTH_RATE_REPLENISH`, `AUTH_RATE_RATE_BURST` / `AUTH_RATE_BURST`) — đủ cho cả lớp sau một NAT; chống dò mật khẩu bằng khóa tài khoản |
| Nộp quiz/bài tập | 5 req/s (burst 15) |
| Xin URL upload | 2 req/s (burst 10) |

429 luôn kèm `Retry-After`. Mọi `POST/PUT/PATCH` có header `Idempotency-Key` (frontend tự gửi): lặp lại → phản hồi đầu tiên + `Idempotent-Replay: true`; cùng key khác nội dung → 422; đang xử lý → 409. Lưu 24 h trong Redis. Client đồng thời gửi `X-Device-Id`, `X-Device-Info` và `X-Stream-Session-Id` để phục vụ giới hạn 3 thiết bị, khóa thi 1 thiết bị và khóa 1 luồng HLS.

## 6. Dữ liệu cá nhân và lưu giữ

| Chức năng | Endpoint / nơi |
|---|---|
| Người dùng tải dữ liệu của mình | `GET /api/users/me/export` (nút trong trang Hồ sơ) |
| Người dùng tự khóa ngay / yêu cầu xóa tài khoản | `POST /api/users/me/privacy-requests` (`LOCK` khóa ngay `ACTIVE → DISABLED`; `DELETE` gửi `PENDING` chờ Admin duyệt tại `/admin/privacy-requests`) |
| Admin ẩn danh tài khoản (không hoàn tác; giữ điểm/ghi danh; cấm áp dụng với Root Admin `is_root_admin=true` theo BRD v1.4) | `POST /api/admin/users/{id}/anonymize` (hoặc duyệt `DELETE` request) |
| Job lưu giữ dữ liệu 03:00 hằng ngày | `RetentionScheduler`: thông báo >180 ngày, outbox đã gửi >7 ngày, refresh token hết hạn >30 ngày (`oep.retention.*`), bản ghi đăng nhập *thành công* >90 ngày (`oep.retention.login-audit-days`). Không đụng điểm, ghi danh, chứng chỉ, và phần còn lại của nhật ký. |
| Job ngủ đông 24 tháng (`DormantAccountScheduler`) | `W05` dùng `@SchedulerLock`: chuyển tài khoản không phải Root Admin không hoạt động ≥ 24 tháng (`oep.privacy.dormant-months`) sang `DORMANT`, thu hồi token, xóa `video_heartbeat_logs` theo NĐ 356/2025/NĐ-CP và gửi email qua Outbox. |
| Job hết hạn thời gian học (`EnrollmentAccessExpiryScheduler`) | `W05` dùng `@SchedulerLock` (`enrollmentAccessExpirySweep`, cron `${oep.enrollment.expiry-cron:0 */5 * * * *}`): chuyển các `ACTIVE` enrollment đã quá `access_expires_at` sang `ARCHIVED_STATIC` (`archived_at = now`), ghi `AuditLog(ENROLLMENT_ARCHIVED_STATIC)` + thông báo `ENROLLMENT_ARCHIVED`; **không bao giờ** đụng enrollment `COMPLETED`. |

## 6b. Nhật ký hành động (audit)

Ngoài thao tác admin, hệ thống ghi vào `audit_logs` (cùng transaction với thay đổi): đăng nhập thành công/sai/khóa tài khoản, đổi mật khẩu, học viên ghi danh/vào danh sách chờ/rút khóa, nộp quiz, nộp/nộp lại bài tập, chấm và chấm lại bài tập, chấm câu tự luận, điều chỉnh điểm quiz, gửi và xử lý phúc khảo, đăng thông báo khóa học, ẩn danh tài khoản, thao tác Vận hành. Xem ở Admin → Nhật ký (phân trang phía server).

## 7. Chạy nhiều bản (scale-out)

Các job định kỳ dùng ShedLock (bảng `shedlock`) nên chỉ một bản chạy; relay outbox dùng `SKIP LOCKED` nên chạy song song an toàn. `@Version` trên Course/Quiz: sửa đồng thời trả 409 `STALE_VERSION`.

## 7b. Mở rộng số bản

`CORE_LMS_REPLICAS=2 docker compose -f docker-compose.prod.yml --env-file .env.prod up -d` chạy 2 bản core-lms; gateway tự chia tải theo DNS (round-robin, làm mới ~vài giây). Ngân sách kết nối DB = số bản × (pool primary tối đa 30 + pool replica tối đa 20): giữ nhỏ hơn `max_connections` của Postgres (local 300; RDS: chọn lớp máy đủ lớn hoặc dùng RDS Proxy). Lần đầu trên DB trống với profile `demo`, hãy bật **một** bản trước rồi mới scale (seeder không chống chạy song song).

## 8. Xử lý sự cố thường gặp

| Triệu chứng | Nguyên nhân / cách xử lý |
|---|---|
| Service prod không khởi động, báo "Refusing to start ... default secrets" | `ProdSecretsGuard`: đặt mật khẩu thật (≥8 ký tự, không phải giá trị mặc định) |
| `oep.jwt.private-key-file is required under profile 'prod'` | thiếu `JWT_PRIVATE_KEY_FILE`/`JWT_PRIVATE_KEY_PEM` |
| 429 liên tục khi test bằng script | giới hạn `5 req/s/IP`, burst `60` trên `/api/auth/*` (`AUTH_RATE_REPLENISH`/`AUTH_RATE_BURST`, xem mục 5); tôn trọng header `Retry-After` hoặc thêm giãn cách giữa các lần đăng nhập |
| Thông báo không tới | Admin → Vận hành: outbox pending tăng ⇒ RabbitMQ/relay; DLQ có tin ⇒ lỗi consumer |
| 503 `SERVICE_UNAVAILABLE` + `Retry-After` | circuit breaker đang mở vì upstream lỗi; tự đóng lại sau ~10 s |
| 503 `EXAM_LOCK_UNAVAILABLE` | Cơ chế Fail-Closed của Single-Device Exam Lock khi cả Redis (`active_exam:{userId}`) lẫn Primary DB (`DS-01`) không truy cập được; kiểm tra Redis + PostgreSQL Primary |
| 409 `STREAM_TAKEN_OVER` | Học viên mở luồng phát HLS mới trên thiết bị/tab khác (`stream:lock:{userId}` áp dụng Last-wins); đây là hành vi chuẩn của Wave 1 |
| Upload file bị chặn trên trình duyệt | CORS của bucket (`STORAGE_CORS_ORIGINS`) hoặc CSP `STORAGE_PUBLIC_ORIGIN` sai |
| Cổng 9000/15672 bị chiếm khi dựng stack | dừng stack dev (`docker compose stop`) hoặc đổi `RABBIT_UI_PORT` |
| Host không truy cập được container dù cổng đã publish | VPN trùng dải mạng Docker; compose cố định mạng `10.231.0.0/24`, đổi bằng `OEP_SUBNET` |
| Ổ NTFS báo `No space left` (hết MFT record) | dùng ext4 cho cache/build, `git gc`, tránh tạo nhiều file nhỏ |
