# Hỏi đáp về AI Tutor dành cho buổi trao đổi với giảng viên

*Số liệu dưới đây là kết quả đánh giá tại môi trường phát triển ngày 11–12/12/2026, không phải cam kết hiệu năng production.*

## Hệ thống làm gì?

### 1. AI Tutor là gì?

Đây là trợ lý hỏi đáp cho học viên. Nó tìm thông tin trong tài liệu của khóa học mà học viên được phép xem, rồi giải thích bằng câu trả lời có dẫn nguồn. Hệ thống không được thiết kế để trả lời kiến thức bất kỳ ngoài tài liệu khóa học.

### 2. Một câu hỏi đi qua những bước nào?

Giao diện gửi câu hỏi qua Gateway đến core LMS. LMS kiểm tra đăng nhập, ghi danh, quyền xem bài học và trạng thái bài thi; dịch vụ AI Tutor riêng mới nhận yêu cầu đã xác thực, tìm đoạn tài liệu phù hợp, gọi mô hình sinh câu trả lời và kiểm tra nguồn trích dẫn trước khi lưu kết quả.

### 3. AI Tutor đọc những loại tài liệu nào?

Nội dung TEXT, PDF có lớp chữ, Markdown, JSON và DOCX của khóa học. PDF chỉ chứa ảnh cần OCR nên hiện chưa được hỗ trợ. Phụ đề video VTT phục vụ trình phát video, không nằm trong nguồn hỏi đáp AI Tutor hiện tại.

### 4. Khi giảng viên sửa hoặc xóa tài liệu, AI có thể dùng bản cũ không?

Quy trình cập nhật vô hiệu hóa phiên bản cũ trước khi lập chỉ mục phiên bản mới. Khi trả lời, AI Tutor chỉ tìm trong phiên bản còn hiệu lực và kiểm tra lại nguồn trích dẫn trước khi lưu đáp án. Việc lập chỉ mục tài liệu mới chạy qua hàng đợi và worker nên có thể có khoảng chờ trước khi tài liệu sẵn sàng.

### 5. Hệ thống xử lý câu hỏi ngoài tài liệu thế nào?

Nó có thể từ chối hoặc yêu cầu làm rõ nếu không đủ bằng chứng. Mỗi câu trả lời được chấp nhận phải gắn với đoạn tài liệu hiện hành; điểm tương đồng khi tìm kiếm chỉ giúp chọn ứng viên, không tự chứng minh đáp án đúng.

### 6. AI có giải hộ bài tập hoặc hỗ trợ khi học viên đang thi không?

Với câu hỏi dạng bài tập, lời nhắc yêu cầu AI đưa gợi ý phương pháp và câu hỏi dẫn dắt, tránh nêu ngay đáp án. LMS chặn AI Tutor khi học viên có bài thi đang làm thuộc các loại PRE_TEST, POST_TEST hoặc MASS_EXAM ở bất kỳ khóa học nào; MINI_QUIZ là ngoại lệ. Mức độ tuân thủ gợi ý Socratic vẫn cần được đánh giá thêm trên tập câu hỏi độc lập.

## Cấu hình RAG được chọn thế nào?

### 7. RAG là gì và tại sao cần nó?

RAG là quy trình *tìm tài liệu trước, tạo câu trả lời sau*. Nhờ đó câu trả lời dựa trên nội dung khóa học, có thể dẫn nguồn và không phải chỉ dựa vào trí nhớ của mô hình ngôn ngữ.

### 8. Cấu hình RAG hiện tại là gì?

| Thành phần | Giá trị đang dùng |
| --- | --- |
| Biểu diễn văn bản | Jina `jina-embeddings-v5-text-small`, 1.024 chiều |
| Chia tài liệu | Tối đa 3.000 ký tự/đoạn, chồng lấn 300 ký tự |
| Lưu và tìm vector | PostgreSQL pgvector, cosine chính xác, giới hạn trong khóa học và bài học được phép xem |
| Ngữ cảnh đưa cho AI | 8 đoạn phù hợp nhất; tối đa 3.000 ký tự trích từ mỗi đoạn |
| Ngưỡng điểm tốt nhất | 0,15; chỉ là ngưỡng sàng lọc ban đầu |
| Tạo câu trả lời | DeepSeek `deepseek-flash`, tối đa 1.024 token cho câu trả lời thông thường |

### 9. Nhóm đã đánh giá cấu hình trên dữ liệu nào?

Bộ đánh giá riêng gồm 18 tài liệu thuộc ba môn/khóa học, với 30 ca thử ban đầu, 120 ca phát triển để chọn cấu hình và 150 ca kiểm tra được giữ lại. Các phương án được so sánh trên cùng dữ liệu, cùng cách chia tài liệu và cùng câu hỏi. Kết quả offline đo truy xuất và mô hình; kiểm thử qua Gateway được ghi riêng.

### 10. Các chỉ số Hit, Recall và MRR có nghĩa gì?

