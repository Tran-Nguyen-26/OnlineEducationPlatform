# Báo cáo Tổng kết Kiểm thử (Test Summary Report) — Online Education Platform (OEP `dev-2` Waves 1–5)

**Phiên bản báo cáo:** 2.0 (Kiểm thử toàn diện sau khi hợp nhất Waves 1–5 trên nhánh `dev-2` @ `8c6dbb95`)  
**Ngày lập báo cáo:** 07/12/2026  
**Người thực hiện:** QA Engineer  
**Tài liệu tham chiếu:** [test-plan.md](./test-plan.md) · [Test_Case_Specification.xlsx](./Test_Case_Specification.xlsx) · [bug-report.md](./bug-report.md) · [Thư mục bằng chứng](./evidence/)

---

## 1. Tóm tắt Khối lượng Thực thi Kiểm thử Tự động

Trong đợt kiểm thử toàn diện nhánh `dev-2` (`8c6dbb95` — tích hợp đầy đủ Waves 1–5), QA đã thiết lập và chạy thành công **4 tầng kiểm thử tự động** trên toàn bộ hệ thống:

| Tầng kiểm thử | Công cụ thực thi | Tổng số bài test tự động | Đạt (`Passed`) | Thất bại (`Failed`) | Bỏ qua (`Skipped` do không dùng Docker local) | Ghi chú thực tế |
| :--- | :--- | :---: | :---: | :---: | :---: | :--- |
| **Backend Unit & Integration** | JUnit 5, Mockito, MockMvc, WebTestClient, H2, JaCoCo | **256** | **208** | **1** | 47 | `1` test fail là `VideoTranscoderTest` phát hiện bug thật **`BUG-012`** (`v0\index.m3u8` trên Windows); toàn bộ QA test mới pass `100%`. |
| **AI Tutor (M7 Python RAG)** | `pytest`, `pytest-cov`, FastAPI `TestClient` | **228** | **174** | **0** | 54 | Bao phủ toàn bộ pipeline RAG, security HS256/JTI, parsing đa định dạng, Circuit Breaker & FinOps. |
| **Frontend Unit & Component** | Vitest `3.1.1`, Testing Library, Coverage V8 | **66** *(10 suites)* | **66** | **0** | 0 | `tsc --noEmit` đạt `0` lỗi; `eslint` đạt `0` lỗi. |
| **Frontend Automation E2E** | Playwright `1.64.1` (Chromium Desktop) | **12** *(4 specs)* | **12** | **0** | 0 | Tự động xuất `12` ảnh chụp màn hình `.png` + `2` video `.webm` vào `docs/testing/evidence/`. |
| **Tổng cộng Авто-Tests** | — | **562** | **460** | **1** *(bug thật)* | **101** | — |

---

## 2. Thống kê Tổng quan Kết quả Thực thi Đặc tả Test Case (`Test_Case_Specification.xlsx`)

Đối chiếu kết quả thực thi thực tế trên bộ **72 Test Cases chuẩn hóa** (gồm 37 kịch bản **Happy Path** và 35 kịch bản **Edge Case / Bảo mật**) trong [Test_Case_Specification.xlsx](./Test_Case_Specification.xlsx):

| Nhóm phân loại Test Case | Tổng số Test Case | Pass (Số lượng & %) | Fail (Số lượng & %) | Blocked (Số lượng & %) | Manual - Pending (Chờ bấm tay & %) |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **Happy Path** *(Luồng nghiệp vụ cốt lõi)* | **37** | **31** (`83.78%`) | **3** (`8.11%`) | **0** (`0.00%`) | **3** (`8.11%`) |
| **Edge Case** *(Biên, Ngoại lệ, Phân quyền & Bảo mật)* | **35** | **21** (`60.00%`) | **12** (`34.29%`) | **0** (`0.00%`) | **2** (`5.71%`) |
| **TỔNG CỘNG TOÀN HỆ THỐNG** | **72** (`100%`) | **52** (`72.22%`) | **15** (`20.83%`) | **0** (`0.00%`) | **5** (`6.94%`) |

