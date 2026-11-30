# Hướng dẫn Thực thi Kiểm thử (Unit, Integration, Coverage & E2E) — OEP

Thư mục `docs/testing/` lưu trữ toàn bộ hồ sơ kiểm thử (QA Deliverables) và hướng dẫn vận hành bộ kiểm thử tự động (**Unit Test**, **Integration Test**, **Code Coverage**, **Playwright E2E Automation**) cho dự án **Online Education Platform (OEP)**.

---

## 1. Danh mục Tài liệu & Bằng chứng Kiểm thử trong `docs/testing/`

| Tài liệu / Thư mục | Mô tả nội dung |
| :--- | :--- |
| [`test-plan.md`](./test-plan.md) | Kế hoạch kiểm thử tổng thể: phạm vi In-scope / Out-of-scope, môi trường (Local, Docker, AWS Staging), công cụ, lịch trình và tiêu chí Entry / Exit Criteria. |
| [`Test_Case_Specification.xlsx`](./Test_Case_Specification.xlsx) | Đặc tả **66 Test Cases** chi tiết (kèm sheet `Summary` thống kê) bao phủ toàn bộ Happy Path & Edge Cases, có định dạng bảng, tự căn độ rộng cột và dropdown trạng thái (`Pass`/`Fail`/`Blocked`/`Manual - Pending`). |
| [`test-summary-report.md`](./test-summary-report.md) | Báo cáo tổng kết kiểm thử (Test Summary Report): thống kê tỷ lệ Pass/Fail/Blocked/Manual, phân bố 13 Bugs, chi tiết Code Coverage, đối chiếu 3 Exit Criteria và kết luận nghiệm thu Release. |
| [`bug-report.md`](./bug-report.md) | Nhật ký ghi nhận **13 lỗi thực tế (Defect Log)** phát hiện qua Unit, Integration và E2E Test kèm mức độ nghiêm trọng và đường dẫn tới ảnh/video tái hiện. |
| [`evidence/screenshots/`](./evidence/screenshots/) | Ảnh chụp màn hình độ phân giải cao (`.png`) cho cả các luồng Happy Path hoàn tất và các lỗi UI tái hiện tự động (`BUG-009`, `BUG-010`, `BUG-011`, `BUG-012`, `BUG-013`). |
| [`evidence/videos/`](./evidence/videos/) | Video quay màn hình (`.webm`) tái hiện trực quan các lỗi trên trình duyệt Chromium. |
| [`evidence/playwright-artifacts/`](./evidence/playwright-artifacts/) | Thư mục xuất tự động của Playwright chứa đầy đủ `screenshot`, `video.webm` và `trace.zip` cho từng kịch bản E2E. |
| [`README.md`](./README.md) | Tài liệu hướng dẫn lệnh chạy Unit, Integration, Coverage và E2E Automation Test. |

---

## 2. Yêu cầu Môi trường (Prerequisites)

- **Backend:** JDK `21` (Eclipse Temurin khuyến nghị) & Apache Maven `3.9+`.
- **Frontend & E2E:** Node.js `22+` (hoặc `24+`), `npm`, và trình duyệt Chromium của Playwright (`npx playwright install chromium`).

---

## 3. Lệnh Chạy Unit & Integration Test + Báo cáo Coverage — Backend (`backend/`)

### 3.1. Chạy toàn bộ Test Suite kèm sinh báo cáo JaCoCo

```powershell
cd backend
mvn -B verify
```

Chạy kèm kiểm tra ngưỡng Coverage nghiêm ngặt (**Strict Quality Gate >= 70% Line Coverage**):

```powershell
cd backend
mvn -B verify "-Djacoco.haltOnFailure=true"
```

### 3.2. Chạy riêng từng Microservice

```powershell
cd backend
mvn -B test jacoco:report -pl core-lms-service
mvn -B test jacoco:report -pl worker-service
mvn -B test -pl api-gateway
```

### 3.3. Vị trí báo cáo JaCoCo Coverage
- `backend/core-lms-service/target/site/jacoco/index.html` (`jacoco.csv`, `jacoco.xml`)
- `backend/worker-service/target/site/jacoco/index.html` (`jacoco.csv`, `jacoco.xml`)

---

## 4. Lệnh Chạy Unit Test & Báo cáo Coverage — Frontend (`frontend/`)

```powershell
cd frontend

# Cài đặt dependencies (chạy lần đầu)
npm install

# Chạy nhanh bộ Unit/API Integration Test
npm run test:run

# Chạy kèm sinh báo cáo Code Coverage tự động (@vitest/coverage-v8)
npm run test:coverage
```

- **Báo cáo HTML chi tiết:** `frontend/coverage/index.html`
- **Báo cáo JSON tổng hợp:** `frontend/coverage/coverage-summary.json`

---

## 5. Lệnh Chạy Automation Test (Playwright E2E) — Frontend (`frontend/e2e/`)

### 5.1. Danh sách các Kịch bản E2E (`frontend/e2e/`)

