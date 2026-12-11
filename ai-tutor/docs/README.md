# AI Tutor documentation

Use [the service README](../README.md) for setup and current scope, [the implementation plan](../IMPLEMENTATION_PLAN.md) for acceptance status, and [the progress log](../PROGRESS.md) for dated checkpoints.

## Service contracts and operations

| Document | Purpose |
| --- | --- |
| [M7 service architecture](m7-ai-tutor.md) | Internal routes and service responsibilities |
| [Java–Python API](java-python-api.md) | Cross-service contract |
| [SSE contract](sse-contract.md) | Stream events and retries |
| [Operations runbook](operations-runbook.md) | Local and deployment checks |
| [Non-functional status](nonfunctional-status-2026-12-11.md) | N1–N3 evidence and open acceptance gates |
| [Retention and purge](retention-purge.md) | Data lifecycle |
| [Provider migration](provider-migration-runbook.md) | Model and embedding migration |
| [Vector-store migration](vector-store-migration.md) | Conditional pgvector-to-Pinecone procedure; no live cutover claimed |

## Product and presentation

| Document | Purpose |
| --- | --- |
| [Wrong-answer review](wrong-answer-review.md) | Quiz mistake guidance design and open gates |
| [RAG defense FAQ](rag-defense-faq.md) | Presentation questions and historical checkpoints; use the current evaluation reports for final numbers |
| [Evaluation index](../evaluation/README.md) | Dataset, RAG and provider comparisons |
| [Architecture decisions](../adr/README.md) | Numbered decision records |

Older benchmark filenames cited as plain text in the implementation plan are historical checkpoints from the development phase. The current reproducible 300-case evaluation is linked from the evaluation index. A relative-link checker is available at `scripts/check_docs_links.py` from the `ai-tutor` directory.
