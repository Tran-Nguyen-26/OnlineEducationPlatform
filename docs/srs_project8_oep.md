# TÀI LIỆU ĐẶC TẢ YÊU CẦU PHẦN MỀM (SOFTWARE REQUIREMENTS SPECIFICATION — SRS)

**Tên dự án:** Nền tảng Học trực tuyến và Luyện thi Tích hợp AI (Online Education Platform — OEP)  
**Mã tài liệu:** `SRS-OEP-P8-V1.4`  
**Phiên bản:** `1.4 (Bản Chốt Chính Thức — Đồng bộ Toàn diện BRD v1.4, Kiến trúc Logic v1.4 & Mã nguồn Thực tế)`  
**Chuẩn áp dụng:** [ISO/IEC/IEEE 29148:2018](https://standards.ieee.org/standard/29148-2018.html) (thay thế IEEE 830-1998)  
**Tài liệu nguồn đồng bộ:** [BRD_Project8_OEP.md](BRD_Project8_OEP.md) · [architecture_logical_project8_oep.md](architecture_logical_project8_oep.md) · [ARCHITECTURE_AI_CONTEXT.md](ARCHITECTURE_AI_CONTEXT.md) · [BUSINESS.md](../backend/BUSINESS.md)  
**Ngày ban hành:** 28/11/2026 *(Cập nhật đồng bộ thực tế `dev-2`: **12/12/2026**)*

> **Ghi chú đồng bộ 12/12/2026 (hiệu lực ưu tiên cho Phần 4 & 5 bên dưới):**
> - **Phạm vi AI Tutor (`FR-026`):** Chỉ lập chỉ mục tài liệu học (`TEXT`, `PDF`, `MD`, `JSON`, `DOCX`); đã loại bỏ `.vtt`/`.srt`/`VIDEO` và trích dẫn mốc video khỏi RAG (`AiTutorIndexOutbox`, `AiTutorSourceReadService`, `parsing.py`). Phụ đề `.vtt` giữ nguyên cho `<track>` trình phát `HlsVideo.tsx`. `FR-029` AI Quiz Generator loại khỏi MVP (`[STRETCH]`).
> - **Hoàn thành khóa & Chứng chỉ (`FR-07`):** Hoàn thành khóa bắt buộc đã gửi khảo sát CSAT/NPS (`CourseCompletionService`); Admin có API & UI thu hồi chứng chỉ `POST /api/admin/certificates/{certificateNumber}/revoke` ghi `AuditLog` (`REVOKE_CERTIFICATE`).
> - **Edge Media CDN (`GW-01`):** Đã triển khai **PA-A** (`CloudFront + S3 OAC + Signed URLs`) trong Terraform/code theo [ADR-005](adr/ADR-005-edge-media-cdn.md); phương án **PA-B (Cloudflare R2)** giữ làm lộ trình tối ưu chi phí nếu egress vượt `> 1 TB/tháng`.

> **Nguyên tắc biên soạn & Quy ước Đánh dấu Trạng thái v1.4:**
> 1. **Tách biệt "Cái gì" (What) và "Như thế nào" (How):** Chương 4 (`FR-001`..`FR-040`) và Chương 5 (`NFR-*`) đặc tả hành vi quan sát được, đầu vào/đầu ra, tiêu chí kiểm chứng và ngưỡng đo lường. Các ràng buộc công nghệ và kiến trúc hệ thống thực tế được cô lập tại **Mục 2.5**.
> 2. **Quy ước ưu tiên MoSCoW:** **`M` (Must-have — Core MVP)** · **`S` (Should-have — Stretch Goal)**.
> 3. **Quy ước trạng thái triển khai (đồng bộ BRD v1.4):**
>    * **`[ĐÃ TRIỂN KHAI]`** = Đã có trong mã nguồn và khớp đặc tả v1.4.
>    * **`[ĐÃ TRIỂN KHAI - CẦN VÁ LỖI]`** = Đã có mã nguồn nền tảng nhưng còn lỗi lệch FE–BE / lỗ hổng thực thi cần vá.
>    * **`[KẾ HOẠCH BỔ SUNG - MVP]`** = Yêu cầu bắt buộc của Core MVP v1.4, tiếp tục triển khai bổ sung.
>    * **`[ĐANG NGHIÊN CỨU - TBD]`** = Phương án triển khai biên đang cân nhắc (**PA-A** vs. **PA-B**).
>    * **`[STRETCH]`** = Tính năng mở rộng (mức `S`), triển khai sau khi hoàn tất Core MVP.

---

# 1. GIỚI THIỆU (INTRODUCTION)

## 1.1. Mục đích tài liệu (Purpose)

Tài liệu Đặc tả Yêu cầu Phần mềm (SRS) này xác định toàn bộ yêu cầu chức năng (`FR-001`..`FR-040`), yêu cầu phi chức năng (`NFR-*`), yêu cầu giao diện và yêu cầu dữ liệu cho hệ thống **Nền tảng Học trực tuyến và Luyện thi Tích hợp AI (Online Education Platform — OEP)** thuộc Project 8, phục vụ:
1. **Nhóm phát triển (Backend, Frontend, AI/Data Engineer, DevOps):** Cơ sở thống nhất để vá lỗi, bổ sung tính năng MVP, viết migration `Flyway V7+` và cấu hình hạ tầng.
2. **Nhóm Kiểm thử (QA/QC):** Căn cứ viết Acceptance Test Cases, Load Test (`500 CCU`), Chaos Test và bộ đánh giá AI (`Evaluation Pipeline P5`).
3. **Chủ sở hữu nghiệp vụ & Giảng viên hướng dẫn:** Căn cứ nghiệm thu phạm vi sản phẩm và truy vết 2 chiều với [BRD_Project8_OEP.md](BRD_Project8_OEP.md).

## 1.2. Phạm vi sản phẩm (Scope)

### 1.2.1. Hệ thống làm gì (In-Scope — 09 Nhóm Năng lực `FR-01`..`FR-09`)

OEP là nền tảng **Quản lý Học tập Đơn vị Sở hữu Đơn lẻ (`Single-Tenant Closed-Cohort B2B2C LMS`)** quy mô **1.000 – 2.000 học viên hoạt động** (`300 – 500` học viên/khóa), gồm 09 nhóm khả năng:
1. **Quản trị khóa học, LO tùy chọn, Ngân hàng đề & Media HLS (`FR-01`):** Chỉ `ADMIN` quản lý `Subject → Course → Module → Lesson → LessonContent`, gắn `Learning Outcome (LO)` & thang Bloom (`tùy chọn theo khóa`), Ngân hàng câu hỏi (thủ công + Import/Export CSV/JSON), Rubric, tỷ trọng điểm (`weight_% = 100%`), Publish Validation 2 lớp, nạp học liệu (`.mp4 ≤ 2 GB`, `.vtt/.srt ≤ 5 MB` tùy chọn, `PDF/DOCX ≤ 20 MB`, `.md/.json ≤ 5 MiB`) và đóng gói HLS **`360p/720p`**.
2. **Xác thực, Root Admin, 2 Chế độ Mã & Thời hạn Học Kết hợp (`FR-02`):** Đúng 3 vai trò RBAC (`STUDENT`, `INSTRUCTOR`, `ADMIN`) kèm cờ `is_root_admin = true` cho 01 **Root Admin** duy nhất; `STUDENT` tự đăng ký (`PENDING_VERIFICATION` + xác thực Email OTP/Link + Explicit Consent); `ADMIN` cấp tài khoản cả 3 vai trò (riêng tạo/khóa `ADMIN` chỉ Root Admin được phép); hỗ trợ **Mã mời theo lớp (`max_uses > 1`)** & **Mã kích hoạt 1 lần (`max_uses = 1`, lô CSV/QR + Mã gia hạn)**; thời hạn học linh hoạt theo đợt (`startAt/endAt`), theo cá nhân (`access_period_days` 90/180 ngày) hoặc kết hợp cả 2; hết hạn chuyển **Archived Read-Only Mode** kèm 2 rào chắn (`15h/tháng` & `Dormant 24 tháng`).
3. **Học tập HLS, Kiểm soát Luồng phát & Lộ trình Thích ứng (`FR-03`):** Phát HLS `360p/720p` kèm Dynamic Watermark & phụ đề `.vtt` tùy chọn; tối đa **03 thiết bị**, khóa cứng **01 Active Stream** (Last-wins, Heartbeat 30s), **Single-Device Exam Lock** (First-wins); mặc định **`SEQUENTIAL`** (toán tử `AND`: `≥ 80%` video tính ở Backend từ Heartbeat 30s + anti-seek + đọc tài liệu VÀ `≥ 70%` Mini-quiz; tùy chọn `FREE_NAVIGATION`); **Fast-track** qua `PRE_TEST ≥ 85%` theo LO hoặc Module.
4. **Khảo thí 4 loại Quiz, Remediation & Kỳ thi Đồng loạt 500 CCU (`FR-04`):** Phân loại `PRE_TEST`, `POST_TEST` (+ Remediation 100% video Module & Cooldown 24h), `MINI_QUIZ` (`Unlimited` + Socratic hint `< 70%`), `MASS_EXAM` (`≥ 500 CCU`, Hard Cutoff `T_end`, IndexedDB + Redis Delta Sync 20s/5s, Client Jitter 0–10s, Grace 30s, Auto-Finalize, Queue ưu tiên, Pre-warming 15p, Exam Panic Mode).
5. **Tự luận, Hàng đợi Chấm Ẩn danh, Rubric & Phúc khảo (`FR-05`):** Rich-text/Markdown hoặc PDF/DOCX `≤ 20 MB` (`headObject` + `≥ 50` từ); **Blind Grading đồng nhất** (bài tập, câu tự luận quiz, phúc khảo); Rubric + Claim/Lock 30p lưu nguyên tử trên DB chính (`assignment_submissions`); Resubmit trước hạn (`PENDING_REGRADE`, chặn khi `CLAIMED`/`REGRADE_*`); Phúc khảo 1 lần/7 ngày cho cả tự luận & quiz định tuyến **GV thứ 2 cùng Subject** (fallback duy nhất **Root Admin** + `AuditLog` mức cao) + cảnh báo lệch `> 15%`.
6. **Q&A Mốc giây, Thông báo Khóa học (`Announcement`), `Flag Issue` & Email DLQ (`FR-06`):** Thảo luận theo khóa/bài học kèm tệp & mốc giây video; GV đăng `Announcement` & bấm `Flag Content/Rubric Issue`; thông báo In-app & Email bất đồng bộ qua Outbox → RabbitMQ + Retry 3x + DLQ.
7. **Chứng nhận Số Open Badges 3.0, Analytics & Tuân thủ (`FR-07`):** Tự động xét hoàn thành (`100%` Module loại trừ `Waiver` + trung bình trọng số chính thức `≥ 70%`, loại Pre-test) + khảo sát **CSAT/NPS** → chứng nhận số [1EdTech Open Badges 3.0](https://www.imsglobal.org/spec/ob/v3p0/cert) (JSON-LD + chữ ký + QR/URL verify công khai); Dashboard Completion, Drop-off từng bài, Learning Gain, Bản đồ LO, FinOps Token AI; tuân thủ Luật 91/2025/QH15 & NĐ 356/2025/NĐ-CP.
8. **Trợ lý AI Socratic, Mistake Cache & Kiểm định P5 (`FR-08`):** Document RAG 5 định dạng (`TEXT/PDF/MD/JSON/DOCX`) + `.vtt` tùy chọn (`±90s` Timestamp), Access-Controlled RAG (`lesson_scope_sha256`), `ABSTAINED`, Prompt Socratic, khóa AI xuyên khóa theo `user_id` (Fail-Closed, mở cho `MINI_QUIZ`), quota `20 câu/ngày`, `≤ 1.000 ký tự`, `3 lượt (6 tin nhắn)`, **Cached Mistake Explanation** (mở cho Archived khi Cache Hit), XML Delimiters, Hard Timeout `15–20s` + Retrieval-only Fallback (Top-3), Evaluation Pipeline P5 & Token FinOps.
9. **Vận hành Trung tâm Bổ trợ (`FR-09` — Center Operations):** 05 tính năng vận hành đã triển khai: (1) Sổ cái học phí thủ công/công nợ/hoàn tiền/miễn giảm/biên lai; (2) Lịch buổi học & Điểm danh tùy chọn theo khóa; (3) Danh sách chờ `WAITLISTED` FIFO; (4) Điều kiện tiên quyết khóa học BFS; (5) Ghi danh hàng loạt email (`Bulk Enroll`) & Miễn trừ mục đánh giá (`Waiver`).

### 1.2.2. Hệ thống KHÔNG làm gì (Out-of-Scope)

1. **Không tích hợp cổng thanh toán trực tuyến, giỏ hàng hoặc lưu dữ liệu thẻ/ngân hàng:** Học phí thu ngoài hệ thống tại trung tâm; hệ thống chỉ cung cấp sổ cái ghi nhận thủ công (`FR-036`) và phát hành mã ghi danh.
2. **Không phải chợ khóa học đa đối tác (`Open Marketplace`):** `INSTRUCTOR` không tạo/sửa cấu trúc khóa học, LO, học liệu, Rubric hay ngân hàng đề.
3. **Không hỗ trợ chuẩn đóng gói bên thứ ba (`SCORM`, `xAPI`, `LTI`).**
4. **Không giám sát thi bằng Webcam AI Proctoring hoặc ép cài Safe Exam Browser.**
5. **Không cung cấp Live Chat 1-1, diễn đàn đa cấp hoặc phòng học truyền hình trực tiếp tích hợp (`Live Video Conferencing`):** Hệ thống chỉ hỗ trợ quản lý lịch buổi học & điểm danh tùy chọn (`FR-037`).

### 1.2.3. Mục tiêu và Lợi ích định lượng (Objectives & Benefits)

* **Toàn vẹn học thuật:** 0% học viên nhận chứng chỉ nếu chưa hoàn thành 100% Module bắt buộc (trừ `Waiver`) và đạt điểm trọng số bài thi chính thức `≥ 70%` (không tính Pre-test); 100% khóa có khai báo LO đạt đủ độ phủ học liệu & câu hỏi trước khi Publish.
* **Độ tin cậy khảo thí:** 0% bài làm bị mất dữ liệu khi đứt mạng phút cuối trong kỳ thi đồng loạt `500 CCU` (`RPO ≈ 0` trên trình duyệt, `RPO ≤ 5s` phút cuối trên Redis, tự động chốt `AUTO_FINALIZED`).
* **Tối ưu chi phí (`FinOps`):** Môi trường Demo AWS `ec2-demo` chỉ tốn `~$2–3/ngày` (chạy bằng Free Plan credit); môi trường Production (1.500 HV active, `~8 TB` video/tháng) đối chiếu 2 phương án `[TBD]`: **PA-A Thuần AWS (`~$775–850/tháng`; `< 1 TB/tháng ≈ $180–250`)** vs. **PA-B Hybrid AWS + Cloudflare R2 (`~$184–262/tháng`, `$0 Egress`)**; tỷ lệ trúng Mistake Cache đạt `≥ 85%–90%`.

## 1.3. Định nghĩa, từ viết tắt, thuật ngữ

| Thuật ngữ / Từ viết tắt | Định nghĩa chi tiết trong ngữ cảnh OEP v1.4 |
| :--- | :--- |
| **`STUDENT` / `INSTRUCTOR` / `ADMIN`** | Đúng 03 vai trò RBAC chính thức của hệ thống (thống nhất với DB & API; `STUDENT` tương đương học viên / Learner). |
| **`Root Admin` (`is_root_admin`)** | Duy nhất 01 tài khoản `ADMIN` gốc gắn cờ bất khả xâm phạm `is_root_admin = true`: không thể xóa/vô hiệu hóa/ẩn danh hóa; độc quyền tạo/khóa `ADMIN` khác và là nhánh fallback phúc khảo cuối cùng khi môn chỉ còn 01 GV. |
| **LO (Learning Outcome)** | Chuẩn đầu ra học thuật gắn **tùy chọn theo từng khóa học** cùng mức Bloom (`REMEMBER`, `UNDERSTAND`, `APPLY`). |
| **Invite Code / Active Code** | 02 chế độ mã ghi danh trên cùng bảng `course_invite_codes`: Mã mời theo lớp (`max_uses > 1`) và Mã kích hoạt 1 lần (`max_uses = 1`, gắn `1 tài khoản – 1 khóa`), kèm Mã gia hạn (`Extension Code`). |
| **Hybrid Access Period** | Thời hạn học linh hoạt kết hợp mốc chung toàn khóa (`courses.start_at`/`end_at`) và/hoặc thời hạn cá nhân (`courses.access_period_days`, mặc định 90/180 ngày) → lưu `enrollments.access_expires_at = min(...)`. |
| **Archived Read-Only Mode** | Chế độ Lưu trữ Xem tĩnh khi hết `access_expires_at` / khóa `ENDED` / đã `COMPLETED`: xem video (tối đa `15h/tháng`), đọc tài liệu, làm lại `MINI_QUIZ`, đọc Mistake Cache có sẵn (`0` token), đọc Q&A cũ; khóa mọi quyền phát sinh chi phí. |
| **Fast-track** | Miễn điều kiện xem `≥ 80%` video của các bài thuộc LO đạt chuẩn (hoặc Module đạt chuẩn nếu khóa không gắn LO) khi `PRE_TEST ≥ 85%`; không thay thế `POST_TEST`. |
| **Remediation Attempt** | Lượt thi lại bổ sung tự động (+1) của `POST_TEST` khi trượt hết `max_attempts`, yêu cầu xem lại `100%` video Module đó + `Cooldown 24 giờ`. |
| **Hard Cutoff / Grace Window** | Mốc đóng ca thi đồng loạt theo đồng hồ máy chủ (`T_end`) khóa chọn đáp án; cửa sổ ân hạn truyền tải `[T_end, T_end + 30s]` nhận gói `FINAL_SUBMIT` có `Client Jitter 0–10s`. |
| **Blind Grading & Claim Lease** | Ẩn danh học viên đồng nhất trên bài tập, câu tự luận quiz và phúc khảo; khóa chấm độc quyền 30 phút lưu nguyên tử trên `assignment_submissions` (`DS-01`) kèm Auto-extend Lease & `lock_token`. |
| **Center Operations** | 05 nghiệp vụ vận hành trung tâm bổ trợ (`FR-036`..`FR-040`): sổ cái học phí thủ công, lịch học/điểm danh tùy chọn, waitlist FIFO, điều kiện tiên quyết BFS, bulk enroll & waiver. |

## 1.4. Tài liệu tham khảo (References)

1. [BRD_Project8_OEP.md](BRD_Project8_OEP.md) — Tài liệu Yêu cầu Nghiệp vụ v1.4 (Single Source of Truth, 27/11/2026).
2. [architecture_logical_project8_oep.md](architecture_logical_project8_oep.md) — Tài liệu Kiến trúc Logic v1.4 & [ARCHITECTURE_AI_CONTEXT.md](ARCHITECTURE_AI_CONTEXT.md).
3. [BUSINESS.md](../backend/BUSINESS.md), [STATUS.md](../backend/STATUS.md), [OPERATIONS.md](../backend/OPERATIONS.md), [LOAD_TEST_REPORT.md](../backend/LOAD_TEST_REPORT.md), [ai-tutor/adr/README.md](../ai-tutor/adr/README.md).
4. Chuẩn quốc tế & pháp lý: [ISO/IEC/IEEE 29148:2018](https://standards.ieee.org/standard/29148-2018.html), [W3C WCAG 2.1 Level AA](https://www.w3.org/TR/WCAG21/), [1EdTech Open Badges 3.0](https://www.imsglobal.org/spec/ob/v3p0/cert), Luật Bảo vệ dữ liệu cá nhân số 91/2025/QH15 & Nghị định 356/2025/NĐ-CP.

---

# 2. MÔ TẢ TỔNG QUAN (OVERALL DESCRIPTION)

## 2.1. Bối cảnh sản phẩm (Product Perspective)

Hệ thống OEP vận hành độc lập cho trung tâm đào tạo, không tích hợp cổng thanh toán trực tuyến mà ghi nhận thu học phí ngoại tuyến qua sổ cái thủ công (`FR-036`) kết hợp cấp phát mã mời / mã kích hoạt. Hệ thống kết nối 3 nhóm hạ tầng phụ thuộc bên ngoài:
1. **Lưu trữ & Phân phối Đa phương tiện (`Object Storage & Media Edge CDN`):** Lưu tệp gốc `.mp4 ≤ 2 GB`, `.vtt/.srt ≤ 5 MB` (tùy chọn), `PDF/DOCX ≤ 20 MB`, `.md/.json ≤ 5 MiB` và phân phối HLS `360p/720p`.
2. **Nhà cung cấp AI Sinh & Nhúng Vector (`Provider-Agnostic LLM & Embedding API`):** Tiếp nhận truy vấn đã lọc sạch PII (`ephemeral_session_hash`) và bọc XML Delimiters để sinh phản hồi Socratic và lời giải thích lỗi sai.
3. **Dịch vụ Thư điện tử Giao dịch (`Transactional Email Gateway`):** Gửi email xác thực đăng ký, thông báo kết quả, lịch thi, cảnh báo hết hạn và OTP mở khóa tài khoản ngủ đông (bất đồng bộ qua hàng đợi + Retry 3x + DLQ).

### Sơ đồ Ngữ cảnh Hệ thống (System Context Diagram — Level 0)

```text
                      ┌─────────────────────────────────────────┐
                      │   Quy trình Thu phí & Giáo vụ Ngoại     │
                      │   tuyến Trung tâm (Ngoài cổng thanh toán│
                      └────────────────────┬────────────────────┘
                                           │ Lô Mã (CSV/QR) & Sổ cái thủ công
                                           ▼
┌──────────────────┐              ┌─────────────────┐              ┌──────────────────────┐
│    HỌC VIÊN      │◄────────────►│                 │◄────────────►│  QUẢN TRỊ VIÊN       │
│    (STUDENT)     │  Tự đăng ký, │                 │  Khóa/LO/Đề, │ (ADMIN & Root Admin) │
│ • Kích hoạt mã   │  Học HLS,    │   HỆ THỐNG OEP  │  Mã, Lịch thi│ • Tạo 3 vai trò      │
│ • Thi, Hỏi AI    │  Nộp bài, Q&A│  (Online Educ.  │  & Center Ops│ • Fallback Root Admin│
└──────────────────┘              │    Platform)    │              └──────────────────────┘
                                  │                 │              ┌──────────────────────┐
┌──────────────────┐              │                 │◄────────────►│  GIẢNG VIÊN          │
│ NGƯỜI TRA CỨU    │─────────────►│                 │  Chấm ẩn danh│    (INSTRUCTOR)      │
│ CHỨNG CHỈ (Public│  Xác thực QR └────────┬────────┘  Rubric, Q&A,│ • Phúc khảo độc lập  │
│ Verifier)        │  OpenBadges           │           Announcement│ • Flag Issue         │
└──────────────────┘                       │                       └──────────────────────┘
                                           ├──────────────────────────────┐
                 ┌─────────────────────────┼────────────────────┐         │
                 ▼                         ▼                    ▼         ▼
      ┌─────────────────────┐   ┌────────────────────┐   ┌────────────────────────┐
      │ Object Storage & CDN│   │ External LLM &     │   │ Transactional Email    │
      │ MinIO/S3 [TBD: R2]  │   │ Embedding API      │   │ Service (SMTP/SES/     │
      │ HLS 360p/720p       │   │ (Groq/Gemini/OpenAI│   │ Resend — Retry 3x DLQ) │
      └─────────────────────┘   │  PII-Stripped)     │   └────────────────────────┘
                                └────────────────────┘
```

## 2.2. Chức năng chính của sản phẩm (High-Level Use Case Diagram)

```text
┌─────────────────────────────────────────────────────────────────────────────────────────┐
│                        BIÊN HỆ THỐNG OEP v1.4 (SYSTEM BOUNDARY)                         │
│                                                                                         │
│  [Học viên (STUDENT)]                                                                   │
│     ├──► (UC-01: Tự đăng ký, Xác thực Email OTP/Link, Consent & Nhập mã ghi danh)       │
│     ├──► (UC-02: Làm Pre-test chẩn đoán & Mở khóa nhanh Fast-track theo LO/Module)      │
│     ├──► (UC-03: Học Video HLS 360p/720p, Tài liệu, Heartbeat 30s & Làm Mini-quiz)      │
│     ├──► (UC-04: Hỏi AI Tutor Socratic theo tài liệu/mốc video & Xem Mistake Cache)     │
│     ├──► (UC-05: Tham gia Kỳ thi đồng loạt 500 CCU, Post-test & Học bù Remediation 24h)  │
│     ├──► (UC-06: Nộp bài tự luận, Resubmit PENDING_REGRADE & Phúc khảo 1 lần/7 ngày)    │
│     ├──► (UC-07: Thảo luận Q&A mốc giây, Xem lịch học/thông báo & Xuất/xóa dữ liệu)     │
│     └──► (UC-08: Khảo sát CSAT/NPS, Xem Bản đồ LO & Nhận Chứng nhận Open Badges 3.0)    │
│                                                                                         │
│  [Giảng viên (INSTRUCTOR)]                                                              │
│     ├──► (UC-09: Claim 30p, Chấm bài tự luận & câu tự luận quiz ẩn danh theo Rubric)    │
│     ├──► (UC-10: Giải đáp Q&A, Đăng Announcement, Điểm danh buổi học & Flag Issue)      │
│     ├──► (UC-11: Chấm Phúc khảo độc lập — GV thứ 2 cùng Subject)                        │
│     └──► (UC-12: Xem Bảng điểm, Danh sách lớp & Dashboard Phân tích Học tập)            │
│                                                                                         │
│  [Quản trị viên (ADMIN & Root Admin)]                                                   │
│     ├──► (UC-13: Thiết kế Subject->Course->Module->Lesson, LO tùy chọn, Trọng số, Bank) │
│     ├──► (UC-14: Tải Video/Phụ đề .vtt tùy chọn/Tài liệu, Rubric & Publish 2 lớp)       │
│     ├──► (UC-15: Cấp TK 3 vai trò [Root tạo/khóa ADMIN] & Quản lý 2 chế độ Mã/Gia hạn)  │
│     ├──► (UC-16: Lên lịch Kỳ thi đồng loạt, Pre-warming & Giám sát Exam Panic Mode)     │
│     ├──► (UC-17: Giám sát Audit/DLQ, Cảnh báo lệch >15%, FinOps, Fallback Root Admin)   │
│     └──► (UC-18: Vận hành Trung tâm: Sổ cái học phí, Buổi học, Waitlist, Bulk, Waiver)  │
└─────────────────────────────────────────────────────────────────────────────────────────┘
```

## 2.3. Đặc điểm người dùng (User Classes and Characteristics)

| Nhóm người dùng | Quy mô dự kiến | Phương thức cấp tài khoản | Quyền hạn cốt lõi (Đồng bộ BRD v1.4) |
| :--- | :--- | :--- | :--- |
| **1. Học viên (`STUDENT`)** | 1.000 – 2.000 active (+ ~500 xem tĩnh) | **Tự đăng ký** (`PENDING_VERIFICATION` + OTP/Link Email + Explicit Consent) hoặc **Admin tạo hộ** (miễn verify email, bắt đổi MK lần đầu). | Nhập mã mời/mã kích hoạt, học HLS 360p/720p, làm 4 loại quiz, nộp tự luận (`≤ 20 MB`), Resubmit, phúc khảo (1x/7d), Q&A, hỏi AI Tutor (`20 câu/ngày`, `≤ 1.000 ký tự`), nhận Open Badges 3.0. |
| **2. Giảng viên (`INSTRUCTOR`)** | 15 – 30 người | **Admin cấp nội bộ** (bắt buộc đổi MK lần đầu). | Claim 30p & chấm bài tự luận ẩn danh theo Rubric; chấm phúc khảo độc lập (cùng Subject); chấm câu tự luận/đính chính lỗi đề quiz có lý do + `AuditLog` (cấm sửa trắc nghiệm `MASS_EXAM`); Q&A; đăng `Announcement`; điểm danh buổi học (nếu có); bấm `Flag Issue`. **Tuyệt đối không** sửa khóa học/LO/Rubric/ngân hàng đề. |
| **3. Quản trị viên (`ADMIN` & `Root Admin`)** | 3 – 5 nhân sự | Nội bộ; có duy nhất **01 `Root Admin` (`is_root_admin = true`)** bất khả xâm phạm. | **Chỉ Root Admin** tạo/khóa `ADMIN` khác và là nhánh fallback phúc khảo cuối cùng (`AuditLog` mức cao) khi môn chỉ còn 01 GV. Admin thường quản lý `INSTRUCTOR`/`STUDENT`, soạn khóa/LO tùy chọn/ngân hàng đề/Rubric, nạp học liệu, quản lý 2 chế độ mã, lên lịch thi, vận hành 5 nghiệp vụ Center Ops, giám sát Ops/DLQ/FinOps. **Admin thường tuyệt đối không chấm bài/phúc khảo.** |
| **4. Người tra cứu công khai (`Public Verifier`)** | Không giới hạn | Không cần đăng nhập. | Tra cứu URL/QR xác thực chứng nhận số Open Badges 3.0 (chỉ đọc). |

## 2.4. Môi trường vận hành (Operating Environment)

1. **Client:** Ứng dụng Web đáp ứng (`React 19 + Vite 8 + Tailwind v4 + hls.js`) chạy trên Chrome `≥ v115`, Firefox `≥ v115`, Safari `≥ v16.4`, Edge `≥ v115` hỗ trợ HTML5, MSE (HLS), `IndexedDB` và `Web Crypto API`.
2. **Server & Cloud:** Docker / OCI containers triển khai trên **AWS Terraform** (`infra/aws/ec2-demo` cho Demo/Load Test và `infra/aws/ecs-managed` Fargate + RDS + ElastiCache + Amazon MQ + S3 + CloudFront cho Production), giao tiếp `HTTPS (TLS 1.3)`.

## 2.5. Ràng buộc thiết kế và triển khai (Design and Implementation Constraints)

* **CON-01 (Ngân sách vận hành — FinOps `[ĐANG NGHIÊN CỨU - TBD]`):**
  * Demo/Đồ án (`infra/aws/ec2-demo`, `[ĐÃ TRIỂN KHAI]`): `~$2–3/ngày` (chạy bằng AWS Free Plan credit).
  * Production (1.500 HV active, `~8 TB` video/tháng): đối chiếu 2 phương án Media `[TBD]` trong BRD v1.4 §7.2: **PA-A Thuần AWS** (`~$775–850/tháng`; `< 1 TB/tháng ≈ $180–250`) vs. **PA-B Hybrid AWS Compute + Cloudflare R2 `$0 Egress`** (`~$184–262/tháng`).
* **CON-02 (Lưu trữ Đa phương tiện & HLS):** Object Storage tương thích S3 (`MinIO` dev / `AWS S3` prod / `[TBD PA-B]` `Cloudflare R2`), đóng gói bất đồng bộ **HLS `360p/720p`** (`[ĐÃ TRIỂN KHAI]`); phụ đề `.vtt` là **tùy chọn**; nâng cấp bảo vệ HLS tại biên theo `[TBD]` (**PA-A:** AWS CloudFront OAC + Signed Cookies vs. **PA-B:** Cloudflare R2 + Worker HMAC) kết hợp Dynamic Watermark.
* **CON-03 (Kiến trúc Dịch vụ, CSDL & Kỷ luật `core-model`/Flyway):**
  * Kiến trúc **Modular Service-Oriented** gồm 4 dịch vụ Java (`api-gateway`, `core-lms-service`, `assessment-service`, `worker-service`) + dịch vụ Python/FastAPI `ai-tutor` (+ 2 worker lập chỉ mục) (`[ĐÃ TRIỂN KHAI]`).
  * **PostgreSQL 16 (Primary + Read Replica)** cho dữ liệu LMS (`DS-01`, gồm ACID `outbox_events` & `audit_logs`) và **`ai-postgres` PG17 `pgvector` (`DS-02`, `ADR-0015`)** tách riêng để cô lập tải vector (hỗ trợ adapter Pinecone tùy chọn), lọc quyền bằng `lesson_scope_sha256`.
  * **Kỷ luật Schema:** Không chỉnh sửa các migration Flyway `V1–V6` đã áp dụng; mọi sửa đổi Entity trong `core-model` bắt buộc tạo migration `V7+` mới tại `core-lms-service`, biên dịch `core-model` và kiểm tra đủ 4 dịch vụ Java (`ddl-auto: validate`).
* **CON-04 (Bộ nhớ đệm, Hàng đợi & 05 Tiến trình Nền):** **Redis 7** (`DS-03`) cho rate-limit, revocation, idempotency, khóa `active_exam:{userId}`, stream lock 30s, pre-warm đề, nháp thi, Mistake Cache, quota AI 20/ngày và cờ Exam Panic; **RabbitMQ** (`oep.events` + DLQ) cùng Transactional Outbox và 05 tiến trình nền (`W01` Exam Finalizer, `W02` HLS, `W03` AI Indexer trong `ai-tutor`, `W04` Notification/Email DLQ, `W05` Scheduled Lifecycle & Exam Ops).
* **CON-05 (Pháp lý & AI Provider-Agnostic):** Tuân thủ Luật 91/2025/QH15 & Nghị định 356/2025/NĐ-CP; PII Stripping (`ephemeral_session_hash`) + XML Delimiters; kiến trúc AI **Provider-Agnostic** (`Groq`/`Gemini 2.5 Flash`/`GPT-4o-mini` cho generation; `Jina`/`OpenAI`/`Gemini` cho embedding; Dev mặc định Groq+Jina, Prod khuyến nghị Gemini/GPT-4o-mini).
* **CON-06 (API & Bản địa hóa):** 100% REST API tuân thủ OpenAPI 3.0; Tiếng Việt (`vi-VN`) là ngôn ngữ mặc định bắt buộc (`M`), Song ngữ Tiếng Anh (`en-US`) là `[STRETCH]` (`S`).

## 2.6. Giả định và phụ thuộc (Assumptions and Dependencies)

### 2.6.1. Giả định (Assumptions)
* **ASM-01 (Phụ đề `.vtt` tùy chọn):** Trung tâm có thể tải kèm hoặc không tải kèm tệp `.vtt`/`.srt` cho từng video; hệ thống không chạy ASR trong MVP. Bài học có `.vtt` được mở tính năng phụ đề tương tác và Timestamp AI `±90s`; bài không có `.vtt` vẫn dùng AI Tutor bình thường trên 5 định dạng tài liệu (`TEXT/PDF/MD/JSON/DOCX`).
* **ASM-02 (Thu học phí ngoài hệ thống):** Giao dịch tiền mặt/chuyển khoản diễn ra tại trung tâm; Admin ghi nhận vào sổ cái thủ công (`FR-036`) và cấp mã ghi danh / ghi danh hàng loạt.
* **ASM-03 (Bài nộp tự luận text-searchable):** Học viên xuất tệp `PDF/DOCX` có lớp văn bản trích xuất được (`≥ 50` từ, `≤ 20 MB`), không nộp ảnh scan trắng.

### 2.6.2. Phụ thuộc (Dependencies)
* **DEP-01:** Tính sẵn sàng và hạn mức của nhà cung cấp LLM & Embedding cấu hình (`Groq` / `Google Gemini` / `OpenAI` / `Jina`).
* **DEP-02:** Hạ tầng đám mây AWS (`EC2`/`ECS`/`RDS`/`ElastiCache`/`Amazon MQ`/`S3`/`CloudFront`) và `[TBD PA-B]` Cloudflare R2/Workers.
* **DEP-03:** Dịch vụ Email giao dịch (`SMTP` / `Amazon SES` / `Resend`).

---

# 3. YÊU CẦU GIAO DIỆN BÊN NGOÀI (EXTERNAL INTERFACE REQUIREMENTS)

## 3.1. Giao diện người dùng (User Interfaces)

### 3.1.1. Quy ước Giao diện Chung
1. **Responsive Breakpoints:** Desktop (`≥ 1024px`), Tablet (`768px – 1023px`), Mobile (`320px – 767px`), giao diện mặc định Tiếng Việt (`vi-VN`).
2. **Tiếp cận ([WCAG 2.1 Level AA](https://www.w3.org/TR/WCAG21/)):** Tỷ lệ tương phản `≥ 4.5:1` (chữ thường) / `≥ 3:1` (chữ lớn); trình phát HLS và màn hình làm bài thi điều khiển 100% bằng bàn phím (`Tab`, `Space`, phím mũi tên / phím số `1–4`), focus trap cho Modal, nhãn `ARIA`, phụ đề `<track>` đồng bộ cho các video có `.vtt`.
3. **Đồng hồ & Lưu nháp Ca thi:** Đồng hồ đồng bộ máy chủ cố định góc trên phải; trạng thái lưu nháp 3 mức: `"Đang lưu..."`, `"Đã lưu trên thiết bị (Offline)"`, `"Đã đồng bộ máy chủ lúc HH:MM:SS"`.

### 3.1.2. Wireframe Khung Giao diện Trọng tâm

#### (A) Màn hình Học Video HLS tích hợp AI Tutor Socratic (`UI-STUDENT-01`)
```text
+--------------------------------------------------------------------------------------------------+
| [Logo OEP] Khóa học: Kiến trúc Điện toán Đám mây     Tiến độ khóa: [██████░░░░] 62%    [Học viên]|
+------------------------------------------------------------------+-------------------------------+
|                                                                  | TRỢ LÝ AI SOCRATIC (14/20 câu)|
|   +----------------------------------------------------------+   |-------------------------------|
|   |                                                          |   | Ngữ cảnh: Bài 4 • Mốc [12:45] |
|   |                 KHUNG PHÁT VIDEO HLS                     |   | (Mốc video hiện khi có .vtt)  |
|   |         [Watermark động: hv0124@email.com - ID:1024]     |   | [Học viên]: Tại sao ở 12:45   |
|   |                                                          |   | hệ thống cần Signed Cookie    |
|   |   [▶] 00:12:45 / 00:58:20  [====●---------] [CC] [720p]  |   | thay vì Presigned URL lẻ?     |
|   +----------------------------------------------------------+   |                               |
|   [✨ Hỏi AI tại mốc 12:45*]   [💬 Đặt câu hỏi Q&A tại 12:45]    | [AI Tutor]: Câu hỏi rất hay!  |
|------------------------------------------------------------------| Thử tính xem video 60 phút có |
| [Tab: Phụ đề .vtt*] [Tab: Tài liệu] [Tab: Q&A (8)]               | bao nhiêu đoạn .ts 6 giây?    |
|  12:30  Khi đóng gói sang chuẩn HLS (360p/720p)...               | Nếu mỗi người 1 URL khác nhau |
| >12:45< [Đang phát] CDN Edge chỉ cache tối ưu khi URL segment... | thì CDN Cache Hit sẽ ra sao?  |
|------------------------------------------------------------------| 📄 Nguồn: [Nhảy tới 12:42]    |
| ĐIỀU KIỆN MỞ BÀI TIẾP THEO (Sequential Mastery — Toán tử AND):   |-------------------------------|
| [✓] 1. Xem ≥ 80% video (Heartbeat 30s: 85%) + Đọc tài liệu       | [Nhập câu hỏi (≤1.000 ký tự)..]|
| [ ] 2. VÀ Đạt ≥ 70% Mini-quiz cuối bài ---> [Làm Mini-quiz ngay] | (* hiện khi bài có .vtt)      |
+------------------------------------------------------------------+-------------------------------+
```

#### (B) Màn hình Kỳ thi Đồng loạt (`UI-STUDENT-02`)
```text
+--------------------------------------------------------------------------------------------------+
| KỲ THI ĐỒNG LOẠT GIỮA KỲ (Mã đề: #EX-204)       🟢 Đã đồng bộ Server: 20:42:10 | ⏱ CÒN: 17:49   |
| ⚠️ Trợ lý AI đã bị khóa xuyên khóa trong suốt thời gian làm bài thi.                             |
+----------------------------------------------------------------------+---------------------------+
| CÂU HỎI 14 / 40 (LO-03 • Vận dụng — hiện nếu khóa gắn LO)            | DANH SÁCH CÂU HỎI         |
|                                                                      | [01✓][02✓][03✓][04✓][05✓] |
| Trong kịch bản 500 học viên nộp bài cùng lúc tại mốc 21:00:00,       | [06✓][07⚑][08✓][09✓][10✓] |
| giải pháp nào kết hợp đúng Client + Server để chống mất bài?         | [11✓][12✓][13✓][14●][15 ] |
|                                                                      |                           |
|  ( ) A. Gửi trực tiếp vào Database qua kết nối đồng bộ.              | ✓ Đã chọn  ⚑ Xem lại      |
|  (●) B. Lưu nháp IndexedDB + Redis Delta Sync + Grace Window 30s.    | ● Đang mở                 |
|  ( ) C. Tăng thời gian làm bài thêm 30 phút cho toàn bộ thí sinh.    |---------------------------|
|  ( ) D. Ép trình duyệt tải lại trang mỗi 5 giây.                     | [⚑ Đánh dấu câu này]      |
|                                                                      |                           |
| [← Câu trước (Phím ←)]                         [Câu tiếp (Phím →) →] | [  NỘP BÀI SỚM (SUBMIT) ] |
+----------------------------------------------------------------------+---------------------------+
```

#### (C) Màn hình Chấm bài Tự luận Ẩn danh theo Rubric (`UI-INSTRUCTOR-01`)
```text
+--------------------------------------------------------------------------------------------------+
| HÀNG ĐỢI CHẤM BÀI TỰ LUẬN (Ẩn danh) • Mã bài nộp: #SUB-88412     🔒 Khóa chấm còn: 28:15 (Tự gia hạn)|
+------------------------------------------------------------------+-------------------------------+
| KHUNG XEM BÀI LÀM (PDF/DOCX Text-Searchable • 1.240 từ • 1.4 MB) | BẢNG CHẤM THEO RUBRIC         |
|------------------------------------------------------------------|-------------------------------|
| [Tìm trong bài...] [Tải file gốc]                                | Tiêu chí 1: Phân tích tải     |
| 1. Phân tích bài toán chịu tải kỳ thi đồng loạt                  | (Tối đa: 4.0 điểm)            |
| Hệ thống được thiết kế cho 1.500 học viên hoạt động với đỉnh tải | [ ] Xuất sắc (4.0)            |
| 500 CCU. Khi mở đề, toàn bộ đề thi được đọc từ bộ nhớ đệm...     | [●] Tốt (3.0)                 |
|                                                                  | [ ] Đạt yêu cầu (2.0)         |
| 2. Thiết kế cơ chế dự phòng khi dịch vụ AI bên thứ ba gặp sự cố  | Nhận xét TC1: Tính đúng RPS...|
| Khi LLM API trả về lỗi HTTP 429 hoặc 503, hệ thống kích hoạt...  |-------------------------------|
|                                                                  | Tiêu chí 2: Kịch bản chịu lỗi |
|                                                                  | Điểm: [ 5.5 ] / 6.0           |
|------------------------------------------------------------------| Nhận xét chung: [...........] |
| [🚩 Báo lỗi đề/Rubric cho Admin]     [Trả bài về Hàng đợi chung] | [ LƯU & CÔNG BỐ ĐIỂM (8.5) ]  |
+------------------------------------------------------------------+-------------------------------+
```

## 3.2. Giao diện phần cứng (Hardware Interfaces)

Không giao tiếp phần cứng chuyên dụng ngoài; mọi tương tác thông qua trình duyệt web chuẩn của hệ điều hành.

## 3.3. Giao diện phần mềm (Software Interfaces)

| Mã SI | Hệ thống / Dịch vụ kết nối | Mục đích tích hợp | Dữ liệu trao đổi (Input / Output) | Cơ chế xử lý khi dịch vụ lỗi |
| :--- | :--- | :--- | :--- | :--- |
| **SI-01** | **Object Storage & Edge CDN (`MinIO` dev / `AWS S3 + CloudFront` `[TBD PA-B: Cloudflare R2 + Worker]`)** | Lưu `.mp4 ≤ 2 GB`, `.vtt ≤ 5 MB` (tùy chọn), `PDF/DOCX ≤ 20 MB`, `.md/.json ≤ 5 MiB`, HLS `360p/720p` và phát luồng video. | **In:** `Presigned PUT URL` có xác thực `headObject`; `GET` kèm Signed Playlist (GĐ1) hoặc Edge Signed Cookie (`[TBD]` PA-A/PA-B).<br>**Out:** Manifest `.m3u8`, phân đoạn `.ts`, tệp tài liệu. | `hls.js` tự retry 3 lần khi lỗi phân đoạn `.ts`; tự fallback video gốc nếu HLS lỗi/đang transcode. |
| **SI-02** | **External LLM & Embedding API (Provider-Agnostic: `Groq`/`Gemini 2.5 Flash`/`GPT-4o-mini` & `Jina`/`OpenAI`/`Gemini`)** | Tạo vector nhúng, sinh phản hồi Socratic và lời giải thích lỗi sai (lazy-cache). *(AI Quiz Generator là `[STRETCH]`.)* | **In:** JSON chứa System Prompt Socratic, trích đoạn học liệu bọc XML `<context>`, câu hỏi `≤ 1.000` ký tự đã lọc sạch PII (`ephemeral_session_hash`).<br>**Out:** Văn bản JSON / SSE kèm `input_tokens`, `output_tokens`. | **TTFT < 3s (SSE), Hard Timeout `15–20s` + Circuit Breaker:** Trả kết quả `< 50 ms` từ `Mistake Cache` (nếu có) hoặc **Retrieval-only Fallback** trả ngay **Top-3 đoạn học liệu (`TEXT/PDF/MD/JSON/DOCX`) hoặc transcript `.vtt`** liên quan nhất khi LLM lỗi `429/503/Timeout`. |
| **SI-03** | **Transactional Email Service (`SMTP` / `Amazon SES` / `Resend`)** | Gửi email xác thực đăng ký, kết quả chấm/phúc khảo, lịch thi, cảnh báo hết hạn, OTP Dormant. | **In:** Payload từ RabbitMQ chứa email nhận, tiêu đề, nội dung HTML/Text.<br>**Out:** `Message ID` hoặc mã lỗi. | Bất đồng bộ qua Outbox → RabbitMQ; sửa `EmailSender` không nuốt lỗi, **Retry 3 lần (Exponential Backoff)** → đẩy `DLQ`; thông báo In-app vẫn hiện tức thì. |
| **SI-04** | **Hệ Kho Dữ liệu (`PostgreSQL 16` + `ai-postgres PG17 pgvector` + `Redis 7`)** | Lưu dữ liệu giao dịch LMS + ACID `AuditLog`/`Outbox` (`DS-01`), vector chunks & hội thoại/token AI (`DS-02`), và trạng thái nhanh/nháp thi/khóa/cache (`DS-03`). | SQL (Primary/Replica), Vector cosine search lọc `lesson_id = ANY(...)`, và Redis commands. | DB chính > 80% khi thi → bật `Exam Panic Mode`; `DS-03` chết → *fail-open* cho đọc thường, *Degraded Mode* (`IndexedDB` + Queue + `DS-01` Replica) trong ca thi và **Fail-Closed** cho khóa chống gian lận AI. |

## 3.4. Giao diện truyền thông (Communication Interfaces)

1. **HTTPS (TLS 1.3) & HSTS** bắt buộc cho mọi kết nối ngoài; payload `application/json; charset=utf-8` (OpenAPI 3.0) và `text/event-stream` (SSE) cho AI Tutor.
2. **Xác thực:** `Authorization: Bearer <JWT RS256>` + Refresh Token xoay khóa + Redis Token Revocation + `Idempotency-Key` trên API ghi; luồng HLS nâng cấp lên **Edge Signed Session Cookie** (`[TBD]` PA-A CloudFront OAC vs. PA-B Cloudflare Worker HMAC).
3. **Đồng bộ Thời gian:** Máy chủ đồng bộ **NTP** theo chuẩn `UTC`, hiển thị `Asia/Ho_Chi_Minh (UTC+7)` ở giao diện.

---

# 4. YÊU CẦU CHỨC NĂNG (FUNCTIONAL REQUIREMENTS — `FR-001`..`FR-040`)

## 4.1. Phân hệ 1: Đăng ký, Xác thực, Root Admin, RBAC & Kiểm soát Thiết bị / Luồng phát *(Ưu tiên: `M`)*

* **Tác nhân:** `STUDENT`, `INSTRUCTOR`, `ADMIN`, `Root Admin`.
* **Luồng chính:**
  1. `STUDENT` tự đăng ký bằng Email + Mật khẩu + đánh dấu `Explicit Consent` → tài khoản khởi tạo ở trạng thái **`PENDING_VERIFICATION`**, nhận OTP/Link xác thực qua Email (hiệu lực **15–30 phút**, có rate-limit gửi lại) → xác thực thành công chuyển sang `ACTIVE`.
  2. `ADMIN` cấp phát tài khoản nội bộ cho `INSTRUCTOR` và `STUDENT` (miễn xác thực email, mật khẩu tạm hiển thị 1 lần, bắt buộc đổi mật khẩu lần đăng nhập đầu `must_change_password = true`). **Riêng việc tạo/vô hiệu hóa tài khoản `ADMIN` khác chỉ `Root Admin` (`is_root_admin = true`) mới có quyền thực hiện.**
  3. Khi đăng nhập, hệ thống kiểm tra trạng thái tài khoản, khóa sai mật khẩu (5 lần sai → khóa 15p), giới hạn thiết bị (**03 thiết bị** khi `ACTIVE`, **01 thiết bị** khi `ARCHIVED_STATIC`), cấp JWT RS256 + Refresh Token.
* **Ngoại lệ chính:**
  * `3a.` Tài khoản **`DORMANT`** (không đăng nhập `≥ 24 tháng`): chặn đăng nhập, gửi OTP về email gốc để kích hoạt lại sang `ACTIVE`.
  * `3b.` Đang có phiên thi chính thức (`PRE_TEST`, `POST_TEST`, `MASS_EXAM`) `IN_PROGRESS` trên thiết bị khác (**First-wins** kiểm tra qua `active_exam:{userId}` trên Redis, **Fail-Closed** fallback `DS-01`): chặn mở đề trên thiết bị mới trừ khi học viên xác nhận hủy phiên cũ kèm ghi `Device Handover Audit Log`.
  * `3c.` Thiết bị B bấm phát video khi thiết bị A đang phát (**Last-wins**): tự động thu hồi `Active Stream Lock` (TTL 45s) trên A (tạm dừng A kèm thông báo) và chuyển quyền phát sang B.

| Mã YC | Tên yêu cầu | Đặc tả chi tiết & Tiêu chí kiểm chứng | Ưu tiên & Trạng thái |
| :--- | :--- | :--- | :--- |
| **FR-001** | Tự đăng ký (`PENDING_VERIFICATION`), Cấp phát 3 Vai trò & Bảo vệ `Root Admin` | • `STUDENT` tự đăng ký phải lưu `consent_at`, khởi tạo `PENDING_VERIFICATION` và xác thực Email OTP/Link (15–30p, có rate-limit gửi lại) mới chuyển `ACTIVE`.<br>• Hệ thống giữ đúng 3 vai trò RBAC (`STUDENT`, `INSTRUCTOR`, `ADMIN`) kèm cờ bất khả xâm phạm `is_root_admin = true` cho 01 **Root Admin** duy nhất (chặn 100% thao tác xóa, `DISABLED`, hạ quyền, ẩn danh hóa).<br>• Chỉ **Root Admin** được tạo/vô hiệu hóa tài khoản `ADMIN` khác; `ADMIN` thường tạo được `INSTRUCTOR` và `STUDENT` (mật khẩu tạm, miễn verify email, bắt đổi MK lần đầu). | `M` · `[ĐÃ TRIỂN KHAI]` đăng ký/consent/tạo GV-HV; `[KẾ HOẠCH BỔ SUNG - MVP]` `PENDING_VERIFICATION` & Root Admin |
| **FR-002** | Xác thực JWT RS256/JWKS, Thu hồi Token & RBAC 100% API | Xác thực JWT RS256 + JWKS xoay khóa + Redis token revocation trên 100% API; trả `401` khi thiếu/hết hạn/thu hồi token và `403` khi sai vai trò (khóa tuyệt đối `/api/admin/**` chỉ cho `ADMIN`; `INSTRUCTOR` chỉ đọc nội dung khóa). | `M` · `[ĐÃ TRIỂN KHAI]` |
| **FR-003** | Giới hạn 03 Thiết bị & Khóa 01 Luồng Video (**Last-wins**) | Khi `ACTIVE`: tối đa **03 thiết bị** (thiết bị thứ 4 tự thu hồi thiết bị cũ nhất, lưu `refresh_tokens.device_info`), khóa cứng **01 Active Media Stream** qua Heartbeat 30s (TTL 45s, chính sách **Last-wins** tự dừng thiết bị cũ). Khi `ARCHIVED_STATIC`: tối đa **01 phiên / 01 luồng phát**. | `M` · `[KẾ HOẠCH BỔ SUNG - MVP]` |
| **FR-004** | Khóa Đơn Thiết bị khi Đang Thi (**First-wins** & Fail-Closed) | Khi có phiên `IN_PROGRESS` thuộc `PRE_TEST`/`POST_TEST`/`MASS_EXAM` (ghi khóa `active_exam:{userId}` trên Redis, fallback `DS-01` Fail-Closed), chặn mở đề trên thiết bị thứ hai trừ khi xác nhận hủy phiên cũ có ghi IP, `User-Agent`, timestamp vào `AuditLog` (`Device Handover Audit Log`). | `M` · `[KẾ HOẠCH BỔ SUNG - MVP]` |
| **FR-005** | Khôi phục Tài khoản Ngủ đông (`Dormant 24 tháng`) | Tài khoản `DORMANT` (không đăng nhập `≥ 24 tháng`) bắt buộc xác thực OTP gửi tới email gốc trước khi khôi phục sang `ACTIVE` và mở lại quyền xem tĩnh. | `M` · `[KẾ HOẠCH BỔ SUNG - MVP]` |

---

## 4.2. Phân hệ 2: Quản lý Khóa học, LO Tùy chọn, Ngân hàng Đề & Media HLS *(Ưu tiên: `M` — Authoring Plane `M02`/`M03`)*

* **Tác nhân:** `ADMIN` (độc quyền biên soạn); `INSTRUCTOR` (chỉ đọc & gửi `Flag Issue`).

| Mã YC | Tên yêu cầu | Đặc tả chi tiết & Tiêu chí kiểm chứng | Ưu tiên & Trạng thái |
| :--- | :--- | :--- | :--- |
| **FR-006** | Quản lý Độc quyền Khóa học, LO Tùy chọn, Ngân hàng Đề & Rubric | Chỉ `ADMIN` quản lý `Subject → Course → Module → Lesson → LessonContent`, cấu hình tỷ trọng điểm chính thức (`weight_% = 100%`), cấu hình 4 loại Quiz, cấu hình Rubric tự luận và quản lý **Ngân hàng câu hỏi thủ công + Import/Export CSV/JSON** (chống CSV formula injection). Gắn **LO & thang Bloom (`REMEMBER`/`UNDERSTAND`/`APPLY`) là tùy chọn theo từng khóa học**. | `M` · `[ĐÃ TRIỂN KHAI]` khung khóa/CSV-JSON bank; `[KẾ HOẠCH BỔ SUNG - MVP]` LO tùy chọn, 4 loại Quiz, Rubric, trọng số 100% |
| **FR-007** | Upload Trực tiếp, Xác thực `headObject`, HLS `360p/720p` & `.vtt` Tùy chọn | • Kiểm tra giới hạn trước khi cấp Presigned PUT và xác thực dung lượng/MIME thật trên Object Storage (`headObject`, xóa ngay nếu quá cỡ): `.mp4 ≤ 2 GB`, `.vtt/.srt ≤ 5 MB` (**tùy chọn**), `PDF/DOCX ≤ 20 MB`, `.md/.json ≤ 5 MiB`.<br>• Worker bất đồng bộ (`W02`) đóng gói video sang **HLS `360p/720p`**; khi bài có `.vtt`, worker `W03` bóc tách timestamped chunks (`start_sec`, `end_sec`) vào `DS-02`. | `M` · `[ĐÃ TRIỂN KHAI]` Presigned, size verify, HLS 360p/720p; `[KẾ HOẠCH BỔ SUNG - MVP]` UI/track/parser `.vtt` & `.docx` |
| **FR-008** | Kiểm định Xuất bản 2 Lớp (`Course Publish Validation`) | Chặn chuyển `DRAFT → PUBLISHED` nếu vi phạm:<br>• **Lớp 1 (Mọi khóa):** thiếu `≥ 1` Module/Lesson/học liệu; tổng `weight_%` bài thi chính thức `≠ 100%`; hoặc khóa có bài tự luận nhưng chưa có **`≥ 2` GV phụ trách** (hoặc `≥ 2` GV `ACTIVE` cùng `Subject`).<br>• **Lớp 2 (Khi khóa có khai báo LO):** tồn tại bất kỳ LO nào thiếu `< 1` học liệu, `< 3` câu Mini-quiz, hoặc `< 1` câu thi chính thức. | `M` · `[ĐÃ TRIỂN KHAI]` check ≥ 1 lesson; `[KẾ HOẠCH BỔ SUNG - MVP]` Publish Validation 2 lớp đầy đủ |
| **FR-009** | Gắn cờ Báo lỗi Nội dung / Rubric (`Flag Content Issue`) | Cung cấp nút `"Báo lỗi nội dung/Rubric"` trên giao diện xem bài, chấm bài và Q&A để `INSTRUCTOR` gửi cảnh báo gắn `(lesson_id / question_id / rubric_id, mô tả)` tới hàng đợi xử lý của `ADMIN`. | `M` · `[KẾ HOẠCH BỔ SUNG - MVP]` |

---

## 4.3. Phân hệ 3: Ghi danh 2 Chế độ Mã & Thời hạn Học Kết hợp *(Ưu tiên: `M`)*

* **Tác nhân:** `ADMIN`, `STUDENT`, `W05 (Scheduler)`.

| Mã YC | Tên yêu cầu | Đặc tả chi tiết & Tiêu chí kiểm chứng | Ưu tiên & Trạng thái |
| :--- | :--- | :--- | :--- |
| **FR-010** | Quản lý 02 Chế độ Mã Ghi danh & Mã Gia hạn | Hỗ trợ trên `course_invite_codes`: (1) **Mã mời theo lớp (`max_uses > 1`)**; (2) **Mã kích hoạt 1 lần (`max_uses = 1`, gắn 1 HV – 1 khóa)** kèm tạo lô **CSV/QR**, thu hồi, cấp lại và **Mã gia hạn (`Extension Code`)** cộng trực tiếp `+K` ngày vào `enrollments.access_expires_at`. | `M` · `[ĐÃ TRIỂN KHAI]` mã lẻ & `max_uses`; `[KẾ HOẠCH BỔ SUNG - MVP]` lô CSV/QR, cấp lại, Extension Code |
| **FR-011** | Kích hoạt Mã Nguyên tử, Bất biến & Chống Dò Mã | Giao dịch kích hoạt mã đảm bảo Atomic & Idempotent (1 mã 1 lần chỉ kích hoạt được duy nhất 01 tài khoản dưới `≥ 10` yêu cầu đồng thời). **Chống brute-force:** nhập sai mã quá **5 lần trong 15 phút** → tạm khóa chức năng nhập mã của tài khoản trong **30 phút** (`oep:code-lock:{userId}`). | `M` · `[ĐÃ TRIỂN KHAI]` atomic lock theo course; `[KẾ HOẠCH BỔ SUNG - MVP]` atomic SQL mã 1 lần & khóa brute-force 5x/15p |
| **FR-012** | Thời hạn Học Kết hợp & Chế độ Lưu trữ Xem tĩnh (`Archived Read-Only`) | • Khi tạo khóa, `ADMIN` chọn 1 trong 2 hoặc kết hợp cả 2: theo đợt (`start_at`/`end_at` → `UPCOMING`/`ONGOING`/`ENDED`) và/hoặc theo cá nhân (`access_period_days`, mặc định 90/180 ngày) → lưu `access_expires_at = min(activated_at + access_period_days, course.end_at)` (Extension Code cộng thẳng vào `access_expires_at`, có thể vượt `course.end_at`).<br>• Khi hết `access_expires_at` / khóa `ENDED` / đã `COMPLETED`, tự động chuyển **`ARCHIVED_STATIC`**: khóa chat AI trực tiếp, gọi LLM mới, nộp tự luận, Post-test/Mass Exam, đăng Q&A mới; giữ vĩnh viễn xem HLS (`≤ 15h/tháng`), đọc tài liệu, đọc Q&A cũ, làm lại `MINI_QUIZ` và xem Mistake Cache có sẵn (`0` token). | `M` · `[ĐÃ TRIỂN KHAI - CẦN VÁ LỖI]` `CoursePhase` & `readOnly` (vá rò rỉ `ENDED` ở `CourseMessageService`/`AiTutorAccessPolicy` & sidebar FE); `[KẾ HOẠCH BỔ SUNG - MVP]` `access_period_days`, mở Mini-quiz/Mistake Cache & 15h/tháng |

---

## 4.4. Phân hệ 4: Học tập HLS, Heartbeat 30s, Sequential (AND) & Fast-track *(Ưu tiên: `M`)*

* **Tác nhân:** `STUDENT`.

| Mã YC | Tên yêu cầu | Đặc tả chi tiết & Tiêu chí kiểm chứng | Ưu tiên & Trạng thái |
| :--- | :--- | :--- | :--- |
| **FR-013** | Phát HLS Bảo mật, Dynamic Watermark & Phụ đề `.vtt` Tùy chọn | Phát HLS `360p/720p` qua `hls.js` kèm **Dynamic Watermark** (Email + ID học viên di chuyển nhẹ trên video), gỡ bỏ link *"Mở trong tab mới"* lộ URL video gốc; đồng bộ `<track>` phụ đề `.vtt` (nếu bài có `.vtt`) cho phép bấm dòng phụ đề để nhảy mốc giây. Bảo vệ Edge HLS theo `[TBD]` (PA-A CloudFront OAC + Signed Cookies vs. PA-B Cloudflare R2 + Worker HMAC; GĐ1 dùng Signed Playlist 600s). | `M` · `[ĐÃ TRIỂN KHAI]` `hls.js` + Signed Playlist; `[ĐANG NGHIÊN CỨU - TBD]` Edge Cookies; `[KẾ HOẠCH BỔ SUNG - MVP]` Watermark & `<track>` `.vtt` |
| **FR-014** | Heartbeat 30s Tính Tiến độ ở Backend & Hạn mức `15h/tháng` | Khi video đang phát, trình duyệt gửi Heartbeat mỗi **30 giây**; Backend tự cộng dồn thời lượng xem thực hợp lệ (kết hợp anti-seek phía client, không tin con số `%` đơn lẻ từ FE), gia hạn `Active Stream Lock` (TTL 45s) và chặn phát video mới trong tháng nếu tài khoản `ARCHIVED_STATIC` đạt **54.000 giây (15 giờ/tháng)**. | `M` · `[ĐÃ TRIỂN KHAI]` anti-seek FE; `[KẾ HOẠCH BỔ SUNG - MVP]` Heartbeat 30s BE & 15h/tháng |
| **FR-015** | Mở khóa Tuần tự Mặc định (`SEQUENTIAL` — Toán tử `AND`) | Khóa mới mặc định chế độ **`SEQUENTIAL`** (vẫn cho chọn `FREE_NAVIGATION`). Ở `SEQUENTIAL`, mở khóa `Lesson (N+1)` chỉ khi đạt **ĐỒNG THỜI (`AND`)**: xem **≥ 80% thời lượng video** (tính từ Heartbeat 30s) + xác nhận đọc tài liệu **VÀ** đạt **≥ 70% điểm `MINI_QUIZ`** cuối bài (nếu bài có thành phần tương ứng). | `M` · `[ĐÃ TRIỂN KHAI - CẦN VÁ LỖI]` AND rule ở BE (vá bỏ `disabled` `minVideoPercentage` tại `LessonItem.tsx` & sửa `LessonView.tsx` check `≥ 70%`); `[KẾ HOẠCH BỔ SUNG - MVP]` đổi default `SEQUENTIAL` & doc-read |
| **FR-016** | Vượt cấp An toàn qua `PRE_TEST` (`Fast-track ≥ 85%`) | `PRE_TEST` khóa cứng `max_attempts = 1`. Đạt **≥ 85%** (cấu hình được) ở nhóm câu hỏi thuộc **LO nào (nếu khóa có LO) hoặc Module nào (nếu không gắn LO)** → tự động mở khóa nhanh (miễn điều kiện xem 80% video) các Lesson tương ứng, nhưng **tuyệt đối không thay thế `POST_TEST`/Kỳ thi chính thức** khi xét chứng nhận. | `M` · `[KẾ HOẠCH BỔ SUNG - MVP]` |

---

## 4.5. Phân hệ 5: Khảo thí 4 Loại Quiz, Remediation 24h & Kỳ thi Đồng loạt 500 CCU *(Ưu tiên: `M`)*

* **Tác nhân:** `STUDENT`, `ADMIN`, `W01 (Exam Grader)`, `W05 (Scheduler)`.

| Mã YC | Tên yêu cầu | Đặc tả chi tiết & Tiêu chí kiểm chứng | Ưu tiên & Trạng thái |
| :--- | :--- | :--- | :--- |
| **FR-017** | 04 Loại Quiz, Ẩn Đáp án Động & Học bù `Remediation 24h` | Phân loại `quizzes.quiz_type`: (1) `PRE_TEST` & `MASS_EXAM` khóa cứng `max_attempts = 1`; (2) `POST_TEST` cho cấu hình `max_attempts` + `HIGHEST`/`LATEST`/`AVERAGE`, ẩn đáp án đúng & Mistake Explanation khi chưa đạt `< 70%` và còn lượt, trộn câu theo LO/Module, trượt hết lượt (trong thời hạn chủ động) → `REMEDIATION_REQUIRED` tự cấp +1 lượt sau khi xem lại **100% video Module + Cooldown 24 giờ**; (3) `MINI_QUIZ` `Unlimited`, `< 70%` chỉ hiện gợi ý Socratic (không lộ A/B/C/D) và trộn từ Pool. | `M` · `[ĐÃ TRIỂN KHAI]` random draw/shuffle phẳng; `[KẾ HOẠCH BỔ SUNG - MVP]` 4 loại Quiz, Remediation 24h & Socratic hint |
| **FR-018** | Đồng hồ Máy chủ, Vào muộn `≤ 15p`, `Hard Cutoff` & `Grace Window 30s` | Ca thi `MASS_EXAM` có `T_start`/`T_end` theo đồng hồ máy chủ: cho vào muộn tối đa **15 phút** (cấu hình được); từ chối mọi đáp án có `interaction_timestamp > T_end`; chấp nhận gói `FINAL_SUBMIT` (rải bằng `Client Jitter 0–10s`) trong `[T_end, T_end + 30s]`; tuyệt đối không trả đáp án đúng trước khi ca thi đóng. | `M` · `[KẾ HOẠCH BỔ SUNG - MVP]` |
| **FR-019** | Lưu nháp 2 Lớp (`IndexedDB` + `Redis Delta Sync`) & `Auto-Finalize` | Trình duyệt lưu tức thời vào **`IndexedDB`** (`RPO ≈ 0`) và gửi `Dirty-state Delta Sync` lên Redis mỗi **20 giây** (tăng tốc **5 giây/lần trong 60 giây cuối**); nộp bài đẩy vào `exam-submission-queue` trả biên nhận tức thì cho `W01` chấm idempotent. Quá `T_end + 30s`, `W05` kích hoạt `W01` tự động chấm các phiên `IN_PROGRESS` từ bản nháp Redis mới nhất → `AUTO_FINALIZED` (`0%` mất bài). | `M` · `[KẾ HOẠCH BỔ SUNG - MVP]` (hiện mới có `localStorage` & baseline 300 HV đồng bộ) |
| **FR-020** | Cảnh báo `> 500 CCU`, `Pre-warming 15p` & `Exam Panic Mode` | Cảnh báo `ADMIN` khi lịch thi `≥ 500 CCU`; `W05` tự động **Pre-warming** trước `T_start` 15 phút (nạp đề vào Redis + scale sẵn instance); khi CPU hoặc kết nối DB `> 80%`, bật cờ Redis **`Exam Panic Mode`** tạm ngắt AI Tutor chat trực tiếp & Analytics nặng để bảo vệ luồng thi. | `M` · `[KẾ HOẠCH BỔ SUNG - MVP]` |

---

## 4.6. Phân hệ 6: Tự luận, Hàng đợi Chấm Ẩn danh, Rubric, `Resubmit` & Phúc khảo *(Ưu tiên: `M`, riêng `FR-025` là `S`)*

* **Tác nhân:** `STUDENT`, `INSTRUCTOR`, `ADMIN`, `Root Admin`.

| Mã YC | Tên yêu cầu | Đặc tả chi tiết & Tiêu chí kiểm chứng | Ưu tiên & Trạng thái |
| :--- | :--- | :--- | :--- |
| **FR-021** | Nộp Tự luận Rich-text/Markdown & Kiểm tra Tệp PDF/DOCX (`≤ 20 MB`, `≥ 50` từ) | Hỗ trợ soạn **Rich-text/Markdown** và/hoặc tải trực tiếp tệp **PDF/DOCX ≤ 20 MB** (không bắt buộc nộp text trước; Backend kiểm tra dung lượng thật bằng S3 `headObject`) và trích xuất được tối thiểu **50 từ (hoặc ≥ 300 ký tự chữ cái)**; từ chối PDF chỉ chứa ảnh scan trắng, vẫn chấp nhận văn bản kèm biểu đồ/hình minh họa. | `M` · `[ĐÃ TRIỂN KHAI - CẦN VÁ LỖI]` 20 MB cap (vá `headObject` & UI upload trực tiếp); `[KẾ HOẠCH BỔ SUNG - MVP]` MD editor & check `≥ 50` từ |
| **FR-022** | Hàng đợi Chấm chung: `Claim/Lock 30p` Nguyên tử trên `DS-01` | Khi `INSTRUCTOR` bấm `Claim`, cập nhật nguyên tử trên bảng **`assignment_submissions` (`DS-01`)** các cột `claimed_by`, `claimed_at`, `claim_expires_at = now() + 30 min`, `lock_token` (kết hợp `@Version` OCC), tự cho phép GV khác chiếm lại nếu `claim_expires_at < now()`. Khi GV đang gõ, trình duyệt gửi heartbeat gia hạn lease (~5p/lần). | `M` · `[ĐÃ TRIỂN KHAI]` `@Version`; `[KẾ HOẠCH BỔ SUNG - MVP]` cột Claim/Lock 30p & Auto-extend Lease trên `DS-01` |
| **FR-023** | Chấm Ẩn danh Đồng nhất (`Blind Grading`) & Tiêu chí `Rubric` | Ẩn hoàn toàn Họ tên, Email, Ảnh đại diện, Mã học viên (chỉ hiện `#SUB-xxxx`) trên **toàn bộ 3 ngữ cảnh chấm**: Hàng đợi tự luận, Hộp thư chấm câu tự luận trong Quiz, và Màn hình chấm Phúc khảo; bắt buộc chấm điểm theo từng tiêu chí của `Rubric`. | `M` · `[ĐÃ TRIỂN KHAI - CẦN VÁ LỖI]` Blind Grading cơ bản (vá lộ tên/email ở `AppealService` & `PendingGradingPage`); `[KẾ HOẠCH BỔ SUNG - MVP]` Rubric |
| **FR-024** | `Resubmit` (`PENDING_REGRADE`), Phúc khảo Mở rộng, Giới hạn Sửa điểm Quiz & Cảnh báo `> 15%` | • **Resubmit:** Cho phép học viên nộp lại trước hạn trong giới hạn `max_submissions` kể cả sau khi `GRADED` → chuyển **`PENDING_REGRADE`** (hủy quyền phúc khảo bản điểm cũ). **Chặn tuyệt đối `Resubmit`** khi bài đang **`CLAIMED`** (chưa hết hạn 30p), đang **`REGRADE_REQUESTED`** hoặc đã **`REGRADE_COMPLETED`**.<br>• **Phúc khảo mở rộng:** Áp dụng cho cả **Bài tự luận (`ASSIGNMENT_SUBMISSION`)** và **Lượt Quiz (`QUIZ_ATTEMPT`)**, tối đa **01 lần/mục trong 07 ngày** kể từ khi công bố điểm; định tuyến ẩn danh cho **GV thứ 2 độc lập cùng `Subject`**. Ngoại lệ duy nhất: nếu môn chỉ còn 01 GV khả dụng (chính người chấm đầu), định tuyến cho **`Root Admin`** kèm `AuditLog` mức cao. Điểm phúc khảo là cuối cùng; ghi log độ lệch `abs(score_2 - score_1) / max_score` và gửi cảnh báo cho `ADMIN` khi độ lệch **`> 15%`**.<br>• **Giới hạn GV sửa điểm Quiz:** `PATCH /api/attempts/{id}/score` chỉ cho phép khi chấm câu tự luận trong quiz hoặc đính chính lỗi đề/kỹ thuật (bắt buộc nhập lý do + `AuditLog` + thông báo HV); **cấm** tự ý sửa điểm trắc nghiệm `MASS_EXAM`. | `M` · `[ĐÃ TRIỂN KHAI - CẦN VÁ LỖI]` 1x/7d, `PENDING_REGRADE`, chặn GV đầu (vá siết fallback riêng Root Admin, khóa sửa trắc nghiệm `MASS_EXAM`); `[KẾ HOẠCH BỔ SUNG - MVP]` chặn Resubmit khi `CLAIMED`/`REGRADE_*`, cảnh báo `> 15%` |
| **FR-025** | `[STRETCH]` `AI Pre-Grading` & `AI Viva Voce` | AI gợi ý điểm nháp + tô sáng dẫn chứng theo Rubric cho GV tham khảo; AI sinh 2 câu hỏi vấn đáp ngắn tính `Viva Consistency Score`. | `S` · `[STRETCH]` |

---

## 4.7. Phân hệ 7: Trợ lý AI Socratic (RAG), Mistake Cache & Kiểm định P5 *(Ưu tiên: `M`, riêng `FR-029` là `S`)*

* **Tác nhân:** `STUDENT`, `ADMIN` (xem index status, FinOps, Eval P5).

| Mã YC | Tên yêu cầu | Đặc tả chi tiết & Tiêu chí kiểm chứng | Ưu tiên & Trạng thái |
| :--- | :--- | :--- | :--- |
| **FR-026** | Access-Controlled RAG (5 Định dạng + `.vtt` Tùy chọn), Prompt Socratic & Timestamp | Truy xuất vector trên `DS-02` (`ai-postgres`) lọc cứng theo `lesson_id ∈ unlocked_ids` (xác thực chữ ký `lesson_scope_sha256`), hỗ trợ `TEXT`, `PDF`, `MD`, `JSON`, `DOCX` và `.vtt` tùy chọn; tự từ chối (`ABSTAINED`, 0 trích dẫn) khi ngoài nguồn; bắt tay vô hiệu hóa đồng bộ khi Admin sửa/xóa tài liệu; áp dụng **Prompt Socratic** (gợi mở, không giải hộ); bài có `.vtt` hỗ trợ **One-Click Timestamp (`±90s`)** kèm nút nhảy mốc `MM:SS`. | `M` · `[ĐÃ TRIỂN KHAI]` 4 định dạng, `lesson_scope_sha256`, `ABSTAINED`, invalidation; `[KẾ HOẠCH BỔ SUNG - MVP]` Socratic, `.docx`/`.vtt` & Timestamp |
| **FR-027** | Khóa AI Xuyên khóa khi Thi (`Fail-Closed`) & Hạn mức FinOps | • Khóa 100% API AI Tutor & Mistake Explanation ở Backend **xuyên toàn bộ khóa học theo `user_id`** khi `active_exam:{userId}` tồn tại (đang thi `PRE_TEST`/`POST_TEST`/`MASS_EXAM`, **Fail-Closed** fallback `DS-01` nếu Redis lỗi); **mở cho phép** hỏi gợi ý Socratic khi làm **`MINI_QUIZ`**.<br>• Hạn mức: **20 lượt hỏi/học viên/ngày** (Admin cấu hình được), chiều dài câu hỏi **≤ 1.000 ký tự**, ngữ cảnh hội thoại **03 lượt gần nhất (06 tin nhắn)**; chỉ mở khi còn quyền học chủ động. | `M` · `[ĐÃ TRIỂN KHAI]` khóa cùng khóa & 3 lượt (6 tin nhắn); `[KẾ HOẠCH BỔ SUNG - MVP]` khóa xuyên khóa, mở `MINI_QUIZ`, 20/ngày, `≤ 1.000` ký tự |
| **FR-028** | Giải thích Lỗi sai Có Bộ nhớ đệm (`Cached Mistake Explanation`) | Tra cứu khóa `(question_id, selected_option_id, prompt_version)` (nạp sẵn bởi Admin + lazy-cache) sau khi xong `MINI_QUIZ`, đạt/hết lượt `POST_TEST`, hoặc đóng `MASS_EXAM` (bị chặn khi đang thi xuyên khóa). **Cache Hit (`< 50 ms`, 0 token):** mở cho **cả `ACTIVE` lẫn `ARCHIVED_STATIC`**, hoạt động kể cả khi LLM lỗi hoặc bật `Exam Panic Mode`. **Cache Miss:** chỉ lazy-generate cho `ACTIVE` (khi `Exam Panic = OFF`), **từ chối gọi LLM mới với `ARCHIVED_STATIC`**. | `M` · `[KẾ HOẠCH BỔ SUNG - MVP]` |
| **FR-029** | `[STRETCH]` Sinh Câu hỏi Trắc nghiệm bằng AI (`AI Quiz Generator`) | AI sinh câu hỏi nháp `DRAFT_AI` theo LO/Module & Bloom kèm giải thích phương án nhiễu → chỉ `ADMIN` độc quyền duyệt (`Approve` / `Edit` / `Reject`) đưa vào Ngân hàng câu hỏi. | `S` · `[STRETCH]` |
| **FR-030** | PII Stripping, XML Delimiters, Fallback Top-3 & Evaluation Pipeline P5 | Loại 100% PII (`ephemeral_session_hash`); bọc dữ liệu người dùng & trích đoạn bằng **XML Delimiters**; **Hard Timeout `15–20s` + Circuit Breaker + Retrieval-only Fallback (Top-3 đoạn trích)** khi LLM lỗi; lưu bền vững `input_tokens`/`output_tokens` vào `DS-02`; cung cấp bộ kiểm thử tự động **Eval Pipeline P5** đo Recall@K, Groundedness, Out-of-scope Refusal (`≥ 95%`), Indirect Prompt Injection, độ trễ & chi phí token. | `M` · `[ĐÃ TRIỂN KHAI]` không truyền PII metadata; `[KẾ HOẠCH BỔ SUNG - MVP]` `ephemeral_session_hash`, XML, Fallback Top-3, lưu tokens & Eval P5 |

---

## 4.8. Phân hệ 8: Q&A Mốc giây, `Announcement`, Thông báo DLQ, Analytics & Open Badges 3.0 *(Ưu tiên: `M`, riêng `FR-035` là `S`)*

* **Tác nhân:** `STUDENT`, `INSTRUCTOR`, `ADMIN`, `Public Verifier`.

| Mã YC | Tên yêu cầu | Đặc tả chi tiết & Tiêu chí kiểm chứng | Ưu tiên & Trạng thái |
| :--- | :--- | :--- | :--- |
| **FR-031** | Q&A Mốc giây Video & Thông báo Khóa học (`Announcement`) | Q&A theo khóa học và theo từng bài học (`lesson_id`, đính kèm `≤ 3` file `≤ 10 MB`, gắn `video_timestamp_sec` khi có video, đánh dấu `Verified Answer`; chỉ đọc ở chế độ `ARCHIVED_STATIC`). `INSTRUCTOR` & `ADMIN` được đăng **Thông báo khóa học (`Announcement`)** tự phát notification tới học viên `ACTIVE`. | `M` · `[ĐÃ TRIỂN KHAI - CẦN VÁ LỖI]` Q&A & Announcement (vá chặn đăng khi `CoursePhase.ENDED`); `[KẾ HOẠCH BỔ SUNG - MVP]` mốc giây video |
| **FR-032** | Thông báo Bất đồng bộ Đa kênh (`In-App & Email` + Retry 3x DLQ) | Tùy chọn 4 nhóm thông báo (khóa học, chấm điểm & phúc khảo, nhắc hạn, tin nhắn; hệ thống & chứng chỉ luôn gửi). Đẩy qua Transactional Outbox → RabbitMQ (`dedupe_key`); kênh Email (`SMTP`/`SES`/`Resend`) bật theo env, **Retry 3 lần (Exponential Backoff)** → `DLQ` để Admin replay trên `/admin/ops`. | `M` · `[ĐÃ TRIỂN KHAI - CẦN VÁ LỖI]` Outbox + In-app DLQ (vá `EmailSender` không nuốt lỗi để Retry 3x + DLQ) |
| **FR-033** | Tự động Xét Tốt nghiệp, Khảo sát `CSAT/NPS` & Chứng nhận `Open Badges 3.0` | Tự động cấp chứng nhận khi học viên trong thời hạn chủ động đạt đồng thời: (1) **100% Module bắt buộc** (các mục `Waiver` được loại trừ); (2) Điểm trung bình trọng số bài thi chính thức (`Post-test`, `Mass Exam`, `Assignment`, tổng `weight_% = 100%`; **loại `PRE_TEST`**) **≥ 70%** (cấu hình được); (3) Hoàn thành khảo sát **`CSAT/NPS`**. Xuất **Digital Certificate chuẩn 1EdTech Open Badges 3.0** (JSON-LD + chữ ký mật mã + mã QR + URL verify công khai). | `M` · `[ĐÃ TRIỂN KHAI]` tự hoàn thành ≥ 70% & verify URL; `[KẾ HOẠCH BỔ SUNG - MVP]` trọng số theo bài, loại Pre-test, CSAT/NPS, Open Badges 3.0 + QR |
| **FR-034** | Dashboard Phân tích Học tập & Chi phí AI (`Analytics & FinOps`) | • `STUDENT`: Tiến độ & **Bản đồ thành thạo LO** (khi khóa có LO).<br>• `INSTRUCTOR`/`ADMIN`: Completion Rate, **Drop-off theo từng bài học**, **Learning Gain (`Post − Pre`)**, Bảng điểm CSV & tỷ lệ đúng từng câu quiz.<br>• `ADMIN`: Thống kê Token AI tiêu thụ, Mistake Cache Hit Rate, chi phí ước tính, cảnh báo lệch điểm phúc khảo `> 15%`, Ops/Outbox/DLQ. | `M` · `[ĐÃ TRIỂN KHAI]` báo cáo cấp khóa, bảng điểm, Ops; `[KẾ HOẠCH BỔ SUNG - MVP]` Drop-off từng bài, Learning Gain, LO Map, FinOps AI |
| **FR-035** | `[STRETCH]` Phân tích & Học tập Thích ứng Mở rộng | Semantic FAQ Deflection & Verified Q&A → RAG Auto-Ingestion; Rewind Heatmap (bucket 30s) & Misconception Radar; Adaptive Remediation Playlist & FSRS Micro-Drill; Đăng nhập Google OAuth. | `S` · `[STRETCH]` |

---

## 4.9. Phân hệ 9: Vận hành Trung tâm Bổ trợ (`Center Operations` — `FR-09`) *(Ưu tiên: `M` — `[ĐÃ TRIỂN KHAI]`)*

* **Tác nhân:** `ADMIN`, `INSTRUCTOR` (điểm danh), `STUDENT`.

| Mã YC | Tên yêu cầu | Đặc tả chi tiết & Tiêu chí kiểm chứng | Ưu tiên & Trạng thái |
| :--- | :--- | :--- | :--- |
| **FR-036** | Sổ cái Học phí Thủ công, Công nợ, Hoàn tiền, Miễn giảm & In Biên lai | **Out-of-Scope cổng thanh toán trực tuyến & không lưu thẻ/ngân hàng.** Khóa học có `fee_amount` tùy chọn; `ADMIN` ghi nhận thủ công các bút toán bất biến (`PAYMENT` / `DISCOUNT` / `REFUND`, chặn hoàn tiền vượt tổng đã đóng) vào `tuition_payments`, tự tính `UNPAID`/`PARTIAL`/`PAID`, báo cáo công nợ toàn trung tâm & in biên lai (`BL/MG/HT-yyyyMMdd-xxxxxx`). | `M` · `[ĐÃ TRIỂN KHAI]` |
| **FR-037** | Lịch học theo Buổi & Điểm danh Tùy chọn theo Khóa | Dành cho các khóa có buổi học live/hỗ trợ định kỳ: `ADMIN`/`INSTRUCTOR` quản lý `course_sessions`, điểm danh (`PRESENT`/`LATE`/`EXCUSED`/`ABSENT`), tự phát thông báo `SESSION_SCHEDULED` và tổng hợp trên lịch cá nhân học viên (`/student/calendar`). | `M` · `[ĐÃ TRIỂN KHAI]` |
| **FR-038** | Danh sách Chờ (`WAITLISTED`) Tự động Thăng hạng FIFO | Khi khóa đạt tối đa sĩ số (`capacity`), học viên nhập mã hợp lệ được ghi danh ở trạng thái `WAITLISTED`; tự động thăng lên `ACTIVE` theo thứ tự chờ lâu nhất (FIFO) ngay khi có chỗ trống (hoặc `ADMIN` thăng/loại thủ công). | `M` · `[ĐÃ TRIỂN KHAI]` |
| **FR-039** | Điều kiện Tiên quyết giữa Khóa học (`CoursePrerequisite` — BFS) | Cho phép cấu hình khóa nâng cao yêu cầu học viên đã `COMPLETED` một hoặc nhiều khóa nền tảng trước khi ghi danh; thuật toán duyệt đồ thị **BFS** chặn tạo vòng lặp tiên quyết ngay lúc cấu hình. | `M` · `[ĐÃ TRIỂN KHAI]` |
| **FR-040** | Ghi danh Hàng loạt Email (`Bulk Enroll`) & Miễn trừ Đánh giá (`Waiver`) | • `ADMIN` chọn mã mời của khóa + dán danh sách email → tự tạo tài khoản kèm mật khẩu tạm nếu chưa có; mỗi dòng chạy giao dịch độc lập (`REQUIRES_NEW`) không rollback cả lô; hỗ trợ xuất roster/học phí CSV UTF-8 BOM.<br>• `ADMIN` cấp miễn trừ (`Waiver`, bắt buộc lý do + `AuditLog`) cho từng quiz/bài tập cụ thể của một học viên để loại khỏi công thức điểm và điều kiện chặn hoàn thành khóa. | `M` · `[ĐÃ TRIỂN KHAI]` |

---

# 5. YÊU CẦU PHI CHỨC NĂNG (NON-FUNCTIONAL REQUIREMENTS)

## 5.1. Hiệu năng (Performance)
* **NFR-PERF-01 (Concurrency):** Chịu tải ổn định **`≥ 500 CCU`** trong kỳ thi đồng loạt với tỷ lệ lỗi `HTTP 5xx < 0,1%` *(hiện đã đo baseline k6 300 HV đạt 0% lỗi; `[KẾ HOẠCH BỔ SUNG - MVP]` đo mốc 500 CCU với Redis + Queue)*.
* **NFR-PERF-02 (Throughput):** Duy trì `30–60 RPS` suốt ca thi (Delta Sync 20s/5s) và đỉnh `150–200 RPS` lúc mở đề / nộp bài.
* **NFR-PERF-03 (API Latency):** Độ trễ **`p95 < 300 ms`** cho toàn bộ API nghiệp vụ thông thường *(cần siết `backend/monitoring/alerts.yml` từ `500 ms` xuống `300 ms` `[ĐÃ TRIỂN KHAI - CẦN VÁ LỖI]`)*.
* **NFR-PERF-04 (Media Startup):** Khởi tạo phát HLS (`Time-to-First-Frame` trên mạng `≥ 10 Mbps`) đạt **`p95 < 2,0 giây`**.
* **NFR-PERF-05 (AI & Mistake Cache Latency):** AI Tutor **`TTFT < 3,0 giây`** (khi bật SSE), **Hard Timeout gọi LLM `15–20 giây`**; Mistake Explanation Cache Hit **`p95 < 50 ms`**.

## 5.2. Bảo mật (Security)
* **NFR-SEC-01:** `HTTPS (TLS 1.3)` 100% đường truyền; mã hóa tĩnh `AES-256`; mật khẩu băm `bcrypt` (cost `≥ 12`, chạy ngoài DB transaction để chống cạn pool) hoặc `Argon2id`; khóa đăng nhập 15p sau 5 lần sai; khóa nhập mã 30p sau 5 lần sai trong 15p.
* **NFR-SEC-02:** Không truy cập công khai tệp `.m3u8`/`.ts`; xác thực Signed Playlist (GĐ1) → nâng cấp Edge Signed Cookie (`[TBD]` PA-A/PA-B) + Dynamic Watermark; chặn tải tệp thực thi; kiểm tra `headObject` dung lượng thật trên S3 ở cả `core-lms` & `assessment`.
* **NFR-SEC-03:** Không gửi đáp án đúng về client trước khi đóng ca thi / khi còn lượt `POST_TEST`; khóa AI xuyên khóa ở Backend theo `active_exam:{userId}` (**Fail-Closed**).
* **NFR-SEC-04:** AI Evaluation Pipeline (P5) đạt `Out-of-scope Refusal Rate ≥ 95%`, `Recall@5 ≥ 0.85`, `Groundedness ≥ 90%`, và `0` rò rỉ trong kiểm thử `Indirect Prompt Injection` & `Cross-course isolation`.

## 5.3. Độ tin cậy và Tính sẵn sàng (Reliability & Availability)
* **NFR-REL-01:** Availability **`≥ 99,5%`** toàn thời gian và **`≥ 99,9%`** trong khung giờ ca thi đã lên lịch.
* **NFR-REL-02:** `RPO ≤ 15 phút` dữ liệu hệ thống; `RPO ≤ 20 giây` (`≤ 5 giây` ở 60s cuối) cho nháp thi trên Redis; `RPO ≈ 0 giây` trên trình duyệt (`IndexedDB`).
* **NFR-REL-03:** `RTO ≤ 30 phút`.
* **NFR-REL-04 (Graceful Degradation):**
  * Khi **LLM ngoài lỗi (`100% Outage` / `15–20s` Timeout / `429` / `503`)**: 100% luồng học/thi/chấm chạy bình thường; Mistake Cache Hit vẫn trả `< 50 ms`; AI Tutor chuyển sang **Retrieval-only Fallback (Top-3 đoạn trích từ `DS-02`)**.
  * Khi **Redis (`DS-03`) gián đoạn**: luồng học thường chạy *fail-open*; trong ca thi 500 CCU chuyển **Degraded Mode** (đọc đề fallback `DS-01` Read Replica + cache cục bộ 30–60s trên `M06`, giữ 100% nháp trên `IndexedDB`, nộp thẳng `FINAL_SUBMIT` qua RabbitMQ → `W01` → `DS-01`, khóa AI chống gian lận chạy **Fail-Closed**).
  * Khi **RabbitMQ gián đoạn**: Transactional Outbox giữ 100% sự kiện (`PENDING`) trên `DS-01` và phát bù về `0` khi hồi phục.

## 5.4. Khả năng sử dụng, Bảo trì & Tương thích
* **NFR-USA-01:** Vượt qua kiểm thử [W3C WCAG 2.1 Level AA](https://www.w3.org/TR/WCAG21/) cơ bản (điều hướng 100% bằng bàn phím cho trình phát video & trình làm quiz, nhãn `ARIA`, phụ đề `<track>` đồng bộ cho các video có đính kèm `.vtt`).
* **NFR-USA-02:** Học viên mới hoàn tất đăng ký, kích hoạt mã và vào xem bài học đầu tiên trong `≤ 3 phút`.
* **NFR-MAINT-01:** Toàn bộ 4 Java services + Python `ai-tutor` thiết kế Stateless, co giãn ngang (ECS Fargate 1–4 tasks, ShedLock cho job định kỳ, `SKIP LOCKED` cho outbox relay) + Scheduled Pre-warming trước ca thi 15p (`W05`).
* **NFR-MAINT-02:** 100% API sinh tài liệu OpenAPI 3.0; `correlation_id`/`trace_id` xuyên suốt, Prometheus/Grafana/Jaeger & cảnh báo SLO triển khai đủ cả local lẫn AWS.
* **NFR-PORT-01 & 02:** Tương thích 2 phiên bản gần nhất Chrome/Firefox/Safari/Edge từ `320px`; Import/Export Ngân hàng câu hỏi & Bảng điểm chuẩn `CSV/JSON (UTF-8 BOM)`; chứng nhận số chuẩn `JSON-LD` Open Badges 3.0.

---

# 6. YÊU CẦU DỮ LIỆU (DATA REQUIREMENTS — ĐỒNG BỘ `FLYWAY V1–V6` & `V7+`)

> **Ký hiệu nguồn schema:** Các bảng/cột không gắn nhãn đã có sẵn trong **`Flyway V1–V6`** (`DS-01`) hoặc `ai-tutor V1–V3` (`DS-02`). Các bảng/cột gắn nhãn **`[V7+]`** là phần bổ sung mới cho kế hoạch MVP v1.4 (tuyệt đối không sửa file migration `V1–V6` cũ).

## 6.1. Mô hình Dữ liệu Logic (2 Kho Tách biệt: `DS-01` PostgreSQL 16 & `DS-02` `ai-postgres` PG17 `pgvector`)

```text
=========================== DS-01: PostgreSQL 16 (db: oep — Primary + Read Replica) ===========================
[subjects] 1──N [courses] 1──N [course_modules] 1──N [lessons] 1──N [lesson_contents]
                    │                                    │
                    ├── 1:N [course_invite_codes]        ├── 1:1 [lesson_completion_rules]
                    ├── 1:N [learning_outcomes] [V7+]    └── 1:N [lesson_progress]
                    ├── 1:N [course_instructors]
                    ├── 1:N [course_prerequisites]  (Center Ops — BFS)
                    ├── 1:N [course_sessions] 1──N [attendance_records] (Center Ops)
                    ├── 1:N [question_banks] 1──N [questions] ──► [mistake_explanation_cache] [V7+]
                    ├── 1:N [quizzes] 1──N [quiz_attempts] 1──N [quiz_results]
                    ├── 1:N [assignments] (+ [rubrics] [V7+]) 1──N [assignment_submissions] 1──1 [assignment_grades]
                    ├── 1:N [messages] (+ lesson_id, [V7+] video_timestamp_sec) & [course_announcements]
                    └── 1:N [enrollments] ──┬── 1:N [tuition_payments] (Center Ops — immutable ledger)
                                            ├── 1:N [completion_waivers] (Center Ops)
                                            ├── 1:N [grade_appeals] (ASSIGNMENT_SUBMISSION | QUIZ_ATTEMPT)
                                            └── 1:1 [certificates] (+ [V7+] open_badge_jsonld, csat_nps)
[users] (STUDENT|INSTRUCTOR|ADMIN, [V7+] is_root_admin) ── 1:N [refresh_tokens], [enrollments], [notifications]
[outbox_events] & [audit_logs] & [shedlock]  <── Đồng vị giao dịch ACID trên DS-01

=========================== DS-02: ai-postgres PG17 + pgvector (db: oep_ai, schema: ai_tutor) =================
[ai_course_access] · [ai_index_jobs] · [ai_source_revisions] 1──N [ai_source_chunks] (embedding vector(1024))
[ai_conversations] 1──N [ai_messages] (+ [V7+] input_tokens, output_tokens)
```

## 6.2. Từ điển Dữ liệu Trọng tâm (Đồng bộ Tên Bảng/Cột/Enum Thực tế)

| Kho & Bảng | Cột (Field) | Kiểu & Ràng buộc | Mô tả & Quy tắc Kiểm tra |
| :--- | :--- | :--- | :--- |
| `DS-01` **`users`** | `role` | `VARCHAR/ENUM NOT NULL` | `STUDENT`, `INSTRUCTOR`, `ADMIN`. |
| `DS-01` **`users`** | `account_status` | `VARCHAR/ENUM NOT NULL` | `ACTIVE`, `DISABLED`, `[V7+] PENDING_VERIFICATION`, `[V7+] DORMANT`. |
| `DS-01` **`users`** | `is_root_admin` `[V7+]`, `consent_at`, `last_login_at` `[V7+]` | `BOOLEAN DEFAULT false`, `TIMESTAMPTZ` | Duy nhất 01 dòng `is_root_admin = true` (partial unique index); cấm xóa/vô hiệu hóa/ẩn danh hóa. `consent_at` bắt buộc khi tự đăng ký. |
| `DS-01` **`courses`** | `learning_mode`, `start_at`, `end_at`, `access_period_days` `[V7+]`, `grading_weights_jsonb` `[V7+]`, `passing_percent` | `ENUM`, `TIMESTAMPTZ`, `INT`, `JSONB`, `INT DEFAULT 70` | `learning_mode` đổi mặc định sang `SEQUENTIAL` (tùy chọn `FREE_NAVIGATION`); tổng `grading_weights_jsonb` bằng `100`. |
| `DS-01` **`course_invite_codes`** | `max_uses`, `used_count`, `code_type` `[V7+]`, `extension_days` `[V7+]` | `INT`, `INT DEFAULT 0`, `ENUM` | `max_uses = 1` (Mã kích hoạt 1 lần) hoặc `> 1`/NULL (Mã mời theo lớp); `code_type`: `ENROLL` / `EXTENSION`. |
| `DS-01` **`enrollments`** | `status`, `access_expires_at` `[V7+]`, `monthly_video_sec` `[V7+]` | `ENUM`, `TIMESTAMPTZ`, `INT DEFAULT 0 CHECK (<=54000)` | `status`: `ACTIVE`, `COMPLETED`, `WITHDRAWN`, `REMOVED`, `WAITLISTED`. `access_expires_at = min(enrolled_at + access_period_days, course.end_at)` (+ Extension). |
| `DS-01` **`lesson_contents`** | `transcode_status`, `hls_prefix`, `vtt_storage_key` `[V7+]` | `ENUM`, `TEXT` | `transcode_status`: `PENDING`/`PROCESSING`/`READY`/`FAILED`; `hls_prefix` trỏ `360p/720p`; `vtt_storage_key` tùy chọn. |
| `DS-01` **`quizzes`** | `quiz_type` `[V7+]`, `max_attempts`, `start_at` `[V7+]`, `end_at` `[V7+]` | `ENUM`, `INT`, `TIMESTAMPTZ` | `quiz_type`: `PRE_TEST`, `POST_TEST`, `MINI_QUIZ`, `MASS_EXAM`. `PRE_TEST`/`MASS_EXAM` khóa `max_attempts = 1`. |
| `DS-01` **`quiz_attempts`** | `status`, `is_remediation` `[V7+]`, `snapshot_payload` | `ENUM`, `BOOL`, `JSONB` | `status`: `IN_PROGRESS`, `SUBMITTED`, `[V7+] AUTO_FINALIZED`, `GRADED`. |
| `DS-01` **`assignment_submissions`** | `status`, `version`, `claimed_by` `[V7+]`, `claimed_at` `[V7+]`, `claim_expires_at` `[V7+]`, `lock_token` `[V7+]`, `extracted_word_count` `[V7+]`, `rubric_scores_jsonb` `[V7+]` | `ENUM`, `BIGINT (@Version)`, `UUID`, `TIMESTAMPTZ`, `INT`, `JSONB` | `status`: `SUBMITTED`, `[V7+] CLAIMED`, `GRADED`, `PENDING_REGRADE`. Khóa Claim 30p lưu nguyên tử tại đây; `extracted_word_count >= 50` cho tệp nộp (`<= 20 MB`). |
| `DS-01` **`grade_appeals`** | `target_type`, `status`, `score_discrepancy_pct` `[V7+]`, `resolved_by` | `ENUM`, `VARCHAR`, `NUMERIC`, `UUID` | `target_type`: `ASSIGNMENT_SUBMISSION` / `QUIZ_ATTEMPT`; `UNIQUE(target_type, target_id, enrollment_id)` (1x/7d); cảnh báo Admin khi `score_discrepancy_pct > 15`. |
| `DS-01` **`tuition_payments`** | `entry_type`, `amount`, `receipt_number` | `ENUM`, `NUMERIC`, `VARCHAR` | Bất biến (append-only): `PAYMENT`, `DISCOUNT`, `REFUND` (`FR-036`, không cổng thanh toán online). |
| `DS-01` **`certificates`** | `certificate_number`, `open_badge_jsonld` `[V7+]`, `signature` `[V7+]`, `csat_score` `[V7+]` | `VARCHAR UNIQUE`, `JSONB`, `TEXT`, `INT` | `CERT-XXXXXXXX` + JSON-LD Open Badges 3.0 ký mật mã + QR verify công khai. |
| `DS-02` **`ai_tutor.ai_source_chunks`** | `lesson_id`, `source_type`, `page_number`, `heading`, `json_path`, `start_sec` `[V7+]`, `embedding` | `UUID`, `VARCHAR`, `INT/TEXT`, `VECTOR(1024)` | Hỗ trợ `TEXT/PDF/MD/JSON` + `[V7+] DOCX/VTT`; lọc cứng `lesson_id = ANY(...)` trong truy vấn exact cosine search. |
| `DS-02` **`ai_tutor.ai_messages`** | `role`, `content`, `input_tokens` `[V7+]`, `output_tokens` `[V7+]` | `VARCHAR`, `TEXT`, `INT` | Cửa sổ hội thoại 3 lượt gần nhất (6 tin nhắn); lưu bền vững token cho FinOps Dashboard. |

## 6.3. Lưu trữ, Sao lưu và Lưu giữ Dữ liệu
* **DR-01:** `~220–250 GB` Object Storage (200 bài giảng HLS `360p/720p` + tài liệu + bài nộp) và `50.000–100.000` Vector Chunks trên `DS-02`.
* **DR-02:** Sao lưu hằng ngày (`Daily Snapshot` + `WAL/PITR` đạt `RPO ≤ 15 phút`), lưu giữ bản sao lưu tối thiểu `30 ngày` (kèm diễn tập `restore.sh`).
* **DR-03:** Log ứng dụng giữ `30 ngày`; `RetentionScheduler` (`W05`) dọn thông báo `> 180d`, outbox đã gửi `> 7d`, refresh token hết hạn `> 30d`, audit `LOGIN_SUCCESS > 90d`; **tài khoản không đăng nhập `≥ 24 tháng` (`DORMANT`)** tự động xóa/ẩn danh hóa toàn bộ Heartbeat logs và hội thoại AI thô (đối chiếu `ADR-0008`), giữ lại hồ sơ ghi danh, bảng điểm tổng kết và xác thực chứng nhận số.

---

# 7. CÁC YÊU CẦU KHÁC (OTHER REQUIREMENTS)

## 7.1. Pháp lý và Tuân thủ (`Luật 91/2025/QH15` & `NĐ 356/2025/NĐ-CP`)
* **LEG-01 (Explicit Consent — `[ĐÃ TRIỂN KHAI]`):** Bắt buộc đánh dấu đồng ý thu thập tiến độ, nhật ký thi và Heartbeat video ngay tại bước tự đăng ký (`users.consent_at`).
* **LEG-02 (Quyền Chủ thể Dữ liệu):** Học viên tự xuất dữ liệu cá nhân dạng JSON (`GET /api/users/me/export` — `[ĐÃ TRIỂN KHAI]`); Admin ẩn danh hóa PII (cấm áp dụng cho Root Admin — `[ĐÃ TRIỂN KHAI - CẦN VÁ LỖI]`); bổ sung luồng **học viên tự yêu cầu khóa/xóa tài khoản** (`[KẾ HOẠCH BỔ SUNG - MVP]`).

## 7.2. Ngôn ngữ và Bản địa hóa (i18n/L10n)
* **L10N-01 (Ngôn ngữ Mặc định & Stretch):** Giao diện, thông báo lỗi và mẫu email hỗ trợ **Tiếng Việt (`vi-VN`) là mặc định bắt buộc (`M` — `[ĐÃ TRIỂN KHAI]`)**. Chuyển đổi song ngữ **Tiếng Anh (`en-US`)** thuộc phạm vi mở rộng **`[STRETCH]` (`S`)**.
* **L10N-02 (Bảng mã & Múi giờ):** 100% `UTF-8` (CSV xuất có BOM cho Excel tiếng Việt); hiển thị `DD/MM/YYYY HH:mm:ss` (`Asia/Ho_Chi_Minh`).

## 7.3. Triển khai và Bàn giao (Deployment & Handover)
* **DEP-REQ-01:** Đóng gói Docker container + CI/CD GitHub Actions (`ci.yml`, `deploy.yml`, `rollback.yml`) + Terraform AWS (`ec2-demo`, `ecs-managed`) (`[ĐÃ TRIỂN KHAI]` cho 5 container lõi; `[KẾ HOẠCH BỔ SUNG - MVP]` đưa `ai-tutor` + `ai-postgres` vào prod/Terraform/CI-CD, Scheduled Pre-warming 15p, Observability AWS và load test mốc `500 CCU`).
* **DEP-REQ-02:** Bàn giao tài liệu OpenAPI 3.0, bộ `AI Evaluation Dataset` (P5), báo cáo Load Test / Chaos Test và sổ tay vận hành (`OPERATIONS.md`).

---

# 8. PHỤ LỤC (APPENDICES)

## 8.1. Ma trận Truy vết Yêu cầu (RTM — Bao phủ `BRD FR-01`..`FR-09`)

| Mã BRD v1.4 | Quyết định (`Q1`..`Q16`) | Mã Yêu cầu trong SRS v1.4 | Use Case | Phương pháp Kiểm chứng |
| :--- | :--- | :--- | :--- | :--- |
| **BRD FR-01** | `Q4`, `Q5`, `Q12` (Khóa học, LO tùy chọn, Bank CSV/JSON, Publish 2 lớp, HLS `360p/720p`, `.vtt` tùy chọn) | `FR-006`, `FR-007`, `FR-008`, `FR-009`, `NFR-PERF-04` | `UC-13`, `UC-14` | Test API Publish 2 lớp (gồm rule `≥ 2` GV), `headObject` size limit, FFmpeg HLS `360p/720p` & `.vtt` parser. |
| **BRD FR-02** | `Q1`, `Q2`, `Q3` (`PENDING_VERIFICATION`, Root Admin, 2 chế độ mã, Thời hạn kết hợp, Archived + 2 rào chắn) | `FR-001`, `FR-002`, `FR-003`, `FR-005`, `FR-010`, `FR-011`, `FR-012` | `UC-01`, `UC-15` | Concurrency test 10 luồng kích hoạt 1 mã, brute-force lock 5x/15p, test cấm xóa Root Admin, test chuyển `ARCHIVED_STATIC`. |
| **BRD FR-03** | `Q3`, `Q5`, `Q12` (HLS Watermark/Edge `[TBD]`, Heartbeat 30s, `SEQUENTIAL` AND, Fast-track LO/Module) | `FR-013`, `FR-014`, `FR-015`, `FR-016`, `NFR-SEC-02` | `UC-02`, `UC-03` | Test Last-wins 1 Active Stream, test chống giả `%` video, test mở bài theo AND (`≥ 80%` & `≥ 70%`) & Fast-track `≥ 85%`. |
| **BRD FR-04** | `Q6`, `Q7` (4 loại Quiz, Remediation 24h, Mass Exam 500 CCU, IndexedDB/Redis 20s-5s, Grace 30s, Auto-Finalize) | `FR-004`, `FR-017`, `FR-018`, `FR-019`, `FR-020`, `NFR-PERF-01..02`, `NFR-REL-02, 04` | `UC-05`, `UC-16` | k6 Load Test `500 CCU`, Chaos Test ngắt mạng phút cuối & tắt Redis giữa ca thi, test Remediation 24h. |
| **BRD FR-05** | `Q4`, `Q8`, `Q9` (PDF/DOCX `≤ 20 MB` & `≥ 50` từ, Claim 30p `DS-01`, Blind đồng nhất, Resubmit, Phúc khảo 1x/7d + Root Admin + `> 15%`) | `FR-021`, `FR-022`, `FR-023`, `FR-024`, `FR-025` | `UC-06`, `UC-09`, `UC-11` | Test chặn PDF scan ảnh, race condition 2 GV Claim trên `DS-01`, test chặn Resubmit khi `CLAIMED`/`REGRADE_*`, test cảnh báo `> 15%`. |
| **BRD FR-06** | `Q4`, `Q13` (Q&A mốc giây, `Announcement`, `Flag Issue`, Email Retry 3x + DLQ) | `FR-009`, `FR-031`, `FR-032` | `UC-07`, `UC-10` | Giả lập lỗi SMTP xác minh Retry 3 lần & DLQ; test chặn đăng Q&A ở `ARCHIVED_STATIC`. |
| **BRD FR-07** | `Q5`, `Q13`, `Q14` (Hoàn thành trọng số `≥ 70%`, CSAT/NPS, Open Badges 3.0, Analytics, Luật 91/2025) | `FR-033`, `FR-034`, `FR-035`, `LEG-01..02` | `UC-08`, `UC-12`, `UC-17` | Test công thức trọng số (loại Pre-test & `Waiver`), verify JSON-LD/QR công khai, test Export JSON & Dormant 24m. |
| **BRD FR-08** | `Q10`, `Q11` (RAG 5 định dạng + `.vtt`, Socratic, Khóa thi xuyên khóa mở `MINI_QUIZ`, 20/ngày, `≤ 1.000` ký tự, 3 lượt, Mistake Cache, Eval P5) | `FR-026`, `FR-027`, `FR-028`, `FR-029`, `FR-030`, `NFR-PERF-05`, `NFR-SEC-04`, `NFR-REL-04` | `UC-04`, `UC-14` | Bộ Eval P5 (`Recall@5`, `Groundedness`, `Refusal ≥ 95%`, `Injection`), test Fail-Closed khóa AI khi Redis lỗi, test Mistake Cache Hit `< 50 ms` cho Archived. |
| **BRD FR-09** | `Q16` (05 nghiệp vụ Vận hành Trung tâm: Học phí tay, Lịch/Điểm danh, Waitlist FIFO, Tiên quyết BFS, Bulk & Waiver) | `FR-036`, `FR-037`, `FR-038`, `FR-039`, `FR-040` | `UC-18`, `UC-10`, `UC-07` | Test sổ cái bất biến/hoàn tiền, tự thăng FIFO, chặn vòng lặp BFS, `REQUIRES_NEW` bulk enroll & `Waiver`. |

## 8.2. Các Mô hình Phân tích Bổ sung (Analytical Models)

### 8.2.1. Sơ đồ Trạng thái Bài nộp Tự luận, `Resubmit` & Phúc khảo (Cập nhật v1.4)

```text
                        [Học viên nộp bài hợp lệ (Rich-text/MD hoặc PDF/DOCX ≤ 20 MB, ≥ 50 từ)]
                                                       │
                                                       ▼
                         ┌───► ┌──────────────────────────────────────────────┐
      [Resubmit trước    │     │                  SUBMITTED                   │ ◄───┐
       hạn & còn lượt]   └───  │   (Hàng đợi chấm chung ẩn danh trên DS-01)   │     │ [Quá 30p hết Lease
                               └──────────────────────┬───────────────────────┘     │  (claim_expires_at < now)
                                                      │                             │  hoặc GV trả bài]
                                 [GV 1 Claim (SQL     │                             │
                                  nguyên tử DS-01)]   ▼                             │
                               ┌──────────────────────────────────────────────┐     │
                               │         CLAIMED (CHẶN Resubmit!)             │ ────┘
                               │ (claimed_by, claim_expires_at +30p, lock_tok)│
                               └──────────────────────┬───────────────────────┘
                                                      │ [GV 1 chấm Rubric + khớp lock_token & @Version]
                                                      ▼
                               ┌──────────────────────────────────────────────┐
              ┌────────────────┤                   GRADED                     │
              │                │       (Công bố điểm & nhận xét Rubric)       │
              │ [Resubmit trước└──────────────────────┬───────────────────────┘
              │  hạn & còn lượt:                      │ [Phúc khảo 1 lần trong 7 ngày
              │  HỦY quyền phúc                       │  (cả Tự luận & Lượt Quiz)]
              │  khảo bản cũ]                         ▼
              ▼                ┌──────────────────────────────────────────────┐
┌───────────────────────────┐  │      REGRADE_REQUESTED (CHẶN Resubmit!)      │
│      PENDING_REGRADE      │  │  (Ẩn danh → định tuyến GV 2 cùng Subject;    │
│ (Chờ GV nhận chấm lại;    │  │   chỉ fallback Root Admin nếu môn còn 1 GV)  │
│  quay lại luồng Claim)    │  └──────────────────────┬───────────────────────┘
└─────────────┬─────────────┘                         │ [GV 2 (hoặc Root Admin) chấm & chốt]
              └──────────────► (Claim lại từ đầu)     ▼
                               ┌──────────────────────────────────────────────┐
                               │      REGRADE_COMPLETED (CHẶN Resubmit!)      │
                               │ (Điểm cuối cùng; lệch > 15% cảnh báo Admin)  │
                               └──────────────────────────────────────────────┘
```

### 8.2.2. Sơ đồ Trình tự Kỳ thi Đồng loạt 500 CCU & Tự động Thu bài (`FL-04`)

```text
Học viên (Browser + DS-06)    GW-02 / M06 (Assessment)      DS-03 (Redis)     INT-01 (Queue)    W01 & ACT-05/W05
           │                             │                        │                 │                   │
           │                             │◄── 0. Pre-warming (T_start - 15p) ───────┴── ACT-05/W05 ─────┤
           │                             │─── Nạp đề vào Cache ──►│                 │                   │
           │─── 1. Mở đề (T_start) ─────►│─── Đọc đề + ghi        │                 │                   │
           │                             │    active_exam:{uid} ─►│                 │                   │
           │◄── Trả đề (Không đáp án) ───│◄───────────────────────│                 │                   │
           │                             │                        │                 │                   │
  [Làm bài: Lưu tức thời DS-06 IndexedDB]│                        │                 │                   │
           │─── 2. Delta Sync (20s/5s) ─►│─── Ghi nháp (RPO≤5s) ─►│                 │                   │
           │◄── ACK (Đã đồng bộ) ────────│                        │                 │                   │
═══════════╪═════════════════════════════╪════════════════════════╪═════════════════╪═══════════════════╡
  HARD CUTOFF = T_end (Khóa chọn đáp án; từ chối interaction_timestamp > T_end)     │                   │
═══════════╪═════════════════════════════╪════════════════════════╪═════════════════╪═══════════════════╡
  [A: Có mạng — Jitter 0–10s trong Grace Window T_end + 30s]      │                 │                   │
           │─── 3A. FINAL_SUBMIT ───────►│─── Đẩy gói bài nộp ─────────────────────►│                   │
           │◄── Biên nhận tức thì ───────│                        │                 │─── W01 chấm ACID  │
           │                             │                        │                 │    & xóa khóa thi │
  [B: Đứt mạng hoàn toàn không gửi được 3A — Sau T_end + 30s]     │                 │                   │
           │       (Mất kết nối X)       │                        │◄── 3B. W05 kích hoạt W01 quét nháp ─┤
           │                             │                        │─── Trả bản nháp mới nhất ──────────►│
           │                             │                        │                 │   Chấm & chốt     │
           │                             │                        │                 │   AUTO_FINALIZED  │
```

## 8.3. Bảng Tổng hợp các Quyết định Đã Đóng (`Resolved Decisions Log` — v1.1 & v1.4)

| Mã | Hạng mục | Quyết định chính thức đã chốt trong v1.4 | Mã YC trong SRS |
| :--- | :--- | :--- | :--- |
| **`TBD-01..07`** | 07 quyết định gốc từ v1.1 | Giữ nguyên tinh thần cốt lõi, cập nhật đồng bộ sang v1.4 (xem chi tiết các bổ sung bên dưới). | `FR-001`..`FR-034` |
| **`Q1` & `Q4`** | `Root Admin` & Quyền GV | Đúng 3 vai trò (`STUDENT`/`INSTRUCTOR`/`ADMIN`) + cờ `is_root_admin = true` cho 01 Root Admin bất khả xâm phạm (độc quyền tạo/khóa `ADMIN`, fallback phúc khảo duy nhất khi môn còn 1 GV + `AuditLog` mức cao). GV được đăng `Announcement`, bấm `Flag Issue`, sửa điểm câu tự luận/lỗi đề quiz có lý do (cấm sửa trắc nghiệm `MASS_EXAM`). | `FR-001`, `FR-009`, `FR-024`, `FR-031` |
| **`Q2` & `Q5`** | LO Tùy chọn, 2 Chế độ Mã & Thời hạn Kết hợp | LO/Bloom là **tùy chọn** kèm **Publish Validation 2 lớp** (+ `≥ 2` GV cho khóa có tự luận). 2 chế độ mã (`max_uses > 1` & `max_uses = 1` + CSV/QR + Extension Code; brute-force 5x/15p khóa 30p). Thời hạn kết hợp (`start_at`/`end_at` & `access_period_days`). Mặc định `SEQUENTIAL` (video `%` tính ở BE từ Heartbeat 30s) + Fast-track theo LO hoặc Module. | `FR-006`, `FR-008`, `FR-010..012`, `FR-014..016` |
| **`Q8` & `Q9`** | Claim `DS-01`, `Resubmit` & Phúc khảo Mở rộng | Claim/Lock 30p lưu nguyên tử trên **`assignment_submissions` (`DS-01`)**. Cho `Resubmit` sau `GRADED` (`PENDING_REGRADE`, hủy quyền phúc khảo cũ) nhưng **chặn khi `CLAIMED`/`REGRADE_REQUESTED`/`REGRADE_COMPLETED`**. Phúc khảo áp dụng cả Tự luận & Quiz (1x/7d), Blind Grading đồng nhất, định tuyến GV 2 cùng `Subject`, cảnh báo `> 15%`. | `FR-022`, `FR-023`, `FR-024` |
| **`Q10` & `Q11`** | AI Tutor v1.4 & Phân tách `STRETCH` | Document RAG 5 định dạng (`TEXT/PDF/MD/JSON/DOCX`) + `.vtt` tùy chọn; `≤ 1.000` ký tự; `3 lượt (6 tin nhắn)`; `20 câu/ngày`; khóa thi xuyên khóa Fail-Closed (mở `MINI_QUIZ`); Mistake Cache (nạp sẵn + lazy-cache, Archived chỉ Cache Hit); Hard Timeout `15–20s` + Top-3 Fallback; **AI Quiz Generator (`FR-029`) & Tiếng Anh (`L10N-01`) chuyển sang `[STRETCH]`**. | `FR-026..030`, `L10N-01`, `NFR-PERF-05`, `NFR-REL-04` |
| **`Q12` & `Q15`** | HLS `360p/720p`, Kiến trúc Thật & `[TBD]` Edge Media | HLS `360p/720p`; 4 Java services + Python `ai-tutor` + PostgreSQL 16 + `ai-postgres` PG17 `pgvector` + AWS Terraform; Edge HLS đối chiếu `[TBD]` PA-A (CloudFront OAC + Signed Cookies) vs. PA-B (Hybrid Cloudflare R2 + Worker HMAC); kịch bản `DS-03` chết giữa ca thi (Degraded Mode). | `CON-01..04`, `FR-007`, `FR-013`, `NFR-REL-04` |
| **`Q16`** | 05 Nghiệp vụ Center Operations | Đưa chính thức vào Phân hệ 4.9 (`FR-036`..`FR-040`, `[ĐÃ TRIỂN KHAI]`): Sổ cái học phí thủ công, Lịch/Điểm danh tùy chọn, Waitlist FIFO, Tiên quyết BFS, Bulk Enroll & Waiver. | `FR-036..040` |

## 8.4. Lịch sử Thay đổi Tài liệu (Revision History)

| Phiên bản | Ngày cập nhật | Tác giả / Nguồn | Mô tả chi tiết nội dung thay đổi |
| :--- | :--- | :--- | :--- |
| **v1.0** | 09/11/2026 | Nhóm Dự án Project 8 | Khởi tạo SRS theo chuẩn ISO/IEC/IEEE 29148:2018 và danh sách `TBD-01`..`TBD-07`. |
| **v1.1** | 09/11/2026 | Nhóm Dự án Project 8 | Đóng `TBD-01`..`TBD-07` theo BRD v1.3 (`FR-001`..`FR-035`). |
| **v1.4** | 28/11/2026 | Nhóm Dự án Project 8 | Hợp nhất thành file duy nhất `srs_project8_oep.md`; đồng bộ 100% với **BRD v1.4**, **Kiến trúc Logic v1.4** & schema thật `Flyway V1–V6` (+ `V7+`); gắn nhãn trạng thái triển khai; bổ sung Phân hệ 4.9 (`FR-036`..`FR-040` Center Operations); chốt Root Admin, LO/`.vtt` tùy chọn, HLS `360p/720p`, Claim/Lock trên `DS-01`, chặn xung đột `Resubmit`/`Regrade`, AI `≤ 1.000` ký tự / 3 lượt / Timeout `15–20s`, chuyển `FR-029` (AI Quiz Gen) & `en-US` sang `[STRETCH]`, vá lỗi bảng gãy `FR-024`. |
