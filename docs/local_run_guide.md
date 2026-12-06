# Hướng dẫn chạy Local OEP (Bash) & Tài khoản Demo

> Tài liệu tổng hợp cho Linux/Bash, tương thích Wave 1 (`V8`, Email OTP/Mailpit, Root Admin, Exam Lock, Watermark/VTT).

---

## 1. Khởi động hạ tầng Docker

```bash
cd /home/nhnam200512/Desktop/MyProject/OnlineEducationPlatform/backend

# Chỉ chạy hạ tầng lõi (PostgreSQL primary + replica, Redis, RabbitMQ, MinIO)
docker compose up -d

# HOẶC bật kèm Mailpit (:8025) để hứng email OTP / Dormant local:
docker compose --profile mail up -d

# HOẶC bật đầy đủ hạ tầng + Mailpit + AI Tutor pgvector (:5435):
docker compose --profile mail --profile ai-tutor up -d
```

> **Nếu cần reset sạch DB/volume cũ** (ví dụ cần migrate lại từ đầu hoặc lỗi replication):
> ```bash
> cd /home/nhnam200512/Desktop/MyProject/OnlineEducationPlatform/backend
> docker compose down -v
> docker compose --profile mail up -d
> # Chờ ~5s cho Postgres primary & replica khởi tạo xong
> ```

---

## 2. Build module dùng chung (`core-model`)

Chạy một lần sau khi kéo code hoặc sửa `core-model`:

```bash
cd /home/nhnam200512/Desktop/MyProject/OnlineEducationPlatform/backend
mvn -q -DskipTests install
```

---

## 3. Chạy 4 Backend Service (mở 4 terminal riêng)

### Terminal 1 — `core-lms-service` (`:8081`, phải chạy ĐẦU TIÊN)

Tự động chạy Flyway (`V1–V8`), seed Root Admin (`AdminSeeder`), seed dữ liệu demo (`DemoDataSeeder` khi có profile `demo`), và in OTP ra console (`dev-otp-log-enabled=true` trong profile `dev`).

```bash
cd /home/nhnam200512/Desktop/MyProject/OnlineEducationPlatform/backend
SPRING_PROFILES_ACTIVE=dev,demo mvn -pl core-lms-service spring-boot:run
```

> *Nếu muốn chạy không seed dữ liệu demo:* bỏ `,demo` (`mvn -pl core-lms-service spring-boot:run`).
> *Nếu muốn bật kết nối sang AI Tutor local:* nạp env từ `ai-tutor/.env.local` và truyền thêm:
> ```bash
> set -a && source ../ai-tutor/.env.local && set +a
> AI_TUTOR_ENABLED=true AI_TUTOR_BASE_URL=http://127.0.0.1:8000 \
>   SPRING_PROFILES_ACTIVE=dev,demo mvn -pl core-lms-service spring-boot:run
> ```

### Terminal 2 — `assessment-service` (`:8082`)

```bash
cd /home/nhnam200512/Desktop/MyProject/OnlineEducationPlatform/backend
mvn -pl assessment-service spring-boot:run
```

### Terminal 3 — `worker-service` (`:8083`)

```bash
cd /home/nhnam200512/Desktop/MyProject/OnlineEducationPlatform/backend
# Chạy mặc định (chỉ in-app notification & FFmpeg HLS; bỏ qua gửi SMTP)
mvn -pl worker-service spring-boot:run

# HOẶC bật gửi email thật qua Mailpit (nếu đã bật --profile mail):
MAIL_ENABLED=true MAIL_HOST=localhost MAIL_PORT=1025 \
  mvn -pl worker-service spring-boot:run
```

### Terminal 4 — `api-gateway` (`:8080`)

```bash
cd /home/nhnam200512/Desktop/MyProject/OnlineEducationPlatform/backend
mvn -pl api-gateway spring-boot:run
```

---

## 4. Chạy Frontend (`:5173`) — Terminal 5

```bash
cd /home/nhnam200512/Desktop/MyProject/OnlineEducationPlatform/frontend
npm install   # chỉ cần lần đầu hoặc khi đổi dependencies
npm run dev
```

---

## 5. (Tùy chọn) Chạy AI Tutor M7 — Terminal 6, 7, 8

Chỉ cần khi test tính năng AI Tutor (yêu cầu đã chạy `--profile ai-tutor` và điền key vào `ai-tutor/.env.local`):

