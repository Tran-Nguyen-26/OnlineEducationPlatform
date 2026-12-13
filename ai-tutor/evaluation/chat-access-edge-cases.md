# Kiểm thử các ca biên của luồng hỏi đáp AI Tutor — 13/12/2026

## Phạm vi và môi trường

Kiểm thử sau khi fast-forward `origin/dev-2` đến `9356d5a`, dựng lại Gateway, core LMS, assessment, RabbitMQ và M7 trên PostgreSQL thử nghiệm riêng. Cấu hình vector được chọn là **pgvector exact**; hai khóa Python và tiếng Anh có 8/8 nguồn `READY`. Các lệnh HTTP bên dưới đi qua Gateway `:8080`, với tài khoản demo và provider đang cấu hình. Không sử dụng dữ liệu production.

## Ca đã chạy qua Gateway

| Tình huống | Kết quả quan sát | Kết luận |
| --- | --- | --- |
| Học viên không ghi danh khóa B truy cập status, quota, danh sách/tạo hội thoại | Đều HTTP 403 | Đạt |
| Học viên khác đọc hội thoại/tin nhắn của chủ sở hữu; đổi `courseId` khi đọc hoặc gửi | Đều HTTP 404 | Đạt |
| Admin thử tạo hội thoại Student | HTTP 403 | Đạt |
| Học viên ghi danh cả A và B hỏi kiến thức B trong A, rồi hỏi A trong B | Cả hai HTTP 201, `ABSTAINED`, 0 citation | Đạt trên hai câu hỏi demo; chưa phải chứng minh cho mọi prompt |
| Hỏi nội dung bài học tuần tự chưa mở, không gửi `lessonId` | HTTP 201, `ABSTAINED`, 0 citation | Đạt |
| Gửi `lessonId` của bài chưa mở | HTTP 403 | Đạt |
| Gửi `lessonId` của bài đã mở | HTTP 201 | Đạt |
| Nguồn TEXT mới được Admin thêm vào bài đã mở | Chuyển `READY`; hỏi nội dung mới nhận `ANSWERED` với citation trỏ đúng `content_id` mới | Đạt |
| Admin sửa nguồn trên; hỏi lại giá trị chỉ có ở bản cũ | HTTP 201, `ABSTAINED`, 0 citation sau khi bản mới `READY` | Đạt cho truy vấn cũ; chưa đo mọi cách diễn đạt |
| Admin xóa nguồn tạm | HTTP 204; số nguồn `READY` của khóa trở về trước khi thêm | Đạt |
| Khóa học chuyển `ARCHIVED` khi học viên còn ghi danh | Admin HTTP 200; Student status HTTP 403 | Đạt; trạng thái demo đã được phục hồi ở database thử nghiệm |
| Enrollment chuyển `COMPLETED` | Student status HTTP 403 | Đạt; enrollment đã phục hồi `ACTIVE` |
| Khóa học hết thời gian (`end_at` trong quá khứ) | Student status HTTP 409 | Đạt; thời gian đã phục hồi |
| Một `POST_TEST` ở khóa tiếng Anh đang chạy và chưa hết hạn; gọi AI Tutor ở khóa Python | HTTP 409, mã `QUIZ_LOCKED` | Đạt; attempt đã phục hồi `SUBMITTED` |
| Cùng attempt thử dưới loại `MINI_QUIZ` | AI Tutor status HTTP 200 | Đạt; loại quiz đã phục hồi `POST_TEST` |
| Gửi lại cùng idempotency key khi chạm quota; gửi câu mới | Cùng key HTTP 201, cùng assistant ID, không tăng quota; key mới HTTP 429 | Đạt; quota Admin đã phục hồi 20/ngày |
| Dùng cùng key cho nội dung khác, payload lạ hoặc key sai định dạng | Lần lượt HTTP 409, 400, 400 | Đạt |
| SSE và xóa hội thoại | Có sự kiện `final`; xóa HTTP 204, đọc lại HTTP 404 | Đạt |

Script [public_chat_access_smoke.py](scripts/public_chat_access_smoke.py) đạt **32/32** kiểm tra. [public_chat_edge_matrix.py](scripts/public_chat_edge_matrix.py) tạo/sửa/xóa nguồn tạm và kiểm tra bài học bị khóa; 13 ca đó đạt trong cùng lượt chạy với ba ca lưu trữ khóa học. [public_chat_quota_smoke.py](scripts/public_chat_quota_smoke.py) đạt **7/7** kiểm tra và phục hồi mức quota. Để chạy lại, đặt `OEP_E2E_MULTI_PASSWORD`, `OEP_E2E_PYTHON_ONLY_PASSWORD` và (cho hai script Admin) `OEP_E2E_ADMIN_PASSWORD` trong môi trường; có thể đổi email bằng các biến `OEP_E2E_*_EMAIL`. Các phép đổi trạng thái enrollment, thời gian khóa, attempt thi và lưu trữ khóa được thực hiện chỉ trên database demo riêng, gọi Gateway để quan sát kết quả rồi phục hồi trạng thái.

## Bộ tự động và giới hạn kết luận

- Toàn bộ M7 sau pull: **980/980** test đạt với PostgreSQL pgvector và RabbitMQ thử nghiệm. Gồm tìm kiếm đúng course/lesson/space/revision, tombstone của nguồn bị xóa, thay phiên bản nguồn, citation, quota, idempotency, SSE và lỗi provider.
- Các unit test Java về policy, controller, proxy, cập nhật/xóa/thay file nguồn và reconciliation: **39/39** đạt. Ba integration test `Wave4AiTutorMistakeTest` đạt **3/3** khi chạy với `JAVA_TOOL_OPTIONS=-Duser.timezone=UTC`; chúng kiểm tra thêm exam lock xuyên khóa, quota, SSE và mistake review. Lượt đầu không đặt UTC bị lỗi khởi tạo PostgreSQL Testcontainers vì timezone `Asia/Saigon`, không phải assertion sản phẩm.
- Phép đo adapter Pinecone thật trước đó chỉ kiểm tra retrieval và cách ly scope; **chưa chạy Gateway → M7 → Pinecone** với nguồn sửa/xóa, quyền học viên và lỗi provider. Kết quả public ở bảng này chứng minh cấu hình pgvector được chọn, không xác nhận một lần chuyển Pinecone.
- Chưa có 100 câu trả lời public được người hiểu môn học rà độc lập, và chưa đo tải dài hạn nhiều học viên. Hai câu hỏi chéo khóa qua provider demo không chứng minh mô hình sẽ luôn từ chối mọi cách diễn đạt; hàng rào chính còn được kiểm thử ở policy, truy xuất scoped và kiểm tra lại citation.

Sau khi chạy, số hội thoại chưa xóa trong database M7 thử nghiệm là **0**, số nguồn `READY` còn **8**, quota Admin **20/ngày**, enrollment đã thử **ACTIVE**, quiz attempt **SUBMITTED**, khóa thử **PUBLISHED**.
