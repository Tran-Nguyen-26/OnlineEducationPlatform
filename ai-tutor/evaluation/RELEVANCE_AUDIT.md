# Rà soát trang trả về cho 40 câu trong phạm vi — 26/11/2026

Mỗi câu có năm chunk truy hồi đã lưu. Đối chiếu câu hỏi, ý trả lời và văn bản
chunk thực tế; chỉ thêm một trang khi trang đó tự nó đủ thông tin để trả lời.
Các trang mới dưới đây được người thực hiện rà soát từ văn bản đã lập chỉ mục;
`in-07` (#16 trang 5) đã được chủ dự án xác nhận riêng trước đó. Các nhãn gốc
40 câu đã được chủ dự án duyệt. Bản chứa toàn văn các chunk đã kiểm tra nằm ở
`evaluation/runs/all-40-top5-audit.json` và được Git bỏ qua.

Chủ dự án xác nhận toàn bộ 18 trang nguồn tương đương trong bảng dưới vào
05/12/2026. Việc xác nhận nhãn không thay đổi kết quả truy hồi hay câu trả lời
đã lưu; bộ 40 câu vẫn là tập dùng trong quá trình phát triển, không phải holdout.

| Câu | Trang tương đương thêm | Hạng trong top 5 | Nội dung xác nhận |
| --- | --- | ---: | --- |
| in-02 | #13 / 1 | 1 | Định nghĩa chunk là đoạn nhỏ chia từ tài liệu lớn trước khi nhúng và lưu. |
| in-06 | #12 / 7 | 4 | BGE-M3 tạo vector cho cả tài liệu và câu hỏi. |
| in-16 | #13 / 9 | 1 | Bảng và nhận xét cho Recursive đạt Hit@1 4/5. |
| in-18 | #14 / 3 | 1 | Câu gần nghĩa được biểu diễn bằng vector gần nhau. |
| in-21 | #13 / 12 | 5 | Trang nêu cả overlap và Parent–Child để giữ bối cảnh. |
| in-22 | #12 / 18 | 4 | Kết quả norm của các document vector là 1,0. |
| in-23 | #14 / 10 | 5 | Mã ví dụ dùng ngưỡng 0,3. |
| in-25 | #16 / 5 | 1 | Định nghĩa Collection và Point cùng vector/payload. |
| in-26 | #15 / 11 | 1 | Ví dụ lọc theo category trong payload. |
| in-26 | #16 / 3 | 2 | Định nghĩa lọc theo metadata có cấu trúc như chủ đề và năm. |
| in-27 | #14 / 5 | 2 | Cosine đo góc/hướng giữa vector; độ dài không quyết định góc. |
| in-28 | #12 / 7 | 1 | BGE-M3 nhúng cả đoạn tài liệu và câu hỏi trong cùng ví dụ Qdrant. |
| in-29 | #16 / 10 | 2 | PointStruct đóng gói Text, Metadata và Vector. |
| in-30 | #15 / 10 | 3 | Ví dụ query_filter giới hạn category `ChuyenNhuong`. |
| in-31 | #15 / 11 | 1 | `set_payload` sửa metadata phụ trợ, ví dụ trường câu trả lời. |
| in-33 | #12 / 6 | 2 | Chất lượng/sai sót của nội dung truy xuất ảnh hưởng độ tin cậy câu trả lời. |
| in-35 | #15 / 5 | 1 | HNSW duyệt đồ thị theo tầng để thu hẹp vùng tìm kiếm. |
| in-38 | #16 / 10 | 2 | Mã tạo payload index cho `topic` và `issuance_year`. |

Các trang sau **không** được thêm dù có chủ đề gần câu hỏi:

| Câu | Trang | Vì sao chưa đủ |
| --- | --- | --- |
| in-21 | #13 / 6 | Nói Parent–Child nhưng không nêu overlap, trong khi câu hỏi yêu cầu hai kỹ thuật. |
| in-29 | #16 / 5 | Định nghĩa Point có vector/payload, không nêu bộ ba Text–Metadata–Vector của PointStruct. |
| in-36 | #15 / 4 | Nhắc PostgreSQL và extension pgvector trong bối cảnh rộng, không trực tiếp trả lời quan hệ được hỏi trong bảng so sánh. |
| in-37 | #16 / 5 | Định nghĩa Point với id/vector/payload, thiếu phần text của ví dụ PointStruct. |
| in-40 | #13 / 12 | Nói mất bối cảnh khi chia chunk, không phải hạn chế của top-k=1 trong bảng thử nghiệm. |

Sau khi thêm 18 trang ở 17 câu và giữ nguồn #16 / 5 mà chủ dự án đã xác nhận
cho `in-07`, chấm lại **cùng kết quả truy hồi đã lưu** cho Recall@5 **37/40 =
0,925** và MRR@5 **0,7404**. Trước đợt rà này là 32/40 = 0,800 và 0,5542.
Không có thay đổi nào đối với embedding, pgvector hay thuật toán truy hồi.
Ba câu còn chưa có nguồn được chấp nhận trong top 5: `in-36`, `in-37`, `in-40`.

Kết quả này đạt hai ngưỡng số học của mục N1 trên 40 câu hiện tại. Nó chưa đo
độ đúng câu trả lời, groundedness hoặc hiệu năng ở 20.000 chunk; các trang mới
cũng chưa được kiểm tra độc lập trên bộ holdout. Không dùng chính 40 câu này
để chọn tham số rồi tuyên bố một kết quả chất lượng không thiên lệch.
