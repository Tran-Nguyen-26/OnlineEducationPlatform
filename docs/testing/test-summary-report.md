# Báo cáo Tổng kết Kiểm thử (Test Summary Report) — Online Education Platform (OEP)

**Phiên bản:** 1.0  
**Ngày lập báo cáo:** 28/11/2026  
**Người lập:** QA Engineer  
**Tài liệu tham chiếu:**
- Kế hoạch kiểm thử: [`docs/testing/test-plan.md`](./test-plan.md)
- Đặc tả & kết quả Test Case: [`docs/testing/Test_Case_Specification.xlsx`](./Test_Case_Specification.xlsx)
- Nhật ký lỗi & bằng chứng: [`docs/testing/bug-report.md`](./bug-report.md) & [`docs/testing/evidence/`](./evidence/)

---

## 1. Tóm tắt Hoạt động Kiểm thử Đã Thực thi

Quá trình kiểm thử hệ thống **Online Education Platform (OEP)** đã được triển khai toàn diện trên cả 3 tầng kiểm thử tự động kết hợp rà soát hợp đồng tích hợp:

1. **Backend Unit & Integration Testing (`JUnit 5`, `Mockito`, `MockMvc`, `WebTestClient`, `H2 PostgreSQL-mode`, `ArchUnit`, `JaCoCo 0.8.12`):**
   - Đã thực thi **198 automated tests** trên toàn bộ Maven Reactor (`api-gateway`: 2, `core-lms-service`: 171, `worker-service`: 25) — **100% test runner xanh (`0 Failures, 0 Errors`)**.
2. **Frontend Unit & API Client Testing (`Vitest 5.0.5`, `@vitest/coverage-v8`):**
   - Đã thực thi **6 test suites / 15 tests** bao phủ toàn bộ các module gọi API và xử lý dữ liệu phía client — **100% Pass (`0 Failures`)**.
3. **End-to-End Browser Automation (`Playwright 1.64.1` trên Chromium):**
   - Đã thực thi **6 spec files / 10 kịch bản E2E** bao phủ hành trình người dùng của cả 3 vai trò (**Học viên, Giảng viên, Quản trị viên**) kèm tự động chụp ảnh màn hình `.png`, quay video `.webm` và xuất `trace.zip` vào `docs/testing/evidence/`.

---

## 2. Thống kê Tổng quan Kết quả Thực thi Test Case

Số liệu tổng hợp trực tiếp từ **66 kịch bản kiểm thử** trong [`docs/testing/Test_Case_Specification.xlsx`](./Test_Case_Specification.xlsx) (tách riêng nhóm **Happy Path** và **Edge Cases**):

| Phân loại Kịch bản | Tổng số TC | Pass (Số lượng / %) | Fail (Số lượng / %) | Blocked (Số lượng / %) | Manual - Pending (Số lượng / %) |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **Happy Path (Luồng chính)** | **30** | **25** (`83.33%`) | **1** (`3.33%`) | **2** (`6.67%`) | **2** (`6.67%`) |
| **Edge Cases (Biên / Negative / RBAC)** | **36** | **24** (`66.67%`) | **9** (`25.00%`) | **0** (`0.00%`) | **3** (`8.33%`) |
| **Tổng cộng toàn hệ thống** | **66** | **49** (`74.24%`) | **10** (`15.15%`) | **2** (`3.03%`) | **5** (`7.58%`) |

### Giải trình chi tiết các trường hợp không đạt `Pass` ở nhóm Happy Path:
- **01 kịch bản `Fail` (`TC-E2E-01`):** Trên giao diện Giảng viên (`/assessment`), thao tác bấm `Tạo bài thi mới` ngay trên khóa học hiển thị mặc định bị lỗi `404` do `selectedCourseId === ''` (`BUG-011`), đồng thời thao tác `Lưu câu hỏi` với điểm mặc định `1` bị trình duyệt chặn do thuộc tính HTML5 `min="0.1" step="0.5"` (`BUG-013`). *(Khi áp dụng workaround chọn lại khóa học và nhập điểm `1.1` tại `TC-QUIZ-01`, luồng chạy Pass).*
- **02 kịch bản `Blocked` (`TC-E2E-03`, `TC-E2E-04`):**
  - `TC-E2E-03`: Lưu bền vững kết quả bài thi của Học viên xuống DB bị chặn do `assessment-service (:8082)` mới dừng ở khung scaffold (hiện `StudentQuizPlayer` chấm điểm tạm trên RAM trình duyệt).
  - `TC-E2E-04`: Đi qua cổng `api-gateway (:8080)` để tải `/api/v1/my/courses` và `/api/v1/admin/quizzes` bị chặn bởi `BUG-003` (thiếu khai báo route predicate).
