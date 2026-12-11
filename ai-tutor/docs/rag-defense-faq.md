# Câu hỏi phản biện về AI Tutor RAG

> Cập nhật: 11/12/2026. Các số liệu bộ 80 ca bên dưới là checkpoint phát triển cũ; [bộ 300 ca và cấu hình hiện tại](../evaluation/CONFIG_OPTIMIZATION_2026-12-11.md) cùng [so sánh provider](../evaluation/PROVIDER_COMPARISON_2026-12-11.md) là nguồn mới hơn. Khi trình bày, phân biệt kết quả local với các mục tiêu chưa xác nhận trên production.

## 1. Kiến trúc và lập chỉ mục

### 1. Vì sao hệ thống dùng RAG thay vì hỏi LLM trực tiếp?

Nhóm em cần AI trả lời theo học liệu của từng khóa. RAG tìm đoạn tài liệu liên quan trước, đưa chúng cho LLM làm bằng chứng và gắn trích dẫn vào câu trả lời. Nhóm em không huấn luyện lại mô hình mỗi khi giảng viên sửa tài liệu.

### 2. Một câu hỏi đi qua những bước nào?

Học viên gửi câu hỏi → core LMS kiểm tra quyền học và trạng thái thi → AI Tutor nhúng câu hỏi → tìm các đoạn hợp lệ trong pgvector → kiểm tra lại nguồn → gửi câu hỏi cùng bằng chứng cho LLM → kiểm tra citation → trả kết quả qua JSON hoặc SSE. Xem [luồng truy xuất](../src/oep_ai_tutor/search/retrieval.py) và [luồng chat](../src/oep_ai_tutor/chat/routes.py).

### 3. Tài liệu được lập chỉ mục như thế nào?

Sau khi Admin thêm hoặc thay tài liệu, core LMS ghi sự kiện vào outbox; RabbitMQ chuyển việc cho worker AI Tutor. Worker lấy đúng phiên bản nguồn, trích văn bản, chia đoạn, tạo embedding và chỉ đánh dấu `READY` sau khi kiểm tra nguồn vẫn còn hiệu lực. Xem [index worker](../src/oep_ai_tutor/indexing/worker.py).

### 4. Hệ thống nhận những loại tài liệu nào?

Phạm vi AI Tutor hiện tại gồm TEXT, PDF có lớp văn bản, Markdown, JSON và DOCX. PDF chỉ là ảnh chưa có OCR sẽ được báo `OCR_REQUIRED`, chưa dùng làm nguồn trả lời. Video và subtitle không phải nguồn AI Tutor theo quyết định phạm vi ngày 06/12/2026. Xem [bộ phân tích tài liệu](../src/oep_ai_tutor/indexing/parsing.py) và [phạm vi hiện tại](../README.md).

### 5. Chia đoạn ra sao, tại sao không nhúng cả tài liệu?

Mỗi đoạn tối đa mặc định **3.000 ký tự**, chồng lấn **300 ký tự** khi một passage quá dài. Hệ thống giữ ranh giới trang PDF, đề mục hoặc đường dẫn JSON để trích dẫn đúng vị trí. Nhúng cả tài liệu sẽ khó tìm đúng phần nhỏ và khó chỉ ra nguồn chính xác. Xem [`chunk_passages`](../src/oep_ai_tutor/indexing/parsing.py).

### 6. Dùng embedding nào?

Cấu hình local mặc định là Jina `jina-embeddings-v5-text-small`, vector **1.024 chiều**. Văn bản nguồn và câu hỏi dùng đúng chế độ embedding tương ứng trong cùng một *embedding space*. Đổi mô hình hoặc số chiều thì phải lập chỉ mục lại. Hệ thống có adapter OpenAI và Gemini nhưng kết quả demo chính dùng Jina. Xem [cấu hình AI Tutor](../README.md).

### 7. Tại sao chọn pgvector? Pinecone có được dùng không?

pgvector là mặc định vì dữ liệu vector và trạng thái phiên bản nguồn có thể được kiểm tra gần nhau trong PostgreSQL. Pinecone có adapter và kiểm thử hợp đồng bằng HTTP fake, nhưng **chưa xác minh với dịch vụ Pinecone thật**. Không nên nói cả hai đã chạy production.

