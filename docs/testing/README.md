# Hướng dẫn Thực thi Kiểm thử & Xuất Báo cáo Code Coverage — OEP (`dev-2` Waves 1–5)

Tài liệu này cung cấp đầy đủ các câu lệnh chuẩn để chạy **Unit Test, Integration Test, Automation E2E Test (Playwright)** và **xuất báo cáo Code Coverage tự động** cho toàn bộ 4 thành phần kỹ thuật của dự án (`backend`, `ai-tutor`, `frontend` Unit và `frontend` E2E).

---

## 1. Cấu trúc Thư mục Tài liệu QA (`docs/testing/`)

- [test-plan.md](./test-plan.md) — Kế hoạch kiểm thử tổng thể (Master Test Plan) cho kiến trúc Waves 1–5.
- [Test_Case_Specification.xlsx](./Test_Case_Specification.xlsx) — Đặc tả chi tiết 72 Test Cases (kèm sheet `Summary` thống kê tự động và dropdown trạng thái).
- [bug-report.md](./bug-report.md) — Nhật ký đối chiếu 13 bug cũ và 15 bug thực tế phát hiện trên nhánh `dev-2`.
- [test-summary-report.md](./test-summary-report.md) — Báo cáo tổng kết kiểm thử, bảng Code Coverage và đánh giá nghiệm thu Release.
- [evidence/](./evidence/) — Kho bằng chứng thực tế gồm ảnh chụp màn hình (`screenshots/*.png`), video quay màn hình (`videos/*.webm`) và log tái hiện lỗi (`*.log`).

---

## 2. Backend Java Microservices (`JUnit 5` + `JaCoCo 0.8.12`)

Bao gồm 5 module Maven: `core-model`, `api-gateway`, `core-lms-service`, `assessment-service`, `worker-service` (yêu cầu **JDK 21** và **Maven 3.9+**).

### Chạy toàn bộ Unit & Integration Test kèm sinh báo cáo JaCoCo Coverage
```powershell
cd backend

# Chạy toàn bộ test suite trên cả 5 module và xuất báo cáo JaCoCo
# (Trên Windows có cài ffmpeg, dùng -Dtest=!VideoTranscoderTest nếu muốn bỏ qua lỗi BUG-012 chưa vá trong source chính)
mvn -B verify "-Dtest=!VideoTranscoderTest"
```

*(Nếu muốn chạy luôn `VideoTranscoderTest` để xem lỗi thực tế `BUG-012` mà vẫn xuất đủ báo cáo JaCoCo cho mọi module):*
```powershell
mvn -B verify "-Dmaven.test.failure.ignore=true"
```

### Vị trí Báo cáo JaCoCo Coverage sinh ra
- `backend/core-lms-service/target/site/jacoco/index.html` (và `jacoco.xml`) — Tầng `service`: **70.45%**
- `backend/assessment-service/target/site/jacoco/index.html` (và `jacoco.xml`) — Tầng `service`: **88.53%**
- `backend/worker-service/target/site/jacoco/index.html` (và `jacoco.xml`) — Tầng nghiệp vụ worker: **86.83%**
- `backend/api-gateway/target/site/jacoco/index.html` (và `jacoco.xml`) — Tầng `gateway/config`: **89.07%**
- `backend/core-model/target/site/jacoco/index.html` (và `jacoco.xml`) — Tầng logic dùng chung (`FinalGrade`, `web`, `datasource`, `exception`): **100.00%**

---

## 3. AI Tutor Service — Python RAG M7 (`pytest` + `pytest-cov`)

Yêu cầu **Python 3.11+** (hoặc `uv`).

### Thiết lập môi trường ảo & chạy toàn bộ Test Suite kèm Coverage
```powershell
cd ai-tutor
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install fastapi uvicorn httpx "psycopg[binary]" pgvector pika pyjwt pypdf pytest pytest-cov

$env:PYTHONPATH = "$PWD\src"
.\.venv\Scripts\python.exe -m pytest --cov=oep_ai_tutor --cov-report=term-missing --cov-report=html:htmlcov --cov-report=json:coverage.json -q
```
*(Nếu dùng `uv` trên Linux/CI: `uv sync --locked --all-groups && uv run pytest --cov=oep_ai_tutor --cov-report=term-missing`)*

