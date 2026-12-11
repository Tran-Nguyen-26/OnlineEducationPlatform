# AI Tutor evaluation

The private frozen corpus has 18 approved documents across machine learning, data structures and algorithms, and mathematics. The v0.2.1 benchmark contains **30 pilot, 120 development, and 150 held-out test cases**. Each course contributes 10/40/50 cases. The project owner approved the 270 new cases and they passed the golden validator; see the private release manifest under `results/generation/`.

The [configuration evaluation](CONFIG_OPTIMIZATION_2026-12-11.md) records the December 2026 RAG tuning and held-out result. The [embedding model evaluation](EMBEDDING_MODEL_EVALUATION_2026-12-11.md) compares Jina, Gemini, BGE-M3 and Qwen3 on retrieval quality, answer quality, latency, cost and capacity. The [provider comparison](PROVIDER_COMPARISON_2026-12-11.md) explains the paired DeepSeek/Groq decision, latency and projected USD trade-off. [`configs/baseline.yaml`](configs/baseline.yaml) pins the selected settings, and [`configs/metrics.yaml`](configs/metrics.yaml) defines the offline metrics. The reproducible runners are `scripts/run_evaluation.py` (retrieval), `scripts/run_generation.py` (answer diagnostic), `scripts/judge_generation.py` (model-judged support diagnostic), `scripts/summarize_tradeoffs.py` and `scripts/summarize_provider_comparison.py` (cost/quality aggregates), and `scripts/estimate_indexing_cost.py` (stratified Jina usage estimate). Raw outputs and original source material stay ignored by Git.

The embedding comparison uses `scripts/compare_embedding_models.py`, `scripts/encode_local_embedding_probe.py`, `scripts/score_local_embedding_probe.py`, and `scripts/compare_embedding_generation.py`; the linked report records the fixed inputs, commands and limitations.

The [20-call concurrency diagnosis](DIRECT_CONCURRENCY_2026-12-11.md) separates current Jina and DeepSeek adapter capacity from the older Jina/Groq public load run. It does not replace the N1 end-to-end chat load gate.

From `ai-tutor/`, validate the approved cases against the frozen source snapshot:

```powershell
.\.venv\Scripts\python.exe evaluation/scripts/validate_dataset.py evaluation/datasets/v1/pilot.jsonl evaluation/datasets/v1/dev.jsonl evaluation/datasets/v1/test.jsonl --fixtures evaluation/fixtures/registry.m5.json --mode golden
```

The dataset and runtime evaluation protocol are described in [evaluation design](docs/evaluation-design.md), [annotation guidelines](docs/annotation-guidelines.md), [dataset validation](docs/dataset-validation.md), and [corpus inspection](docs/corpus-inspection.md). [Golden dataset construction](docs/golden-dataset-construction.md) and the [authoring documentation index](docs/README.md) preserve the dataset construction workflow. The older one-course RAG demonstration reports were retired from this directory; their historical checkpoints remain in [the implementation plan](../IMPLEMENTATION_PLAN.md).

The offline runner does not test Student authorization, source freshness, pgvector/Pinecone latency, SSE, or public ingest. Model-judged support is not independent human review. Use the separate public-path and operations checks before claiming N1–N3 acceptance.