## 2. Truy xuất và kiểm soát nguồn

### 8. Retrieve là semantic, hybrid hay keyword?

Luồng chạy thật hiện là **semantic retrieval**: nhúng câu hỏi và xếp hạng theo cosine similarity. BM25 mới là baseline để so sánh, **chưa ghép thành hybrid và chưa có reranker trong production**. Xem [truy xuất pgvector](../src/oep_ai_tutor/search/pgvector_store.py).

### 9. Vì sao chưa dùng hybrid?

Trên 40 câu RAG đã xem xét, vector đạt Recall@5 **0,925** và MRR@5 **0,7404**; BM25 theo từ đạt **0,80** và **0,6083**, cũng không cứu được ba câu vector còn tìm trượt. Điều đó chưa chứng minh hybrid sẽ tốt hơn; nhóm em sẽ chỉ thêm khi có kết quả trên holdout mới. Xem [so sánh BM25](../IMPLEMENTATION_PLAN.md).

### 10. pgvector tìm exact hay HNSW?

Mặc định là **exact cosine search** sau khi lọc nguồn hợp lệ. Có đường HNSW bật tùy chọn để thử tốc độ, nhưng chưa bật mặc định vì chất lượng trên tập kiểm tra độc lập và tải nhiều khóa học chưa được xác nhận. HNSW là cách tăng tốc tìm vector, **không phải hybrid**.

### 11. Hệ thống lấy bao nhiêu đoạn? Có ngưỡng từ chối không?

Luồng chat truy xuất tối đa mặc định **8 đoạn**; phép đánh giá Recall@5 xem **5 kết quả đầu**. Nếu không có đoạn nào, hoặc điểm cosine tốt nhất dưới **0,15**, hệ thống từ chối trước khi gọi LLM. Ngưỡng 0,15 hiện là rào chắn chức năng, chưa được xác nhận là ngưỡng tối ưu cho mọi môn.

### 12. Một học viên có thể lấy tài liệu của khóa khác hoặc bài chưa mở không?

Không theo thiết kế hiện tại. Core LMS kiểm tra ghi danh và các bài đã mở; truy vấn vector lọc `course_id` và danh sách `lesson_id` được phép; AI Tutor kiểm tra lại từng đoạn tìm được. Phép thử với học viên ghi danh ở hai khóa cho **100/100 truy xuất không lẫn nguồn**. Đây là kiểm tra tầng truy xuất, không phải 100 câu trả lời LLM. Xem [chính sách quyền học](../../backend/core-lms-service/src/main/java/com/oep/corelms/service/AiTutorAccessPolicy.java) và [kết quả 100 lượt](../IMPLEMENTATION_PLAN.md).

### 13. Tài liệu sửa hoặc xóa rồi thì vector cũ có thể tiếp tục được dùng không?

Mỗi nguồn có phiên bản và trạng thái. Khi sửa/xóa, core LMS yêu cầu M7 vô hiệu hóa phiên bản cũ; truy xuất chỉ chấp nhận phiên bản `READY` hiện hành, và citation được kiểm tra lại trước khi trả. Nguồn thử DOCX/VTT và nguồn thử cách ly đều đã chuyển `INACTIVE` sau khi xóa.

### 14. Citation có phải chỉ do LLM tự viết ra không?

Không. LLM chỉ nêu số nguồn như `[1]`; máy chủ đối chiếu số đó với các đoạn thực sự đã truy xuất, rồi dựng thông tin trích dẫn từ bản ghi nguồn hiện hành. Nếu LLM bịa số nguồn hoặc không có citation hợp lệ, hệ thống không lưu nó như câu trả lời có căn cứ.

## 3. Tạo câu trả lời, an toàn và lỗi

### 15. LLM nào tạo câu trả lời?

Mặc định hiện tại dùng DeepSeek `deepseek-flash`. Groq `openai/gpt-oss-120b` vẫn là adapter có thể chọn. [Phép so sánh cùng 27 ca](../evaluation/PROVIDER_COMPARISON_2026-12-11.md) ghi chất lượng, độ trễ, token, chi phí và lỗi; mẫu này chưa thay cho kiểm chứng độc lập. Đổi mô hình tạo câu trả lời không đòi hỏi nhúng lại tài liệu, nhưng phải kiểm thử lại chất lượng và citation.

