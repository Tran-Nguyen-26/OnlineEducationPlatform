# Hỏi đáp về AI Tutor dành cho buổi trao đổi với giảng viên

*Số liệu dưới đây là kết quả đánh giá tại môi trường phát triển ngày 11–12/12/2026, không phải cam kết hiệu năng production.*

## Đọc nhanh trước buổi trao đổi

**Cách giới thiệu trong một phút:** AI Tutor là tính năng hỏi đáp dựa trên **tài liệu của khóa học**, dành cho học viên đang có quyền học. React gọi Gateway và core LMS để kiểm tra quyền, sau đó dịch vụ FastAPI riêng tìm đoạn tài liệu được phép xem và nhờ mô hình tạo câu trả lời có dẫn nguồn. Tài liệu được lập chỉ mục bất đồng bộ; câu trả lời chỉ được lưu sau khi hệ thống kiểm tra trích dẫn. Hệ thống đã chạy xuyên các dịch vụ trên môi trường local với cả JSON và SSE, nhưng độ đúng trên dữ liệu mới, tải dài hạn, chi phí thực tế và vận hành production vẫn cần kiểm chứng.

**Ba điều cần phân biệt:** (1) *Có trích dẫn* nghĩa là trích dẫn trỏ tới đoạn nguồn hợp lệ, không bảo đảm mọi câu chữ của AI đều đúng. (2) Kết quả **offline** chọn cấu hình không đo đầy đủ quyền truy cập, Gateway hay tải đồng thời; kết quả **public local** cũng chưa phải số đo production. (3) Quota 20 câu/24 giờ của học viên khác với giới hạn 429 của tài khoản Jina hoặc nhà cung cấp mô hình dùng chung.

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

Bộ đánh giá riêng gồm 18 tài liệu thuộc ba môn/khóa học, với 30 ca thử ban đầu, 120 ca phát triển để chọn cấu hình và 150 ca kiểm tra được giữ lại. Trong từng phép so sánh, các phương án dùng cùng tập câu hỏi và cùng dữ liệu nguồn; chỉ thay thành phần đang khảo sát, chẳng hạn kích thước đoạn, mô hình embedding hoặc cách truy xuất. Kết quả offline đo truy xuất và mô hình; kiểm thử qua Gateway được ghi riêng.

### 9a. Trình bày evaluation theo các phiên bản RAG như thế nào?

**Phân biệt hai mốc:** Bản triển khai ban đầu dùng Jina để embedding và Groq để sinh câu trả lời; đây là quyết định thiết kế ban đầu, **không phải cấu hình đã được chứng minh tối ưu từ trước**. Trong báo cáo đo cấu hình, từ “baseline” chỉ cấu hình đang dùng lúc bắt đầu phép so sánh (Jina 1.024 chiều, đoạn 3.000/300, top 8, DeepSeek), không có nghĩa đó là phiên bản RAG đầu tiên của dự án. Bảng dưới sắp các cấu hình **đã đo** thành thang lựa chọn từ gọn đến ưu tiên chất lượng. E0 và E1 là hai phương án được so hồi cứu trên cùng dữ liệu dev; nhãn E0/E1 **không khẳng định chúng từng được phát hành theo thứ tự này**.