### Danh sách 5 Kịch bản `Manual - Pending` (Để bấm tay bổ sung trên thiết bị / hạ tầng thật)
1. **`TC-021` (M2 - Happy Path):** Mở trình phát `HlsVideo` phát luồng `.m3u8` thật ở chế độ Toàn màn hình (Fullscreen) để kiểm tra trực quan lớp phủ `DynamicWatermark` nhảy vị trí và phụ đề `.vtt`.
2. **`TC-022` (M2 - Edge Case):** Mở đồng thời 2 thiết bị vật lý (Laptop & Điện thoại) phát video cùng 1 tài khoản để bấm giờ kiểm chứng cơ chế thu hồi luồng (`stream:lock`) sau 30 giây Heartbeat.
3. **`TC-068` (M5 - Happy Path):** Bấm lệnh In chứng chỉ / Xuất PDF khổ A4 ngang (`Ctrl+P`) trên `/student/certificates/:enrollmentId` kiểm tra bố cục khung viền, dấu Tiếng Việt và quét thử mã QR bằng camera điện thoại.
4. **`TC-071` (M7/Infra - Happy Path):** Kiểm thử thông luồng thực tế trên môi trường AWS Staging (CloudFront Signed `/hls/*` + Amazon SES OTP vào hộp thư thật) sau khi mở cổng `8000` của `BUG-003`.
5. **`TC-072` (M4 - Edge Case):** Ngắt Wi-Fi vật lý trên máy tính khi đang làm bài `MASS_EXAM`, chọn tiếp 5 đáp án lưu xuống IndexedDB (`examDraftStore`), rồi bật lại Wi-Fi kiểm chứng tự động đồng bộ delta.

---

## 3. Thống kê Defect / Bug theo Mức độ Nghiêm trọng & Trạng thái Xử lý

Chi tiết kỹ thuật và bằng chứng tái hiện của từng lỗi được ghi nhận đầy đủ tại [bug-report.md](./bug-report.md):

### 3.1. Bảng Thống kê 15 Lỗi Thực tế trên Bản `dev-2` Mới (`Waves 1–5`)

| Mức độ nghiêm trọng (Severity) | Tổng lỗi mới trên `dev-2` | Fixed | Re-tested | Open (Chưa xử lý) | Mã Bug ID tương ứng |
| :--- | :---: | :---: | :---: | :---: | :--- |
| **Critical** | **3** | 0 | 0 | **3** | `BUG-001`, `BUG-002`, `BUG-003` |
| **High** | **8** | 0 | 0 | **8** | `BUG-004`, `BUG-005`, `BUG-006`, `BUG-007`, `BUG-008`, `BUG-009`, `BUG-010`, `BUG-011` |
| **Medium** | **4** | 0 | 0 | **4** | `BUG-012`, `BUG-013`, `BUG-014`, `BUG-015` |
| **Low** | **0** | 0 | 0 | **0** | — |
| **TỔNG CỘNG (`dev-2`)** | **15** | **0** | **0** | **15** | `100%` có bằng chứng `.log` / `.png` / `.webm` |

> [!NOTE]
> **Kết quả kiểm thử lại 13 lỗi của phiên bản cũ (`OLD-BUG-001` → `OLD-BUG-013`):** **12/13 lỗi cũ đã được xác nhận `Closed`** trên nhánh `dev-2` (bao gồm lỗi `@PreAuthorize` trả 500 -> đã trả chuẩn 403, thiếu route trên API Gateway, tạo user rác SQS -> chuyển sang RabbitMQ, hardcode secret -> chuyển sang RS256 + `ProdSecretsGuard`, thiếu `ProtectedRoute` UI...). Riêng `OLD-BUG-001` đã sửa ở `login`/`refresh` nhưng còn hở ở `changePassword`/`resetPassword` nên được theo dõi tiếp tại **`BUG-008`**.

---

## 4. Báo cáo Code Coverage Chi tiết (Trích xuất trực tiếp từ JaCoCo, Pytest-Cov & Vitest V8)

Số liệu dưới đây được trích xuất tự động từ các tệp báo cáo vừa thực thi (`jacoco.xml`, `ai-tutor/coverage.json` và `frontend/coverage/coverage-summary.json`):

