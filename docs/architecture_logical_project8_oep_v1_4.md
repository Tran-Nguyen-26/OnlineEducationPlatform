# TÀI LIỆU KIẾN TRÚC HỆ THỐNG LOGIC (LOGICAL SYSTEM ARCHITECTURE DOCUMENT)

**Tên dự án:** Project 8 — Nền tảng Học trực tuyến và Luyện thi tích hợp AI (Online Education Platform — OEP)  
**Mã tài liệu:** `ARCH-LOGICAL-OEP-P8-V1.4`  
**Phiên bản:** `1.4` (Kiến trúc Logic Độc lập Công nghệ — Tech-Stack Agnostic · Mục tiêu MVP v1.4)  
**Tài liệu nguồn đối chiếu:** `BRD_Project8_OEP_v1.4.md` (`FR-01` .. `FR-09` & `Q1` .. `Q16`)  
**Chuẩn mô tả kiến trúc áp dụng:** [ISO/IEC/IEEE 42010:2022](https://standards.ieee.org/ieee/42010/6846/), Mô hình 4+1 View (Góc nhìn Logic, Tiến trình, Kịch bản) & [Mô hình C4 (Context, Logical Containers, Logical Components)](https://c4model.info/)  
**Quy mô thiết kế mục tiêu:** 1.000 – 2.000 học viên hoạt động · 300 – 500 học viên/khóa · Ca thi đồng loạt 500 CCU  
**Ngày ban hành:** 28/11/2026

> **Nguyên tắc Độc lập Công nghệ (Technology-Stack Agnostic Principle):** Tài liệu này đặc tả thuần túy **Kiến trúc Logic (Logical Architecture)** của hệ thống mục tiêu MVP v1.4 — tập trung vào biên nghiệp vụ, phân rã trách nhiệm module, ranh giới phân tầng, quyền sở hữu dữ liệu, mẫu giao tiếp đồng bộ/bất đồng bộ, cơ chế đáp ứng yêu cầu phi chức năng (NFR), mô hình đe dọa logic và các quyết định kiến trúc cốt lõi **mà không phụ thuộc vào bất kỳ ngôn ngữ lập trình, framework, hệ quản trị CSDL hay nhà cung cấp đám mây cụ thể nào**. Mọi khái niệm hạ tầng được biểu diễn ở mức trừu tượng logic (như *Kho Giao dịch Quan hệ Chính*, *Kho Vector Độc lập*, *Kho Trạng thái Bộ nhớ Đệm*, *Kho Lưu trữ Đối tượng*, *Cổng Phân phối Biên*, *Bộ Điều phối Hàng đợi*) để có thể ánh xạ linh hoạt sang mọi ngăn xếp công nghệ ở giai đoạn Thiết kế Vật lý (Physical Deployment Architecture).

---

## 1. Bối cảnh, Tác nhân & Kênh Tương tác (Context, Actors & Channels)

### 1.1. Định vị Biên Hệ thống

OEP là một nền tảng **Quản lý Học tập Đơn đơn vị sở hữu (Single-Tenant Closed-Cohort B2B2C LMS)** phục vụ trung tâm đào tạo có giáo trình chuẩn hóa nội bộ (`Subject → Course → Module → Lesson → LessonContent`). Hệ thống bao phủ **08 năng lực đào tạo, khảo thí & AI cốt lõi (`FR-01`..`FR-08`)** kết hợp **01 nhóm năng lực vận hành trung tâm bổ trợ (`FR-09`)**. Cổng thanh toán trực tuyến và lưu trữ thông tin thẻ/ngân hàng nằm hoàn toàn ngoài phạm vi hệ thống (Out-of-Scope).

### 1.2. Danh mục Tác nhân (Actors) & Kênh Truy cập Logic (Channels)

| Mã Actor | Tên Tác nhân | Đặc điểm & Trách nhiệm Nghiệp vụ Chính | Kênh Tương tác Logic Sử dụng |
| :--- | :--- | :--- | :--- |
| **`ACT-01`** | **Học viên (`STUDENT`)** | Quy mô 1.000 – 2.000 người hoạt động + học viên cũ ở chế độ xem tĩnh. Tự đăng ký (`PENDING_VERIFICATION` + xác thực Email + Explicit Consent), nhập mã ghi danh, học video thích ứng & tài liệu, làm 4 loại bài kiểm tra, nộp bài tự luận, gửi phúc khảo, thảo luận Q&A và hỏi Trợ lý AI Socratic (20 lượt/ngày). | • `CH-01`: Kênh Ứng dụng Web Đáp ứng (REST/JSON & Streaming SSE)<br>• `CH-02`: Kênh Trình phát Đa phương tiện & Kho Lưu nháp Cục bộ Offline |
| **`ACT-02`** | **Giảng viên (`INSTRUCTOR`)** | Quy mô 15 – 30 người (do Admin cấp tài khoản, bắt buộc đổi mật khẩu lần đầu). Nhận chấm (`Claim`) và chấm bài tự luận ẩn danh theo Rubric, chấm phúc khảo độc lập, giải đáp Q&A, đăng thông báo khóa học (`Announcement`), bấm gắn cờ báo lỗi (`Flag Content/Rubric Issue`), xem Dashboard học tập. Không có quyền sửa cấu trúc khóa học, học liệu gốc hay ngân hàng đề. | • `CH-01`: Kênh Ứng dụng Web Đáp ứng (Không gian Giảng viên) |
| **`ACT-03`** | **Quản trị viên (`ADMIN` & `Root Admin`)** | Quy mô 3 – 5 nhân sự học vụ. Hệ thống giữ đúng 03 vai trò RBAC kèm cờ bất khả xâm phạm `is_root_admin = true` cho duy nhất **01 Root Admin** (độc quyền tạo/khóa `ADMIN` khác và xử lý phúc khảo ngoại lệ cuối cùng khi môn chỉ còn 01 GV duy nhất). Admin thiết kế khóa học/LO tùy chọn/Rubric/tỷ trọng điểm, nạp học liệu, quản lý mã ghi danh, lên lịch thi, vận hành 05 nghiệp vụ trung tâm bổ trợ và giám sát hệ thống. | • `CH-01`: Kênh Ứng dụng Web Quản trị<br>• `CH-03`: Kênh Truyền tải Tệp Dung lượng lớn Trực tiếp (Direct Upload/Export) |
| **`ACT-04`** | **Người tra cứu công khai (`Public Verifier`)** | Nhà tuyển dụng hoặc bên thứ ba kiểm tra tính xác thực của chứng nhận số mà không cần đăng nhập. | • `CH-04`: Cổng Xác thực Chứng chỉ Công khai (URL/QR & JSON-LD Read-Only) |
| **`ACT-05`** | **Bộ lập lịch Hệ thống (`System Scheduler`)** | Tác nhân thời gian tự động kích hoạt làm nóng ca thi trước 15 phút (`Pre-warming`), khóa ca thi (`Hard Cutoff`), tự động chốt bài rớt mạng (`Auto-Finalize`), hết hạn quyền học (`Access Period`) và xử lý tài khoản ngủ đông (`Dormant 24 tháng`). | • Kênh Sự kiện Thời gian Nội bộ (Internal Scheduled Triggers) |

### 1.3. Đặc tả 04 Kênh Tương tác Logic

1. **`CH-01` — Kênh Ứng dụng Web Đáp ứng (Responsive Web Application Channel):** Giao tiếp chuẩn RESTful (OpenAPI 3.0) cho các thao tác nghiệp vụ và luồng sự kiện một chiều (Server-Sent Events — SSE) cho phản hồi từng từ của Trợ lý AI Socratic; tuân thủ [W3C WCAG 2.1 Level AA](https://www.w3.org/TR/WCAG21/) cơ bản (điều khiển bàn phím, nhãn ARIA, phụ đề `.vtt` tùy chọn).
2. **`CH-02` — Kênh Phát Đa phương tiện Thích ứng & Lưu nháp Cục bộ:** Tải trực tiếp danh sách phát và phân đoạn video HLS (360p/720p) từ Cổng Phân phối Biên (`GW-01`) kèm chữ ký phiên và lớp phủ định danh động (Dynamic Watermark); đồng thời ghi tức thời trạng thái chọn đáp án vào Kho Lưu nháp Cục bộ (`DS-06`, `RPO ≈ 0`) trong ca thi.
3. **`CH-03` — Kênh Truyền tải Đối tượng Trực tiếp (Direct Object Transfer Channel):** Tải lên video gốc (`.mp4 ≤ 2 GB`), phụ đề (`.vtt/.srt ≤ 5 MB`), tài liệu/bài nộp (`PDF/DOCX ≤ 20 MB`) trực tiếp từ trình duyệt vào Kho Lưu trữ Đối tượng (`DS-04`) thông qua Đường dẫn Có chữ ký Tạm thời (Presigned Upload Link), không đi xuyên qua tầng xử lý ứng dụng.
4. **`CH-04` — Kênh Tra cứu Chứng nhận Công khai:** Điểm cuối chỉ đọc trả về siêu dữ liệu chứng nhận số ký mật mã chuẩn [1EdTech Open Badges 3.0](https://www.imsglobal.org/spec/ob/v3p0/cert) (JSON-LD) kèm mã QR xác thực.

### 1.4. Biên Ngoài Phạm vi MVP (`Out-of-Scope` & `[STRETCH]`) và Điểm Mở Kiến trúc Biên (`[TBD]`)

* **Ngoài phạm vi hệ thống (`Out-of-Scope`):** Cổng thanh toán trực tuyến (VNPay/Stripe), lưu trữ dữ liệu thẻ/ngân hàng, chợ khóa học thương mại tự do, Live Chat 1-1, diễn đàn đa cấp, giám sát Webcam AI Proctoring/Safe Exam Browser, chuẩn đóng gói SCORM/xAPI/LTI.
* **Tính năng Mở rộng (`[STRETCH]` — ngoài biên Core MVP):** AI Quiz Generator (Admin-in-the-loop), Song ngữ Tiếng Anh (i18n — Tiếng Việt là ngôn ngữ mặc định), Đăng nhập Google OAuth, AI Viva Voce (vấn đáp 2 câu), AI Pre-Grading tự luận, Rewind Heatmap & Misconception Radar, Semantic FAQ Deflection & Verified Q&A → RAG Auto-Ingestion, FSRS Spaced Repetition & Adaptive Remediation Playlist.
* **Điểm mở kiến trúc biên đang nghiên cứu (`[TBD]`):** Cơ chế thực thi vật lý của Cổng Phân phối Học liệu Biên (`GW-01`) & Kho Đối tượng (`DS-04`) đang đối chiếu 02 phương án ở `BRD_Project8_OEP_v1.4.md` (§3.1 #4 & §7.2): *Phương án A* (đồng nhất 01 nhà cung cấp đám mây) vs. *Phương án B* (tách riêng kho đối tượng đa phương tiện không phí băng thông ra + cổng xác thực biên). Hợp đồng logic của `GW-01` (xác thực Signed Session Cookie tại biên + Cache Hit ≥ 95% + Dynamic Watermark) giữ nguyên ở cả hai phương án.
* **Ghi chú tách tài liệu:** Tài liệu này đặc tả thuần túy **Kiến trúc Logic mục tiêu (Target Logical Architecture — Tech-Stack Agnostic)**. Bảng ánh xạ xuống ngăn xếp công nghệ/mã nguồn thực tế và trạng thái triển khai (`AS-IS` vs. `TO-BE`) được duy trì riêng tại `ARCHITECTURE_AI_CONTEXT.md` (và tài liệu Kiến trúc Vật lý khi cần).

---

## 2. Phân tầng Kiến trúc Logic (5-Tier Logical Layering)

Hệ thống tổ chức theo **05 tầng logic tách biệt** với nguyên tắc **Phụ thuộc Một chiều từ Trên xuống (Strict Top-Down Dependency)** kết hợp một **Trục Thành phần Xuyên suốt (Cross-Cutting Plane)** và **04 Miền Thực thi Cô lập** (Nghiệp vụ Lõi, Khảo thí Đỉnh tải, Xử lý Nền Bất đồng bộ, và Suy luận AI/RAG):

```mermaid
flowchart TB
    subgraph L1["TẦNG 1: TRÌNH BÀY & KÊNH TƯƠNG TÁC (PRESENTATION & CLIENT LAYER)"]
        direction LR
        C1["CH-01: Ứng dụng Web Đáp ứng\n(Học viên · Giảng viên · Admin)"]
        C2["CH-02: Trình phát Video HLS\n+ Watermark + Kho Cục bộ (DS-06)"]
        C3["CH-03: Kênh Tải tệp Trực tiếp\n(Presigned Upload / CSV-QR)"]
        C4["CH-04: Cổng Xác thực Chứng chỉ\n(Open Badges 3.0 Public API)"]
    end

    subgraph L2["TẦNG 2: CỔNG BIÊN & ĐIỀU PHỐI LƯU LƯỢNG (EDGE & GATEWAY LAYER)"]
        direction LR
        GW1["GW-01: Cổng Phân phối Học liệu Biên\n(Edge Media Cache · Signed Cookie Auth)"]
        GW2["GW-02: Cổng Điều phối API\n(Auth · Rate Limit · Idempotency · Circuit Breaker)"]
    end

    subgraph L3["TẦNG 3: ỨNG DỤNG & NGHIỆP VỤ LÕI (APPLICATION & DOMAIN LAYER)"]
        direction TB
        subgraph CoreZone["Miền Nghiệp vụ Lõi & Biên soạn — Authoring & Core Plane (Stateless)"]
            M01["M01: Định danh, RBAC,\nRoot Admin & Thiết bị"]
            M02["M02: Khóa học, LO Tùy chọn,\nNgân hàng Đề, Rubric & Publish 2 lớp"]
            M03["M03: Điều phối Học liệu\n& Luồng phát HLS"]
            M04["M04: Ghi danh 2 Chế độ Mã\n& Thời hạn Kết hợp"]
            M05["M05: Tiến độ Heartbeat 30s,\nSequential AND & Fast-track"]
            M09["M09: Q&A Mốc giây,\nAnnouncement & Flag Issue"]
            M10["M10: Chứng nhận Open Badges,\nCSAT/NPS & Analytics"]
            M11["M11: Vận hành Trung tâm\n(Học phí tay · Buổi học · Waitlist · Waiver)"]
        end
        subgraph ExamZone["Miền Khảo thí & Chấm bài — Execution & Grading Plane (Scale theo Ca thi)"]
            M06["M06: Thực thi 4 Loại Quiz, Remediation 24h\n& Kỳ thi Đồng loạt 500 CCU"]
            M07["M07: Tự luận, Blind Grading,\nRubric, Claim 30p & Phúc khảo"]
        end
        subgraph AIZone["Miền Suy luận & Lập chỉ mục AI/RAG Độc lập"]
            M08["M08: AI Socratic RAG, Timestamp,\nMistake Cache & Eval P5"]
            W03["W03: Tiến trình Lập chỉ mục AI\n(Parser 5 định dạng + .vtt · Embeddings)"]
        end
        CC["TRỤC XUYÊN SUỐT (CC-01..CC-06): Auth/RBAC · Anti-Cheat/Stream Lock · PII/XML Shield · Exam Panic CB · Audit/Tracing · FinOps/Notify"]
    end

    subgraph L4["TẦNG 4: TÍCH HỢP, HÀNG ĐỢI & TIẾN TRÌNH NỀN (INTEGRATION & ASYNC LAYER)"]
        direction LR
        INT1["INT-01: Transactional Outbox\n& Bộ Điều phối Hàng đợi Bền vững (+ DLQ)"]
        WRK["Tiến trình Nền Lõi (Core Async Workers)\nW01: Exam Finalizer · W02: HLS 360p/720p\nW04: Notification & Email (+ DLQ)\nW05: Scheduled Lifecycle & Exam Ops"]
        INT2["INT-02: Bộ Chuyển đổi Dịch vụ Ngoài\n(Provider-Agnostic · PII Scrubber · Timeout 15–20s)"]
    end

    subgraph L5["TẦNG 5: LƯU TRỮ DỮ LIỆU LOGIC (LOGICAL DATA PERSISTENCE LAYER)"]
        direction LR
        DS1[("DS-01: Kho Giao dịch\nQuan hệ Chính\n(Primary + Read Replica\n+ ACID Outbox & AuditLog)")]
        DS2[("DS-02: Kho Vector\nTri thức Độc lập\n(Chunks · Embeddings · Tokens)")]
        DS3[("DS-03: Kho Trạng thái\n& Bộ nhớ Đệm Tốc độ cao\n(Locks · active_exam · Drafts · Cache · Panic)")]
        DS4[("DS-04: Kho Đối tượng\n& Đa phương tiện\n(MP4 · HLS · .vtt · Docs)")]
        DS5[("DS-05: Kho Quan sát,\nHeartbeat & FinOps\n(Logs · Metrics · Traces · Heartbeat)")]
    end

    subgraph EXT["BIÊN HỆ THỐNG BÊN NGOÀI (EXTERNAL SYSTEMS)"]
        direction LR
        E1["EXT-01: Dịch vụ AI Sinh\n& Nhúng Vector Ngoài"]
        E2["EXT-02: Cổng Thư điện tử\nGiao dịch Ngoài"]
        E3["EXT-03: Vận hành Ngoại tuyến\nTrung tâm (CSV / QR)"]
        E4["EXT-04: Hệ sinh thái Xác thực\nOpen Badges 3.0"]
    end

    C2 ==> GW1
    C3 ==> DS4
    C1 --> GW2
    C4 --> GW2
    GW1 ==> DS4

    GW2 --> CoreZone
    GW2 --> ExamZone
    CoreZone <-->|"Signed Scope · Sync Invalidation · Source Snapshot"| AIZone

    CoreZone --> DS1
    CoreZone --> DS3
    CoreZone --> DS4
    ExamZone --> DS1
    ExamZone --> DS3
    ExamZone --> DS4
    AIZone --> DS2
    AIZone --> DS3
    AIZone --> DS4

    CoreZone -.-> INT1
    ExamZone -.-> INT1
    INT1 -.-> WRK
    INT1 -.-> W03
    WRK --> DS1
    WRK --> DS3
    WRK --> DS4
    WRK --> DS5
    AIZone --> INT2
    WRK --> INT2
    CC -.-> DS1
    CC -.-> DS5

    INT2 --> E1
    INT2 --> E2
    C3 -.-> E3
    C4 -.-> E4
```

---

## 3. Phân rã Các Module Logic & Tiến trình Nền (Logical Components)

### 3.1. Danh mục 11 Module Nghiệp vụ Logic (`M01`..`M11`)

Toàn bộ yêu cầu từ `FR-01` đến `FR-09` được đóng gói theo nguyên tắc **Trách nhiệm Đơn lẻ (Single Responsibility)** và **Cô lập Miền Tải (Workload Isolation)** thành 11 module logic không lưu trạng thái cục bộ (Stateless):

| Mã | Tên Module Logic | Miền Thực thi | Trách nhiệm Nghiệp vụ Cốt lõi | Yêu cầu Đảm nhiệm |
| :--- | :--- | :--- | :--- | :--- |
| **`M01`** | **Định danh, Phân quyền, Root Admin & Thiết bị** | Nghiệp vụ Lõi | Tự đăng ký (`PENDING_VERIFICATION` + OTP/Link Email 15–30p + Explicit Consent); cấp tài khoản 3 vai trò (bắt buộc đổi mật khẩu lần đầu; riêng tạo/khóa `ADMIN` chỉ `Root Admin` được phép); bảo vệ bất khả xâm phạm cờ `is_root_admin = true`; kiểm soát tối đa **03 thiết bị**, khóa cứng **01 Active Media Stream** và **Single-Device Exam Lock**; khôi phục tài khoản `DORMANT`. | `FR-02`, `FR-03`, `Q1`, `Q3`, `Q4` |
| **`M02`** | **Chương trình học, LO Tùy chọn, Ngân hàng Đề, Rubric & Xuất bản** | Nghiệp vụ Lõi (Authoring Plane) | Độc quyền Admin quản lý cấu trúc `Subject → Course → Module → Lesson → LessonContent`; khai báo **LO & thang Bloom (tùy chọn theo khóa)**; **quản lý Ngân hàng câu hỏi** (thủ công + Import/Export CSV/JSON chống formula injection); cấu hình **4 loại Quiz**, **Rubric tự luận** và tỷ trọng điểm chính thức (`weight_% = 100%`); thực thi **Publish Validation 2 lớp** (Lớp 1 mọi khóa + ≥ 2 GV cho khóa có tự luận; Lớp 2 kiểm tra độ phủ LO nếu khóa có khai báo LO). | `FR-01`, `Q4`, `Q5` |
| **`M03`** | **Điều phối Học liệu Đa phương tiện & HLS** | Nghiệp vụ Lõi | Kiểm tra giới hạn tệp (`.mp4 ≤ 2 GB`, `.vtt/.srt ≤ 5 MB` tùy chọn, `PDF/DOCX/MD/JSON ≤ 20 MB`), cấp Presigned Upload Link và xác thực dung lượng/MIME thật trực tiếp trên `DS-04` sau tải lên (xóa ngay tệp quá cỡ); cấp Signed Session Cookie cho luồng phát HLS tại `GW-01` và dữ liệu Dynamic Watermark; thực thi bắt tay vô hiệu hóa đồng bộ với `AIZone` khi sửa/xóa tài liệu và cung cấp snapshot học liệu có chữ ký cho `W03`. | `FR-01`, `FR-03`, `Q12` |
| **`M04`** | **Ghi danh 2 Chế độ Mã & Vòng đời Quyền Truy cập** | Nghiệp vụ Lõi | Quản lý **2 chế độ mã** (Mã mời theo lớp `max_uses > 1` & Mã kích hoạt 1 lần `max_uses = 1` kèm lô CSV/QR, thu hồi/cấp lại, Mã gia hạn `Extension Code`); kích hoạt mã **Atomic & Idempotent**; tính thời hạn học kết hợp (`access_expires_at = min(activated_at + access_period_days, course.endAt)`, Extension Code cộng thẳng vào `access_expires_at`); tự động chuyển **Archived Read-Only Mode** khi hết hạn. | `FR-02`, `Q2` |
| **`M05`** | **Tiến độ Học tập, Heartbeat 30s & Lộ trình Thích ứng** | Nghiệp vụ Lõi | Tiếp nhận tín hiệu Heartbeat mỗi **30 giây** để duy trì khóa 1 luồng phát, tính tỷ lệ xem video thực ở Backend (chống tua) và kiểm soát hạn mức **15 giờ/tháng** cho tài khoản Archived; đánh giá mở khóa tuần tự mặc định (`SEQUENTIAL`, tùy chọn `FREE_NAVIGATION`) theo toán tử **AND** (`≥ 80%` video + đọc tài liệu **VÀ** `≥ 70%` Mini-quiz); xử lý **Fast-track** (`PRE_TEST ≥ 85%`) theo LO hoặc Module. | `FR-03`, `Q2`, `Q3`, `Q5` |
| **`M06`** | **Thực thi 4 Loại Quiz & Kỳ thi Đồng loạt 500 CCU** | Miền Khảo thí (Execution Plane) | Thực thi 4 loại bài kiểm tra đã cấu hình từ `M02`: `PRE_TEST` (`max=1`), `MASS_EXAM` (`max=1`), `POST_TEST` (ẩn đáp án/AI động + **Remediation** xem lại 100% video Module & Cooldown 24h), `MINI_QUIZ` (`Unlimited` + gợi ý Socratic `< 70%`); phát hành/xóa khóa trạng thái `active_exam:{user_id}` trên `DS-03`; điều phối Kỳ thi đồng loạt 500 CCU (vào muộn `≤ 15p`, Hard Cutoff `T_end`, Delta Sync 20s/5s, Grace Window 30s, đẩy hàng đợi chấm bất đồng bộ, cảnh báo `> 500 CCU`). | `FR-04`, `Q6`, `Q7` |
| **`M07`** | **Tự luận, Hàng đợi Chấm Ẩn danh & Phúc khảo** | Miền Khảo thí (Grading Plane) | Tiếp nhận bài nộp Rich-text/Markdown hoặc PDF/DOCX (`≤ 20 MB` kiểm kích thước thật trên `DS-04` + trích xuất `≥ 50` từ / 300 ký tự); áp dụng **Blind Grading đồng nhất** (bài tập, câu tự luận quiz, phúc khảo); chấm theo Rubric với khóa độc quyền **Claim/Lock 30 phút** lưu nguyên tử trên `DS-01` (`claimed_by`, `claimed_at`, `claim_expires_at`, `lock_token` + Auto-extend Lease + Optimistic Concurrency Control); hỗ trợ **Resubmit** trước hạn (kể cả sau `GRADED` → `PENDING_REGRADE`, chặn khi đang `CLAIMED`); định tuyến **Phúc khảo** (cả tự luận & quiz, 1 lần/7 ngày) cho **GV thứ 2 cùng môn** (fallback **Root Admin** + `AuditLog` mức cao) và cảnh báo Admin khi lệch `> 15%`; siết quyền GV sửa điểm quiz (chỉ câu tự luận/lỗi đề + lý do + `AuditLog`). | `FR-05`, `Q4`, `Q8`, `Q9` |
| **`M08`** | **Trợ lý AI Socratic, Mistake Cache & Kiểm định P5** | Miền AI/RAG | Thực thi Document RAG trên 5 định dạng (`TEXT/PDF/MD/JSON/DOCX`) + phụ đề `.vtt` tùy chọn; xác thực chữ ký phạm vi bài học (`lesson_scope_sha256`) và tự từ chối (`ABSTAINED`) ngoài phạm vi; áp dụng Prompt Socratic, One-Click Timestamp (`±90s`), ngữ cảnh **3 lượt (6 tin nhắn)**, câu hỏi `≤ 1.000` ký tự, quota **20 lượt/ngày**; phục vụ **Cached Mistake Explanation** (nạp sẵn + lazy-cache, `< 50 ms`, 0 token, mở cho Archived khi Cache Hit và từ chối gọi LLM mới khi Cache Miss); vận hành Evaluation Pipeline P5 và lưu Token FinOps. | `FR-08`, `Q10`, `Q11` |
| **`M09`** | **Thảo luận Q&A Mốc giây, Thông báo Khóa & Báo lỗi** | Nghiệp vụ Lõi | Quản lý Q&A theo khóa và theo từng bài học (đính kèm tệp, gắn mốc giây video; tự chuyển chỉ đọc ở chế độ Archived); cho phép GV đăng thông báo khóa học (`Announcement`) và bấm gắn cờ báo lỗi học liệu/đề/Rubric (`Flag Content/Rubric Issue`) gửi Admin. | `FR-06`, `Q4`, `Q13` |
| **`M10`** | **Chứng nhận Số Open Badges 3.0 & Phân tích Học tập** | Nghiệp vụ Lõi | Tự động xét điều kiện hoàn thành (`100%` Module trừ mục `Waiver` + điểm trung bình trọng số bài thi chính thức `weight_% = 100%`, không tính Pre-test, đạt `≥ 70%`) + khảo sát **CSAT/NPS** → phát hành & xác thực công khai chứng nhận số chuẩn [1EdTech Open Badges 3.0](https://www.imsglobal.org/spec/ob/v3p0/cert) (JSON-LD + chữ ký + QR); cung cấp Dashboard Completion, **Drop-off theo từng bài**, **Learning Gain**, **Bản đồ LO** và **FinOps Token AI**. | `FR-07`, `Q5`, `Q13` |
| **`M11`** | **Vận hành Trung tâm Bổ trợ (`Center Operations`)** | Nghiệp vụ Lõi | Thực thi 05 nghiệp vụ vận hành trung tâm: (1) Sổ cái học phí thu tay bất biến (công nợ, miễn giảm, hoàn tiền, biên lai — không cổng thanh toán online); (2) Lịch buổi học & Điểm danh tùy chọn theo khóa; (3) Danh sách chờ (`WAITLISTED`) tự thăng hạng FIFO; (4) Điều kiện tiên quyết khóa học (kiểm tra đồ thị BFS chống vòng lặp); (5) Ghi danh hàng loạt email (giao dịch độc lập từng dòng) & Miễn trừ mục đánh giá (`Waiver` kèm lý do + `AuditLog`). | `FR-09`, `Q16` |

### 3.2. Danh mục 05 Tiến trình Xử lý Nền Bất đồng bộ (`W01`..`W05`)

| Mã | Tên Tiến trình Nền | Miền & Hàng đợi Tiêu thụ | Trách nhiệm Xử lý |
| :--- | :--- | :--- | :--- |
| **`W01`** | **Chấm thi & Tự động Chốt bài (`Exam Grader & Auto-Finalizer`)** | Core Workers · Hàng đợi Nộp bài Thi (Ưu tiên cao) | Tiêu thụ gói `FINAL_SUBMIT` từ ca thi đồng loạt để chấm và ghi kết quả 1 lần (Idempotent); khi nhận kích hoạt từ `W05` sau `T_end + 30s`, quét bản nháp mới nhất trên `DS-03` cho các thí sinh rớt mạng để chốt `AUTO_FINALIZED`. |
| **`W02`** | **Đóng gói Video HLS (`Media Transcoding Worker`)** | Core Workers · Hàng đợi Xử lý Video (+ DLQ) | Đọc tệp `.mp4` gốc từ `DS-04`, đóng gói bất đồng bộ sang chuỗi phân đoạn thích ứng **HLS 360p / 720p** (`.m3u8` + `.ts`) và lưu lại vào `DS-04`. |
| **`W03`** | **Lập chỉ mục Tri thức AI (`AI Document & Transcript Indexer`)** | **Miền AI/RAG (`AIZone`)** · Hàng đợi Lập chỉ mục AI (+ DLQ) | Đọc snapshot học liệu có chữ ký từ `M03` và tệp từ `DS-04`, bóc tách (`TEXT/PDF/MD/JSON/DOCX` + `.vtt` tùy chọn) thành phân đoạn gắn vị trí nguồn (trang, mục, đường dẫn, mốc giây), gọi `EXT-01` tạo vector nhúng và lưu vào `DS-02`. |
| **`W04`** | **Phân phối Thông báo & Email (`Notification & Email Delivery Worker`)** | Core Workers · Hàng đợi Thông báo (+ DLQ) | Chuyển phát độc lập thông báo In-app và Email giao dịch qua `EXT-02` (tôn trọng cấu hình 4 nhóm thông báo, khử trùng lặp `dedupe_key`); kênh Email thử lại **03 lần (Exponential Backoff)**, quá ngưỡng đẩy DLQ mà không ảnh hưởng lịch vận hành ca thi. |
| **`W05`** | **Vận hành Ca thi & Vòng đời Dữ liệu (`Scheduled Lifecycle & Exam Ops`)** | Core Workers · Bộ lập lịch Thời gian (`ACT-05`, khóa phân tán tránh chạy trùng) | Thực thi các tác vụ định kỳ tách biệt khỏi hàng đợi Email: kích hoạt **Pre-warming** trước ca thi 15 phút (làm nóng đề `M06` vào `DS-03` + nhân bản tiến trình), kích hoạt `Auto-Finalize` sau `T_end + 30s`, chuyển trạng thái hết hạn `Access Period`, dọn dẹp theo chính sách lưu giữ và quét tài khoản **Dormant 24 tháng** xóa/ẩn danh hóa Heartbeat logs theo Nghị định 356/2025/NĐ-CP. |

### 3.3. Danh mục 06 Thành phần Xuyên suốt (`CC-01`..`CC-06`)

| Mã | Thành phần Xuyên suốt | Cơ chế Hoạt động Logic |
| :--- | :--- | :--- |
| **`CC-01`** | **Xác thực, Phân quyền RBAC & Bảo vệ Root Admin** | Kiểm tra chữ ký phiên, trạng thái thu hồi phiên và ma trận quyền 3 vai trò trên 100% API; kiểm tra trạng thái thời hạn học (`ACTIVE` vs. `ARCHIVED_STATIC`); chặn tuyệt đối mọi thao tác xóa, vô hiệu hóa, hạ quyền hay ẩn danh hóa tài khoản `is_root_admin = true`. |
| **`CC-02`** | **Kiểm soát Luồng phát & Chống Gian lận Khảo thí** | Thực thi khóa 1 luồng video hoạt động qua Heartbeat 30s; liên thông trạng thái thi xuyên miền qua khóa **`active_exam:{user_id}` trên `DS-03`** (kèm cơ chế **Fail-Closed / Fallback `DS-01`** khi `DS-03` gián đoạn) để chặn mở đề trên thiết bị thứ hai (`Single-Device Exam Lock`) và khóa cứng quyền gọi `M08` (AI Tutor & Mistake Explanation) **xuyên toàn bộ khóa học theo `user_id`** khi đang có phiên `PRE_TEST`/`POST_TEST`/`MASS_EXAM` hoạt động (vẫn mở cho `MINI_QUIZ`); lọc bỏ đáp án đúng khỏi mọi gói đề gửi xuống trình duyệt. |
| **`CC-03`** | **Ẩn danh hóa Dữ liệu Cá nhân & Chống Tiêm lệnh AI** | Loại bỏ hoàn toàn PII (Họ tên, Email, SĐT, IP) trước khi gọi `EXT-01`, thay bằng mã phiên ẩn danh `ephemeral_session_hash`; cô lập dữ liệu đầu vào người dùng và trích đoạn học liệu bằng **XML Delimiters** chống Prompt Injection. |
| **`CC-04`** | **Bộ Ngắt mạch & Chế độ Cứu hộ Ca thi (`Exam Panic Mode`)** | Cô lập lỗi theo từng miền dịch vụ (trả mã tạm gián đoạn sạch kèm `Retry-After`); tự động kích hoạt cờ ngắt mạch trên `DS-03` khi tải tính toán hoặc kết nối CSDL vượt **80%** trong ca thi để tạm dừng các tính năng phụ (AI Tutor, Analytics nặng), ưu tiên 100% tài nguyên cho `M06`. |
| **`CC-05`** | **Quan sát Tập trung & Nhật ký Kiểm toán Bất biến** | Gắn `correlation_id` / `trace_id` xuyên suốt các lời gọi đồng bộ và thông điệp hàng đợi; ghi nhận bất biến mọi sự kiện nhạy cảm (kích hoạt mã, chuyển thiết bị khi thi, sửa điểm quiz có lý do, phúc khảo lệch `> 15%`, Root Admin fallback, miễn trừ `Waiver`, sổ cái học phí). |
| **`CC-06`** | **Định lượng FinOps & Điều phối Thông báo Thống nhất** | Ghi nhận số lượng input/output tokens và tỷ lệ Cache Hit của `M08`; đếm thời lượng xem video hàng tháng (trần 15h/tháng) cho tài khoản Archived; cung cấp giao diện phát sự kiện thông báo thống nhất qua Transactional Outbox cho toàn bộ 11 module. |

---

## 4. Kiến trúc Dữ liệu Logic & Quyền Sở hữu (Logical Data Stores & Ownership)

### 4.1. Danh mục 06 Kho Dữ liệu Logic & Nguyên tắc Sở hữu Ghi Đơn lẻ (Single-Writer)

| Mã Kho | Tên Kho Dữ liệu Logic | Dữ liệu Lưu trữ Chi tiết | Chủ sở hữu Ghi (Write Owner) | Thành phần Đọc (Read Consumers) | Chính sách An toàn & Lưu giữ |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **`DS-01`** | **Kho Giao dịch Quan hệ Chính (Primary + Read Replica + ACID Outbox & AuditLog)** | Tài khoản & `consent_at`/`is_root_admin`, cấu trúc `Subject → Course → Module → Lesson`, LO/Bloom, Ngân hàng câu hỏi & cấu hình 4 loại Quiz/Rubric (`M02`), Mã mời/Mã kích hoạt, Ghi danh (`access_expires_at`), Tiến độ, Lượt làm bài & Kết quả thi chốt (`M06`/`W01`), Bài tự luận/Điểm chấm/Phúc khảo (`M07`), Q&A, Chứng nhận số, 05 nhóm dữ liệu Center Ops, **bảng Transactional Outbox & Nhật ký Kiểm toán bất biến (`AuditLog`) ghi đồng giao dịch ACID** | Quyền ghi đơn lẻ tuyệt đối theo miền: Authoring (`M02`), Core (`M01`, `M04`, `M05`, `M09`, `M10`, `M11`), Execution/Grading (`M06`/`W01`, `M07`), `AuditLog` (`CC-05` trong cùng transaction nghiệp vụ) | Các Module qua giao diện nội bộ; báo cáo/danh mục/đọc đề dự phòng đọc từ bản sao chỉ đọc (Read Replica) | Tuân thủ ACID (đảm bảo không có `AuditLog`/`Outbox` "ma" khi rollback); sao lưu hằng ngày + nhật ký giao dịch liên tục (`RPO ≤ 15 phút`); mã hóa tĩnh AES-256 |
| **`DS-02`** | **Kho Vector Tri thức Độc lập** | Các phân đoạn văn bản bóc tách từ học liệu (`TEXT/PDF/MD/JSON/DOCX`) và phụ đề `.vtt` (kèm số trang, tiêu đề mục, đường dẫn cấu trúc, mốc giây), vector nhúng đa chiều, lịch sử hội thoại AI (3 lượt gần nhất) và bản ghi tiêu thụ Token FinOps | `W03` (lập chỉ mục chunks/vectors); `M08` (hội thoại & token logs) | **Chỉ `M08`** (truy vấn tương đồng vector kết hợp lọc quyền cứng theo danh sách `lesson_id`) | Cô lập hoàn toàn tải truy vấn vector khỏi `DS-01`; đồng bộ vô hiệu hóa tức thì khi học liệu bị sửa/xóa |
| **`DS-03`** | **Kho Trạng thái Bộ nhớ Tốc độ cao & Bộ nhớ Đệm** | Trạng thái thu hồi phiên, giới hạn tần suất, khóa **1 Active Media Stream (Heartbeat 30s)**, **khóa liên thông thi xuyên miền `active_exam:{user_id}`**, bộ đếm 15h/tháng Archived, **Đề thi đã làm nóng (Pre-warmed Read Model)**, **Bản nháp bài thi thời gian thực (Live Exam Drafts)**, **Bộ nhớ đệm Giải thích Lỗi sai AI (Mistake Cache)**, hạn mức 20 câu AI/ngày và cờ **Exam Panic Mode** | `GW-02`, `M01`, `M05`, `M06` (ghi `active_exam`, đề pre-warm & nháp), `M08` | `GW-02`, `M01` & AI Proxy (đọc `active_exam`), `M05`, `M06`, `W01` (đọc nháp thi để Auto-Finalize), `M08` | Độ trễ truy cập bộ nhớ `< 5 ms`; `RPO ≤ 20s` (`≤ 5s` phút cuối ca thi); Mistake Cache có bản lưu bền vững để đạt Cache Hit `≥ 85–90%` |
| **`DS-04`** | **Kho Lưu trữ Đối tượng & Đa phương tiện** | Video gốc `.mp4` (`≤ 2 GB`), phụ đề `.vtt/.srt` (`≤ 5 MB`), danh sách phát và phân đoạn **HLS 360p/720p**, tài liệu học tập (`≤ 20 MB`), tệp bài nộp tự luận (`≤ 20 MB`), tệp chứng nhận số | Trình duyệt tải trực tiếp qua Presigned Upload Link (`CH-03`); `W02` ghi phân đoạn HLS; `M03` xóa tệp quá cỡ | `GW-01` (phát HLS tại biên), `M03`, `M07` (kiểm kích thước thật & xem bài tự luận), `W02`, `W03` | Dung lượng mục tiêu `~220–250 GB`; kho riêng tư (Private), mã hóa tĩnh AES-256, chỉ truy cập qua chữ ký xác thực |
| **`DS-05`** | **Kho Quan sát, Nhật ký Hành vi Heartbeat & FinOps** | Nhật ký hành vi video (Heartbeat logs), nhật ký ứng dụng có cấu trúc, chỉ số hiệu năng (Metrics), dấu vết phân tán (Traces) và dữ liệu tổng hợp FinOps | `CC-05`, `CC-06`, `M05` (ghi lô Heartbeat) | `M10` (Dashboard quản trị), `W05` (dọn dẹp theo chính sách lưu giữ & Dormant) | Log vận hành lưu 30 ngày; `W05` tự động xóa/ẩn danh hóa toàn bộ Heartbeat logs của tài khoản không đăng nhập liên tục **24 tháng** theo NĐ 356/2025/NĐ-CP |
| **`DS-06`** | **Kho Lưu nháp Cục bộ phía Thiết bị Người dùng** | Toàn bộ đáp án thí sinh đã chọn trong ca thi hiện tại kèm `client_recorded_at` và hàng đợi thay đổi chưa đồng bộ (Dirty Delta Queue) | Trình duyệt thí sinh (`CH-02`) ghi tức thời ngay khi chọn đáp án | Trình duyệt thí sinh khôi phục ngay sau F5/rớt mạng hoặc khi `DS-03` gián đoạn; xóa sạch sau khi nhận xác nhận nộp bài | **`RPO ≈ 0 giây`** trên thiết bị thí sinh |

### 4.2. Cơ chế Kiểm soát Quyền Truy xuất Xuyên Kho (`DS-01` ↔ `DS-02`)

Do Kho Vector (`DS-02`) được tách độc lập khỏi Kho Giao dịch (`DS-01`) để cô lập tải, kiến trúc bảo đảm **Access-Controlled RAG** (không bao giờ rò rỉ nội dung bài học chưa mở khóa) bằng 02 giao thức logic:
1. **Chữ ký Xác nhận Phạm vi Bài học (Signed Lesson-Scope Assertion):** Khi học viên đặt câu hỏi, Miền Nghiệp vụ Lõi xác thực tư cách học viên (còn thời hạn học chủ động, không đang thi xuyên khóa), tính tập hợp `lesson_id` đã mở khóa, tạo mã băm `lesson_scope_sha256` kèm chữ ký mật mã gửi sang `M08`. `M08` xác thực chữ ký và áp dụng bộ lọc cứng ở tầng truy vấn dữ liệu (`lesson_id ∈ unlocked_ids`).
2. **Lập chỉ mục Bất đồng bộ kèm Bắt tay Vô hiệu hóa Đồng bộ (Eventual Indexing + Synchronous Invalidation Handshake):** Học liệu mới được lập chỉ mục bất đồng bộ qua `INT-01` → `W03` (trong `AIZone`, đọc snapshot có chữ ký từ `M03`); riêng khi Admin sửa hoặc xóa học liệu, `M03` thực hiện bắt tay vô hiệu hóa đồng bộ với `AIZone` để loại bỏ ngay các đoạn tri thức cũ khỏi kết quả truy vấn.

### 4.3. Giao thức Liên thông Trạng thái Đang thi Xuyên miền (`ExamZone` ↔ `CoreZone`)

Để `M01` (kiểm **Single-Device Exam Lock**) và AI Proxy trong `CoreZone` (kiểm **khóa AI xuyên khóa theo `user_id`**) biết tức thời học viên có đang làm `PRE_TEST`/`POST_TEST`/`MASS_EXAM` trên `ExamZone` hay không mà **không phá vỡ quyền sở hữu dữ liệu**:
1. **Đường nhanh (`< 2 ms`):** Ngay khi `M06` mở/đóng một phiên thi `PRE_TEST`, `POST_TEST` hoặc `MASS_EXAM` (không áp dụng cho `MINI_QUIZ`), `M06` ghi/xóa khóa trạng thái **`active_exam:{user_id} = {attempt_id, quiz_type, device_id, expires_at}`** trên `DS-03` kèm TTL an toàn (`T_end + grace`). `M01` và AI Proxy chỉ đọc khóa này từ `DS-03`.
2. **Đường dự phòng chống gian lận (`Fail-Closed`):** Nếu `DS-03` tạm gián đoạn hoặc timeout, `M01` và AI Proxy **tuyệt đối không fail-open** — hệ thống fallback kiểm tra trực tiếp trạng thái phiên `IN_PROGRESS` trên `DS-01` (hoặc trả mã `503` chặn AI Tutor nếu không xác minh được), loại bỏ hoàn toàn lỗ hổng lợi dụng sự cố bộ nhớ đệm để gian lận thi.

---

## 5. Hệ thống Bên ngoài & Biên Tích hợp (External Systems & Boundaries)

| Mã | Hệ thống Bên ngoài | Chiều & Kiểu Tích hợp | Rào chắn An toàn & Khả năng Chịu lỗi (Guardrails) |
| :--- | :--- | :--- | :--- |
| **`EXT-01`** | **Dịch vụ AI Sinh & Nhúng Vector Ngoài** | Outbound HTTPS (Streaming SSE cho hội thoại; Request/Response cho nhúng vector) qua lớp chuyển đổi **Provider-Agnostic (`INT-02`)** | Lọc bỏ 100% PII (`ephemeral_session_hash`) + bọc **XML Delimiters**; **Hard Timeout 15–20 giây** + Circuit Breaker; khi gặp lỗi (`Timeout / 429 / 503`), kích hoạt **Retrieval-only Fallback** trả về ngay **Top-3 đoạn học liệu/transcript liên quan nhất** từ `DS-02`. |
| **`EXT-02`** | **Cổng Thư điện tử Giao dịch Ngoài** | Outbound Bất đồng bộ 100% qua `INT-01` → `W04` | Không bao giờ gọi trên luồng đồng bộ người dùng; thử lại tự động **03 lần (Exponential Backoff)**, quá ngưỡng đẩy vào **Dead-Letter Queue (DLQ)** để quản trị kiểm tra/phát lại; thông báo In-app vẫn hiển thị tức thì. |
| **`EXT-03`** | **Nghiệp vụ Ngoại tuyến Trung tâm** | Trao đổi ngoại tuyến theo lô chuẩn CSV/JSON (UTF-8) & mã QR | Không kết nối cổng thanh toán trực tuyến; xuất lô mã kích hoạt, nhập danh sách ghi danh hàng loạt và ghi nhận sổ cái học phí thủ công (`M11`). |
| **`EXT-04`** | **Hệ sinh thái Xác thực Chứng chỉ Công khai** | Inbound HTTPS Chỉ đọc qua `CH-04` | Trả siêu dữ liệu JSON-LD ký mật mã chuẩn [1EdTech Open Badges 3.0](https://www.imsglobal.org/spec/ob/v3p0/cert), có giới hạn tần suất (Rate Limit) chống lạm dụng. |

---

## 6. Luồng Dữ liệu & Kịch bản Runtime Trọng yếu (Process & Data Flows)

### 6.1. Nguyên tắc Phân định Đồng bộ (Sync) và Bất đồng bộ (Async)

* **Giao tiếp Đồng bộ (Synchronous Request/Response & SSE):** Dùng cho các thao tác ngắn (`p95 < 300 ms`) cần phản hồi ngay để dẫn luồng giao diện (đăng nhập, kích hoạt mã nguyên tử, tải đề từ bộ nhớ đệm, đồng bộ nháp Delta Sync, nhận chấm `Claim`, truyền luồng phản hồi AI).
* **Giao tiếp Bất đồng bộ (Transactional Outbox → Message Broker + DLQ):** Bắt buộc cho mọi tác vụ tốn CPU/I/O (đóng gói HLS 360p/720p, bóc tách & nhúng vector RAG), đỉnh tải ghi đồng loạt (350–500 bài nộp thi tại `T_end`) và giao tiếp hệ thống ngoài (gửi Email giao dịch). Mẫu **Transactional Outbox** đảm bảo sự kiện được ghi nguyên tử cùng dữ liệu nghiệp vụ trên `DS-01` trước khi phát sang `INT-01` (chống mất sự kiện khi hàng đợi gián đoạn).

### 6.2. Luồng Trọng yếu 1 — Kỳ thi Đồng loạt 500 CCU (`FL-04`)

```mermaid
sequenceDiagram
    autonumber
    participant SCH as ACT-05 / W05: Lập lịch & Vận hành Ca thi
    participant CLT as CH-02: Trình duyệt + DS-06
    participant GW as GW-02: Cổng API
    participant M06 as M06: Module Khảo thí
    participant DS3 as DS-03: Bộ nhớ Đệm
    participant MQ as INT-01: Hàng đợi Ưu tiên
    participant W01 as W01: Worker Chấm thi
    participant DS1 as DS-01: Kho Giao dịch

    SCH->>M06: T_start - 15p: Làm nóng tài nguyên & nạp gói đề thi
    M06->>DS3: Lưu Read Model đề thi (đã lược bỏ đáp án đúng)

    Note over CLT,DS3: Mở đề (T_start) — Đỉnh Đọc 50–100 RPS
    CLT->>GW: Yêu cầu bắt đầu ca thi (Single-Device Exam Lock)
    GW->>M06: Chuyển tiếp sau xác thực RBAC
    M06->>DS3: Đọc gói đề thi + đặt khóa đơn thiết bị & khóa AI xuyên khóa
    M06-->>CLT: Trả đề thi (< 10 ms, 0 truy vấn nặng vào DS-01)

    Note over CLT,DS3: Đang làm bài — Tải Ghi Duy trì 30–60 RPS
    loop Mỗi 20s (tăng tốc 5s ở 60s cuối) khi có Dirty-state
        CLT->>CLT: Lưu tức thời vào DS-06 (RPO ≈ 0)
        CLT->>M06: Gửi phần đáp án thay đổi (Delta Sync)
        M06->>DS3: Cập nhật bản nháp theo khóa phiên thi
    end

    Note over CLT,W01: Khóa thao tác (Hard Cutoff T_end) & Ân hạn [T_end, T_end + 30s]
    CLT->>CLT: Khóa chọn đáp án tại T_end + Client Jitter ngẫu nhiên (0–10s)
    CLT->>M06: Gửi FINAL_SUBMIT kèm Idempotency-Key
    M06->>M06: Xác thực interaction_timestamp <= T_end
    M06->>MQ: Đẩy gói bài nộp vào Hàng đợi Ưu tiên (Shock Absorber)
    M06-->>CLT: Biên nhận tức thời ("Đã ghi nhận bài nộp lúc HH:MM:SS")

    MQ->>W01: Kéo lô bài nộp theo nhịp an toàn
    W01->>DS1: Chấm điểm & ghi kết quả ACID 1 lần (Idempotent) + ACK

    Note over SCH,DS1: Sau T_end + 30s (Thí sinh rớt mạng không nộp kịp)
    SCH->>W01: Kích hoạt Server-side Auto-Finalize
    W01->>DS3: Đọc bản nháp mới nhất của phiên chưa nộp
    W01->>DS1: Chấm & chốt AUTO_FINALIZED (0% mất bài)
```

### 6.3. Luồng Trọng yếu 2 — Trợ lý AI Socratic (`FL-06A`) & Bộ nhớ đệm Lỗi sai (`FL-06B`)

#### `FL-06A` — Hỏi đáp Trợ lý AI Socratic & Retrieval-only Fallback (Chỉ tài khoản `ACTIVE`)

```mermaid
sequenceDiagram
    autonumber
    participant CLT as ACT-01: Học viên (ACTIVE)
    participant LMS as Miền Nghiệp vụ Lõi (Proxy)
    participant DS3 as DS-03: Bộ nhớ Đệm
    participant M08 as M08: Module AI Socratic
    participant DS2 as DS-02: Kho Vector Độc lập
    participant INT2 as INT-02: Bộ Chuyển đổi Ngoài
    participant EXT1 as EXT-01: Dịch vụ LLM Ngoài

    CLT->>LMS: Gửi câu hỏi (≤ 1.000 ký tự, lesson_id, mốc giây tùy chọn)
    LMS->>DS3: Kiểm tra: active_exam:{user_id} = rỗng (Fail-Closed) · quota ≤ 20/ngày · Exam Panic = OFF
    LMS->>LMS: Xác thực quyền ACTIVE, tính danh sách bài đã mở & ký lesson_scope_sha256
    LMS->>M08: Chuyển tiếp kèm chữ ký phạm vi & ephemeral_session_hash (0 PII)

    M08->>M08: Xác thực chữ ký phạm vi bài học
    M08->>DS2: Truy vấn vector lọc cứng (lesson_id ∈ unlocked_ids) + ±90s phụ đề (nếu có)
    alt Không có đoạn học liệu phù hợp
        M08-->>CLT: Tự từ chối (ABSTAINED, 0 trích dẫn)
    else Có học liệu phù hợp
        M08->>INT2: Bọc XML Delimiters + Prompt Socratic (ngữ cảnh 3 lượt gần nhất)
        INT2->>EXT1: Gọi suy luận (Hard Timeout 15–20s + Circuit Breaker, SSE TTFT < 3s)
        alt Dịch vụ LLM phản hồi thành công
            EXT1-->>M08: Luồng văn bản Socratic + số lượng token tiêu thụ
            M08->>DS2: Lưu hội thoại & bản ghi Token FinOps
            M08-->>CLT: Truyền luồng SSE kèm trích dẫn (trang / mục / mốc MM:SS)
        else Quá thời gian 15–20s hoặc lỗi 429 / 503
            M08-->>CLT: Retrieval-only Fallback (Top-3 đoạn học liệu/transcript liên quan nhất)
        end
    end
```

#### `FL-06B` — Giải thích Lỗi sai Có Bộ nhớ đệm (`Cached Mistake Explanation` — `ACTIVE` & `Archived Read-Only`)

```mermaid
sequenceDiagram
    autonumber
    participant CLT as ACT-01: Học viên (ACTIVE hoặc Archived)
    participant LMS as Miền Nghiệp vụ Lõi / Khảo thí
    participant DS3 as DS-03: Mistake Cache
    participant M08 as M08: Module AI
    participant INT2 as INT-02: Bộ Chuyển đổi Ngoài
    participant EXT1 as EXT-01: Dịch vụ LLM Ngoài

    CLT->>LMS: Bấm "Tại sao tôi chọn sai?" (question_id, selected_option_id)
    LMS->>DS3: Kiểm tra active_exam:{user_id} = rỗng (Fail-Closed) & điều kiện mở đáp án (Mini-quiz / Post-test đạt-hết lượt / Mass Exam đã đóng)
    LMS->>M08: Chuyển tiếp kèm trạng thái quyền (ACTIVE hay ARCHIVED_STATIC)
    M08->>DS3: Tra khóa (question_id, selected_option_id, prompt_version)
    alt Cache Hit (≥ 85–90% — kể cả khi EXT-01 lỗi hoặc Exam Panic = ON)
        DS3-->>M08: Trả lời giải thích có sẵn (nạp sẵn bởi Admin hoặc đã lazy-cache)
        M08-->>CLT: Phản hồi tức thì (< 50 ms · 0 token LLM mới · mở cho cả Archived)
    else Cache Miss
        alt Học viên ở trạng thái ACTIVE và Exam Panic = OFF
            M08->>INT2: Bọc XML Delimiters (0 PII) gọi sinh lời giải thích 1 lần
            INT2->>EXT1: Gọi LLM (Hard Timeout 15–20s)
            EXT1-->>M08: Lời giải thích lỗi sai + token usage
            M08->>DS3: Lưu bền vững vào Mistake Cache (lazy-cache cho mọi HV sau)
            M08-->>CLT: Trả lời giải thích lỗi sai
        else Học viên ở trạng thái ARCHIVED_STATIC hoặc Exam Panic = ON
            M08-->>CLT: Từ chối gọi LLM mới (0 chi phí phát sinh — thông báo chưa có trong bộ nhớ đệm)
        end
    end
```

### 6.4. Đặc tả Tóm tắt 04 Luồng Nghiệp vụ Trọng yếu Còn lại

| Mã Luồng | Tên Luồng | Chuỗi Thành phần & Kiểu Giao tiếp | Cơ chế Kiểm soát Nghiệp vụ & Dữ liệu |
| :--- | :--- | :--- | :--- |
| **`FL-01`** | **Tải Học liệu, Đóng gói HLS 360p/720p & Lập chỉ mục RAG** | `ACT-03` → `M03` (Sync) → `DS-04` (Direct Stream) ┈┈► `INT-01` ┈┈► `W02` & `W03` → `DS-04`, `DS-02` | `M03` cấp Presigned Link và xác thực kích thước thật trên `DS-04` (xóa ngay nếu vượt `2 GB` / `5 MB` / `20 MB`); `W02` đóng gói HLS **360p/720p**; `W03` lập chỉ mục `TEXT/PDF/MD/JSON/DOCX` + `.vtt` tùy chọn; khi sửa/xóa tài liệu thực hiện Synchronous Invalidation Handshake. |
| **`FL-02`** | **Đăng ký, Kích hoạt Mã 2 Chế độ & Thời hạn Kết hợp** | `ACT-01` → `M01`/`M04` → `DS-01` ┈┈► `INT-01` ┈┈► `W04` → `EXT-02` | Tự đăng ký ở trạng thái `PENDING_VERIFICATION` + Explicit Consent → xác thực Email OTP/Link (15–30p) → kích hoạt mã mời (`max_uses > 1`) hoặc mã 1 lần (`max_uses = 1`, Atomic SQL) → tính `access_expires_at` kết hợp (nếu đầy sĩ số vào `WAITLISTED` FIFO) → hết hạn chuyển **Archived Read-Only** kèm 2 rào chắn (15h/tháng & Dormant 24 tháng). |
| **`FL-03`** | **Phát HLS, Khóa 1 Luồng & Mở khóa Tuần tự (`AND`)** | `CH-02` → `GW-01` (Media Stream) & `M05` (Sync Heartbeat 30s) → `DS-03` → `DS-01` | `GW-01` xác thực Signed Session Cookie tại biên kèm Dynamic Watermark; Heartbeat 30s duy trì khóa **1 Active Stream**, tính `%` xem thực ở Backend (chống tua) và kiểm tra trần 15h/tháng (Archived); mở bài sau khi đạt `≥ 80%` video + đọc tài liệu **VÀ** `≥ 70%` Mini-quiz (hoặc bypass video qua Fast-track `PRE_TEST ≥ 85%`). |
| **`FL-05`** | **Tự luận, Blind Grading, Claim 30p & Phúc khảo Độc lập** | `ACT-01`/`ACT-02` → `M07` → `DS-01`, `DS-04` ┈┈► `INT-01` ┈┈► `W04` | Xác thực tệp PDF/DOCX `≤ 20 MB` và trích xuất `≥ 50` từ; ẩn danh tính đồng nhất trên mọi màn hình chấm; GV bấm `Claim` khóa **30 phút** (`lock_token` + Auto-extend Lease + OCC), chấm theo Rubric; cho `Resubmit` (`PENDING_REGRADE`, chặn khi đang `CLAIMED`); Phúc khảo 1 lần/7 ngày (cả tự luận & quiz) định tuyến **GV thứ 2 cùng môn** (fallback **Root Admin** + `AuditLog`), cảnh báo Admin khi lệch `> 15%`. |

---

## 7. Góc nhìn Kiến trúc Thiên Đọc vs. Thiên Ghi & Xử lý Đỉnh tải

Hệ thống OEP là một **Kiến trúc Lai chuyển pha theo Thời gian (Time-Shifted Hybrid Read/Write Architecture)**:
* **95% thời gian vận hành là Thiên về Đọc (Read-Heavy, Đọc:Ghi ≈ 90:10):** Xem bài giảng HLS (`~8,0–8,5 TB/tháng`, cao điểm `~300` người đồng thời `≈ 400–450 Mbps`), đọc tài liệu, đọc Q&A, xem giải thích lỗi sai trong Cache và truy xuất RAG.
* **5% thời gian trong khung giờ Kỳ thi đồng loạt chuyển đột ngột sang Thiên về Ghi (Write-Heavy Burst):** `500 CCU` ghi nháp liên tục (`30–60 RPS`) và nộp bài đồng loạt tại `T_end` (đỉnh `150–200 RPS`).

| Khía cạnh Thiết kế | Chiến lược cho Pha Thiên Đọc (Read-Heavy) | Chiến lược cho Pha Thiên Ghi Đột biến (Write-Heavy Burst) |
| :--- | :--- | :--- |
| **Tách Đọc/Ghi (CQRS)** | Tách luồng byte video hoàn toàn sang Cổng Phân phối Biên (`GW-01`, Cache Hit `≥ 95%`, `0 Mbps` qua máy chủ ứng dụng); đọc đề thi 100% từ Bộ nhớ đệm đã làm nóng (`DS-03`); phục vụ báo cáo từ Read Replica của `DS-01`. | Lưu nháp thi 2 lớp (`DS-06` cục bộ + `DS-03` Key-Value Delta Sync không khóa bảng SQL); chỉ ghi chuẩn hóa ACID 01 lần xuống `DS-01` qua tiến trình nền `W01`. |
| **Phòng thủ 05 lớp trước Đỉnh tải 500 CCU** | 1. **Pre-warming 15 phút** nạp sẵn gói đề vào `DS-03` và nhân bản tiến trình Stateless.<br>2. **Mistake Cache** (`< 50 ms`, `0` token) phục vụ đồng thời cả tài khoản Archived.<br>3. **Edge Signed Session Cookie** xác thực phân đoạn `.ts` ngay tại biên (`< 1 ms`). | 1. **Client (`CH-02`):** `DS-06` giữ bài + chỉ gửi Delta thay đổi + **Client Jitter (0–10s)** làm phẳng đỉnh nộp bài.<br>2. **Gateway (`GW-02`):** Rate Limiting + **Exam Panic Mode (`CC-04`)** ngắt tính năng phụ khi tải `> 80%`.<br>3. **Queue (`INT-01`):** Hàng đợi ưu tiên đóng vai trò *Shock Absorber* hấp thụ đỉnh nộp bài cho `W01` chấm đều đặn. |

---

## 8. Ánh xạ Yêu cầu Phi chức năng, Bảo mật Logic & Chịu lỗi (NFR, Threat Model & Resilience)

### 8.1. Ánh xạ Yêu cầu Phi chức năng (NFR-to-Architecture Mapping)

| Nhóm NFR | Mục tiêu Đo lường (Target SLO/SLA) | Thành phần Logic Đảm nhiệm | Cơ chế Kiến trúc Hiện thực hóa |
| :--- | :--- | :--- | :--- |
| **Hiệu năng (Performance)** | Ca thi `≥ 500 CCU` (`30–60 RPS` duy trì, `200 RPS` đỉnh, lỗi `< 0,1%`); API `p95 < 300 ms`; khởi tạo HLS `< 2,0 s`; AI TTFT `< 3,0 s` (SSE), Hard Timeout `15–20 s`, Mistake Cache `< 50 ms` | `GW-01`, `GW-02`, `M06`, `M08`, `DS-02`, `DS-03`, `INT-01`, `W01` | Pre-warmed Cache Read Model; Delta Sync 20s/5s + Client Jitter + Queue Shock Absorber; đóng gói sẵn HLS 360p/720p phát từ biên; tách Kho Vector `DS-02`; nạp sẵn + lazy-cache Mistake Explanation. |
| **Độ tin cậy (Reliability)** | Availability `≥ 99,5%` (`≥ 99,9%` giờ thi); `RPO ≤ 15 phút` (DB chung), `≤ 20s / 5s` (nháp thi trên `DS-03`), `≈ 0s` (trên `DS-06`); `RTO ≤ 30 phút` | `DS-06`, `DS-03`, `INT-01`, `W01`, `CC-04` | Lưu nháp 2 lớp + Server-side Auto-Finalize (`W01`); Transactional Outbox + Retry 3x + DLQ; cô lập lỗi giữa 04 miền thực thi; Exam Panic Circuit Breaker & Retrieval-only Fallback (Top-3). |
| **Bảo mật & Tuân thủ** | TLS 1.3 đường truyền, AES-256 lưu trữ, 100% API qua RBAC; bảo vệ HLS tại biên + Watermark; tuân thủ Luật 91/2025/QH15 & NĐ 356/2025/NĐ-CP | `GW-01`, `GW-02`, `CC-01`, `CC-02`, `CC-03`, `W05` | Xác thực phiên & thu hồi tập trung; bảo vệ bất khả xâm phạm `Root Admin`; khóa 1 Active Stream & Single-Device Exam Lock; khóa AI xuyên khóa khi thi; PII Stripping + XML Delimiters; Explicit Consent, tự trích xuất/yêu cầu xóa & Dormant 24 tháng. |
| **Tương tác & Tiếp cận** | 100% OpenAPI 3.0; Import/Export CSV/JSON; chuẩn [1EdTech Open Badges 3.0](https://www.imsglobal.org/spec/ob/v3p0/cert); [W3C WCAG 2.1 Level AA](https://www.w3.org/TR/WCAG21/) cơ bản | `CH-01`, `CH-02`, `CH-04`, `M02`, `M06`, `M10` | Hợp đồng REST chuẩn hóa; chống CSV formula injection; chứng nhận số JSON-LD ký mật mã + QR; điều khiển 100% bằng bàn phím, nhãn ARIA và phụ đề `.vtt` tùy chọn. |

### 8.2. Mô hình hóa Đe dọa Logic (STRIDE Threat Model)

| Nhóm Đe dọa | Kịch bản Tấn công Logic | Biện pháp Phòng thủ ở Tầng Kiến trúc Logic |
| :--- | :--- | :--- |
| **Spoofing** | Chia sẻ tài khoản học chung nhiều máy; nhờ thi hộ trên thiết bị thứ 2 | Giới hạn tối đa 03 thiết bị đăng nhập; khóa cứng 01 Active Stream (Heartbeat 30s); Single-Device Exam Lock kèm `Device Handover Audit Log`. |
| **Tampering** | Tua video gian lận tiến độ; nộp đáp án sau `T_end`; hai GV chấm đè; tải tệp giả mạo kích thước hoặc ảnh scan rỗng | Tính `%` video từ Heartbeat 30s ở Backend + anti-seek; từ chối `interaction_timestamp > T_end`; `lock_token` 30p + OCC; xác thực kích thước thật trên `DS-04` và kiểm tra trích xuất `≥ 50` từ. |
| **Repudiation** | Sửa điểm quiz, cấp miễn trừ `Waiver`, chấm phúc khảo hoặc ghi sổ học phí không để lại dấu vết | Ghi bất biến vào `DS-01` (`AuditLog`, đồng giao dịch ACID) kèm lý do bắt buộc, người thực hiện và `correlation_id`; siết phạm vi sửa điểm quiz và ghi log mức cao cho nhánh Root Admin fallback. |
| **Information Disclosure** | Lộ đáp án đề thi; lộ danh tính học viên khi chấm/phúc khảo; tải lậu HLS; rò rỉ bài chưa mở khóa qua AI; gửi PII sang dịch vụ ngoài | Loại bỏ đáp án đúng khỏi payload đề; Blind Grading đồng nhất; Edge Signed Session Cookie + Dynamic Watermark; ký `lesson_scope_sha256` lọc cứng trên `DS-02`; PII Stripping (`ephemeral_session_hash`). |
| **Denial of Service** | Bão kết nối 500–2.500 CCU lúc mở/nộp đề; spam AI đốt ngân sách token | Rate Limiting tại `GW-02`; Pre-warming + Read Model trên `DS-03` + Client Jitter + Queue Shock Absorber + Exam Panic Mode; hạn mức 20 câu AI/ngày, `≤ 1.000` ký tự, 3 lượt ngữ cảnh, Mistake Cache. |
| **Elevation of Privilege** | GV truy cập quản trị; Admin thường xóa Root Admin hoặc tự chấm bài; Prompt Injection ép AI giải hộ đề | Khóa RBAC 100% API; cờ bất khả xâm phạm `is_root_admin = true`; chặn Admin thường chấm bài; khóa AI xuyên khóa khi đang thi; tách dữ liệu bằng XML Delimiters. |

### 8.3. Thiết kế Kịch bản Chịu lỗi (Logical Failure Scenarios)

| Kịch bản Sự cố | Cơ chế Tự phục hồi & Giảm nhẹ (Mitigation & Fallback) |
| :--- | :--- |
| **1. Kho Trạng thái Bộ nhớ Đệm (`DS-03`) tạm gián đoạn** | Phân tách 02 chế độ xử lý:<br>• **Luồng học thường (cache danh mục, rate-limit mềm):** timeout ngắn và chạy *fail-open* về `DS-01` để không làm gián đoạn trải nghiệm.<br>• **Luồng trong ca thi 500 CCU (Degraded Mode an toàn):** (a) *Đọc đề:* fallback về Read Replica của `DS-01` kết hợp cache cục bộ ngắn 30–60s trong tiến trình `M06`; (b) *Lưu nháp & nộp bài:* trình duyệt giữ 100% đáp án trên `DS-06` (`RPO ≈ 0`), tự đồng bộ bù khi `DS-03` hồi phục và gửi thẳng `FINAL_SUBMIT` vào `INT-01` → `W01` → `DS-01` không phụ thuộc `DS-03`; (c) *Chống gian lận AI & Exam Lock:* tuyệt đối **fail-closed / fallback kiểm `DS-01`**. |
| **2. Bộ Điều phối Hàng đợi (`INT-01`) tạm gián đoạn** | Sự kiện nằm bền vững trong bảng Transactional Outbox trên `DS-01` ở trạng thái chờ và tự động phát lại toàn bộ về `0` khi hàng đợi khôi phục. |
| **3. Một Miền Thực thi gặp sự cố cục bộ** | `GW-02` mở Circuit Breaker trả mã tạm gián đoạn sạch kèm `Retry-After` cho miền lỗi; các miền thực thi còn lại (ví dụ Miền Khảo thí so với Miền Nghiệp vụ Lõi) tiếp tục hoạt động bình thường, không sập dây chuyền. |
| **4. Thí sinh rớt mạng giữa chừng hoặc giây cuối ca thi** | `DS-06` giữ toàn bộ đáp án trên thiết bị; đồng bộ gia tốc 5s/lần trong 60s cuối lên `DS-03`; quá `T_end + 30s`, `W01` tự động chấm từ bản nháp mới nhất trên `DS-03` (`0%` mất bài). |
| **5. Dịch vụ LLM Ngoài (`EXT-01`) lỗi (`Timeout / 429 / 503`)** | Hard Timeout `15–20s` + Circuit Breaker → **Cached Mistake Explanation** vẫn chạy `< 50 ms`; **AI Tutor** chuyển sang **Retrieval-only Fallback** trả về ngay Top-3 đoạn học liệu/transcript liên quan nhất từ `DS-02`. |
| **6. Đỉnh tải tăng gấp 5× (2.500 CCU) hoặc Cổng Email (`EXT-02`) lỗi** | Đọc đề 100% từ `DS-03`, đẩy bài nộp vào `INT-01`, bật **Exam Panic Mode (`CC-04`)** ngắt tạm thời tác vụ phụ; Email lỗi thử lại 3 lần (Exponential Backoff) rồi đưa vào DLQ trong khi thông báo In-app vẫn hiện tức thì. |

---

## 9. Các Quyết định Kiến trúc Logic Cốt lõi (Logical ADRs)

| Mã ADR | Quyết định Kiến trúc Logic | Lý do & Phân tích Đánh đổi (Rationale & Trade-offs) |
| :--- | :--- | :--- |
| **`L-ADR-01`** | **Phân tách 04 Miền Thực thi Cô lập** (Nghiệp vụ Lõi · Khảo thí · Xử lý Nền · AI/RAG) thay vì một khối duy nhất hoặc hàng chục dịch vụ nhỏ | Cô lập hoàn toàn đỉnh tải ca thi 500 CCU và tác vụ nặng (đóng gói HLS, suy luận AI) khỏi luồng học tập thường ngày, đồng thời giữ độ phức tạp tích hợp ở mức kiểm soát được cho nhóm 5–7 người. |
| **`L-ADR-02`** | **Tách Kho Vector Tri thức (`DS-02`) khỏi Kho Giao dịch Chính (`DS-01`)** kết hợp **Chữ ký Phạm vi Bài học (`lesson_scope_sha256`)** | Tránh truy vấn vector nặng làm suy giảm hiệu năng giao dịch LMS trên `DS-01`; đánh đổi không JOIN trực tiếp hai kho dữ liệu nhưng bù lại bằng xác thực chữ ký phạm vi bài học và bắt tay vô hiệu hóa đồng bộ khi sửa/xóa tài liệu. |
| **`L-ADR-03`** | **Tách rời hoàn toàn Luồng Dữ liệu Đa phương tiện (Media Data Plane) khỏi Luồng Điều khiển (API Control Plane)** | Với băng thông `~8,0–8,5 TB/tháng` và tệp gốc tới `2 GB`, mọi luồng tải lên và phát video đi trực tiếp giữa trình duyệt với `DS-04`/`GW-01` qua chữ ký tạm thời/Cookie biên, bảo vệ 100% băng thông tầng ứng dụng. |
| **`L-ADR-04`** | **Áp dụng CQRS + Lưu nháp 2 lớp (`DS-06` & `DS-03`) + Hàng đợi Giảm chấn (`INT-01`)** cho Kỳ thi Đồng loạt 500 CCU | Loại bỏ tranh chấp khóa dòng (Row Lock) trên `DS-01` ở 500 CCU, bảo đảm `RPO ≈ 0` trên thiết bị thí sinh và `0%` mất bài nộp phút cuối; chấp nhận độ phức tạp đồng bộ hai lớp và cơ chế Auto-Finalize. |
| **`L-ADR-05`** | **Duy trì đúng 03 Vai trò RBAC + Cờ `is_root_admin = true`** và tách bạch quyền biên soạn khỏi quyền chấm bài | Giữ ma trận phân quyền tinh gọn nhưng khóa tuyệt đối nguy cơ Admin thường vô hiệu hóa nhau hoặc tự chấm bài; chỉ mở duy nhất nhánh ngoại lệ cuối cùng cho Root Admin kèm kiểm toán mức cao khi môn còn 01 GV. |
| **`L-ADR-06`** | **Thiết kế Bộ Chuyển đổi AI Độc lập Nhà cung cấp (Provider-Agnostic) + Suy giảm Chức năng Có kiểm soát** | Cho phép hoán đổi mô hình sinh/nhúng mà không sửa nghiệp vụ lõi; đảm bảo việc học không gián đoạn khi dịch vụ AI ngoài gặp sự cố (Retrieval-only Fallback + Mistake Cache) và bảo vệ tuyệt đối ca thi bằng Exam Panic Mode. |
| **`L-ADR-07`** | **Đóng gói 05 Nghiệp vụ Vận hành Trung tâm (`M11`) vào Kiến trúc Lõi, giữ Out-of-Scope Cổng Thanh toán Trực tuyến** | Đáp ứng đầy đủ thực tế vận hành của trung tâm đào tạo Single-Tenant (sổ cái thu tay bất biến, buổi học/điểm danh tùy chọn, waitlist FIFO, tiên quyết BFS, bulk enroll & waiver) mà không gánh rủi ro tuân thủ tài chính thẻ/ngân hàng. |
| **`L-ADR-08`** | **Tách Mặt phẳng Biên soạn (`M02`) khỏi Mặt phẳng Thực thi/Chấm bài (`M06`/`M07`) & Liên thông Thi qua `DS-03` (Fail-Closed)** | Bảo toàn nguyên tắc Single-Writer giữa quản trị ngân hàng đề/Rubric với thực thi ca thi đỉnh tải; liên thông khóa AI xuyên khóa & Single-Device Exam Lock qua `active_exam:{user_id}` trên `DS-03` (`< 2 ms`) và bắt buộc fail-closed/fallback `DS-01` khi `DS-03` gián đoạn để triệt tiêu gian lận. |

---

## 10. Ma trận Truy vết Yêu cầu — Kiến trúc Logic (Traceability Matrix)

| Nhóm Yêu cầu BRD v1.4 | Module Logic Chính | Tiến trình Nền / Xuyên suốt | Kho Dữ liệu Logic | Kênh & Hệ thống Ngoài |
| :--- | :--- | :--- | :--- | :--- |
| **`FR-01`** Khóa học, LO tùy chọn, Ngân hàng đề, Publish 2 lớp & HLS 360p/720p | `M02`, `M03` | `W02`, `W03` (`AIZone`), `INT-01`, `CC-01` | `DS-01`, `DS-02`, `DS-04` | `CH-01`, `CH-03`, `GW-01`, `EXT-01` |
| **`FR-02`** Xác thực, Root Admin, 2 chế độ mã, Thời hạn kết hợp & Archived | `M01`, `M04` | `W04`, `W05`, `INT-01`, `CC-01`, `CC-05` | `DS-01`, `DS-03`, `DS-05` | `CH-01`, `CH-03`, `EXT-02`, `EXT-03` |
| **`FR-03`** HLS, 3 thiết bị, 1 Active Stream, Sequential AND & Fast-track | `M01`, `M03`, `M05` | `CC-02`, `CC-06` | `DS-01`, `DS-03`, `DS-04`, `DS-05` | `CH-01`, `CH-02`, `GW-01` |
| **`FR-04`** 4 loại Quiz, Remediation 24h & Kỳ thi Đồng loạt 500 CCU | `M02` (cấu hình), `M06` (thực thi) | `W01`, `W05`, `INT-01`, `CC-02`, `CC-04` | `DS-06`, `DS-03`, `DS-01` | `CH-01`, `CH-02`, `GW-02`, `ACT-05` |
| **`FR-05`** Tự luận (≥ 50 từ), Blind Grading, Rubric, Claim 30p & Phúc khảo | `M02` (Rubric), `M07` | `W04`, `CC-01`, `CC-05` | `DS-01`, `DS-04`, `DS-05` | `CH-01`, `CH-03`, `EXT-02` |
| **`FR-06`** Q&A Mốc giây, `Announcement`, `Flag Issue` & Email DLQ | `M09` | `W04`, `INT-01`, `CC-06` | `DS-01`, `DS-05` | `CH-01`, `EXT-02` |
| **`FR-07`** Open Badges 3.0, CSAT/NPS, Analytics & Tuân thủ Luật 91/2025 | `M10` | `W05`, `CC-05`, `CC-06` | `DS-01`, `DS-02`, `DS-04`, `DS-05` | `CH-01`, `CH-04`, `EXT-04` |
| **`FR-08`** AI Socratic RAG, Timestamp `±90s`, Mistake Cache & Eval P5 | `M08` | `W03` (`AIZone`), `CC-02`, `CC-03`, `CC-04`, `CC-06`, `INT-02` | `DS-02`, `DS-03`, `DS-05` | `CH-01`, `EXT-01` |
| **`FR-09`** 05 tính năng Vận hành Trung tâm (`Center Operations`) | `M11` | `W04`, `W05`, `CC-01`, `CC-05` | `DS-01`, `DS-05` | `CH-01`, `CH-03`, `EXT-03` |
