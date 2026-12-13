# AI Tutor embedding model evaluation — 11 December 2026

## Selected configuration

Keep **Jina `jina-embeddings-v5-text-small`, 1,024 dimensions** with the previously selected 3,000-character chunks, 300-character overlap, exact course-scoped cosine retrieval, top 8 and the current tutor prompt/DeepSeek Flash. Jina has the best measured full-corpus retrieval and correct-response count among the two hosted candidates. Neither local candidate improves both evidence recall and latency on the available CPU. The embedding API adds little estimated cost beside answer generation. No production model or index was changed by this evaluation.

This is the best-supported choice for the **current 18-document corpus and CPU-based deployment**, not a claim of universal model superiority. BGE-M3 and Qwen were measured on the complete DSA/ML courses but not on the 5,641-chunk mathematics course, and their GPU serving cost/performance was not measured. A production GPU deployment or strict data-residency requirement could warrant a new comparison.

## Decision rule

Select on the approved development split. Prefer a model only if it improves retrieval of approved course evidence without a material loss in query latency, indexing throughput, operational reliability or total cost. Keep the held-out test split for the selected setting. Embedding metrics do not measure final answer correctness; the separate generation evaluation remains necessary.

## Reproducible setup

- Same frozen 18-document, three-course corpus and 120 development cases for hosted models. The production parser yields 5,763 chunks at 3,000 characters/300 overlap, representing 3,644 unique texts. All candidates use 1,024-dimensional vectors, exact cosine ranking within the requested course and top 8. This fixes chunking, retrieval algorithm and context size while comparing model choice. Jina's full development rankings were recomputed on 11 December from cached provider vectors; its direct query latency was measured anew.
- The corpus manifest SHA-256 is `b2ea538b9d230a473ba7168956aeed7d3d1fb52b6d497c4c1b1f039d5f528ee8`; the development JSONL SHA-256 is `b8923227be50f5f90f87aa43531414e4e4543e0716602116fab168707bc868d2`.
- The complete DSA and ML course subset has 122 chunks (118 unique), 80 cases and 60 answerable cases included in Hit@8/MRR. The mathematics course alone has 5,641 chunks, so a DSA/ML result cannot establish overall quality.
- The exported chunk list used by local encoders was checked for exact content and order equality against a fresh production-parser run (5,763/5,763 identical chunks). Vector checkpoint hashes were verified before scoring.
- Jina v5 text small uses `retrieval.query`/`retrieval.passage`; Gemini Embedding 001 uses `RETRIEVAL_QUERY`/`RETRIEVAL_DOCUMENT`; Qwen3 uses its documented `query` prompt; BGE-M3 uses dense vectors. Vectors are L2-normalized for cosine scoring. A model change requires re-embedding the whole index.
- Hit@8 is the fraction of answerable cases with at least one approved evidence span in top 8. Evidence recall averages the fraction of all listed spans found. MRR rewards higher rank for the first span. The 0.15 best-score gate is shown separately; its threshold is not assumed transferable between embedding spaces.
- Local models run on the available 4-core Intel i5-1135G7 CPU with 8 GB RAM and no GPU. Their timing reflects this machine, not a production GPU. Gemini free-tier quota exhaustion is recorded as an availability/capacity result, not a retrieval-quality failure.
- The downloaded model-card revisions were BGE-M3 `5617a9f61b028005a4858fdac845db406aefb181` and Qwen3-Embedding-0.6B `97b0c614be4d77ee51c0cef4e5f07c00f9eb65b3`. Local model weights and Python environment are stored on E:; neither is committed.

Raw case ranks, vector checkpoints and timing JSON are in ignored `evaluation/results/retrieval/`; the corpus and dataset are private. Reproduce with `evaluation/scripts/compare_embedding_models.py` and `evaluation/scripts/encode_local_embedding_probe.py` plus `score_local_embedding_probe.py`.

## Development results

| Model | Scope | Hit@8 | Evidence recall | MRR | Query latency | Indexing and availability |
| --- | --- | ---: | ---: | ---: | --- | --- |
| Jina v5 text small | All three courses, 91 answerable | 0.989 | 0.978 | 0.8262 | Paired direct API, 9 warm queries: p50 0.321 s, p95 0.337 s | Complete cached baseline |
| Gemini Embedding 001 | All three courses, 91 answerable | 0.967 (88/91) | 0.9505 | 0.8014 | Same 9 warm queries: p50 0.361 s, p95 0.410 s | Complete after four free-tier key checkpoints |
| Jina v5 text small | DSA + ML, 60 answerable | 1.000 | 1.000 | 0.8260 | Same API sample above | Fresh 118-passage API indexing: 4.76 s, 39,332 provider tokens |
| Gemini Embedding 001 | DSA + ML, 60 answerable | 1.000 | 1.000 | 0.8357 | Same API sample above | Complete on these two courses |
| BGE-M3 dense | DSA + ML, 60 answerable | 0.9833 (59/60) | 0.9750 | 0.8358 | CPU single-query p50 0.914 s, p95 2.310 s, 80 cases | 118 unique passages: 821.5 s CPU |
| Qwen3-Embedding-0.6B | DSA + ML, 60 answerable | 1.000 (60/60) | 0.9833 | 0.8600 | CPU single-query p50 1.862 s, p95 4.636 s, 80 cases | 118 unique passages: 1,870.5 s CPU |