| Tệp Kịch bản | Luồng Người dùng Kiểm thử | Đối chiếu Test Case / Bug |
| :--- | :--- | :--- |
| `e2e/student-journey.spec.ts` | Chọn vai trò Học viên → Đăng ký → Đăng nhập → Xem Dashboard, Danh mục & Chi tiết Khóa học, Khóa học của tôi → Làm bài & Nộp bài thi Quiz (`10.0/10`) → Đăng xuất | `TC-AUTH-01`, `TC-AUTH-04`, `TC-COURSE-03`, `TC-ENROLL-01` |
| `e2e/instructor-journey.spec.ts` | Chọn vai trò Giảng viên → Gửi đơn đăng ký → Đăng nhập Giảng viên → Tạo Ngân hàng câu hỏi, Tạo Đề thi, Soạn câu hỏi & Làm thử đề thi → Đăng xuất (+ Kịch bản tái hiện lỗi UI) | `TC-ADMIN-05`, `TC-QUIZ-01`, `BUG-009`, `BUG-011`, `BUG-013` |
| `e2e/admin-journey.spec.ts` | Đăng nhập Admin → Khóa & Mở khóa tài khoản người dùng → Phê duyệt & Từ chối hồ sơ Giảng viên → Giám sát toàn bộ bài thi Quiz → Đăng xuất (+ Kịch bản tái hiện lỗi bảo mật phiên) | `TC-ADMIN-01`, `TC-ADMIN-02`, `TC-ADMIN-05`, `TC-ADMIN-07`, `TC-QUIZ-07`, `BUG-010`, `BUG-012` |
| `e2e/auth.spec.ts` | Kiểm tra form Đăng nhập, validate dữ liệu trống/sai mật khẩu, điều hướng chọn vai trò và luồng Quên mật khẩu 3 bước OTP → Đặt mật khẩu mới → Đăng nhập → Đăng xuất | `TC-AUTH-03`, `TC-AUTH-05`, `TC-AUTH-12` |
| `e2e/course-builder.spec.ts` & `lesson-viewer.spec.ts` | Duyệt danh mục khóa học, xem chi tiết bài học và điều hướng quay lại | `TC-COURSE-03` |
| `e2e/ai-chat.spec.ts` | Hiển thị danh sách đề thi, trạng thái mở/đóng và khởi chạy `StudentQuizPlayer` | `TC-QUIZ-01` |

### 5.2. Cài đặt Trình duyệt Playwright (chạy 1 lần đầu tiên)

```powershell
cd frontend
npx playwright install chromium
```

### 5.3. Chạy toàn bộ bộ E2E Test (Headless — Tự động khởi động Vite Dev Server)

```powershell
cd frontend
npm run test:e2e
```

*(Trên Windows PowerShell nếu bị chặn chính sách `.ps1`, dùng `npm.cmd run test:e2e`).*

### 5.4. Các chế độ chạy E2E nâng cao (UI Mode, Headed, Trace Viewer, Live Backend)

```powershell
cd frontend

# Chạy hiển thị cửa sổ trình duyệt trực quan (Headed mode)
npx playwright test --headed

# Mở giao diện tương tác Playwright UI Mode để debug từng bước
npx playwright test --ui

# Chạy riêng 1 luồng vai trò cụ thể (ví dụ luồng Admin hoặc Học viên)
npx playwright test e2e/admin-journey.spec.ts
npx playwright test e2e/student-journey.spec.ts

# Xem báo cáo HTML tổng hợp sau khi chạy
npx playwright show-report

# Mở lại file Trace chi tiết (DOM snapshot, network, console) trong docs/testing/evidence/
npx playwright show-trace ..\docs\testing\evidence\playwright-artifacts\<ten-thu-muc-test>\trace.zip

# Chạy E2E trực tiếp với cụm Backend thật (Docker / Staging) thay vì API contract mock
$env:E2E_LIVE_BACKEND = "true"
$env:E2E_BASE_URL = "http://localhost:5173"
npm run test:e2e
```

---

## 6. Kết quả Thực thi Toàn bộ Test Suite & Độ bao phủ Thực tế

### 6.1. Backend (`mvn -B verify "-Djacoco.haltOnFailure=true"` — JUnit 5 + JaCoCo `0.8.12`)
- **Kết quả:** **198 tests — BUILD SUCCESS (`0 Failures, 0 Errors`)**
- **`core-lms-service`:** **94.35% Line Coverage** (`service`: **94.27%**, `controller`: **94.16%**, `repository`: **100%**, `util`: **100%**; Branch: **66.08%**).
- **`worker-service`:** **78.53% Line Coverage** (`service`: **76.81%**, `listener`: **93.75%**).
- **`api-gateway`:** **2/2 Integration Tests Pass** (`SecurityConfig` & `RateLimitConfig`).

### 6.2. Frontend Unit / API Integration (`npm run test:coverage` — Vitest `5.0.5` + V8)
- **Kết quả:** **6 test suites / 15 tests — PASS (`0 Failures`)**
- **Coverage:** Statements **81.65%** | Branches **75.28%** | Functions **100.00%** | Lines **81.53%**.

### 6.3. Frontend End-to-End Automation (`npm run test:e2e` — Playwright `1.64.1` Chromium)
- **Kết quả:** **6 spec files / 10 E2E scenarios — 100% PASS (`10 passed, 0 failed`)**
- **Bằng chứng tự động sinh ra:** Ảnh chụp màn hình (`.png`), video quay màn hình (`.webm`) và Playwright `trace.zip` lưu đầy đủ trong `docs/testing/evidence/`.