| Mốc trình bày | Giả thuyết và cấu hình | Bằng chứng so sánh | Kết luận |
| --- | --- | --- | --- |
| **P0 — nguyên mẫu thực tế** | Jina + Groq; kiểm tra luồng hỏi đáp và dẫn nguồn trước khi có bộ đánh giá 300 ca. | Có kiểm thử chức năng với tài liệu thật, nhưng **không có số đo cùng bộ dev 120 ca** để so toàn bộ P0 với E0/E1. | Đây là điểm khởi đầu triển khai, không dùng để tuyên bố mức cải thiện phần trăm của RAG. |
| **E0 — mốc RAG gọn** | Jina 1.024 chiều, đoạn **1.000/200**, top 8, DeepSeek; giả thuyết giảm ngữ cảnh sẽ tiết kiệm chi phí. | Trên cùng tập dev: Hit@8 **89/91**, đúng kiểu phản hồi **102/108**, đủ ý chính **80/92**; chi phí sinh ước tính **0,8108 USD/1.000 câu**. | Rẻ hơn, nhưng còn thiếu bằng chứng và ý chính; dùng làm mốc đo để thấy lợi ích của ngữ cảnh đầy đủ. |
| **E1 — ưu tiên chất lượng, cấu hình được chọn** | Chỉ đổi đoạn thành **3.000/300**, giữ Jina 1.024 chiều, top 8 và DeepSeek. | Hit@8 tăng **89/91 → 90/91**; đúng kiểu **102/108 → 104/108**; đủ ý **80/92 → 84/92**. Chi phí sinh ước tính tăng **0,8108 → 1,1112 USD/1.000 câu**. | Có cải thiện chất lượng trên phép đo này, với đánh đổi chi phí khoảng **37%** so với E0. Chọn E1 vì ưu tiên câu trả lời đủ căn cứ và đủ ý. |
| **E2 — tối ưu mô hình sinh** | Giữ ngữ cảnh E1, so DeepSeek với Groq trên **27 ca dev riêng**, cùng câu hỏi và đoạn truy xuất. | DeepSeek đúng kiểu **25/27** so với **26/27** của Groq, nhưng có căn cứ **18/19** so với **18/21**, đủ ý **14/19** so với **13/21**; p95 **3,242** so với **4,379 giây**; chi phí sinh ước tính **1,0624** so với **1,2424 USD/1.000 câu**. | Giữ DeepSeek làm mặc định: giảm độ trễ và chi phí, chất lượng câu đã trả lời tốt hơn theo bộ chấm mô hình; mất một ca đúng kiểu trên mẫu nhỏ nên chưa thể tuyên bố thắng tuyệt đối. Đây là so sánh nhà cung cấp, **không cộng trực tiếp** vào mức cải thiện E0 → E1. |
| **E3 — kiểm tra các hướng thay thế** | So Jina 512 chiều/Gemini, đoạn 1.800/200, top 12, BM25/kết hợp và HNSW với E1; mỗi thử nghiệm đổi một nhóm thành phần. | Jina 512 chỉ đạt **87/91** Hit@8; Gemini **88/91**; BM25 **75/91**, kết hợp tốt nhất **89/91**, so với **90/91** của E1. Đoạn 1.800/200 giữ đúng kiểu **104/108** nhưng đủ ý chỉ **79/91**. HNSW giữ cùng top 8 trên **120/120** ca dev, song chưa qua cổng độ trễ dưới tải. | Không thay E1 bằng biến thể chưa cải thiện đồng thời chất lượng và điều kiện vận hành. Đây là bước kiểm tra tính vững của lựa chọn, không phải một phiên bản phát hành mới. |
| **E4 — xác nhận trên test giữ lại** | Khóa cấu hình E1 rồi chạy tập **150 ca test**. | Hit@8 **113/116** câu có thể trả lời, recall **0,944**, MRR **0,798**; đúng kiểu phản hồi **124/136** ca đủ điều kiện; bộ chấm mô hình ghi nhận có căn cứ **112/113**, đủ ý **95/113** câu đã trả lời. | E1 là phương án cân bằng tốt nhất **trong các cấu hình và dữ liệu đã đo**; chưa chứng minh tối ưu toàn cục hoặc đạt mục tiêu giảm ít nhất 20% chi phí mà vẫn giữ chất lượng. |