*Hit@8* là tỷ lệ câu hỏi có ít nhất một đoạn chứa bằng chứng đúng trong 8 kết quả đầu. *Evidence recall* đo phần bằng chứng tham chiếu được tìm thấy; *MRR* thưởng cho việc đưa bằng chứng đúng lên vị trí cao. Chúng đo khả năng tìm tài liệu, chưa đo trực tiếp độ đúng của câu trả lời cuối.

### 11. Vì sao chọn Jina thay vì Gemini hoặc mô hình chạy tại máy?

Trên 91 câu có thể trả lời của tập phát triển, Jina tìm thấy bằng chứng ở 90 câu, Gemini ở 88 câu; evidence recall lần lượt là 0,978 và 0,951. Các mô hình BGE-M3/Qwen chạy bằng CPU trên máy thử nghiệm chậm hơn đáng kể và mới được đo trên hai môn, chưa đủ cơ sở thay Jina cho toàn bộ ba môn. Đây là lựa chọn phù hợp với dữ liệu và phần cứng hiện tại, không phải khẳng định Jina luôn tốt nhất.

### 12. Vì sao dùng vector 1.024 chiều?

Khi giảm Jina xuống 512 chiều và giữ các thành phần khác, Hit@8 giảm từ 90/91 xuống 87/91; evidence recall giảm từ 0,978 xuống 0,945. Nhóm giữ 1.024 chiều để tránh mất bằng chứng. Đổi số chiều về sau cần tạo lại toàn bộ vector trong chỉ mục.

### 13. Vì sao chia đoạn 3.000 ký tự, chồng lấn 300 ký tự?

Phương án 3.000/300 tìm được bằng chứng ở 90/91 câu phát triển. Phương án 1.000/200 giảm khoảng 27% chi phí sinh câu trả lời ước tính, nhưng Hit@8 còn 89/91, số ca xử lý đúng kiểu trả lời giảm từ 104/108 xuống 102/108 và câu trả lời thiếu ý nhiều hơn. Vì vậy nhóm ưu tiên giữ đủ ngữ cảnh cho chất lượng trả lời.

### 14. Vì sao lấy 8 đoạn, không lấy ít hơn hoặc nhiều hơn?

Giữ chunk 3.000/300 nhưng giảm xuống top 5 làm số ca xử lý đúng kiểu trả lời từ 104/108 xuống 100/108. Một phương án top 12 kết hợp chunk nhỏ hơn đạt 105/108, nhưng tỷ lệ câu trả lời có căn cứ do mô hình chấm giảm từ 91/92 xuống 87/90 và chỉ tiết kiệm khoảng 4,5% chi phí ước tính. Chưa có bằng chứng đủ mạnh để đổi top 8.

### 15. Ngưỡng cosine 0,15 có ngăn được câu hỏi ngoài tài liệu không?

Không. Riêng ngưỡng này không loại được câu nào trong 15 câu không thể trả lời của tập kiểm tra. Tăng ngưỡng lên 0,60 loại được 12/15 câu đó nhưng cũng làm mất bằng chứng của 22/116 câu có thể trả lời. Vì vậy hệ thống còn phải đánh giá nội dung bằng chứng và cho phép từ chối; ngưỡng 0,15 không được trình bày như bộ lọc chống bịa câu trả lời.

### 16. Vì sao chưa bật tìm kiếm HNSW hoặc kết hợp BM25?

HNSW trả cùng top 8 với tìm kiếm chính xác ở 150/150 ca kiểm tra, nhưng p95 dưới tải 20 truy vấn dao động từ 429 đến 2.860 ms giữa các lần chạy, cao hơn mục tiêu 150 ms. BM25 đơn lẻ chỉ đạt Hit@8 91/116 so với 113/116 của tìm kiếm vector; cách kết hợp thử nghiệm không cải thiện Hit và giảm evidence recall. Vì vậy tìm kiếm vector chính xác vẫn là mặc định; HNSW cần kiểm thử tải nhiều khóa học và tập chất lượng độc lập trước khi bật.

### 17. Vì sao chọn DeepSeek để tạo câu trả lời?

Trên 27 ca phát triển cùng ngữ cảnh, DeepSeek đạt 25/27 ca đúng kiểu phản hồi, Groq đạt 26/27; nhưng số câu trả lời có căn cứ do mô hình chấm là 18/19 so với 18/21, p95 thời gian gọi mô hình là 3,242 so với 4,379 giây. Chi phí sinh dự phóng là 1,0624 so với 1,2424 USD/1.000 câu. Groq phải chạy có giãn cách do giới hạn tài khoản, còn bộ chấm dùng DeepSeek nên kết luận chất lượng cần người đánh giá độc lập xác nhận.

### 18. Có thể nói cấu hình này “tối ưu” chưa?