- **02 kịch bản `Manual - Pending` (`TC-MAN-01`, `TC-MAN-02`):** Cần kiểm chứng thủ công với hộp thư Gmail thật và cụm Docker PostgreSQL Primary–Replica thực tế (xem danh sách đầy đủ 5 case Manual ở Mục 6).

---

## 3. Thống kê Lỗi (Defect / Bug) Theo Mức độ Nghiêm trọng & Trạng thái

Tổng hợp từ [`docs/testing/bug-report.md`](./bug-report.md) *(theo đúng quy trình QA, toàn bộ lỗi phát hiện được giữ ở trạng thái `Open` kèm bằng chứng log/ảnh/video để chờ xác nhận trước khi sửa source code chính)*:

| Mức độ Nghiêm trọng (Severity) | Tổng số Bug | Tỷ lệ (%) | Open (Chưa sửa) | Fixed (Đã sửa) | Re-tested / Closed | Mã Bug Tương ứng |
| :--- | :---: | :---: | :---: | :---: | :---: | :--- |
| **Critical (Nghiêm trọng nhất)** | **1** | `7.69%` | **1** | 0 | 0 | `BUG-001` |
| **High (Cao)** | **7** | `53.85%` | **7** | 0 | 0 | `BUG-002`, `BUG-003`, `BUG-004`, `BUG-005`, `BUG-011`, `BUG-012`, `BUG-013` |
| **Medium (Trung bình)** | **5** | `38.46%` | **5** | 0 | 0 | `BUG-006`, `BUG-007`, `BUG-008`, `BUG-009`, `BUG-010` |
| **Low (Thấp)** | **0** | `0.00%` | **0** | 0 | 0 | — |
| **Tổng cộng** | **13** | `100.00%` | **13** | **0** | **0** | `BUG-001` → `BUG-013` |

---

## 4. Báo cáo Chi tiết Độ bao phủ Mã nguồn (Code Coverage)

### 4.1. Backend Code Coverage (`JaCoCo 0.8.12` — Trích xuất từ `jacoco.csv`)

> *Phạm vi đo lường chuẩn của dự án loại trừ các lớp dữ liệu/cấu hình thuần túy (`entity`, `dto`, `config`, `constant`, `enums`, `event`, `exception`, `datasource`, `*Application`) để phản ánh chính xác độ bao phủ trên mã thực thi.*

| Module / Tầng Kiến trúc | Lines Covered / Total | % Line Coverage | % Branch Coverage | % Method Coverage | Đánh giá so với mục tiêu (60–80%) |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **`core-lms-service` (Tổng thể Module)** | `1,454 / 1,541` | **94.35%** | **66.08%** (`489/740`) | **83.28%** (`269/323`) | **ĐẠT (Vượt mục tiêu)** |
| `  ├── com.oep.corelms.service` *(Business Logic)* | `1,300 / 1,379` | **94.27%** | — | — | **ĐẠT (Vượt mục tiêu)** |
| `  ├── com.oep.corelms.util` *(Domain Utility)* | `17 / 17` | **100.00%** | — | — | **ĐẠT** |
| `  ├── com.oep.corelms.controller` *(REST API)* | `129 / 137` | **94.16%** | — | — | **ĐẠT** |
| `  └── com.oep.corelms.repository` *(Custom JPA)* | `8 / 8` | **100.00%** | — | — | **ĐẠT** |
| **`worker-service` (Tổng thể Module)** | `373 / 475` | **78.53%** | **57.45%** (`81/141`) | **81.97%** (`50/61`) | **ĐẠT (Trong ngưỡng 60–80%)** |
| `  ├── com.oep.worker.service` *(Business Logic)* | `328 / 427` | **76.81%** | — | — | **ĐẠT (Trong ngưỡng 60–80%)** |
| `  └── com.oep.worker.listener` *(Queue Listeners)* | `45 / 48` | **93.75%** | — | — | **ĐẠT** |
| **Tổng hợp Toàn bộ Backend (`core-lms` + `worker`)** | `1,827 / 2,016` | **90.63%** | **64.70%** (`570/881`) | **83.07%** (`319/384`) | **ĐẠT** |
| **Riêng Tầng Business Logic Backend (`service` + `util`)** | `1,645 / 1,823` | **90.24%** | — | — | **ĐẠT (Vượt ngưỡng 60–80%)** |

### 4.2. Frontend Code Coverage (`Vitest 5.0.5` + `@vitest/coverage-v8`)