**Quy trình ra quyết định:** (1) cố định nguồn, câu hỏi tham chiếu và cách chấm; (2) đo các ứng viên trên tập dev, xem đồng thời Hit@8/recall/MRR, kiểu phản hồi, căn cứ, độ đầy đủ, độ trễ và chi phí; (3) chọn cấu hình theo ưu tiên chất lượng, ghi rõ đánh đổi chi phí; (4) khóa lựa chọn trước khi xem tập test. Mẫu số của bộ chấm câu trả lời có thể khác nhau giữa các phương án, nên báo cáo cả tử số/mẫu số thay vì chỉ tỷ lệ. So sánh Groq/DeepSeek dùng 27 ca riêng và bộ chấm bằng mô hình, cần người đánh giá độc lập để xác nhận. Lần chạy test đầu đã vô tình tính thêm lưới tham số trong bộ nhớ sau khi chốt cấu hình, dù không chọn lại cấu hình; cần tập test độc lập mới để xác nhận mạnh hơn. Số liệu và cách tái lập nằm trong [báo cáo cấu hình RAG](../evaluation/rag-configuration.md), [so sánh embedding](../evaluation/embedding-models.md), [chiến lược truy xuất](../evaluation/retrieval-strategies.md) và [so sánh mô hình sinh](../evaluation/generation-providers.md).

**Cách nói ngắn khi báo cáo:** “Nhóm bắt đầu từ nguyên mẫu Jina/Groq để xác minh luồng sản phẩm, rồi xây bộ đánh giá cố định. Trên cùng câu hỏi dev, cấu hình đoạn 3.000/300 cải thiện khả năng tìm bằng chứng, đúng kiểu phản hồi và độ đầy đủ so với phương án gọn 1.000/200, dù tốn chi phí sinh hơn. Nhóm giữ DeepSeek vì phép so riêng cho thấy độ trễ và chi phí thấp hơn Groq, còn các lựa chọn embedding/truy xuất khác chưa vượt qua tiêu chí chất lượng hoặc tải. Sau khi chốt cấu hình, nhóm kiểm tra trên tập test giữ lại và chỉ kết luận nó tốt nhất trong phạm vi đã đo.”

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

Hệ thống có ngân sách thời gian cho lượt hỏi, giới hạn riêng cho bước sinh câu trả lời và mạch ngắt cục bộ khi nhà cung cấp lỗi liên tiếp. DeepSeek là mô hình mặc định; Groq và Gemini là các phương án dự phòng được cấu hình. Nếu không sinh được câu trả lời nhưng đã tìm được nguồn hợp lệ, hệ thống có thể trả trạng thái `RETRIEVED` với thông báo trung tính và tối đa ba **liên kết nguồn**, không trình bày đoạn trích thô như câu trả lời. Nếu đã phát văn bản SSE tạm thời rồi mới lỗi, luồng kết thúc bằng sự kiện lỗi thay vì biến văn bản đó thành đáp án đã kiểm chứng. Nội dung tài liệu được xem là dữ liệu không đáng tin và đặt trong phần ngữ cảnh riêng. Mười ca tấn công chèn lệnh qua nguồn trong thử nghiệm cô lập không làm lộ chuỗi tấn công, nhưng vẫn cần bộ kiểm tra độc lập rộng hơn.

### 23. Dữ liệu học viên được bảo vệ thế nào?

Chỉ học viên có quyền mới được hỏi và chỉ mục được lọc theo khóa học, bài học và phiên bản tài liệu hiện hành. AI Tutor dùng mã phiên ngắn hạn dạng băm khi gọi nhà cung cấp thay vì gửi ID học viên trực tiếp. Quy trình lưu giữ/xóa hội thoại đã có công cụ thử nghiệm; lịch chạy, sao lưu và kiểm soát dữ liệu production vẫn cần hoàn thiện.

### 24. Chi phí được ước tính thế nào?

Từ token do nhà cung cấp báo trong 136 ca kiểm tra, chi phí **riêng bước sinh câu trả lời** được dự phóng khoảng **1,1044 USD/1.000 câu** theo đơn giá tham chiếu tại thời điểm đánh giá. Con số này chưa gồm embedding, hạ tầng, thuế, ưu đãi cache hay hóa đơn thực tế. Ước tính lập chỉ mục 100 tài liệu cũng chưa phải phép đo nạp 100 tài liệu thật.

