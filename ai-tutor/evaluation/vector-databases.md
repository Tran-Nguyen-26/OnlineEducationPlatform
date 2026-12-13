# Đánh giá pgvector và Pinecone cho AI Tutor — 13/12/2026

## Kết luận hiện tại

**Quyết định đã được chủ dự án chốt: dùng pgvector exact cho AI Tutor.** Sau phép thử nhỏ ban đầu, hai adapter đã được đo trên **cùng 5.763 vector từ 18 tài liệu/3 khóa** và cùng 120 ca dev/150 ca test đã duyệt. Pinecone giữ nguyên Hit@8 và evidence recall trong phép đo này, nhưng thay một tập top 8 ở mỗi split và có p95 truy vấn cao hơn từ máy local. Chưa có phép đo cùng vùng AWS, tải nhiều khóa đồng thời hoặc đường chat public với Pinecone; vì vậy không chuyển mặc định. Chỉ xem xét lại nếu có yêu cầu mới và các cổng dưới đây đạt.

Pinecone không thay toàn bộ PostgreSQL của M7: hội thoại, phiên bản nguồn, công việc lập chỉ mục và kiểm tra quyền/citation vẫn ở PostgreSQL. `PineconeStore` dùng metadata của Pinecone để tìm ứng viên, rồi **kiểm tra lại từng ID trên PostgreSQL** trước khi trả về. [Adapter](../src/oep_ai_tutor/search/pinecone_store.py) · [Runbook chuyển đổi](../docs/provider-migration-runbook.md).

## Bằng chứng kiểm thử cách ly khóa

### Luồng public trên cấu hình đã chọn (pgvector exact)

Ngày 13/12/2026, sau khi fast-forward `dev-2` tới `9356d5a`, dựng lại Gateway, core LMS, RabbitMQ, worker và AI Tutor trên hai database thử nghiệm sạch. Hai khóa Python và tiếng Anh có 8/8 nguồn `READY`. Script [public_chat_access_smoke.py](scripts/public_chat_access_smoke.py) chạy **32/32 kiểm tra đạt** qua Gateway với học viên ghi danh cả hai khóa và một học viên chỉ ghi danh Python:

- Người không ghi danh khóa tiếng Anh nhận 403 ở status, quota, danh sách và tạo hội thoại.
- Người khác và đường dẫn khóa sai không đọc/gửi được vào hội thoại của chủ sở hữu (404); payload lạ và idempotency key sai bị từ chối (400).
- Câu hỏi đúng phạm vi ở cả hai khóa trả `ANSWERED` kèm citation. Hỏi kiến thức tiếng Anh trong hội thoại Python và hỏi kiến thức Python trong hội thoại tiếng Anh đều `ABSTAINED`, không có citation.
- Gửi lại cùng idempotency key trả cùng assistant message và không tăng quota lần nữa; đổi nội dung với cùng key nhận 409. SSE có sự kiện `final`; chủ sở hữu xóa hội thoại xong nhận 404 khi đọc lại.

Các ca biên bổ sung qua Gateway gồm bài học bị khóa, nguồn thêm/sửa/xóa, lưu trữ và hết hạn khóa, enrollment hoàn tất, khóa thi xuyên khóa, mini quiz và biên quota. Xem [báo cáo kiểm thử luồng hỏi đáp](chat-access-edge-cases.md). Đây là smoke trên học liệu demo với provider đang cấu hình, không phải 100 câu trả lời public hay kiểm thử Pinecone sau chuyển đổi. Bộ M7 980/980 và các test Java liên quan chạy sau pull bao phủ thêm trạng thái nguồn, quyền bài học, phiên bản, exam lock, quota và xử lý lỗi ở mức tự động. Việc đo tải cùng vùng và kiểm thử cutover Pinecone qua Gateway vẫn là cổng mở.

| Phép thử | Kết quả | Giới hạn |
| --- | --- | --- |
| Học viên không ghi danh khóa đích gửi vào hội thoại của học viên có quyền qua Gateway, kiểm thử trước đó | 100/100 HTTP 403; không có câu trả lời | Bị chặn trước truy xuất; không chứng minh học viên ghi danh đồng thời hai khóa sẽ không bị lẫn tri thức. |
| Học viên ghi danh hai khóa, truy vấn pgvector có scope từ Gateway, kiểm thử trước đó | 100/100 truy vấn trả nguồn đúng khóa/phiên bản | Truy vấn vector, chưa phải 100 câu trả lời public qua mô hình. |
| Test hợp đồng `PgvectorStore` và `PineconeStore` với Pinecone HTTP giả, chạy lại sau pull `dev-2` commit `9356d5a` | 69/69 test liên quan đạt; toàn bộ M7 đạt 980/980 với PostgreSQL và RabbitMQ thử nghiệm; core LMS access/controller/proxy 24/24 | Pinecone giả không đo network hay tính nhất quán của dịch vụ thật. |
| Adapter thật: pgvector local và Pinecone serverless, 10 vector tổng hợp mỗi khóa cộng hai vector ở bài bị khóa | 100/100 top-5 **cùng tập ID**; 0 nguồn sai khóa/bài bị khóa; cả hai loại nguồn cũ và khóa ẩn | Một lần chạy, vector tổng hợp, không qua Gateway/LLM và không đo chất lượng trả lời trên tài liệu thật. |