| Tệp / Nhóm Module (`frontend/src/`) | % Statements | % Branches | % Functions | % Lines | Đánh giá |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **Tổng thể Tầng Logic API & Tiện ích (`All files`)** | **81.65%** | **75.28%** | **100.00%** | **81.53%** | **ĐẠT** |
| `src/api/client.ts` *(Auth Interceptor & Fetch Client)* | 100.00% | 84.21% | 100.00% | 100.00% | **ĐẠT** |
| `src/api/auth.ts` *(Auth & OTP Service)* | 67.71% | 73.88% | 100.00% | 67.71% | **ĐẠT** |
| `src/api/adminUsers.ts` *(Admin User Management)* | 95.45% | 63.15% | 100.00% | 100.00% | **ĐẠT** |
| `src/api/instructorApplications.ts` *(Instructor Review)* | 100.00% | 80.00% | 100.00% | 100.00% | **ĐẠT** |
| `src/api/quiz.ts` *(Quiz, Bank, Question & Results)* | 100.00% | 84.61% | 100.00% | 100.00% | **ĐẠT** |
| `src/lib/utils.ts` & `src/components/ui/badge-variants.ts` | 100.00% | 100.00% | 100.00% | 100.00% | **ĐẠT** |

---

## 5. Đối chiếu Trực tiếp với 3 Tiêu chí Nghiệm thu (Exit Criteria)

| STT | Tiêu chí Nghiệm thu (Exit Criteria) | Chỉ tiêu Yêu cầu | Kết quả Thực tế Đạt được | Đánh giá |
| :---: | :--- | :--- | :--- | :---: |
| **1** | **Tỷ lệ thực thi luồng chính (Happy Path)** | **100% Happy Path đạt Pass** | Đạt **83.33% (`25/30` Pass)**; còn **01 Fail** trên giao diện Giảng viên mặc định (`TC-E2E-01` do `BUG-011` & `BUG-013`), **02 Blocked** (`TC-E2E-03`, `TC-E2E-04`) và **02 Manual - Pending** (`TC-MAN-01`, `TC-MAN-02`). | ❌ **CHƯA ĐẠT** |
| **2** | **Ngưỡng lỗi nghiêm trọng tồn đọng** | **0 lỗi `Critical` / `High` còn mở (`Open`)** | Hiện còn **08 lỗi nghiêm trọng đang mở (`Open`)**: gồm **01 lỗi `Critical`** (`BUG-001`) và **07 lỗi `High`** (`BUG-002`, `BUG-003`, `BUG-004`, `BUG-005`, `BUG-011`, `BUG-012`, `BUG-013`). | ❌ **CHƯA ĐẠT** |
| **3** | **Độ bao phủ mã nguồn (Code Coverage) tầng Business Logic** | **Đạt từ 60% đến 80% (hoặc cao hơn)** | - Backend Business Logic (`service` + `util`): **90.24% Line Coverage** (`core-lms-service`: **94.27%**, `worker-service`: **76.81%**).<br>- Frontend API & Utility Logic: **81.53% Line Coverage** (**75.28% Branches**, **100% Functions**). | ✅ **ĐẠT** |

---

## 6. Danh sách Kịch bản `Manual - Pending` Cần Kiểm thử Thủ công Bổ sung

5 kịch bản phụ thuộc hạ tầng vật lý / hộp thư ngoài hoặc trải nghiệm thị giác thực tế đang để trạng thái `Manual - Pending` trong `Test_Case_Specification.xlsx`:

1. **`TC-MAN-01` (Happy Path — Hộp thư Email SMTP thật):** Cấu hình biến môi trường SMTP thật và kiểm tra nhận thư OTP Quên mật khẩu + thư Phê duyệt/Từ chối Giảng viên trực tiếp trên hộp thư Gmail (kiểm tra thời gian nhận và hiển thị HTML tiếng Việt).
2. **`TC-MAN-02` (Happy Path — Read/Write Datasource Routing Primary–Replica):** Bật `docker compose up -d` (`postgres:5434` và `postgres-replica:5435`) với `oep.datasource.routing-enabled=true` để xác nhận giao dịch ghi vào Primary và giao dịch đọc lấy từ Replica không trễ dữ liệu.
3. **`TC-MAN-03` (Edge Case — AWS SQS & DLQ trên LocalStack thật):** Bật container `localstack:4566` và `oep.outbox.consumer.enabled=true` để quan sát bản tin hỏng sau 5 lần nhận tự động chuyển sang hàng đợi `oep-notification-dlq`.
4. **`TC-MAN-04` (Edge Case — Rate Limiting `HTTP 429` trên API Gateway + Redis):** Bật Redis + `api-gateway (:8080)` và gửi vượt ngưỡng 40 requests/giây để xác nhận mã trả về `HTTP 429 Too Many Requests`.
5. **`TC-MAN-05` (Edge Case — Giao diện Responsive Mobile/Tablet & Đếm ngược 60s thực tế):** Bấm tay trên kích thước màn hình di động (`375x812`, `768x1024`) kiểm tra hiện tượng tràn ngang do Sidebar cố định `w-64` và chờ đủ 60 giây thực tế để bấm nút `Gửi lại mã xác thực`.