| Dịch vụ / Module | Công cụ đo | Độ bao phủ Tổng thể (Overall Line/Stmt Coverage) | Tầng Business Logic được đo | Độ bao phủ Tầng Business Logic | Đánh giá so với mục tiêu `60%–80%` |
| :--- | :--- | :---: | :--- | :---: | :---: |
| **`core-lms-service`** | JaCoCo `0.8.12` | **60.25%** (`4,457 / 7,398` lines) | `com.oep.corelms.service.*` | **70.45%** (`3,995 / 5,671` lines) | **ĐẠT** (Nằm chuẩn trong ngưỡng 60–80%) |
| **`assessment-service`** | JaCoCo `0.8.12` | **86.19%** (`1,997 / 2,317` lines) | `com.oep.assessment.service.*` *(+ `scheduler` 100%)* | **88.53%** (`1,844 / 2,083` lines) | **VƯỢT MỤC TIÊU** (> 80%) |
| **`worker-service`** | JaCoCo `0.8.12` | **78.97%** (`567 / 718` lines) | `listener` (90.44%), `outbox` (91.07%), `scheduler` (87.50%), `video` (84.36%) | **86.83%** (`558 / 638` lines) | **VƯỢT MỤC TIÊU** (> 80%) |
| **`api-gateway`** | JaCoCo `0.8.12` | **88.35%** (`326 / 369` lines) | `com.oep.gateway.config.*` *(Filters, Security, RateLimit)* | **89.07%** (`326 / 366` lines) | **VƯỢT MỤC TIÊU** (> 80%) |
| **`core-model`** | JaCoCo `0.8.12` | **51.01%** (`304 / 596` lines, gồm cả JPA entities) | `grading` (`FinalGrade`), `datasource`, `web`, `exception`, `event`, `util` | **100.00%** (`245 / 245` lines) | **VƯỢT MỤC TIÊU** (100% logic dùng chung) |
| **`ai-tutor` (Python M7)** | `pytest-cov` | **65.74%** (`3,569 / 5,429` stmts, tính cả CLI benchmark `evaluation/*`) | Runtime `oep_ai_tutor` *(chat, indexing, search, generation, security, ops)* | **87.09%** (`2,807 / 3,223` stmts) | **VƯỢT MỤC TIÊU** (> 80%) |
| **`frontend` (React 19)** | Vitest `v8` | **50.51%** (`9,229 / 18,270` lines; Branch: `69.38%`) | `src/lib/*` (`81.29%`) + `src/auth/*` (`100.00%`) *(+ `course-viewer` `82.92%`, `teacher/course-view` `81.07%`)* | **82.60%** (`1,049 / 1,270` lines) | **VƯỢT MỤC TIÊU** (> 80%) |
| **TỔNG HỢP TOÀN DỰ ÁN** | — | **58.62%** (`20,449 / 34,897` lines/stmts) | **Toàn bộ tầng Business Logic (Backend + AI Tutor + Frontend)** | **80.78%** (`10,824 / 13,396` lines/stmts) | **ĐẠT & VƯỢT CHUẨN** |

---

## 5. Bảng Đối chiếu Trực tiếp với 3 Tiêu chí Nghiệm thu (Exit Criteria Verification)

| STT | Tiêu chí nghiệm thu (Exit Criteria) | Ngưỡng yêu cầu | Kết quả đo lường thực tế trên `dev-2` | Đánh giá |
| :---: | :--- | :--- | :--- | :---: |
| **1** | **100% Happy Path đạt Pass hay chưa?** | `100%` kịch bản Happy Path đạt `Pass` | **Chưa đạt `100%`** — Hiện đạt **83.78%** (`31/37` Pass; có **3 kịch bản Happy Path bị `Fail`** do lỗi mã nguồn: `TC-026` thiếu nút mở khóa học `ARCHIVED_STATIC`, `TC-029` mất trắng bảng điểm khóa học `COMPLETED` trên `GradesPage`, `TC-043` không mở đáp án `MASS_EXAM` sau `endTime`; và `3` kịch bản `Manual - Pending`). | **CHƯA ĐẠT** |
| **2** | **Còn lỗi Critical / High nào chưa xử lý không?** | `0` lỗi `Critical` và `0` lỗi `High` ở trạng thái `Open` | **Còn `11` lỗi nghiêm trọng đang `Open`**, gồm **`3` lỗi `Critical`** (`BUG-001` lệch JSON khóa thi Redis, `BUG-002` xung đột hàm tạo prompt Socratic làm gãy CI, `BUG-003` Security Group ECS chặn cổng `8000` của `ai-tutor-api`) và **`8` lỗi `High`** (`BUG-004` → `BUG-011`). | **CHƯA ĐẠT** |
| **3** | **Code Coverage tầng Business Logic có đạt 60–80% không?** | Từ `60%` đến `80%` (hoặc cao hơn) trên tầng Business Logic | **Đạt xuất sắc trên toàn bộ 7 module:** `core-lms-service` (**70.45%**), `assessment-service` (**88.53%**), `worker-service` (**86.83%**), `api-gateway` (**89.07%**), `core-model` (**100.00%**), `ai-tutor` (**87.09%**), `frontend` `lib+auth` (**82.60%**) — trung bình toàn khối nghiệp vụ đạt **80.78%**. | **ĐẠT** |

---

## 6. Kết luận Nghiệm thu Phát hành (Release Decision) & Lộ trình Khắc phục

> [!CAUTION]
> ### KẾT LUẬN CUỐI CÙNG: **CHƯA ĐẠT ĐIỀU KIỆN RELEASE (NO-GO FOR PRODUCTION)**
> Mặc dù kiến trúc **Waves 1–5** trên nhánh `dev-2` đã hoàn thiện vượt bậc (khắc phục 12/13 lỗi cũ và đạt độ bao phủ kiểm thử tầng nghiệp vụ **80.78%**), hệ thống hiện **vi phạm Tiêu chí nghiệm thu số 1 và số 2** với **3 lỗi `Critical` và 8 lỗi `High` đang mở**, liên quan trực tiếp tới tính toàn vẹn phòng thi, bảo mật dữ liệu cá nhân (PDPD) và kết nối mạng Production trên AWS ECS.