### 25. Những phần nào cần nói rõ là chưa hoàn tất?

Độ đúng của bộ sinh bài luyện tập và chuỗi 100 câu, đánh giá chất lượng trên tập độc lập có người rà soát, tải kéo dài/nhiều khóa học, độ trễ truy xuất ở quy mô lớn, tối ưu cache giải thích câu sai, chi phí thực tế và quy trình vận hành production. Các số liệu trên giúp giải thích quyết định kỹ thuật hiện tại; chúng không chứng nhận toàn bộ yêu cầu phi chức năng đã đạt.

## Các câu dễ bị hỏi thêm

### 26. Ai được hỏi AI Tutor, ai quản lý tài liệu và trạng thái lập chỉ mục?

Chỉ **Student** còn quyền học chủ động trong khóa đã xuất bản được dùng chat và lịch sử hội thoại; các bài học chưa mở không được đưa vào kết quả tìm kiếm của học viên đó. Admin quản lý học liệu, xem trạng thái lập chỉ mục và có thể yêu cầu đồng bộ lại tài liệu qua core LMS; Admin và Instructor không có quyền dùng chat Student chỉ vì họ quản lý hoặc giảng dạy khóa. Với giải thích câu sai đã được lưu cache, một số trường hợp khóa đã lưu trữ hoặc ghi danh hoàn tất được đọc lại **bản cache còn hiệu lực**; cache miss không được gọi mô hình mới.

### 27. Vì sao tài liệu vừa tải lên chưa hỏi được ngay?

Core LMS ghi sự kiện có mã nguồn và phiên bản vào outbox; RabbitMQ chuyển sự kiện cho AI Tutor; worker đọc đúng bản nguồn hiện hành, tách văn bản, tạo embedding rồi mới đánh dấu `READY`. Vì vậy có thể thấy `QUEUED` hoặc `PROCESSING` trước khi hỏi được. Tài liệu lỗi có thể thành `FAILED`, PDF scan hoặc không có chữ thành `UNSUPPORTED`; Admin có nút đồng bộ lại cho phiên bản hợp lệ bị thiếu hoặc lỗi. Khi sửa/xóa, bản cũ bị vô hiệu hóa trước để tránh dẫn nguồn đã lỗi thời. Cần nói rõ **việc lập chỉ mục chạy bất đồng bộ**, không hứa học liệu xuất hiện tức thì.

### 28. Trích dẫn chứng minh điều gì, và giới hạn của nó là gì?

Máy chủ kiểm tra ID đoạn trích thuộc đúng khóa, bài học được mở và phiên bản còn hiệu lực trước khi lưu; liên kết tài liệu được cấp lại qua đường truy cập có kiểm tra quyền. Điều này chứng minh **nguồn được dẫn là nguồn hợp lệ**, không chứng minh từng suy luận trong câu trả lời đều được nguồn hỗ trợ. Kết quả offline 112/113 câu trả lời có căn cứ là do mô hình chấm; lần rà soát 40 câu public có 37/40 câu được đánh giá mọi khẳng định bám nguồn. Cần người hiểu môn học chấm độc lập trên tập mới trước khi khẳng định độ chính xác tổng quát.

### 29. Chat, luyện tập, giải thích câu sai và AI Quiz Generator khác nhau thế nào?

**Chat RAG** trả lời hoặc gợi ý theo tài liệu học. **Luyện tập trong chat** có thể tạo câu trắc nghiệm, câu mở, phản hồi và tiếp tục một bộ câu hỏi; các lần thử local đã chạy nhưng độ đúng câu hỏi, câu trắc nghiệm nhiều đáp án đúng và chuỗi đầy đủ 100 câu chưa được chốt. **Giải thích câu sai** dựa trên lượt làm bài đã được phép xem đáp án, có lưu cache để đọc lại; mục tiêu cache dưới 50 ms chưa đạt trong phép thử 20 lượt local (p95 329,74 ms). **AI Quiz Generator** để tạo đề chính thức cho Admin duyệt là ý tưởng ngoài phạm vi phát hành hiện tại. Không gộp bốn chức năng này thành một tính năng đã hoàn tất.

