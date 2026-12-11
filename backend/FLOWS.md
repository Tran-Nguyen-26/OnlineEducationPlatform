# FLOWS.md — Tài liệu luồng (Project 8: Online Education Platform)

> **[SNAPSHOT LỊCH SỬ — Phase 1–5]:** Tài liệu này mô tả các luồng API cơ bản giai đoạn đầu (chưa bao gồm HLS `360p/720p`, Blind Grading/Appeals, Center Operations, AI Tutor RAG và các luồng bổ sung của BRD v1.4). Luồng nghiệp vụ hiện hành và kế hoạch bổ sung MVP xem tại **[BRD v1.4](../docs/BRD_Project8_OEP.md)**, **[BUSINESS.md](BUSINESS.md)** và **[STATUS.md](STATUS.md)**.

Mô tả từng luồng nghiệp vụ theo đúng thứ tự gọi API thật đã triển khai (tên endpoint lấy trực tiếp từ controller, không suy diễn). Nghiệp vụ gốc: `BUSINESS.md`. Schema: `DATABASE.md`. Mọi request của frontend đều đi qua `api-gateway :8080`; cột "Service" cho biết gateway route request đó tới đâu.

## 1. Admin tạo tài khoản giáo viên

```mermaid
sequenceDiagram
    actor Admin
    participant GW as api-gateway
    participant LMS as core-lms-service
    Admin->>GW: POST /api/admin/teachers {email}
    GW->>LMS: forward (cần ROLE_ADMIN)
    LMS->>LMS: sinh mật khẩu random 12 ký tự<br/>tạo users(role=INSTRUCTOR) + auth_identities(must_change_password=true)
    LMS-->>Admin: trả về {email, mật khẩu tạm} — CHỈ 1 LẦN
    Admin->>Admin: gửi mật khẩu cho giáo viên (ngoài hệ thống)
```

Sau đó, lần đăng nhập đầu của giáo viên:
```mermaid
sequenceDiagram
    actor GV as Giáo viên
    participant GW as api-gateway
    participant LMS as core-lms-service
    GV->>GW: POST /api/auth/login {email, mật khẩu tạm}
    GW->>LMS: forward
    LMS-->>GV: access+refresh token, mustChangePassword=true
    Note over GV: Frontend chặn mọi trang khác,<br/>chuyển hướng /change-password
    GV->>GW: POST /api/auth/change-password {currentPassword, newPassword}
    GW->>LMS: forward
    LMS->>LMS: must_change_password=false
    LMS-->>GV: OK → vào /teacher
```

## 2. Admin tạo khóa học, gán giáo viên, sinh mã mời

```mermaid
sequenceDiagram
    actor Admin
    participant GW as api-gateway
    participant LMS as core-lms-service
    Admin->>GW: POST /api/admin/subjects {name} (nếu môn chưa có)
    Admin->>GW: POST /api/admin/courses {title, subjectId, capacity, ...}
    GW->>LMS: forward
    LMS-->>Admin: course (lifecycleStatus=DRAFT)
    Admin->>GW: POST /api/admin/courses/{courseId}/instructors {instructorId}
    Admin->>GW: PATCH /api/admin/courses/{id}/status {DRAFT→PUBLISHED}
    Admin->>GW: POST /api/admin/courses/{courseId}/invite-codes {expiresAt?}
    GW->>LMS: forward
    LMS-->>Admin: {code}
    Admin->>Admin: gửi code cho học sinh (ngoài hệ thống)
```

## 3. Admin soạn nội dung khóa học (module → lesson → content/quiz/assignment)

```mermaid
sequenceDiagram
    actor Admin
    participant GW as api-gateway
    participant LMS as core-lms-service
    participant S3 as MinIO (object storage)
    Admin->>GW: POST /api/admin/courses/{courseId}/modules {title, position}
    Admin->>GW: POST /api/admin/modules/{moduleId}/lessons {title, position}
    Admin->>GW: POST /api/admin/lessons/{lessonId}/contents {contentType: VIDEO/PDF/...}
    GW->>LMS: forward
    LMS-->>Admin: content (uploadStatus=PENDING)
    Admin->>GW: POST /api/admin/lesson-contents/{contentId}/upload-url
    GW->>LMS: forward
    LMS-->>Admin: presigned PUT url (hết hạn sau N phút)
    Admin->>S3: PUT file trực tiếp (không qua backend)
    Admin->>GW: POST /api/admin/lesson-contents/{contentId}/complete-upload
    GW->>LMS: forward
    LMS->>LMS: uploadStatus → AVAILABLE
    Admin->>GW: POST /api/admin/courses/{courseId}/quizzes {...}
    Admin->>GW: POST /api/admin/quizzes/{quizId}/questions {questionId, points}
    Admin->>GW: POST /api/admin/courses/{courseId}/assignments {...}
```

