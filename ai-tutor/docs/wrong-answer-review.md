# Ôn tập sau câu quiz sai

**Ngày:** 06/12/2026 · **Trạng thái 07/12/2026:** luồng giải thích, câu hỏi mở, cache và quyền cache-only đã triển khai và được smoke trên local. Chưa có lời giải Admin nhập sẵn; p95 cache hit public 329,74 ms, cao hơn mục tiêu 50 ms. Xem [kế hoạch M7](../IMPLEMENTATION_PLAN.md).

## Tính năng để làm gì?

Sau khi nộp quiz, học viên biết mình chọn sai nhưng thường chưa biết hổng ở bước suy luận nào. Với mỗi câu sai được phép xem, AI Tutor đưa một giải thích ngắn về lựa chọn đã chọn và một câu hỏi mở, ví dụ “Khái niệm trong tài liệu phân biệt hai trường hợp này bằng tiêu chí nào?”. Học viên tự trả lời hoặc mở đúng đoạn tài liệu để ôn. Đây là ôn tập tự nguyện; không tạo quiz mới, không chấm điểm, không đổi điểm hay lượt thi.

**Ví dụ:** Học viên chọn “Qdrant point chỉ chứa vector”, trong khi tài liệu nêu point gồm ID, vector và payload. Thẻ ôn tập có thể hỏi: “Trong cấu trúc point, payload khác vector ở vai trò nào? Hãy chỉ ra ví dụ từ tài liệu.” Lời giải thích và câu hỏi phải có citation của tài liệu khóa đang học; không được suy từ kiến thức ngoài.

## Phạm vi phiên bản đầu

1. Nút **Ôn lại câu này** ở câu trắc nghiệm sai trong kết quả/review khi M3 cho phép công bố đáp án chi tiết. Không làm cho câu tự luận đang chờ chấm.
2. Assessment-service xác nhận attempt đã nộp, thuộc đúng học viên, câu trả lời sai và điều kiện `canReleaseCorrectAnswers(...)`. Frontend không tự cung cấp nội dung câu hỏi/đáp án cho AI.
3. M7 nhận snapshot đã lọc của câu hỏi và phương án đã chọn, truy xuất học liệu **đúng khóa/bài đã mở**, sinh một giải thích ngắn và một câu hỏi mở. Citation phải là nguồn hiện hành. Thiếu nguồn thì từ chối, không đoán đáp án.
4. Cache theo question ID, **tập** phương án đã chọn, phiên bản câu hỏi/đáp án và prompt version; khi trúng cache không gọi provider và token mới bằng 0. Nội dung Admin nhập sẵn, nếu có, được ưu tiên. Nguồn sửa/ẩn/xóa buộc kiểm tra lại citation và vô hiệu nội dung cache cũ nếu không còn hợp lệ.
5. Archived Read-Only chỉ đọc cache hợp lệ; không sinh mới. Ghi model, token, cache hit/miss và thời gian cho báo cáo.

## Điều kiện nghiệm thu

- Trước thời điểm được xem đáp án, API từ chối, UI không hiện nút; không thể lách bằng cách gọi trực tiếp.
- Hai học viên sai cùng câu/cùng lựa chọn nhận cache hit ở lần sau; đo được **0 token generation** cho hit. Sửa đáp án hoặc prompt gây miss đúng phiên bản.
- Câu hỏi thuộc khóa X không dùng tài liệu của khóa Y; học viên không ghi danh và người xem attempt của học viên khác bị chặn.
- Nguồn bị ẩn/xóa không còn xuất hiện trong giải thích mới, cache hoặc citation cũ.
- Nếu provider tạo câu trả lời lỗi, API có thể trả trạng thái chỉ truy xuất với tối đa ba liên kết nguồn hợp lệ, không hiển thị nội dung nguồn thô. Retry không tạo hai bản cache khác nhau. DeepSeek là provider mặc định hiện tại; xem [so sánh provider](../evaluation/PROVIDER_COMPARISON_2026-12-11.md).

## Các mục còn mở

Luồng Assessment → M7 → frontend đã qua smoke local cho lựa chọn sai được công bố. Cần bổ sung lời giải do Admin nhập, giảm p95 cache hit public xuống mục tiêu 50 ms và kiểm tra lại trên một bộ câu hỏi độc lập. Các điều kiện quyền và nguồn còn mở trong [kế hoạch triển khai](../IMPLEMENTATION_PLAN.md).
