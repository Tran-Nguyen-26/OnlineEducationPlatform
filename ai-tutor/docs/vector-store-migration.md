# Chuyển AI Tutor từ pgvector sang Pinecone

**Trạng thái 06/12/2026:** Adapter Pinecone đã có và 7 test vector store chạy qua PostgreSQL với Pinecone HTTP fake đã đạt. Local hiện chưa có `PINECONE_API_KEY` hoặc `PINECONE_INDEX_HOST`; chưa có phép thử Pinecone thật, chưa chuyển `VECTOR_STORE` và chưa sao chép vector. Hệ thống demo vẫn dùng pgvector.

## Vì sao cần đo trước khi chuyển

Benchmark 20.000 chunk của truy vấn `exact` hiện tại có p95 748 ms tuần tự vì SQL xếp hạng toàn bộ tập đủ điều kiện. Kết quả đó chứng minh **truy vấn hiện tại chậm**, không chứng minh mọi cấu hình pgvector đều không phù hợp cho nhiều khóa. HNSW có kết quả 97,7 ms tuần tự trên dữ liệu tổng hợp nhưng còn vấn đề chất lượng khi lọc nhiều khóa và p95 đồng thời. Pinecone là một phương án cần thử trên cùng dữ liệu, cùng bộ query và cùng yêu cầu cách ly/thu hồi nguồn; nó thêm chi phí đọc/ghi/lưu trữ và mạng. Các số liệu này là checkpoint cũ; xem [kế hoạch hiện tại](../IMPLEMENTATION_PLAN.md) để biết các mục còn mở.

## Điều kiện trước khi đổi

1. Tạo một Pinecone index **dense, cosine, 1024 chiều** phù hợp Jina đang dùng. Ghi lại index host HTTPS, vùng triển khai, namespace và chính sách chi phí; thêm key/host vào `ai-tutor/.env.local`, không đưa key vào Git/chat. `VECTOR_STORE` vẫn giữ `pgvector` cho đến bước cắt qua.
2. Sao lưu M7 PostgreSQL và object học liệu M2. Chọn một `AI_TUTOR_EMBEDDING_SPACE_KEY` **mới** cho đợt Pinecone, dù giữ cùng Jina model, để có thể chuẩn bị và kiểm thử song song với không gian cũ. Không trộn vector của hai cấu hình.
3. Dừng worker của không gian cũ khi seed job cho không gian mới. Hàng job hiện chưa gắn destination space nên không hỗ trợ hai nhóm worker khác space cùng tiêu thụ hàng đợi. Theo [runbook hiện có](provider-migration-runbook.md), preview rồi mới `--apply` re-embedding seed; worker mới đọc lại nguồn/phiên bản hiện hành từ M2 và upsert vào Pinecone. Hòa giải các nguồn thiếu/FAILED từ M2 sau seed.
4. Trước khi chuyển public API, kiểm tra Pinecone thật: `/readyz`, số vector/revision hiện hành, truy vấn đúng khóa và bài đã mở, 100 truy vấn đa ghi danh, sửa/ẩn/xóa nguồn, replay citation cũ, kết quả Recall@5/MRR@5 trên dataset mới, p50/p95 tại nhiều khóa và 20.000 chunk, chi phí/1.000 truy vấn.
5. Chỉ khi tất cả tiêu chí đạt, chuyển M7 API sang `VECTOR_STORE=pinecone` và space mới; giữ pgvector/space cũ để rollback. Không xóa vector cũ trước khi thời hạn backup và rollback được chốt.

## Kết quả cần ghi để quyết định

So sánh cùng bộ câu hỏi và nguồn giữa pgvector exact, pgvector HNSW và Pinecone: Recall@5, MRR@5, số ca sai khóa/sai phiên bản, thời gian vector query p50/p95, thời gian chat p50/p95, tỷ lệ lỗi, chi phí lưu trữ và truy vấn. Việc chuyển store **không** giải quyết 429 từ Jina/Groq; hai provider này vẫn phải được đo riêng.

**Bước đang chờ thông tin:** Pinecone API key và index host thật trong `.env.local`. Khi có đủ hai giá trị, chạy migration trên bản local có thể rollback, không đổi thẳng production.