## 4. Học sinh đăng ký, duyệt khóa học, nhập mã, vào học

```mermaid
sequenceDiagram
    actor HS as Học sinh
    participant GW as api-gateway
    participant LMS as core-lms-service
    HS->>GW: POST /api/auth/register {email, password, fullName}
    GW->>LMS: forward
    LMS-->>HS: access+refresh token (role=STUDENT) — tự đăng nhập luôn
    HS->>GW: GET /api/courses
    GW->>LMS: forward
    LMS-->>HS: danh sách khóa PUBLISHED (chỉ title/description, chưa thấy nội dung)
    HS->>GW: GET /api/courses/{courseId}
    HS->>GW: POST /api/enrollments {courseId, inviteCode}
    GW->>LMS: forward
    LMS->>LMS: kiểm mã: đúng khóa, active, chưa hết hạn<br/>kiểm chưa enroll trước đó
    LMS-->>HS: enrollment (status=ACTIVE)
    HS->>GW: GET /api/courses/{courseId}/outline
    GW->>LMS: forward
    LMS-->>HS: cây module/lesson/content đầy đủ (vì đã enroll)
```

## 5. Học sinh học bài (xem nội dung + cập nhật tiến độ)

```mermaid
sequenceDiagram
    actor HS as Học sinh
    participant GW as api-gateway
    participant LMS as core-lms-service
    participant S3 as MinIO
    HS->>GW: GET /api/lesson-contents/{contentId}/view-url
    GW->>LMS: forward
    LMS->>LMS: kiểm enrollment ACTIVE của course chứa content này
    LMS-->>HS: presigned GET url (hết hạn sau N phút)
    HS->>S3: GET file trực tiếp (xem video/tài liệu)
    HS->>GW: PATCH /api/lessons/{lessonId}/progress {status: IN_PROGRESS/COMPLETED, timeSpentSeconds}
    GW->>LMS: forward
    LMS->>LMS: upsert lesson_progress(enrollment_id, lesson_id)
```

## 6. Học sinh làm quiz (snapshot đề, tự chấm)

```mermaid
sequenceDiagram
    actor HS as Học sinh
    participant GW as api-gateway
    participant ASM as assessment-service
    HS->>GW: GET /api/quizzes?courseId=...
    GW->>ASM: forward
    ASM-->>HS: danh sách quiz + bestScore (theo gradingPolicy)
    HS->>GW: POST /api/quizzes/{quizId}/attempts
    GW->>ASM: forward
    ASM->>ASM: kiểm isLocked / deadline / maxAttempts<br/>snapshot câu hỏi (ẩn đáp án đúng) vào quiz_attempts.snapshot_payload
    ASM-->>HS: attempt (status=IN_PROGRESS) + đề đã chốt
    Note over HS: làm bài trong thời gian timeLimitSeconds
    HS->>GW: POST /api/attempts/{attemptId}/submit {answers}
    GW->>ASM: forward
    ASM->>ASM: so khớp với đáp án đúng (SINGLE/MULTIPLE/TRUE_FALSE)<br/>hoặc so khớp từ khoá không phân biệt hoa thường (KEYWORD_FILL)<br/>tính TIMED_OUT nếu quá timeLimitSeconds, ghi quiz_answers + quiz_results
    ASM-->>HS: điểm (nếu quiz cho showScore=true)
```

## 7. Học sinh nộp bài tập