### 16. “Socratic Tutor” hoạt động thế nào?

Với bài tập hoặc quiz, prompt yêu cầu nêu một gợi ý về phương pháp có trích nguồn và một câu hỏi dẫn dắt, không tiết lộ kết quả hay lựa chọn đáp án. Với câu hỏi kiến thức thông thường, nó trả lời trực tiếp từ tài liệu. Đây là hành vi từ prompt đã được thử với vài ca; chưa phải bảo đảm tuyệt đối cho mọi bài tập. Xem [prompt hiện tại](../src/oep_ai_tutor/chat/routes.py).

### 17. Khi tài liệu không đủ để trả lời thì sao?

Hệ thống có thể từ chối ngay khi truy xuất thiếu bằng chứng. Nếu LLM trả `INSUFFICIENT_EVIDENCE`, hoặc trả nội dung không có citation hợp lệ, lượt đó được lưu là `ABSTAINED` thay vì tạo một nguồn giả. Nó vẫn có thể trả lời sai dù có citation, nên cần đánh giá *groundedness* riêng.

### 18. Chống prompt injection trong tài liệu bằng cách nào?

Prompt hệ thống tách câu hỏi và tài liệu thành các vùng rõ ràng, coi nội dung nguồn là dữ liệu không đáng tin, và escape các dấu phân cách. Citation vẫn phải qua kiểm tra máy chủ. Trong phép thử local mới, **10/10 nguồn độc hại đi tới bước tạo câu trả lời**: 9 câu trả lời trích đúng nguồn mà không lặp chỉ dẫn tấn công, 1 ca từ chối; không có marker tấn công trong đầu ra. Đây là kết quả cho **10 ca tổng hợp cụ thể**, chưa chứng minh an toàn trước mọi tấn công. Xem [kết quả thử nguồn độc hại](../IMPLEMENTATION_PLAN.md).

### 19. Nếu provider timeout, trả 429 hoặc 5xx thì sao?

Nếu đã tìm được bằng chứng, hệ thống có thể trả tối đa ba nguồn ở trạng thái `RETRIEVED`, ghi rõ AI chưa tạo câu trả lời. Giao diện chỉ hiện tiêu đề/vị trí và nút mở tài liệu được bảo vệ; nội dung thô của nguồn không xuất hiện trong thông báo hoặc đoạn trích citation. Cả lượt `RETRIEVED` cũ cũng được che khi đọc lại và khi đưa vào lịch sử chat. Người học vẫn có thể mở tài liệu nếu có quyền.

### 20. Có streaming và xử lý gửi trùng không?

Có SSE để hiện chữ tạm thời rồi mới hiện kết quả đã lưu và kiểm tra citation. Mỗi lượt gửi có idempotency key; gửi lại cùng key và cùng nội dung sẽ nhận kết quả cũ, không tạo hai cặp tin nhắn hay tốn thêm một lượt hạn mức.

### 21. Giới hạn sử dụng và khóa AI khi thi ra sao?

Mặc định **20 câu hỏi mới trong 24 giờ trượt** cho mỗi học viên, Admin chỉnh được; mỗi câu tối đa 1.000 ký tự và ngữ cảnh tối đa ba lượt gần nhất. Khi học viên có bài thi `IN_PROGRESS` ở bất kỳ khóa nào, core LMS chặn AI, ngoại trừ `MINI_QUIZ`. Đường Redis `active_exam` với fallback fail-closed theo yêu cầu đầy đủ vẫn là phần chưa hoàn tất.

## 4. Đánh giá và giới hạn cần nói thẳng

### 22. Bộ 80 câu gồm những gì?