---

## 7. Kết luận Nghiệm thu Phát hành (Release Decision) & Đề xuất Khắc phục

### Kết luận chính thức: 🔴 **CHƯA ĐẠT ĐIỀU KIỆN RELEASE (NO-GO)**

Mặc dù bộ kiểm thử tự động và độ bao phủ mã nguồn (**90.24%** Backend Business Logic, **81.53%** Frontend API Logic) đã vượt tiêu chuẩn chất lượng, hệ thống **chưa đủ điều kiện phát hành lên Production** do vi phạm Tiêu chí Nghiệm thu số 1 và số 2 (**còn 1 lỗi `Critical` và 7 lỗi `High` ở trạng thái `Open`**).

### Danh mục các hạng mục bắt buộc khắc phục trước khi Re-test & Release:

1. **Nhóm Bảo mật & Xác thực Khẩn cấp (`Critical` / `High`):**
   - **`BUG-001` (`Critical`):** Chặn đăng nhập, xoay vòng token và đặt lại mật khẩu đối với tài khoản `AccountStatus.LOCKED` trong `AuthService` và `ForgotPasswordService`; đồng thời gọi `refreshTokenRepository.revokeAllByUserId()` ngay khi Admin khóa/vô hiệu hóa tài khoản trong `AdminUserService`.
   - **`BUG-005` (`High`):** Xóa ngay thông tin email và mật khẩu ứng dụng SMTP mặc định trong `worker-service/src/main/resources/application.yml` và thu hồi (rotate) App Password đã lộ trên Google Account.
   - **`BUG-012` (`High`):** Cập nhật `handleLogout()` tại `RootLayout.tsx` và `AdminLayout.tsx` để xóa sạch `refresh_token` khỏi `localStorage` và gọi `POST /api/auth/logout`.
   - **`BUG-002` (`High`):** Bổ sung `@ExceptionHandler(AccessDeniedException.class)` trả về `HTTP 403 Forbidden` trong `GlobalExceptionHandler.java` trước `@ExceptionHandler(Exception.class)`.

2. **Nhóm Luồng Nghiệp vụ Cốt lõi & Định tuyến Hạ tầng (`High`):**
   - **`BUG-003` (`High`):** Bổ sung `/api/v1/my/courses`, `/api/v1/admin/quizzes`, `/api/v1/notifications/**` và `/.well-known/jwks.json` vào cấu hình route và `SecurityConfig` của `api-gateway`.
   - **`BUG-011` (`High`):** Sửa `InstructorQuizManager.tsx` sử dụng `activeCourseId` thay vì `selectedCourseId` trong tất cả hàm tạo/sửa/xóa đề thi, ngân hàng câu hỏi và modal con.
   - **`BUG-013` (`High`):** Đổi thuộc tính ô nhập điểm số trong `QuizQuestionEditor.tsx` từ `min="0.1" step="0.5"` sang `min="0.5" step="0.5"` (hoặc `step="0.1"`) để cho phép lưu điểm nguyên `1, 2, 5, 10`.
   - **`BUG-004` (`High`):** Xóa đoạn tạo `User` giả `@oep.invalid` trong `NotificationSqsConsumer.java`; khi không tìm thấy người nhận cần ghi log cảnh báo và bỏ qua/chuyển DLQ an toàn.

3. **Nhóm Hoàn thiện Hợp đồng & Kiểm thử Thủ công (`Medium` & `Manual`):**
   - Khắc phục các lỗi mức `Medium` (`BUG-006` → `BUG-010`: validate đáp án khi đổi `questionType`, cho phép đọc module/bài học khóa `ARCHIVED`, tách binding queue `quiz.published`, đồng bộ mã lỗi `OTP_MAX_ATTEMPTS_EXCEEDED` / chuẩn hóa khoảng trắng SĐT giảng viên, và thêm Route Auth Guard trên Frontend).
   - Thực hiện bấm tay xác nhận nốt **05 kịch bản `Manual - Pending` (`TC-MAN-01` → `TC-MAN-05`)** trên môi trường Docker/Staging trước khi ký duyệt phát hành.