```mermaid
sequenceDiagram
    actor HS as Học sinh
    participant GW as api-gateway
    participant ASM as assessment-service
    participant S3 as MinIO
    HS->>GW: GET /api/assignments?courseId=...
    HS->>GW: POST /api/assignments/{assignmentId}/submissions {textContent?}
    GW->>ASM: forward
    ASM->>ASM: kiểm deadline/allowLateSubmission, kiểm maxSubmissions<br/>upsert 1 submission / (assignment, enrollment)
    ASM-->>HS: submission (status=SUBMITTED)
    opt có nộp file
        HS->>GW: POST /api/submissions/{submissionId}/files/upload-url
        GW->>ASM: forward
        ASM-->>HS: presigned PUT url
        HS->>S3: PUT file
        HS->>GW: POST /api/submission-files/{fileId}/complete-upload
    end
```

## 8. Giáo viên xem khóa học được giao (read-only) + chấm bài

```mermaid
sequenceDiagram
    actor GV as Giáo viên
    participant GW as api-gateway
    participant LMS as core-lms-service
    participant ASM as assessment-service
    GV->>GW: GET /api/instructors/me/courses
    GW->>LMS: forward
    LMS-->>GV: danh sách khóa đã được Admin gán
    GV->>GW: GET /api/courses/{courseId}/content
    GW->>LMS: forward
    LMS->>LMS: kiểm course_instructors (bắt buộc đã được gán)
    LMS-->>GV: cây nội dung đầy đủ, read-only (không có field chỉnh sửa)
    GV->>GW: GET /api/assignments/by-course/{courseId}
    GW->>ASM: forward
    ASM-->>GV: danh sách bài tập + số lượng bài đã nộp
    GV->>GW: GET /api/assignments/{assignmentId}/submissions
    GV->>GW: POST /api/submissions/{submissionId}/grade {score, feedback}
    GW->>ASM: forward
    ASM->>ASM: tạo/cập nhật assignment_grade<br/>nếu chấm lại: lưu previousScore + regradedAt
    ASM-->>GV: grade
```

## 9. Hỏi đáp trong khóa học (Học sinh ↔ Giáo viên/Admin)

Một endpoint dùng chung cho cả 3 vai trò — quyền truy cập phân nhánh theo role ngay trong service (xem `CourseMessageService.requireAccess`):

```mermaid
sequenceDiagram
    actor User as Học sinh / Giáo viên / Admin
    participant GW as api-gateway
    participant LMS as core-lms-service
    User->>GW: GET /api/courses/{courseId}/messages
    GW->>LMS: forward
    LMS->>LMS: ADMIN → luôn cho qua<br/>INSTRUCTOR → kiểm course_instructors<br/>STUDENT → kiểm enrollment ACTIVE
    LMS-->>User: danh sách message (tạo course_channel nếu chưa có)
    User->>GW: POST /api/courses/{courseId}/messages {content}
    GW->>LMS: forward (cùng kiểm quyền như trên)
    LMS-->>User: message mới (senderId, createdAt)
```

## 10. Admin quản lý trạng thái tài khoản người dùng

```mermaid
sequenceDiagram
    actor Admin
    participant GW as api-gateway
    participant LMS as core-lms-service
    Admin->>GW: GET /api/admin/users?role=&status=
    GW->>LMS: forward
    LMS-->>Admin: danh sách user
    Admin->>GW: PATCH /api/admin/users/{id}/status {ACTIVE|DISABLED}
    GW->>LMS: forward
    LMS->>LMS: không cho tự khoá chính mình (CANNOT_MODIFY_SELF)
    LMS-->>Admin: user đã cập nhật
```

## 11. Đăng ký Email OTP / Link (`PENDING_VERIFICATION`) & Kích hoạt lại `DORMANT` (Wave 1)

```mermaid
sequenceDiagram
    actor HV as Học viên
    participant GW as api-gateway
    participant LMS as core-lms-service
    participant Mail as Outbox / EmailSender
    HV->>GW: POST /api/auth/register {email, password, fullName, consentAccepted: true}
    GW->>LMS: forward
    LMS->>LMS: Tạo User (PENDING_VERIFICATION) + OTP 6 số + token link 15p
    LMS->>Mail: Outbox email OTP/Link (+ dev log nếu oep.auth.dev-otp-log-enabled=true)
    LMS-->>HV: 201 RegisterResponse (verificationRequired: true, expiresInSeconds: 900)
    HV->>GW: POST /api/auth/verify-email {email, otp | token}
    GW->>LMS: forward
    LMS->>LMS: Kiểm tra hash OTP/token (sai ≥ 5 lần tự hủy token); chuyển ACTIVE + email_verified_at
    LMS-->>HV: 204 No Content (có thể login)
```