### Danh mục Bắt buộc Khắc phục Trước Khi Phát hành (Mandatory Pre-Release Fixes)

1. **Nhóm Ưu tiên P0 — Khắc phục ngay 3 lỗi `Critical`:**
   - **`BUG-001` (`ActiveExamLock` JSON Contract):** Đồng bộ annotation `@JsonProperty` (hoặc dùng chung trực tiếp class `com.oep.coremodel.exam.ActiveExamLock`) tại `ExamLockCheckService`, `ActiveExamLockService` và `ExamSubmissionListener` để chấm dứt lỗi khóa nhầm thiết bị và lỗi `target_id = NULL`.
   - **`BUG-002` (`ai-tutor` Socratic Prompt):** Chuyển `chat/routes.py:350` và `chat/stream.py:156` sang gọi thống nhất `build_socratic_prompt(...)` (giữ đánh số `[1..K]` cho nguồn trích dẫn) để khôi phục hợp đồng Socratic và xanh toàn bộ pipeline PostgreSQL trên GitHub Actions CI.
   - **`BUG-003` (AWS ECS Security Group & Prod Storage Origin):** Mở cổng TCP `8000` nội bộ (`from_port = 8000, to_port = 8083` hoặc rule riêng cho `:8000`) trong `infra/aws/ecs-managed/network.tf`; sửa `AI_TUTOR_STORAGE_ORIGIN` trong `docker-compose.prod.yml` trỏ tới `http://minio:9000` và sửa tên bảng trong `backend/scripts/restore.sh` thành `ai_tutor.ai_source_revisions`.
2. **Nhóm Ưu tiên P1 — Khắc phục 8 lỗi `High` về Bảo mật dữ liệu, Công bằng thi cử & Luồng học viên:**
   - **Bảo mật dữ liệu & Xác thực (`BUG-004`, `BUG-008`):** Gọi `queryClient.clear()` ngay trong `AuthContext.logout()` & `completeAuth()` để chặn đứng rò rỉ PII chéo giữa hai người dùng; kiểm tra `user.getAccountStatus() == AccountStatus.ACTIVE` trong `AuthService.changePassword()`/`resetPassword()`; bổ sung kiểm tra vai trò `INSTRUCTOR` cho `TeacherCourseController`.
   - **Chống gian lận thi cử & Kiểm soát phạm vi bài học (`BUG-005`, `BUG-006`, `BUG-007`, `BUG-011`):** Đưa `checkNoBlockingExam()` lên **trước** bước đọc cache và bắt buộc kiểm tra điều kiện mở đáp án trong `MistakeExplanationService` (đồng thời bỏ `/mistakes/explain` khỏi whitelist `ExamPanicModeFilter`); gọi `identity.require_lesson_scope(...)` trong `analytics_routes.py` và preflight `chat/stream.py` (kèm truyền đủ 4 trường FinOps); bổ sung kiểm tra `effectiveEnd + 30s` trong `submitMassExamAsync()` và dùng `quiz.getEndTime()` trong `canReleaseCorrectAnswers()` cho `MASS_EXAM`.
   - **Khôi phục luồng UI Học viên bị chặn (`BUG-009`, `BUG-010`):** Bổ sung nút điều hướng vào `/student/courses/:courseId` cho thẻ `ARCHIVED_STATIC` trên `MyProgressPage.tsx`; cho phép `useCourseTasks.ts` tải điểm của cả khóa `COMPLETED` để hiển thị trên `GradesPage.tsx`; `throw` lại lỗi trong `uploadToSubmission()` (`AssignmentsTab.tsx`), truyền cờ `readOnly` xuống `<QuizRow />` và tắt tự lưu của `NotesPanel` khi `archivedStatic = true`.
3. **Nhóm Ưu tiên P2 — Hoàn tất 4 lỗi `Medium` (`BUG-012`..`BUG-015`) & Bấm tay 5 kịch bản `Manual - Pending`:**
   - Chuẩn hóa đường dẫn `/` cho tham số HLS của `VideoTranscoder.java` trên Windows; bọc `<form>` cho `EssayRow`/`GradingTab` và giữ lại `from.search` trên `LoginPage.tsx`; sau khi vá xong chạy hồi quy lại bộ 562 bài test tự động + bấm tay 5 kịch bản `TC-021, TC-022, TC-068, TC-071, TC-072` để ký duyệt Go-Live.