```bash
cd /home/nhnam200512/Desktop/MyProject/OnlineEducationPlatform/ai-tutor
set -a && source .env.local && set +a

# Chạy migration pgvector (1 lần hoặc khi có migration mới)
uv run --locked python -m oep_ai_tutor.migrate

# Terminal 6 — API server (:8000)
uv run --locked uvicorn oep_ai_tutor.app:create_app --factory --host 127.0.0.1 --port 8000

# Terminal 7 — RabbitMQ index event consumer (trong terminal đã source .env.local)
uv run --locked python -m oep_ai_tutor.index_consumer

# Terminal 8 — Indexing worker (trong terminal đã source .env.local)
uv run --locked python -m oep_ai_tutor.index_worker
```

---

## 6. URL truy cập nhanh

| Thành phần | URL | Ghi chú |
|---|---|---|
| **Frontend (SPA)** | `http://localhost:5173` | Giao diện chính cho HV / GV / Admin |
| **API Gateway** | `http://localhost:8080` | Cổng API tổng (`/api/...`) |
| **Core LMS Swagger** | `http://localhost:8081/swagger-ui.html` | Dev-only |
| **Assessment Swagger** | `http://localhost:8082/swagger-ui.html` | Dev-only |
| **Mailpit Web UI** | `http://localhost:8025` | Xem email OTP / Dormant (khi bật `--profile mail`) |
| **RabbitMQ UI** | `http://localhost:15673` | User/Pass: `oep` / `oep` |
| **MinIO Console** | `http://localhost:9001` | User/Pass: `oep` / `oep_secret` |

---

## 7. Tài khoản Demo

> Sinh tự động bởi `AdminSeeder` (luôn chạy khi bảng `users` chưa có `ADMIN`) và `DemoDataSeeder` (khi bật `SPRING_PROFILES_ACTIVE=dev,demo`).

### Admin & Giáo viên

| Vai trò | Email | Mật khẩu mặc định | Ghi chú |
|---|---|---|---|
| **Root Admin** (`is_root_admin=true`) | `admin@oep.local` | `Admin@12345` | Bắt buộc đổi mật khẩu ở lần đăng nhập đầu (`mustChangePassword=true`) |
| **Giáo viên 1** | `gv.lan@oep.demo` | `Demo@12345` | Nguyễn Thị Lan — dạy *Tiếng Anh giao tiếp cơ bản*, *Kỹ năng thuyết trình* |
| **Giáo viên 2** | `gv.minh@oep.demo` | `Demo@12345` | Trần Quang Minh — dạy *Lập trình Python nhập môn* |

### Học viên (`Demo@12345` cho tất cả)

| Email | Họ tên | Khóa học đã ghi danh sẵn |
|---|---|---|
| `hs01@oep.demo` | Lê Hoàng An | Tiếng Anh, Python |
| `hs02@oep.demo` | Phạm Thu Hà | Tiếng Anh, Python, Kỹ năng thuyết trình |
| `hs03@oep.demo` | Võ Minh Khôi | Tiếng Anh, Kỹ năng thuyết trình |
| `hs04@oep.demo` | Đặng Ngọc Mai | Python |
| `hs05@oep.demo` | Bùi Tuấn Kiệt | Tiếng Anh, Python |
| `hs06@oep.demo` | Hoàng Gia Linh | Tiếng Anh, Kỹ năng thuyết trình |
| `hs07@oep.demo` | Ngô Đức Long | Python, Kỹ năng thuyết trình |
| `hs08@oep.demo` | Đỗ Phương Thảo | Tiếng Anh |

### Mã mời khóa học demo (`CourseInviteCode`)

| Mã mời | Khóa học |
|---|---|
| `DEMO-ENGLISH` | Tiếng Anh giao tiếp cơ bản (`FREE_NAVIGATION`) |
| `DEMO-PYTHON` | Lập trình Python nhập môn (`SEQUENTIAL`, học phí `500,000`) |
| `DEMO-PRESENT` | Kỹ năng thuyết trình (`FREE_NAVIGATION`) |

> **Lưu ý Wave 1 khi test tự đăng ký:** Học viên tự đăng ký qua `/register` sẽ ở trạng thái `PENDING_VERIFICATION`; mã OTP 6 số + URL xác thực được in thẳng trong console log của `core-lms-service` (vì `dev-otp-log-enabled=true`) **và** gửi qua Mailpit tại `http://localhost:8025` (nếu chạy `worker-service` kèm `MAIL_ENABLED=true MAIL_HOST=localhost MAIL_PORT=1025`).