- Tài khoản `DORMANT` khi login bị trả `403 ACCOUNT_DORMANT`; dùng `POST /api/auth/dormant/request-otp` + `POST /api/auth/dormant/reactivate` để kích hoạt lại `ACTIVE`.

## 12. Root Admin Governance & Phúc khảo ngoại lệ (Wave 1)

- Chỉ tài khoản có `users.is_root_admin = true` (duy nhất 1 trong DB nhờ `uq_users_single_root_admin`) mới gọi được `POST /api/admin/admins` và bật/tắt trạng thái tài khoản `ADMIN` khác.
- `DISABLE`, `anonymize`, hay `delete` hướng tới Root Admin đều bị chặn `403 ROOT_ADMIN_PROTECTED`.
- Trong `assessment-service/AppealService`: nếu môn học chỉ còn 01 GV khả dụng (chính người đã chấm), **chỉ Root Admin** (kiểm tra trực tiếp `users.is_root_admin` trong DB) được xử lý phúc khảo ngoại lệ, kèm `AuditLog` mức cao (`severity: HIGH`, `rootAdminFallback: true`).

## 13. Giới hạn 3 thiết bị (LRU Eviction) & Thu hồi `jti` tức thì (Wave 1)

- Client gửi `X-Device-Id` + `X-Device-Info`. Khi đăng nhập trên thiết bị mới mà tổng số session còn hiệu lực vượt quá **3**, `AuthService` tự thu hồi refresh token có `last_used_at` cũ nhất và ghi `access_jti` vào Redis `oep:revoked-jti:{jti}` (TTL = phần còn lại của access token).
- `api-gateway` (`TokenRevocationFilter`) kiểm tra cả `oep:revoked-after:{userId}` lẫn `oep:revoked-jti:{jti}` trên mọi request mang JWT.

## 14. 1 Luồng HLS hoạt động (`stream:lock`) & Phụ đề `.vtt` + Watermark (Wave 1)

- `HlsPlaylistService` / `StudentCourseContentService.viewUrl` trả về `subtitleUrl` (presigned GET nếu có `.vtt`) và `watermarkText` (`email · userId`).
- Trong lúc phát HLS, player gửi `POST /api/media/stream-heartbeat` mỗi 30 giây kèm `sessionId` (`X-Stream-Session-Id`) và `X-Device-Id`. `StreamHeartbeatService` ghi khóa **Last-wins** vào `stream:lock:{userId}` (TTL 45s) và lưu `video_heartbeat_logs`. Nếu session khác chiếm luồng (cùng `userId`, khác `sessionId`), client cũ nhận `409 STREAM_TAKEN_OVER` và tự dừng player.

## 15. Single-Device Exam Lock & Device Handover Audit (Wave 1)

- Khi học viên bắt đầu bài quiz có tính giờ (`timeLimitSeconds != null`) trong `assessment-service`, `ActiveExamLockService` ghi khóa `active_exam:{userId}` (JSON `{attemptId, quizId, courseId, deviceId, expiresAt}`) vào Redis với TTL `timeLimitSeconds + 30s`; xóa khóa ngay khi `SUBMITTED`.
- Khi đăng nhập hoặc gọi AI Tutor (`/api/ai/courses/*/chat`), `ExamLockCheckService` kiểm tra `active_exam:{userId}` (nếu Redis lỗi thì fallback sang `DS-01` primary, cả hai lỗi trả `503 EXAM_LOCK_UNAVAILABLE` Fail-Closed):
  - `login` từ thiết bị khác trong khi đang thi yêu cầu `confirmExamHandover: true` (nếu thiếu trả `409 EXAM_LOCKED_OTHER_DEVICE`); khi xác nhận chuyển giao sẽ cập nhật `deviceId` của khóa thi + ghi `AuditLog(DEVICE_HANDOVER_DURING_EXAM)`.
  - `AiTutorAccessPolicy` chặn chat AI trên toàn khóa học nếu `userId` đang có bài thi có khóa hoạt động (`EXAM_IN_PROGRESS_BLOCKED`).

