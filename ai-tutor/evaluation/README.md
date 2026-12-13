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
| [Vector databases](vector-databases.md) | Keep pgvector exact after paired real-corpus comparison; record public access smoke and Pinecone cutover gates |
| [AI Tutor chat edge cases](chat-access-edge-cases.md) | Public Gateway results for course rights, locked lessons, source changes, exam lock and quota |

The reports distinguish offline model-judged results from independently reviewed answers and public chat. The latter gates remain in the [implementation plan](../IMPLEMENTATION_PLAN.md).

## Reproduce

From `ai-tutor/`, validate the private dataset against its approved fixture registry:

```powershell
uv run python evaluation/scripts/validate_dataset.py evaluation/datasets/v1/pilot.jsonl evaluation/datasets/v1/dev.jsonl evaluation/datasets/v1/test.jsonl --fixtures evaluation/fixtures/registry.m5.json --mode golden
```

The main runners are `scripts/run_evaluation.py` for retrieval, `scripts/run_generation.py` for answers and `scripts/judge_generation.py` for model-judged support. [Metrics](configs/metrics.yaml) defines offline scoring; [methodology](methodology.md) records dataset review rules. These runners do not test public authorization, source freshness, SSE or production load.

For the paired vector-store measurement, run [compare_vector_stores_corpus.py](scripts/compare_vector_stores_corpus.py) with the local reviewed corpus, cached Jina vectors, a disposable pgvector database and Pinecone evaluation index configured as described in the [vector database report](vector-databases.md). For the local demo Gateway stack with both Python and English sources `READY`, run `python evaluation/scripts/public_chat_access_smoke.py`; it checks public authorization and chat behavior and deletes its conversations.