Phép đo adapter thật tạo PostgreSQL database và Pinecone namespace tạm riêng, chờ vector xuất hiện rồi chạy 100 truy vấn luân phiên khóa A/B theo 25 hướng vector tổng hợp. Nó đã xóa namespace và database tạm sau khi chạy; index thử nghiệm `oep-m7-eval-20261213` vẫn tồn tại nhưng không chứa dữ liệu từ phép đo. Mã tái lập: [compare_vector_stores_live.py](scripts/compare_vector_stores_live.py).

Lệnh đã chạy sau khi cập nhật `dev-2`: `uv run --no-sync python -m pytest -q tests/test_pgvector_store.py tests/test_evaluation_cross_course.py tests/test_evaluation.py tests/test_chat_routes.py tests/test_index_worker.py tests/test_mistake_review.py tests/test_security.py tests/test_qa_indexing_and_search.py` → **69 passed**; `uv run --no-sync python -m pytest -q` với hai biến test PostgreSQL/RabbitMQ → **980 passed**; `mvn -pl core-lms-service -am "-Dtest=AiTutorAccessPolicyTest,AiTutorControllerTest,AiTutorProxyServiceTest" "-Dsurefire.failIfNoSpecifiedTests=false" test` → **24 passed**.

## Độ trễ và chi phí

### Phép đo cặp trên corpus thật

Script [compare_vector_stores_corpus.py](scripts/compare_vector_stores_corpus.py) dùng cùng vector Jina 1.024 chiều và cùng câu hỏi cho pgvector exact trong PostgreSQL local và Pinecone serverless `us-east-1`. Nó nạp **5.763 vector** bằng 116 request Pinecone theo lô trong **71,716 giây**; đợi số vector trong namespace và top 8 từng khóa xuất hiện trước khi đo. Chỉ vector và UUID giả danh rời máy; văn bản nguồn/câu hỏi không được gửi tới Pinecone. Kết quả tổng hợp lưu dưới `evaluation/results/retrieval/vector-stores-corpus-2026-12-13.json` (ignored, không commit dữ liệu riêng).

| Tập/chỉ số | pgvector exact | Pinecone serverless |
| --- | ---: | ---: |
| Dev Hit@8 / số câu trả lời được | 90/91 | 90/91 |
| Dev evidence recall / MRR | 0,978 / 0,8262 | 0,978 / 0,8244 |
| Dev truy vấn p50 / p95 | 96,36 / 305,77 ms | 366,01 / 474,08 ms |
| Test Hit@8 / số câu trả lời được | 113/116 | 113/116 |
| Test evidence recall / MRR | 0,944 / 0,7979 | 0,944 / 0,7979 |
| Test truy vấn p50 / p95 | 56,65 / 99,02 ms | 327,38 / 379,71 ms |
| Tập top 8 giống nhau | mốc tham chiếu | 119/120 dev; 149/150 test |

Khác biệt top 8 xảy ra ở một ca toán dev và một ca ML test; không làm đổi Hit@8/recall ở báo cáo tổng hợp. Thứ tự top 8 giống hoàn toàn ở 117/120 dev và 139/150 test. Một lần chạy tuần tự không xác lập percentile vận hành: p95 pgvector dev 305,77 ms khác xa test 99,02 ms trong cùng phiên, cho thấy thứ tự chạy/trạng thái cache ảnh hưởng đáng kể. Pinecone còn có độ trễ mạng từ Windows tới AWS. Nạp theo lô ở script **không phản ánh worker hiện tại**, vốn upsert một vector mỗi HTTP request; không dùng 71,716 giây để hứa thời gian nạp production.

### Phép đo nhỏ về cách ly A/B

| Chỉ tiêu | pgvector exact local | Pinecone serverless AWS `us-east-1` |
| --- | ---: | ---: |
| Truy vấn adapter p50, 100 lượt | 26,85 ms | 292,71 ms |
| Truy vấn adapter p95, 100 lượt | 51,58 ms | 313,88 ms |
| Top-5 khác pgvector trong phép thử nhỏ | mốc tham chiếu | 0/100 |