## 16. Quyền dữ liệu cá nhân (Tự khóa/xóa) & Dormant 24 tháng (Wave 1)

- `POST /api/users/me/privacy-requests`:
  - `LOCK`: khóa tài khoản ngay lập tức (`ACTIVE -> DISABLED`), thu hồi toàn bộ token + `AuditLog(SELF_LOCK_ACCOUNT)`.
  - `DELETE`: tạo yêu cầu `PENDING` (chống trùng `PENDING`), gửi thông báo tới Admin; Admin duyệt (`POST /api/admin/privacy-requests/{id}/approve`) sẽ gọi `DataPrivacyService.anonymize` + xóa `video_heartbeat_logs` / token xác thực nhưng giữ nguyên điểm số/ghi danh.
- `DormantAccountScheduler` (`@SchedulerLock`) rà tài khoản không hoạt động quá 24 tháng (`is_root_admin = false`), chuyển sang `DORMANT`, thu hồi token, xóa `video_heartbeat_logs` theo NĐ 356/2025 và gửi email thông báo qua Outbox.

## 17. Authoring 2.0: Import cấu trúc, Thay thế Media & Publish Validation 2 lớp (Wave 2)

- **LO & Rubric & 4 QuizType:** Admin quản lý LO (`/api/admin/courses/{courseId}/learning-outcomes` CRUD + reorder) gắn vào bài học/học liệu/câu hỏi (`bloomLevel`), cấu hình Rubric (`/api/admin/assignments/{assignmentId}/rubric`), và phân loại `QuizType` (`PRE_TEST`, `POST_TEST`, `MINI_QUIZ`, `MASS_EXAM`) cùng `weightPercent` cho quiz/assignment.
- **Import cây thư mục/ZIP & Sắp xếp:** Frontend (`ImportWorkbenchModal` dùng `fflate`) phân tích cây thư mục hoặc file ZIP, gọi `POST /api/admin/courses/{courseId}/import-structure` để tạo hàng loạt Module/Lesson/Content kèm LO, sau đó upload tuần tự qua presigned URL với tiến trình XHR (`uploadWithProgress.ts`, hỗ trợ hủy) và gọi `/reorder` cho modules/lessons/contents.
- **Thay thế Media & Dọn HLS an toàn:**
  - `AdminLessonContentService` và `AiTutorContentDeletionService` xóa `hlsPrefix` (`StorageService.deletePrefix("hls/...")`) khi xóa content; khi thay file qua `completeUpload`, `objectKey`/`hlsPrefix` cũ chỉ bị xóa **post-commit** sau khi giao dịch DB commit thành công.
  - `worker-service` (`VideoTranscoder.probeDurationSeconds` + `TranscodeListener`) dùng `ffprobe` đo `durationSeconds` thật, kiểm tra stale-job guard theo `objectKey`, upload HLS vào prefix theo phiên bản `hls/{contentId}/{runId}/`, lưu `durationSeconds` + `hlsPrefix`, và xóa `hlsPrefix` cũ post-commit.
- **Publish Validation 2 lớp (`GET /api/admin/courses/{id}/publish-validation` & `PATCH .../status`):**
  - *Lớp 1:* Có ≥ 1 Module/Lesson/học liệu khả dụng, tổng `weightPercent` các bài đánh giá chính thức (`POST_TEST`, `MASS_EXAM`, `Assignment` có trọng số) = `100%`, và nếu khóa có bài tự luận (`Assignment` hoặc câu `ESSAY`) phải có ≥ 2 giảng viên được gán (hoặc ≥ 2 GV `ACTIVE` cùng `Subject`).
  - *Lớp 2 (khi khóa có khai báo LO):* Mỗi LO phải có ≥ 1 học liệu, ≥ 3 câu `MINI_QUIZ`, và ≥ 1 câu thi chính thức (`POST_TEST` / `MASS_EXAM`).

## 18. Thời hạn học linh hoạt, Lô mã CSV/QR/Gia hạn & `ARCHIVED_STATIC` 15h/tháng (Wave 2)

