# AI Tutor — Evaluation, integration and documentation tracker

Updated: 2026-12-11. Tick a task only after its evidence and checks are saved. The acceptance criteria for N1–N3 remain in [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md).

## RAG configuration

- [x] Validate the 300-case dev/test dataset and save the audit results.
- [x] Compare Jina v5 text small, Gemini Embedding 001, BGE-M3 dense and Qwen3-Embedding-0.6B under the fixed 1,024-dimensional retrieval setup; measure evidence retrieval, latency, indexing and cost/capacity. Jina and Gemini cover all three courses; local models cover the complete DSA/ML courses on the available CPU. Save the decision and limits in [embedding model evaluation](evaluation/EMBEDDING_MODEL_EVALUATION_2026-12-11.md).
- [x] Run paired Jina/Gemini answer generation with fixed DeepSeek Flash and a common judge on dev, then rescore the selected Jina setup on the locked test split. See [embedding model evaluation](evaluation/EMBEDDING_MODEL_EVALUATION_2026-12-11.md).
- [x] Compare chunk length/overlap, embedding dimensions, top-k, threshold, excerpt length and prompt on dev; freeze one configuration and evaluate it on test. See [configuration evaluation](evaluation/CONFIG_OPTIMIZATION_2026-12-11.md).
- [x] Add a per-configuration quality, latency, token and estimated USD comparison with explicit prices and assumptions. The saved aggregate is `evaluation/results/cost/config-tradeoffs-2026-12-11.json`; the table and decision are in [configuration evaluation](evaluation/CONFIG_OPTIMIZATION_2026-12-11.md).
- [x] Run a paired DeepSeek Flash versus Groq GPT-OSS 120B generation benchmark on the same frozen questions, retrieved evidence and prompt. Per-case outputs, retries, latency, tokens and quality/cost metrics are saved locally; the decision and limits are in [provider comparison](evaluation/PROVIDER_COMPARISON_2026-12-11.md).
- [x] Compare dense, BM25 and RRF hybrid retrieval on the approved dev set, then run the fixed candidate on test; rescore the no-answer cosine gate. Dense remains preferred and no scalar threshold solves abstention. See [remaining RAG configuration evaluation](evaluation/REMAINING_RAG_CONFIG_EVALUATION_2026-12-11.md).
- [x] Compare production exact/HNSW query paths with 5,763 real corpus vectors on both splits and rerun the 20-client synthetic benchmark; retain exact pending a mixed-course concurrent load gate. See [remaining RAG configuration evaluation](evaluation/REMAINING_RAG_CONFIG_EVALUATION_2026-12-11.md).
- [x] Measure the topic-switch effect of unconditional previous-question concatenation and inspect saved output-token distributions for the 1,024-token limit. See [remaining RAG configuration evaluation](evaluation/REMAINING_RAG_CONFIG_EVALUATION_2026-12-11.md).
- [x] Run one paired DeepSeek evidence-sufficiency gate on the approved dev generation outputs; reject it because answerable false negatives outweigh no-answer gains and record added latency/tokens. See [remaining RAG configuration evaluation](evaluation/REMAINING_RAG_CONFIG_EVALUATION_2026-12-11.md).
- [x] Grid `ef_search` and HNSW candidate factor on dev, fix the best dev candidate for test, and compare 20-client synthetic load. All tested variants preserved dev top 8; the fixed test candidate had 0 exact fallbacks, but concurrent p95 still exceeded 150 ms. See [remaining RAG configuration evaluation](evaluation/REMAINING_RAG_CONFIG_EVALUATION_2026-12-11.md).
- [x] Add a conservative conditional query policy after comparing constructed topic switches and referential follow-ups on dev/test: retain the prior question only for an explicit reference, and preserve practice feedback. Focused tests and limits are in [remaining RAG configuration evaluation](evaluation/REMAINING_RAG_CONFIG_EVALUATION_2026-12-11.md).
- [ ] Build and approve a genuine multi-turn benchmark, then select the history window and follow-up query policy using retrieval quality, answer quality, latency and tokens.
- [ ] Benchmark a different evidence-sufficiency method and a multilingual reranker candidate, including added latency and token/API cost, before considering either for production.
- [ ] Repeat the HNSW versus exact load test across multiple courses and concurrent public requests before deciding whether to switch the production default.
- [ ] Benchmark the 10-question practice batch and 100-question continuation before changing their 2,048-token cap.
- [ ] Finish chat practice format support for MCQ-only, open-only and mixed requests. Parsing, prompt rules, validation and focused tests are committed as work in progress. In the first live DSA probe, mixed and 100-question continuation passed, but MCQ-only and open-only outputs failed format validation; see [remaining RAG configuration evaluation](evaluation/REMAINING_RAG_CONFIG_EVALUATION_2026-12-11.md).

## Integration and delivery

- [x] Commit the previously uncommitted AI Tutor work locally (`db90770`).
- [x] Resolve integration conflicts with `origin/dev-2`; Python 918 passed, focused exam-lock Java tests passed, frontend AI Tutor/auth tests and build passed. Full-suite infrastructure/timeouts are documented in [non-functional status](docs/nonfunctional-status-2026-12-11.md).
- [x] Complete merge commit `0158272` and push AI Tutor work to `dev-2` without rewriting remote history.

## Non-functional requirements

- [x] Diagnose the old 20-chat failure against the current DeepSeek setup: 20/20 direct DeepSeek calls succeeded, while ungated Jina embeddings received 13/20 HTTP 429s. Add a two-slot process-local Jina query gate and confirm 20/20 direct embedding calls; see [concurrency diagnosis](evaluation/DIRECT_CONCURRENCY_2026-12-11.md).
- [ ] Repeat 20 simultaneous public chats with an authorized evaluation learner after its credentials are configured; measure committed answers and end-to-end p95 before closing the N1 load target.
- [x] Audit N1–N3, finish the feasible browser-cache isolation fix and saved evaluation measurements, and leave unmet production or independent-review gates open. See [non-functional status](docs/nonfunctional-status-2026-12-11.md).
- [x] Save measurements and update checked N1–N3 subitems with evidence in the plan; non-functional commit `85311ce` was pushed separately.

## Documentation cleanup

- [x] Inventory AI Tutor docs and references; identify stale provider, source-format and historical-report descriptions.
- [x] Rename the three ad hoc operational/product docs and pilot record, add documentation indexes and historical labels, repair obsolete links and current-scope text.
- [x] Check tracked relative Markdown links (0 broken), commit and push the cleanup; update this tracker.