Thời gian trên gồm kiểm tra PostgreSQL trong adapter; Pinecone còn có chuyến đi Internet từ máy local. Đây là **quy mô 22 vector tổng hợp**. Benchmark pgvector exact 20.000 đoạn trước đó đạt p95 748,279 ms tuần tự và 9.452,510 ms với 20 worker truy vấn; chưa có phép đo Pinecone cùng 20.000 đoạn hoặc hai backend dưới tải đồng thời cùng vùng. Cả hai chưa được chứng minh đạt mục tiêu p95 150 ms ở tải đích. [Benchmark pgvector trước đó](../IMPLEMENTATION_PLAN.md).

Pinecone tính dung lượng, read units, write units và egress; gói Starter hiện công bố tối đa 2 GB lưu trữ, 1 triệu read units và 2 triệu write units/tháng. Mỗi truy vấn tối thiểu 0,25 read unit; mỗi lần upsert tối thiểu 5 write units. Adapter hiện upsert **một vector mỗi yêu cầu**, vì vậy riêng mức tối thiểu cho 20.000 vector là khoảng **100.000 write units**, chưa kể ghi lại, lưu trữ và egress. Đây là ước tính đơn vị sử dụng, **không phải hóa đơn**. Gói Standard có mức chi tối thiểu 50 USD/tháng. Giá và hạn mức phải xác nhận lại lúc triển khai. [Bảng giá Pinecone](https://www.pinecone.io/pricing/).

## Ưu điểm, rủi ro và điều kiện chuyển

- **pgvector:** đang chạy và đã có đường demo đầy đủ, giữ dữ liệu/vector cùng vùng PostgreSQL, truy xuất exact có kết quả xác định. Ở 20.000 vector tổng hợp, truy vấn exact hiện chưa đạt mục tiêu 150 ms; HNSW đã thử nhưng chưa qua tải nhiều khóa. Cần vận hành Postgres/vector index khi mở rộng. [Tài liệu pgvector](https://github.com/pgvector/pgvector).
- **Pinecone:** dịch vụ vector được quản lý, không cần tự vận hành chỉ mục vector; adapter hiện lọc khóa/bài/space/phiên bản và tái xác nhận bằng PostgreSQL. Phụ thuộc kết nối và tài khoản Pinecone, có read/write/egress riêng. Pinecone công bố **eventual consistency**: ghi thành công có thể chưa hiện ngay trong truy vấn; worker cần xác nhận khả năng truy vấn trước khi công bố nguồn `READY` nếu muốn cùng ý nghĩa sẵn sàng như pgvector. [Pinecone data freshness](https://docs.pinecone.io/guides/data/check-data-freshness).
- **Hiệu quả adapter hiện tại:** mỗi vector là một HTTP upsert; truy vấn chia danh sách phiên bản `READY` thành nhóm 100 ID, mỗi nhóm gọi Pinecone một lần. Cần batch upsert và đo số request/kích thước metadata khi số tài liệu tăng. Metadata Pinecone chỉ là bộ lọc tăng tốc; PostgreSQL vẫn là nguồn quyền và phiên bản cuối cùng.

Trước khi chuyển traffic thật: (1) provision index dense/cosine đúng chiều và vùng triển khai; (2) dùng **embedding space mới** để lập chỉ mục lại, dừng worker cũ vì job queue chưa gắn đích space; (3) so cùng tập câu hỏi đã duyệt về Hit/Recall/MRR, citation và 100 truy vấn/câu hỏi nhiều khóa; (4) thử sửa/xóa/ẩn khóa, replay, độ trễ p50/p95 và lỗi provider qua Gateway; (5) kiểm tra chi phí và phương án quay lại pgvector. Giữ PostgreSQL cùng cấu trúc M7 và bản sao lưu cũ trong suốt giai đoạn này. [Runbook](../docs/provider-migration-runbook.md).

### Cách tái lập phép đo nhỏ

Sau khi có index Pinecone `dense`, `cosine`, 1.024 chiều và đặt ba biến môi trường `AI_TUTOR_TEST_DATABASE_URL` (database pgvector **có quyền tạo database tạm**), `PINECONE_API_KEY`, `PINECONE_INDEX_HOST` (HTTPS origin):

```powershell
cd ai-tutor
uv run --no-sync python evaluation/scripts/compare_vector_stores_live.py --queries 100 --vectors-per-course 10
```

Script chỉ nạp vector tổng hợp, xóa namespace và database tạm, in số liệu tổng hợp mà không in khóa API hay nội dung học liệu.