- **Quản lý mã mời & Gia hạn:** Admin tạo lô mã (`POST /api/admin/courses/{courseId}/invite-codes/batch`), xuất CSV UTF-8 BOM (`/export`), hiển thị QR (`qrcode`), thu hồi có lý do (`/revoke`), hoặc cấp lại nguyên tử (`FOR UPDATE` trên `/reissue`), hỗ trợ `InviteCodeType.EXTENSION` (`extensionDays`).
- **Tính `access_expires_at`:** Khi `EnrollmentService.enroll`, `WaitlistService.promoteNext`, `AdminEnrollmentService.updateStatus`, hoặc `BulkEnrollRowService.processRow` kích hoạt ghi danh, hệ thống tính `access_expires_at = min(now + course.accessPeriodDays, course.endAt)` (nếu cấu hình). Người dùng dùng `POST /api/enrollments/{id}/extend` với mã `EXTENSION` để cộng thêm ngày vào `access_expires_at`.
- **Chuyển trạng thái `ARCHIVED_STATIC` & Fair-Use 15h/tháng:**
  - `EnrollmentAccessExpiryScheduler` (`@SchedulerLock`) định kỳ chuyển `ACTIVE` đã quá `access_expires_at` sang `ARCHIVED_STATIC` (không bao giờ chạm `COMPLETED`).
  - `ARCHIVED_STATIC` được phép xem lại tài liệu/video tĩnh, đọc Q&A/Thông báo/Ghi chú cũ và làm `MINI_QUIZ`, nhưng bị chặn ghi mới (`CourseMessageService`, `LessonNoteController`, `AnnouncementService`, `AiTutorAccessPolicy`, `AssignmentSubmissionService`, và `PRE_TEST`/`POST_TEST`/`MASS_EXAM` trong `QuizAttemptService` trả `ACCESS_EXPIRED`).
  - `StreamHeartbeatService` & `HlsController` & `StudentCourseContentService` đếm thời lượng xem video theo tháng UTC vào Redis `archived:watch:{userId}:{yyyyMM}` (TTL 40 ngày); cảnh báo ở 12h (`43.200s`) và chặn `429 ARCHIVED_FAIR_USE_EXCEEDED` khi đạt 15h (`54.000s`).

## 19. Học tuần tự, Heartbeat 10s-Bucket, Doc-Read & Fast-Track `PRE_TEST >= 85%` (Wave 2)

- **Mặc định `SEQUENTIAL`:** Khóa mới mặc định `learningMode = SEQUENTIAL`; `LessonAccessService` tiếp tục áp dụng khóa tuần tự cả khi `ARCHIVED_STATIC` (chỉ bỏ qua khi `COMPLETED`).
- **Heartbeat chống tua giả & Doc-Read:**
  - `StreamHeartbeatService` chặn `deltaSeconds` theo thời gian thực trôi qua (+5s jitter), đánh dấu các bucket 10 giây (`positionSeconds / 10`) vào `lesson_progress.watched_buckets` để tính `watchedPercent` đơn điệu tăng. `PATCH /api/lessons/{id}/video-progress` chỉ cho phép khi bài học dùng link YouTube và không có video upload.
  - `AdminLessonCompletionRuleService` hỗ trợ `requireDocRead`; học viên gọi `POST /api/lessons/{lessonId}/doc-read` ghi `doc_read_at` để mở khóa điều kiện hoàn thành bài. `requireQuiz` loại trừ `PRE_TEST`.
- **Fast-Track & Trọng số điểm:** `FastTrackEvaluationService` (chỉ đọc repo quiz, tuân thủ `INV-03`) miễn khóa tuần tự & ngưỡng % video cho các bài học có LO đạt `>= 85%` trong `PRE_TEST` (hoặc toàn khóa nếu `PRE_TEST` không gắn LO), đánh dấu `fast_tracked = true`, không thay thế `POST_TEST`/`MASS_EXAM`. `FinalGradeService` & `GradebookService` tính điểm tổng kết bằng `FinalGrade.computeWeighted` (loại `PRE_TEST` và `MINI_QUIZ`).

## 20. Q&A gắn mốc giây video & Báo lỗi nội dung/Rubric (Wave 2)

