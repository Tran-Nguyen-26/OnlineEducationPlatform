# Kho Bằng chứng Kiểm thử Thực tế (QA Test Evidence) — OEP `dev-2` Waves 1–5

Thư mục này lưu trữ toàn bộ bằng chứng kiểm thử tự động sinh ra từ quá trình chạy **Unit Test, Integration Test và Playwright E2E Automation Test** trên nhánh `dev-2` (`8c6dbb95`):

## 1. Ảnh chụp màn hình E2E (`screenshots/`)
- **Luồng nghiệp vụ chính (Happy Paths — Waves 1–5):**
  - `happy-wave1-register-otp-verified.png` — Học viên tự đăng ký + đồng ý PDPD/Heartbeat + xác thực OTP 6 chữ số thành công.
  - `happy-wave1-admin-user-management.png` — Root Admin cấp mới tài khoản học viên kèm mật khẩu tạm và tạm ngưng tài khoản vi phạm.
  - `happy-wave2-student-invite-enrolled.png` — Học viên nhập mã mời `OEP2026` vào học không gian tuần tự (`CourseViewerPage`).
  - `happy-wave2-instructor-content-flag.png` — Giảng viên duyệt học liệu chỉ đọc và gửi báo cáo lỗi nội dung / Rubric.
  - `happy-wave3-student-quiz-submitted.png` — Học viên làm bài kiểm tra trực tuyến, nộp bài và nhận kết quả chấm điểm `10/10`.
  - `happy-wave3-instructor-essay-and-appeal-graded.png` — Giảng viên chấm câu hỏi tự luận ẩn danh và xử lý phúc khảo độc lập (cảnh báo lệch `>15%`).
  - `happy-wave3-admin-exam-panic-ops.png` — Admin giám sát hàng đợi Outbox/DLQ và kích hoạt chế độ bảo vệ phòng thi `Exam Panic Mode`.
  - `happy-wave4-student-ai-tutor-chat.png` — Học viên hỏi đáp Socratic với AI Tutor RAG kèm nguồn trích dẫn bài học và cập nhật hạn mức `17/20`.
  - `happy-wave4-open-badge-verified.png` — Tra cứu công khai chứng chỉ số RS256 Open Badges 3.0 kèm QR & JSON-LD (ẩn email học viên).
- **Bằng chứng tái hiện lỗi giao diện (UI Defect Screenshots):**
  - `BUG-FE-01-cross-user-pii-cache-leak.png` — Rò rỉ PII chéo giữa Alice và Bob trên trang Hồ sơ cá nhân sau khi Đăng xuất (`BUG-004`).
  - `BUG-FE-02-archived-unreachable-and-completed-grades-blank.png` — Thiếu nút mở khóa học `ARCHIVED_STATIC` và khóa học `COMPLETED` mất trắng bảng điểm (`BUG-009`).
  - `BUG-FE-05-grading-maxpoints-validation-bypass.png` — Ô nhập điểm tự luận vượt quá trần `maxPoints=10` (`999` điểm) gửi thẳng lên API (`BUG-014`).

## 2. Video quay màn hình tái hiện lỗi (`videos/`)
- `BUG-FE-01-cross-user-cache-leak.webm` — Video toàn bộ luồng tái hiện `BUG-004` (rò rỉ PII chéo giữa 2 tài khoản) & `BUG-014` (rơi tham số QR `?courseId=&code=` sau đăng nhập).
- `BUG-FE-02-student-archived-and-grades.webm` — Video tái hiện `BUG-009` trên `/student/my-courses` và `/student/grades`.

## 3. Nhật ký bằng chứng tái hiện lỗi Backend, AI Tutor & Frontend Unit (`*.log`)
- `BUG-BE-LMS-01_exam_lock_json_mismatch.log` (`BUG-001`)
- `BUG-BE-LMS-02_mistake_explain_answer_leak.log` (`BUG-005`)
- `BUG-BE-LMS-03_disabled_user_password_change_token.log` (`BUG-008`)
- `BUG-BE-ASSESS-01_mass_exam_late_submit_and_release.log` (`BUG-007`)
- `BUG-BE-WORKER-01_hls_and_notification_bugs.log` (`BUG-012`, `BUG-013`)
- `BUG-AI-01_socratic_prompt_conflict.log` (`BUG-002`)
- `BUG-AI-02_mistake_explain_lesson_scope_bypass.log` (`BUG-006`)
- `BUG-AI-03_sse_stream_preflight_and_finops_gaps.log` (`BUG-011`)
- `BUG-AI-04_worker_reclaim_vtt_and_metrics_bugs.log` (`BUG-003`, `BUG-015`)
- `BUG-FE-UNIT-01_query_cache_leak_and_expired_logout.log` (`BUG-004`, `BUG-008`, `BUG-009`, `BUG-010`)
