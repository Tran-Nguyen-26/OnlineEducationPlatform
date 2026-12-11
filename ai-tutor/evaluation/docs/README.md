# Evaluation authoring reference

The current dataset and runtime results are indexed in [evaluation/README.md](../README.md). These documents describe how the private corpus and approved dataset were prepared; they are retained for reproducibility, not as current model-quality results.

## Dataset design and review

- [Evaluation design](evaluation-design.md), [annotation rules](annotation-guidelines.md), [coverage and held-out construction](heldout-construction.md)
- [Corpus inspection](corpus-inspection.md), [evidence preparation](evidence-preparation.md), [fixture preparation](fixture-preparation.md)
- [Golden dataset construction](golden-dataset-construction.md), [development construction](development-construction.md), [validation](dataset-validation.md)
- [Pilot report](pilot-report.md) and [pilot migration record](pilot-migration-record.md) are historical checkpoints.

## Assisted generation workflow

- [Design](generation-design.md), [prompts](generation-prompts.md), [client](generation-client.md), [rate limits](generation-rate-limiter.md)
- [CLI](generation-cli.md), [candidate builder](generation-candidate-builder.md), [selection](generation-selection.md), [quality gate](generation-quality-gate.md)
- [Bulk generation](generation-bulk.md), [run state](generation-run-state.md), [retries](generation-retry.md), [live smoke](generation-live-smoke.md), [human review](generation-human-review.md)

Some authoring records describe older provider choices or interim milestones. The approved 300-case release and current DeepSeek/Groq decision are documented in the parent evaluation index.