- **Q&A Video Timestamp:** `POST /api/courses/{courseId}/messages` nhận `videoTimestampSeconds` (`>= 0`, bắt buộc đi kèm `lessonId != null`). Giao diện `HlsVideo` + `CourseQaTab` cho phép chèn mốc thời gian đang phát và bấm badge `MM:SS` để tua ngay đến vị trí tương ứng.
- **Flag Content/Rubric Issue:** Giảng viên được gán khóa gọi `POST /api/instructors/courses/{courseId}/content-flags` (`targetType` thuộc `LESSON`/`LESSON_CONTENT`/`QUIZ`/`ASSIGNMENT`/`RUBRIC`) → lưu `content_issue_flags`, thông báo Admin qua Outbox và ghi `AuditLog(FLAG_CONTENT_ISSUE)`. Admin lọc/xử lý (`IN_REVIEW`/`RESOLVED`/`DISMISSED`) qua `/api/admin/content-flags` kèm `@Version` OCC, gửi thông báo phản hồi người báo và ghi `AuditLog(RESOLVE_CONTENT_ISSUE)`.

## 21. Phân loại 4 QuizType, Remediation 24h & Gợi ý Socratic (Wave 3)

- **`PRE_TEST` & `MASS_EXAM`:** `AdminQuizService` và `QuizAttemptService` khóa `maxAttempts = 1`.
- **`MINI_QUIZ`:** Không giới hạn lượt làm (`Unlimited`), **không** tạo khóa `active_exam:{userId}` trên Redis (giữ AI Tutor mở), và nếu điểm `< 70%` sẽ ẩn đáp án đúng, chỉ trả về `socraticHints` hướng dẫn học viên tự kiểm tra lại.
- **`POST_TEST` (Ẩn đáp án động & Remediation 24h):** Khi đang mở cửa sổ làm bài và chưa đạt `>= 70%` hoặc còn lượt, `showCorrectAnswers` bị ẩn. Nếu trượt `< 70%` (kể cả vừa trượt hoặc hết lượt), học viên bị chặn mở lượt mới cho tới khi qua **cooldown 24 giờ** (`409 RETAKE_COOLDOWN_ACTIVE`) **và** xem đủ **100% thời lượng video** các bài học thuộc `quiz.moduleId` (hoặc khóa học) tính từ sau thời điểm trượt (`409 REMEDIATION_REQUIRED`).

## 22. Kỳ thi Đồng loạt 500 CCU, `W01` Grader & Exam Panic Mode (Wave 3)

1. **Pre-warming & Cửa sổ thi:** Admin gọi `POST /api/admin/quizzes/{quizId}/prewarm` để `ExamPrewarmService` nạp sẵn đề công khai (`exam:prewarm:{quizId}`) và đáp án chấm (`exam:prewarm:key:{quizId}`) vào Redis (TTL 24h). Khi bắt đầu (`POST /api/quizzes/{quizId}/attempts`), `QuizAttemptService` kiểm tra `startTime <= now`, chặn vào muộn quá 15 phút (`EXAM_LATE_ENTRY_CLOSED`), đọc từ `exam:prewarm:*` (không tốn tải Postgres đọc pool câu hỏi) và đặt `active_exam:{userId}` hết hạn theo `T_end + 30s`.
2. **Offline `DS-06` & Delta Sync:** Frontend (`examDraftStore.ts` + `QuizTakingModal.tsx`) đồng bộ lệch đồng hồ máy chủ (`serverNow`), lưu nháp cục bộ vào IndexedDB (`oep-exam-drafts`, fallback `localStorage`), định kỳ 20s/5s gọi `PUT /api/attempts/{attemptId}/draft` ghi đơn điệu theo `interactionTimestamp` lên Redis `exam:draft:{attemptId}` (chặn nếu `interactionTimestamp > T_end`).
3. **Nộp bài 0–10s Jitter & `W01` Async Grader:** Frontend thêm jitter ngẫu nhiên `0–10s` trước khi gọi `POST /api/attempts/{attemptId}/submit` (trong cửa sổ `[T_start, T_end + 30s]`). Với `MASS_EXAM`, `QuizAttemptService` ghi `status = QUEUED`, tạo `OutboxEvents.examSubmission(...)` cùng transaction và trả **`202 Accepted`**; frontend poll `GET /api/attempts/{attemptId}/status` tới khi `GRADED` hoặc `AUTO_FINALIZED`. `worker-service` (`ExamSubmissionListener` trên `oep.worker.exam-submission`, 4–8 consumer, kèm `MassExamAutoFinalizeScheduler` chạy mỗi 15s quét bài còn `IN_PROGRESS` sau `T_end + 30s`) chấm idempotent từ `exam:draft:{attemptId}` (fallback DB) và xóa `active_exam:{userId}`.
4. **Exam Panic Mode (`GW-02`):** Admin bật/tắt `PUT /api/admin/ops/exam-panic` (`system:exam-panic` + `AuditLog(TOGGLE_EXAM_PANIC_MODE)`). `ExamPanicModeFilter` (`Ordered.HIGHEST_PRECEDENCE + 15`, cache 1s, fail-open nếu Redis lỗi) chỉ cho qua `/api/auth/**`, `/api/quizzes/**`, `/api/attempts/**`, `/api/admin/ops/**`, `/actuator/**` và `OPTIONS`; các route khác bị shed với `503 EXAM_PANIC_MODE` (`Retry-After: 15`). Kịch bản tải: `backend/loadtest/mass-exam-500.js`.