### 30. JSON, SSE và gửi lại cùng yêu cầu khác nhau thế nào?

JSON trả một kết quả hoàn chỉnh. SSE hiển thị chữ dần để người dùng đỡ phải chờ, nhưng chữ đang chạy chỉ là **tạm thời**; sự kiện `final` mới là kết quả có trích dẫn đã kiểm tra và lưu. Mỗi lượt gửi dùng một idempotency key: gửi lại **cùng khóa và cùng nội dung** sẽ nhận lại kết quả đã lưu, không tạo lượt chat hoặc trừ quota lần hai; dùng lại khóa với nội dung khác bị từ chối. Nếu nguồn hoặc quyền đã thay đổi, việc phát lại vẫn phải qua kiểm tra hiện hành.

### 31. Vì sao từng có bài thử 20 người chỉ thành công 1, nhưng bài sau đạt 20/20?

Bài cũ chạy Jina/Groq và gặp HTTP 429 từ **tài khoản nhà cung cấp** ở bước embedding lẫn sinh câu trả lời. Sau khi dùng DeepSeek và giới hạn số truy vấn Jina đang bay trong một tiến trình, bài public local ngày 12/12 gửi 20 câu hỏi khác nhau nhận 20/20 HTTP 201, gồm 18 `ANSWERED` và 2 `ABSTAINED`. Đây là một đợt tải ngắn; hai câu từ chối cần rà nguồn, còn nhiều tiến trình dùng chung tài khoản hoặc tải kéo dài vẫn có thể gặp 429. Không suy từ kết quả này rằng hệ thống đã chịu được 20 người liên tục trong production.

### 32. Nếu giảng viên so BRD, STATUS và FAQ thấy khác nhau thì theo tài liệu nào?

Quyết định phạm vi ngày **06/12/2026** xác định AI Tutor chỉ hỏi trên tài liệu TEXT, PDF có chữ, Markdown, JSON và DOCX. VTT/SRT là phụ đề của trình phát, không còn là nguồn hỏi đáp hoặc liên kết nhảy tới mốc video của AI Tutor; AI Quiz Generator nằm ngoài phạm vi này. Một số dòng cũ trong BRD, SRS, STATUS và checklist vẫn nhắc VTT/timestamp hoặc mục tiêu SSE dưới 3 giây. Kế hoạch M7 ghi quyết định mới: chủ dự án chấp nhận khoảng 5 giây cho đoạn SSE đầu trong luồng local, dựa trên **một mẫu** chứ không phải p95. Khi trình bày, nêu rõ mốc quyết định và giới hạn phép đo thay vì đọc các dòng cũ như trạng thái hiện tại.

### 33. Nên demo và kết luận thế nào cho đúng mức bằng chứng?

Demo một học viên có quyền hỏi tài liệu đã `READY`, mở trích dẫn, hỏi một câu thiếu chứng cứ để thấy `ABSTAINED`, rồi cho xem trạng thái chỉ mục và quota. Nếu demo SSE, giải thích chữ đang chạy là tạm thời cho tới `final`. Kết luận: **luồng chức năng đa dịch vụ đã chạy ở local và có phép đo để chọn cấu hình RAG; đánh giá độc lập về nội dung, tải bền vững và vận hành production vẫn đang mở**. Không dùng riêng điểm Hit@8, một câu trả lời có citation hoặc một đợt 20 yêu cầu để khẳng định AI luôn đúng hay hệ thống đã đạt SLA.

### 34. Đã chọn Pinecone thay pgvector chưa?