On DSA, Jina/Gemini MRR is 0.7861/0.8742; on ML it is 0.8659/0.7972. Gemini's aggregate MRR advantage is only 0.0097. A paired 10,000-resample bootstrap over 60 answerable cases gives a 95% interval of **−0.0472 to +0.0647** for Gemini minus Jina, with 8 Gemini wins, 7 Jina wins and 45 ties. This sample does not establish a quality improvement.

On the full dev set, the mathematics course is decisive for this deployment: Jina/Gemini Hit@8 is **30/31 versus 28/31**, and MRR is **0.8266 versus 0.7349**. Overall Gemini minus Jina MRR is −0.0248 with a paired 10,000-resample 95% bootstrap interval of **−0.0855 to +0.0327**; evidence-recall difference is −0.0275 (interval **−0.0659 to +0.0055**). These small-sample intervals include zero, so they do not prove a universal model ranking; they also provide no quality case for replacing the incumbent Jina model. Gemini misses three answerable dev cases at top 8 while Jina misses one, with different missed-case IDs.

Language slices are also checked because the tutor serves Vietnamese and English questions. For 65 Vietnamese questions, Jina/Gemini Hit@8 is **65/65 versus 64/65** and MRR **0.8333 versus 0.8412**. For 26 English questions, it is **25/26 versus 24/26** and MRR **0.8084 versus 0.7019**. These are small, overlapping course slices and should not be read as a general multilingual benchmark.

The paired direct query probe used ten identical approved questions with alternating request order; all 20 API calls succeeded. The first call to each host included connection setup (Jina 1.753 s; Gemini 0.838 s). Excluding that first call, the other nine yielded the warm p50/p95 values above. This is a small sequential sample, not a 20-chat end-to-end load test. The separate 12-call Jina probe had p50/p95 of 0.343/0.484 seconds including its first call.

## Answer quality with a fixed generator

The same production prompt, DeepSeek Flash, 3,000/300 chunking, 1,024 dimensions, top 8 and 0.15 gate were run on the same 108 eligible dev cases with only the embedding model changed. Each run was judged against only its supplied excerpts by the same model-based judge. Raw outputs, tokens and paired statuses are in `evaluation/results/generation_eval/dev-embedding-*.jsonl` and `embedding-jina-gemini-paired-2026-12-11.json` (ignored local artifacts).

| Retrieval model | Correct response status | Grounded answered | Complete key points | Generation p95 | Gen USD/1,000, peak miss estimate |
| --- | ---: | ---: | ---: | ---: | ---: |
| Jina | **105/108** | **88/91** | **79/91** | 4.905 s | $1.1002 |
| Gemini | 99/108 | 86/89 | 78/89 | 4.382 s | $1.0835 |

On the eight cases with different status correctness, Jina wins seven and Gemini one. Among 86 cases both models answered and the judge scored, groundedness has three Jina wins, two Gemini wins and 81 ties; key-point completeness has nine wins each and 68 ties. Gemini's generation-only estimated token bill is about 1.5% lower in this sample, while it loses six correct statuses. The generation latency also reflects differing retrieved text and non-deterministic provider timing; it is not an embedding-service latency measure. The judge is not independent human review.

## Local CPU candidates

BGE-M3 loses one Hit@8 case and 0.025 evidence recall versus Jina on the paired DSA/ML subset. Its MRR is 0.0098 higher, but a paired 10,000-resample bootstrap interval for the MRR difference is **−0.0463 to +0.0672** (6 BGE wins, 11 Jina wins, 43 ties); the ranking gain is not established. Its measured query p95 is 2.310 s on 80 CPU queries versus 0.337 s on nine warm Jina API queries, and encoding the same 118 passages took 821.5 versus 4.76 seconds. The query samples and serving hardware differ; the measurements establish that the available CPU is a poor production host, not that BGE-M3 cannot perform well on a GPU.