## 23. Tự luận PDF/DOCX Text-Searchable, Rubric Snapshot, Claim 30m & Phúc khảo cùng Môn (Wave 3)

- **Kiểm tra tệp tự luận (`EssayDocumentValidator`):** `requestFileUploadUrl` chỉ cho phép `.pdf` / `.docx`. Ở `completeFileUpload`, service thực hiện S3 `headObject`, tải bytes (`StorageService.getObjectBytes`) và phân tích **ngoài transaction DB** (PDFBox 3.0.3 cho PDF; `ZipInputStream` + StAX tắt DTD/XXE giới hạn 20 MB giải nén cho DOCX), yêu cầu `>= 50` từ Unicode và `>= 300` ký tự khác khoảng trắng. Tệp scan ảnh/lỗi bị xóa ngay trên S3 và trả `400 VALIDATION_FAILED`.
- **Claim/Lock 30 phút (`DS-01`) & Chặn nộp lại:**
  - GV gọi `POST /api/submissions/{submissionId}/claim`: SQL `UPDATE` nguyên tử chuyển `CLAIMED` (kèm `claimed_by`, `claimed_at`, `claim_expires_at = now + 30m`, `lock_token`), nếu bị khóa bởi GV khác chưa hết hạn trả `409 SUBMISSION_CLAIMED`.
  - Frontend (`GradingTab.tsx`) giữ lease bằng `POST /api/submissions/{submissionId}/claim/heartbeat` mỗi ~5 phút (không tăng `@Version`), giải phóng qua `POST /claim/release`, hoặc `ClaimExpiryScheduler` (`@Scheduled(fixedDelay = 60000)` + `@SchedulerLock`) tự trả bài hết hạn về `SUBMITTED`/`PENDING_REGRADE`.
  - Khi bài đang `CLAIMED` (chưa hết hạn) hoặc đang có phúc khảo `OPEN`, học viên bị chặn nộp lại (`409 SUBMISSION_CLAIMED`).
- **Chấm Rubric Snapshot & Phúc khảo (`GAP-06`):** `TeacherGradingService.grade` yêu cầu `lockToken` khớp, lưu điểm từng tiêu chí vào `assignment_grade_rubric_scores` và tự tổng hợp điểm. `AppealService` định tuyến phúc khảo theo **cùng môn học (`Subject`)** cho GV độc lập khác (không lộ tên học viên khi `blind_grading = true`), cho phép GV cùng môn đọc bài nộp/file/rubric bị phúc khảo; nếu môn học chỉ còn 1 GV duy nhất thì chỉ `is_root_admin = true` được xử lý fallback (`HIGH` AuditLog); nếu chênh lệch điểm `> 15%` thang tối đa, hệ thống gửi `APPEAL_HIGH_DELTA` tới toàn bộ Admin và ghi nhận trên UI `PendingGradingPage.tsx`.
