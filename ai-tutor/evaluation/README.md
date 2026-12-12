# AI Tutor evaluation

The approved private benchmark contains 300 cases across three courses: 30 pilot, 120 development and 150 held-out test. The frozen settings are in [baseline.yaml](configs/baseline.yaml); raw outputs and source material remain outside Git.

## Decision reports

| Report | Decision |
| --- | --- |
| [RAG configuration](rag-configuration.md) | Chunks, top-k, threshold, prompt and locked test results |
| [Embedding models](embedding-models.md) | Retain Jina for the current corpus and hardware |
| [Retrieval strategies](retrieval-strategies.md) | Retain dense exact search; HNSW needs a mixed-course load gate |
| [Generation providers](generation-providers.md) | Use DeepSeek first, with configured fallbacks |
| [Provider concurrency](provider-concurrency.md) | Jina query capacity and the local process gate |

The reports distinguish offline model-judged results from independently reviewed answers and public chat. The latter gates remain in the [implementation plan](../IMPLEMENTATION_PLAN.md) and [verification report](../docs/verification.md).

## Reproduce

From `ai-tutor/`, validate the private dataset against its approved fixture registry:

```powershell
uv run python evaluation/scripts/validate_dataset.py evaluation/datasets/v1/pilot.jsonl evaluation/datasets/v1/dev.jsonl evaluation/datasets/v1/test.jsonl --fixtures evaluation/fixtures/registry.m5.json --mode golden
```

The main runners are `scripts/run_evaluation.py` for retrieval, `scripts/run_generation.py` for answers and `scripts/judge_generation.py` for model-judged support. [Metrics](configs/metrics.yaml) defines offline scoring; [authoring reference](docs/README.md) records dataset preparation. These runners do not test public authorization, source freshness, SSE or production load.