Qwen finds at least one evidence span in all 60 DSA/ML cases, as Jina does, but its complete-evidence rate is 0.9667 versus Jina's 1.000 and its average evidence recall is 0.9833 versus 1.000. Qwen's MRR gain is 0.0340, with a paired 10,000-resample 95% bootstrap interval of **−0.0089 to +0.0814** (8 Qwen wins, 8 Jina wins, 44 ties). It has no established retrieval advantage on this subset and requires 1,870.5 seconds to encode the same 118 passages on this CPU, versus 4.76 seconds through Jina's API. Its query p95 is 4.636 seconds on 80 CPU queries, versus 0.337 seconds on nine warm Jina API queries. The local CPU and remote service timings represent deployment choices, not equal-hardware model speed.

## No-answer gate and locked test

The current 0.15 threshold rejects **0/8** DSA/ML unanswerable cases for both Jina and Gemini; this threshold is not an effective standalone no-answer detector on these cases. A provider switch requires separate threshold calibration on development data and a locked test.

The fixed, existing Jina configuration was rescored on the held-out test split from its cached provider vectors **after** the dev comparisons: **113/116** answerable cases hit at top 8, evidence recall **0.944**, complete-evidence rate **0.9138**, MRR **0.7979**. No candidate model or threshold was chosen from that test output. Its 0.15 gate rejected **0/15** unanswerable test cases on score alone; answer abstention therefore depends on the separate tutor logic and generator. The raw fixed-setting rerun is `evaluation/results/retrieval/test-jina-embedding-final-rerun-2026-12-11.json`.

## Cost and capacity method

The 18-document corpus previously yielded an estimated 435,384 Jina embedding tokens from a 53-passage provider-reported sample, scaled by chunk characters. This is an estimate, not invoiced usage. A fresh API measurement on the 118 unique DSA/ML passages used **39,332 provider-reported tokens** and **4.763 seconds** across four synchronous requests of at most 32 passages; its token charge at the previously documented **$0.05/million-token Jina package equivalent** is about **$0.0020**. At that same assumed unit rate, one full index is about **$0.022**; Gemini's published paid Standard/Batch rates are **$0.15/$0.075 per million input tokens**, or roughly **$0.065/$0.033** if its tokenizer yields the same count. The actual Gemini token count and account tier were not returned by the embedding calls, so those dollar figures are illustrative. The vector payload alone is 5,763 × 1,024 × 4 bytes = **23.6 MB** for all four models, excluding database index overhead.

The 12 direct Jina queries used 1,096 provider-reported tokens in total (91.3 average). At the same assumed Jina price, 1,000 similarly sized queries cost about **$0.0046** in embeddings. Gemini would cost about **$0.0137** at Standard price if token counts match. API embedding cost is therefore small relative to the existing DeepSeek generation estimate of about $1.10 per 1,000 questions; latency, availability and retrieval quality can dominate the decision. Self-hosted BGE/Qwen avoid a per-token API fee but incur CPU/GPU, memory, electricity, deployment and operations cost; no cloud-server invoice was measured.

The first Gemini key reached its free daily embedding-request quota after 736/3,644 passage vectors; successive replacement keys resumed at 1,696 and 2,656. The fourth key completed all 3,644 vectors. Shorter 429 events were identified as free-tier **per-minute** limits and retried. These are observed limits of the available keys, not the paid tier. Indexing-wall time across the four keys is not a single cold-run latency measurement; the API's free-tier quotas nonetheless prevented a single-key same-day rebuild of this 18-document corpus.

## Model fit and constraints

Jina supports separate retrieval adapters, 32K-token text inputs and 1,024 dimensions. Gemini 001 supports query/document tasks and a 2,048-token input limit, which may matter for formula-heavy math chunks. BGE-M3 supports dense, sparse and multi-vector retrieval; this fair comparison uses only its dense vectors. Qwen3-Embedding-0.6B supports a query instruction. Both self-hosted alternatives support multilingual work and permissive model licences, but deployment cost must include their serving hardware. Jina remains the selected default; a future GPU/full-mathematics evaluation of local models could revisit that choice.

Sources: [Jina model](https://jina.ai/en-US/models/jina-embeddings-v5-text-small/), [Jina API and limits](https://jina.ai/embeddings/), [Gemini embedding model details](https://ai.google.dev/gemini-api/docs/embeddings), [Gemini pricing](https://ai.google.dev/gemini-api/docs/pricing/), [DeepSeek pricing](https://api-docs.deepseek.com/quick_start/pricing/), [BGE-M3 model card](https://huggingface.co/BAAI/bge-m3), [Qwen3 model card](https://huggingface.co/Qwen/Qwen3-Embedding-0.6B).