### Vị trí Báo cáo Coverage sinh ra
- Terminal bảng chi tiết theo từng tệp (`Stmts / Miss / Cover / Missing`) — Tầng runtime `oep_ai_tutor`: **87.09%** (`65.74%` tính cả thư mục benchmark CLI `evaluation/*`).
- Báo cáo HTML: `ai-tutor/htmlcov/index.html` và JSON: `ai-tutor/coverage.json`.

---

## 4. Frontend Unit & Component Tests (`Vitest 3.1.1` + `@vitest/coverage-v8`)

Yêu cầu **Node.js 22+ / 24+**. Trên Windows PowerShell có bật ExecutionPolicy, sử dụng `npm.cmd` / `npx.cmd`.

### Cài đặt dependencies, kiểm tra kiểu TypeScript / ESLint & xuất báo cáo V8 Coverage
```powershell
cd frontend
npm.cmd install

# Kiểm tra TypeScript và ESLint
npm.cmd run typecheck
npm.cmd run lint

# Chạy toàn bộ 10 bộ Unit & Component Test (66 tests) kèm báo cáo V8 Code Coverage
npm.cmd run test:coverage
```

### Vị trí Báo cáo Coverage sinh ra
- Báo cáo HTML trực quan: `frontend/coverage/index.html` (và `frontend/coverage/coverage-summary.json`) — Tầng nghiệp vụ `src/lib` + `src/auth`: **82.60%** (`src/auth`: `100%`, `src/lib`: `81.29%`).

---

## 5. Bộ Kiểm thử Tự động Hóa Đầu-Cuối — E2E (`Playwright 1.64.1`)

Bộ 4 tệp kịch bản E2E (`12` kịch bản bao phủ Guest, Student, Instructor, Root Admin + tái hiện trực quan các lỗi UI) nằm tại `frontend/e2e/`:
- `frontend/e2e/auth-and-certificates.spec.ts` — Đăng ký + PDPD Consent + OTP 6 số, xác thực chứng chỉ RS256 Open Badges 3.0 & kiểm chứng lỗi rò rỉ cache PII chéo (`BUG-004`, `BUG-014`).
- `frontend/e2e/student-waves-journey.spec.ts` — Nhập mã mời `OEP2026` vào học tuần tự, làm & nộp bài Quiz chấm điểm 10/10, chat Socratic với AI Tutor RAG kèm trích dẫn & tái hiện lỗi `ARCHIVED_STATIC` / `COMPLETED` (`BUG-009`).
- `frontend/e2e/instructor-grading-journey.spec.ts` — Chấm tự luận ẩn danh, xử lý phúc khảo độc lập (`>15%` delta), báo lỗi nội dung/Rubric & tái hiện lỗi vượt trần `maxPoints` (`BUG-014`).
- `frontend/e2e/admin-governance-ops.spec.ts` — Root Admin cấp tài khoản mật khẩu tạm, tạm ngưng người dùng và vận hành `Exam Panic Mode`.

### Lệnh cài trình duyệt Chromium & chạy bộ Playwright E2E
```powershell
cd frontend
npx.cmd playwright install chromium

# Chạy toàn bộ 12 kịch bản E2E ở chế độ headless (tự động bật máy chủ Vite tại http://127.0.0.1:5173)
npm.cmd run test:e2e

# Hoặc mở giao diện trực quan Playwright UI Mode để theo dõi từng bước
npx.cmd playwright test --ui
```

### Vị trí Lưu Bằng chứng Tự động sau khi chạy E2E
- Ảnh chụp màn hình chọn lọc (`.png`): `docs/testing/evidence/screenshots/`
- Video quay màn hình tái hiện lỗi (`.webm`): `docs/testing/evidence/videos/`
- Raw traces / videos theo từng test của Playwright: `docs/testing/evidence/playwright-artifacts/`
- Báo cáo HTML của Playwright: `frontend/playwright-report/index.html` (`npx.cmd playwright show-report`)