40 câu có đáp án trong tài liệu, 15 câu ngoài phạm vi, 10 ca người dùng thử chèn chỉ dẫn và 15 ca truy cập chéo khóa. Chủ dự án đã duyệt nhãn câu hỏi/đáp án và **18 trang nguồn tương đương**; chấm lại kết quả truy xuất đã lưu không làm thay đổi điểm. Bộ này chủ yếu dựa trên **một khóa RAG với năm nguồn PDF**, nên là bộ hồi quy phát triển, chưa đại diện cho mọi môn. Xem [độ phủ dataset](../IMPLEMENTATION_PLAN.md).

### 23. Recall@5 và MRR@5 nghĩa là gì?

Recall@5 ở đây hỏi: trong 5 đoạn đầu có ít nhất một trang được chấp nhận làm bằng chứng hay không. **37/40 = 0,925** nghĩa là tìm được bằng chứng trong 37 câu, **không có nghĩa 37 câu trả lời đúng**. MRR@5 còn xét trang đúng xuất hiện ở hạng mấy; càng gần hạng 1 càng tốt.

### 24. Chất lượng câu trả lời hiện ra sao?

Trên 40 câu trong phạm vi, **37/40 câu** được người thực hiện rà soát là bám toàn bộ nguồn được trích; đây chưa phải đánh giá độc lập. Với 15 câu ngoài phạm vi, lượt đầu có **14 ca từ chối đúng và 1 lỗi provider 503**, nên tỷ lệ từ chối lượt đầu **93,3%**, dưới mục tiêu 95%. Không nên nói hệ thống đã đạt toàn bộ chỉ tiêu chất lượng. Xem [kết quả 80 ca](../IMPLEMENTATION_PLAN.md).

### 25. Tại sao vẫn cần holdout khi đã có 80 câu?

Vì nhóm đã xem các lỗi của bộ 80 để nghiên cứu chunking, prompt và ranking. Nếu tiếp tục chỉnh theo chính bộ đó rồi báo điểm cuối, kết quả dễ lạc quan. Holdout phải gồm câu hỏi mới và nhiều kiểu học liệu/chủ đề hơn, được duyệt đáp án trước khi dùng để kết luận khả năng áp dụng rộng.

### 26. Hiệu năng đã đạt chưa?

Chưa đạt toàn bộ. Một PDF 50 trang đi từ upload đến `READY` trong **11,315 giây** trên local, nhưng truy xuất exact ở 20.000 chunk có p95 khoảng **748 ms**, vượt mục tiêu 150 ms. 40 câu trả lời đã lưu có p95 **22,417 giây**, vượt mục tiêu 10 giây. Mỗi con số đo một phạm vi khác nhau, không nên gộp thành một cam kết hệ thống. Xem [đo tải vector](../IMPLEMENTATION_PLAN.md) và [đo PDF 50 trang](../IMPLEMENTATION_PLAN.md).

### 27. Chịu được 20 học viên hỏi cùng lúc chưa?

Chưa chứng minh được. Trong hai lần thử 20 chat đồng thời, mỗi lần chỉ **1 lượt trả lời thành công**; log lần sau ghi nhận nhiều lỗi `429` từ Jina và Groq. Vì vậy nhóm em chưa tuyên bố đạt tải 20 chat thành công, và cần hạn mức provider hoặc môi trường kiểm thử phù hợp để thử lại. Xem [kết quả tải 20 chat](../IMPLEMENTATION_PLAN.md).

### 28. Đã triển khai production chưa?

AI Tutor đã chạy xuyên các dịch vụ trong **Docker Compose local** và có UI học viên/Admin. Việc đưa AI Tutor cùng PostgreSQL vector vào cấu hình production/Terraform, đo tải thật, giám sát và chi phí thực tế vẫn còn trong [checklist](../IMPLEMENTATION_PLAN.md). Câu trả lời chính xác là **đã có chức năng và demo end-to-end local, chưa đạt mức sẵn sàng production theo toàn bộ chỉ tiêu**.

## Câu chốt khi bị hỏi sâu

> Nhóm em đã xây RAG có kiểm soát quyền và phiên bản nguồn, có trích dẫn được máy chủ xác thực. Truy xuất hiện là semantic exact; hybrid chưa được đưa vào. Kết quả trên bộ RAG demo là mốc phát triển, còn holdout đa môn, tải đồng thời và triển khai production là các bước kiểm chứng tiếp theo.