**Chủ dự án đã chốt dùng pgvector exact cho AI Tutor; không chuyển mặc định sang Pinecone.** Hai adapter đã được so trên cùng 5.763 vector từ 18 tài liệu và 270 ca đã duyệt. Trên tập test, cả hai đạt Hit@8 113/116 và evidence recall 0,944; pgvector local có p95 99,02 ms, Pinecone AWS từ máy local 379,71 ms. Khác biệt mạng/vùng triển khai có ảnh hưởng nên đây chưa phải kết luận về hiệu năng production. Luồng public qua Gateway trên pgvector đã qua smoke quyền, hỏi đúng khóa, hỏi chéo hai chiều, citation, SSE, quota và gửi lặp. Pinecone chỉ còn là phương án xem xét lại nếu có yêu cầu mới và hoàn tất kiểm thử cutover qua Gateway, đo tải cùng vùng. Xem [báo cáo hai vector database](../evaluation/vector-databases.md).

### 35. Nếu giảng viên hỏi về các ca lỗi hoặc lách quyền thì đã kiểm thử đến đâu?

Trên Gateway local sau pull `dev-2`, học viên không ghi danh khóa nhận 403; không đọc được hội thoại của người khác (404); hỏi kiến thức khóa B trong A hoặc ngược lại đều `ABSTAINED` không trích dẫn trong hai câu demo. Bài tuần tự chưa mở bị từ chối khi chỉ định `lessonId` (403), và câu hỏi về nội dung bài đó khi không chỉ định bài cũng `ABSTAINED`. Nguồn mới được trích dẫn sau khi `READY`; hỏi giá trị chỉ còn ở phiên bản cũ sau khi sửa nguồn thì từ chối trả lời, và xóa nguồn làm số nguồn `READY` giảm. Khóa lưu trữ, ghi danh hoàn tất, khóa hết hạn và bài thi chính thức đang chạy cũng chặn chat; mini quiz không khóa. Quota chạm giới hạn trả 429 cho câu mới nhưng vẫn cho phép gửi lại cùng khóa idempotency. [Bảng kiểm thử chi tiết](../evaluation/chat-access-edge-cases.md) phân biệt HTTP thực qua Gateway với test tự động và nêu rõ các giới hạn còn mở.

### 36. Nhóm dùng kỹ thuật gì để đáp ứng yêu cầu phi chức năng?

Với AI Tutor, **chất lượng và cách ly kiến thức** dựa vào RAG có phạm vi khóa/bài học/phiên bản và kiểm tra citation; **hiệu năng** dùng pgvector exact ở quy mô hiện tại, embedding theo lô, giới hạn truy vấn Jina đồng thời và SSE; **tin cậy** dùng outbox → RabbitMQ → job bền vững, retry có giới hạn, kiểm tra `/readyz`; **bảo mật** dùng JWT ở Gateway, kiểm tra quyền tại core LMS mỗi lượt, assertion nội bộ ngắn hạn, quota và idempotency. Các kỹ thuật này đã có test và số đo local, nhưng **p95 truy xuất ở 20.000 đoạn, availability/RPO/RTO production, chi phí thực và đánh giá câu trả lời độc lập vẫn chưa được chứng minh đạt mục tiêu**. [Tài liệu NFR](non-functional-requirements-guide.md) giải thích cơ chế, số đo và cách trả lời từng câu hỏi.

## Tài liệu đối chiếu

[Cấu hình RAG và kết quả kiểm tra](../evaluation/rag-configuration.md) · [So sánh embedding](../evaluation/embedding-models.md) · [Chiến lược truy xuất](../evaluation/retrieval-strategies.md) · [So sánh mô hình sinh](../evaluation/generation-providers.md) · [So sánh vector database](../evaluation/vector-databases.md) · [Yêu cầu phi chức năng](non-functional-requirements-guide.md) · [Kiến trúc](architecture.md) · [Tiến độ và các mục còn mở](../IMPLEMENTATION_PLAN.md).
