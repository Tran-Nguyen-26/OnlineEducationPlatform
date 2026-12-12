# Chạy và kiểm thử AI Tutor

Hướng dẫn này dùng cho stack Docker Compose trên Windows. [README](README.md) mô tả dịch vụ; [báo cáo kiểm thử](docs/verification.md) ghi kết quả mới nhất và những luồng còn thiếu.

## Khởi động stack local

Yêu cầu Docker Desktop và các file cấu hình local đã có: `backend/.env` và `ai-tutor/.env.local`. Giữ API key và service secret ngoài Git. Trong PowerShell:

```powershell
Set-Location backend
$env:OEP_DEV_DB_NAME='oep_ai_tutor_flow_1212'
docker compose --profile ai-tutor up -d --build
docker compose --profile ai-tutor ps
```

Tên database trên là bản thử riêng đã tạo ngày 12/12/2026 ở máy này. Database demo cũ có checksum Flyway V9 khác mã hiện tại, nên không khởi động được core LMS với phiên bản này. Khi mở PowerShell mới, đặt lại `OEP_DEV_DB_NAME` trước mọi lệnh Compose; không sửa checksum hoặc xóa database cũ để vượt lỗi. Ở máy khác, tạo database LMS mới và đặt tên tương ứng.

Chờ `postgres`, `ai-postgres`, `core-lms-service`, `ai-tutor-api`, `rabbitmq` và `frontend` healthy. Xem lỗi bằng `docker compose logs --tail=100 core-lms-service ai-tutor-api ai-index-worker`. Giao diện ở <http://127.0.0.1:5173/>; Gateway ở <http://127.0.0.1:8080/>. M7 `/readyz` ở <http://127.0.0.1:8000/readyz> chỉ trả 200 khi cấu hình và vector store sẵn sàng.

## Kiểm tra thủ công

1. Đăng nhập một Student có `ACTIVE` enrollment trong khóa `PUBLISHED`, mở bài học rồi chọn **AI Tutor**. Chờ trạng thái `READY`.
2. Hỏi một thông tin có trong tài liệu. Câu trả lời phải có trích dẫn mở được bằng quyền của Student. SSE hiển thị chữ tạm thời trước `final`, rồi mới hiển thị câu trả lời đã xác nhận.
3. Thử câu ngoài tài liệu, gửi lại cùng idempotency key, gửi lại key đó với nội dung khác, và hỏi khi quiz không phải `MINI_QUIZ` đang diễn ra. Đối chiếu lần lượt trạng thái từ chối/giải thích, replay cùng message ID, 409 và khóa truy cập.
4. Trong Admin, cập nhật hoặc xóa nguồn ở tab **Nội dung**. Đợi index chuyển phiên bản; câu trả lời mới không được dẫn nguồn cũ.

Demo Student `hs01@oep.demo` / `Demo@12345` chỉ phù hợp khi còn quota. Quota đã dùng không được hoàn lại khi xóa hội thoại; một tài khoản demo đã hỏi đủ lượt sẽ nhận 429. Dùng một Student thử nghiệm mới cho ma trận nhiều câu. Kết quả public hiện tại gồm JSON/SSE replay, trích dẫn, 20/20 lượt chat đồng thời và ranh giới quota; xem [báo cáo](docs/verification.md) để biết giới hạn của từng mẫu.

## Chạy kiểm thử tự động

Từ `ai-tutor/`:

```powershell
uv sync --locked
uv run python -m pytest -q
python scripts/check_docs_links.py
```

Để chạy cả bài tích hợp, đặt `AI_TUTOR_TEST_DATABASE_URL` tới một database pgvector **mới, riêng biệt và có thể xóa**, cùng `AI_TUTOR_TEST_RABBITMQ_URL` tới broker thử nghiệm. Broker Compose local dùng `amqp://oep:oep@127.0.0.1:5673/%2F`. Không trỏ bài migration vào database M7 đang phục vụ chat. Nếu thiếu hai biến, các bài tương ứng sẽ bị skip.

Từ `backend/`, chạy core LMS với Java timezone UTC để Testcontainers PostgreSQL dùng timezone hợp lệ:

```powershell
$env:JAVA_TOOL_OPTIONS='-Duser.timezone=UTC'
mvn -q -pl core-lms-service -am test
```

Frontend từ `frontend/`: `npm run build` và `npm test`. Kết quả mới nhất, bao gồm các ca chưa được kiểm thử trực tiếp trên trình duyệt, nằm trong [báo cáo kiểm thử](docs/verification.md).