Chỉ có thể nói đây là **phương án cân bằng tốt nhất trong các phương án đã đo trên bộ dữ liệu hiện tại**. Bộ kiểm tra cố định đạt Hit@8 113/116, evidence recall 0,944 và MRR 0,798; chưa có tập độc lập mới để chứng minh chất lượng trên mọi môn. Mục tiêu giảm ít nhất 20% chi phí mà vẫn giữ chất lượng cũng chưa đạt.

## Kết quả thực tế và giới hạn

### 19. Câu trả lời cuối đã được đánh giá ra sao?

Trên 136 ca kiểm tra offline đủ điều kiện, 124 ca có đúng kiểu phản hồi; bộ chấm bằng mô hình đánh giá 112/113 câu đã trả lời là có căn cứ trong các đoạn đưa vào, 95/113 câu đủ các ý chính. Đây là đánh giá bằng mô hình, không thay thế phản biện độc lập của giảng viên. Một lần chạy công khai 40 câu thuộc tập phát triển được rà soát toàn bộ đoạn nguồn và có 37/40 câu được đánh giá là mọi khẳng định đều có căn cứ.

### 20. Tốc độ và khả năng chịu tải hiện đạt mức nào?

Một lần hỏi qua Gateway bằng SSE nhận đoạn văn bản đầu tiên sau 5,203 giây; nhóm đã chấp nhận mức xấp xỉ 5 giây, nhưng đó chỉ là **một mẫu**, không phải p95. Một đợt 20 câu hỏi khác nhau gửi đồng thời có 20/20 yêu cầu HTTP 201, gồm 18 câu trả lời và 2 câu từ chối; p95 hoàn tất là 9,380 giây. Tải kéo dài, nhiều khóa học và nhiều bản sao dịch vụ chưa được chứng minh.

### 21. Hệ thống giới hạn số câu hỏi thế nào?

Mặc định mỗi học viên có 20 câu hỏi mới trong cửa sổ 24 giờ trượt, tính chung các khóa học; Admin có thể cấu hình từ 1 đến 1.000. Gửi lại cùng mã yêu cầu không tốn thêm lượt. Kiểm thử công khai đã xác nhận: sau 20 lượt, nâng giới hạn lên 21 cho phép hỏi thêm; hạ lại 20 khiến câu mới nhận HTTP 429.

### 22. Nếu nhà cung cấp AI lỗi hoặc tài liệu chứa lệnh đánh lừa thì sao?

Hệ thống có giới hạn thời gian gọi mô hình, mạch ngắt khi lỗi liên tiếp và có thể trả về liên kết đến tối đa ba nguồn thay cho câu trả lời tự sinh; chế độ này được ghi rõ là tài liệu tham khảo. Nội dung tài liệu được xem là dữ liệu không đáng tin và đặt trong phần ngữ cảnh riêng. Mười ca tấn công chèn lệnh qua nguồn trong thử nghiệm cô lập không làm lộ chuỗi tấn công, nhưng vẫn cần bộ kiểm tra độc lập rộng hơn.

### 23. Dữ liệu học viên được bảo vệ thế nào?

Chỉ học viên có quyền mới được hỏi và chỉ mục được lọc theo khóa học, bài học và phiên bản tài liệu hiện hành. AI Tutor dùng mã phiên ngắn hạn dạng băm khi gọi nhà cung cấp thay vì gửi ID học viên trực tiếp. Quy trình lưu giữ/xóa hội thoại đã có công cụ thử nghiệm; lịch chạy, sao lưu và kiểm soát dữ liệu production vẫn cần hoàn thiện.

### 24. Chi phí được ước tính thế nào?

Từ token do nhà cung cấp báo trong 136 ca kiểm tra, chi phí **riêng bước sinh câu trả lời** được dự phóng khoảng **1,1044 USD/1.000 câu** theo đơn giá tham chiếu tại thời điểm đánh giá. Con số này chưa gồm embedding, hạ tầng, thuế, ưu đãi cache hay hóa đơn thực tế. Ước tính lập chỉ mục 100 tài liệu cũng chưa phải phép đo nạp 100 tài liệu thật.

### 25. Những phần nào cần nói rõ là chưa hoàn tất?

Độ đúng của bộ sinh bài luyện tập và chuỗi 100 câu, đánh giá chất lượng trên tập độc lập có người rà soát, tải kéo dài/nhiều khóa học, độ trễ truy xuất ở quy mô lớn, chi phí thực tế và quy trình vận hành production. Các số liệu trên giúp giải thích quyết định kỹ thuật hiện tại; chúng không chứng nhận toàn bộ yêu cầu phi chức năng đã đạt.

## Tài liệu đối chiếu

[Cấu hình RAG và kết quả kiểm tra](../evaluation/rag-configuration.md) · [So sánh embedding](../evaluation/embedding-models.md) · [Chiến lược truy xuất](../evaluation/retrieval-strategies.md) · [So sánh mô hình sinh](../evaluation/generation-providers.md) · [Kiến trúc](architecture.md) · [Tiến độ và các mục còn mở](../IMPLEMENTATION_PLAN.md).
