# Review nhãn chuẩn cho PoC AI Tutor

Nguồn: PDF **#12 - RAG là gì? Xây dựng Chatbot hỏi đáp PDF đầu tiên**, 31 trang,
trong khóa học demo hiện tại. Mỗi dòng dưới đây là một câu hỏi và các ý mà câu
trả lời cần có. `Trang` là trang PDF được dùng để chấm truy xuất, không phải số
trang được in trong nội dung. Chủ dự án đã xác nhận 10 nhãn câu hỏi, ý trả lời
và số trang ngày 22/11/2026.

| Mã | Câu hỏi | Ý trả lời mong đợi | Trang |
| --- | --- | --- | ---: |
| rag-01 | RAG là viết tắt của cụm từ nào và bổ sung điều gì cho mô hình sinh? | Retrieval-Augmented Generation; tri thức được truy xuất từ nguồn ngoài | 5 |
| rag-02 | Vì sao có thể cập nhật tri thức RAG mà không huấn luyện lại mô hình? | Kho dữ liệu ngoài mô hình được cập nhật; nội dung được truy xuất lúc hỏi | 6 |
| rag-03 | PyPDFLoader và RecursiveCharacterTextSplitter có vai trò gì? | Đọc văn bản PDF; phân đoạn tài liệu | 7 |
| rag-04 | Kiến trúc RAG trong tài liệu gồm hai giai đoạn nào? | Lập chỉ mục PDF; khi hỏi thì truy xuất đoạn liên quan và đưa cho LLM | 8 |
| rag-05 | `ingest.py`, `rag.py`, `app.py` làm gì? | Tạo chỉ mục; truy xuất và trả lời; giao diện Streamlit | 9 |
| rag-06 | Vì sao cần chuẩn hóa văn bản trích xuất trước khi chia chunk? | Xử lý header/footer lặp, xuống dòng và khoảng trắng lỗi để cải thiện tìm kiếm | 14 |
| rag-07 | Ví dụ Điều 29 minh họa sửa lỗi khoảng trắng ra sao? | Ghép lại những từ tiếng Việt bị tách ký tự trong câu về thửa đất liền kề | 16 |
| rag-08 | Khi nào tích vô hướng bằng độ tương đồng cosine? | Khi hai vector đã được chuẩn hóa về độ dài 1 | 18; cũng chấp nhận trang 5 của PDF #14 hoặc trang 6 của PDF #15 |
| rag-09 | `TOP_K=3` nghĩa là gì? | Lấy ba chunk liên quan nhất cho mỗi câu hỏi | 20 |
| rag-10 | Ví dụ kiểm tra truy xuất tìm ra trang nào và cho thấy hạn chế gì? | Top 3 ở trang 8, 21, 14; không có trang chứa danh sách đầy đủ nghĩa vụ chung | 22 |

Các nhãn trong `poc_cases.jsonl` đã được đánh dấu `reviewed: true`. Bộ 80 câu
và các ngưỡng N1 vẫn là công việc tiếp theo.

## Kết quả PoC trên bộ nhãn đã duyệt

Ngày 22/11/2026, 10/10 lời gọi chat qua gateway trả HTTP 201 khi cách nhau
65 giây. Recall@5 trên nhãn đã duyệt là 8/10; MRR@5 là 0,72. Có 8/10 câu trả
lời dẫn ít nhất một trang được gắn nhãn phù hợp. Số này **không** tự động xác
nhận câu trả lời đúng hoặc mọi mệnh đề đều có căn cứ.

| Mã | Trang đúng trong top 5? | Citation trùng nhãn? | Điều cần xem kỹ |
| --- | --- | --- | --- |
| rag-01, 02, 04–07 | Có | Có | Kiểm tra nội dung trả lời so với ý mong đợi |
| rag-03 | Không | Không | Truy xuất trang tài liệu tham khảo 31 và PDF Chunking thay vì trang 7; câu trả lời có thêm chi tiết chưa được nguồn dẫn hỗ trợ rõ |
| rag-08 | Có | Có sau khi ghi nhận hai PDF khác cùng giải thích đúng điều kiện vector đơn vị | Xác nhận chấp nhận cả ba trang nêu ở bảng trên |
| rag-09 | Có, hạng 5 | Có | Kiểm tra khả năng giữ được trang 20 khi thay top-k |
| rag-10 | Không | Không | Trả lời nhầm kết quả của PDF Chunking; không nêu ba trang 8, 21, 14 của ví dụ trong PDF #12 |

Chi tiết từng câu và citation nằm trong file cục bộ
`evaluation/runs/poc-chat-rescored.json` (được Git bỏ qua vì chứa nội dung khóa học).
