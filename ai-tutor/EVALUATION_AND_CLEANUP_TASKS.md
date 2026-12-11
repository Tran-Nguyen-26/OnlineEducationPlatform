# AI Tutor — Evaluation, integration and documentation tracker

Updated: 2026-12-11. Tick a task only after its evidence and checks are saved. The acceptance criteria for N1–N3 remain in [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md).

## RAG configuration

- [x] Validate the 300-case dev/test dataset and save the audit results.
- [x] Compare Jina v5 text small, Gemini Embedding 001, BGE-M3 dense and Qwen3-Embedding-0.6B under the fixed 1,024-dimensional retrieval setup; measure evidence retrieval, latency, indexing and cost/capacity. Jina and Gemini cover all three courses; local models cover the complete DSA/ML courses on the available CPU. Save the decision and limits in [embedding model evaluation](evaluation/EMBEDDING_MODEL_EVALUATION_2026-12-11.md).
- [x] Run paired Jina/Gemini answer generation with fixed DeepSeek Flash and a common judge on dev, then rescore the selected Jina setup on the locked test split. See [embedding model evaluation](evaluation/EMBEDDING_MODEL_EVALUATION_2026-12-11.md).
- [x] Compare chunk length/overlap, embedding dimensions, top-k, threshold, excerpt length and prompt on dev; freeze one configuration and evaluate it on test. See [configuration evaluation](evaluation/CONFIG_OPTIMIZATION_2026-12-11.md).
- [x] Add a per-configuration quality, latency, token and estimated USD comparison with explicit prices and assumptions. The saved aggregate is `evaluation/results/cost/config-tradeoffs-2026-12-11.json`; the table and decision are in [configuration evaluation](evaluation/CONFIG_OPTIMIZATION_2026-12-11.md).
- [x] Run a paired DeepSeek Flash versus Groq GPT-OSS 120B generation benchmark on the same frozen questions, retrieved evidence and prompt. Per-case outputs, retries, latency, tokens and quality/cost metrics are saved locally; the decision and limits are in [provider comparison](evaluation/PROVIDER_COMPARISON_2026-12-11.md).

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
