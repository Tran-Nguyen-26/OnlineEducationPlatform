# AI Tutor evaluation workspace

This directory contains the frozen **v0.2.1 test-case schema** and the proposed 300-case, three-course benchmark design. The corpus manifest is **v1.0.0**, frozen with 18 approved documents; the schema and corpus versions describe different artifacts. Ten owner-reviewed, LLM-assisted ML pilot cases are approved in `datasets/raw/pilot/ml.jsonl`; ten owner-reviewed DSA pilot cases are approved in `datasets/raw/pilot/dsa.jsonl`; ten owner-reviewed Math pilot cases are approved in `datasets/raw/pilot/math.jsonl`. The canonical `datasets/v1/pilot.jsonl` combines these 30 records in ML, DSA, Math order and passes offline golden validation (30 valid cases, 39 matched excerpts, 0 errors, 0 warnings). `datasets/v1/dev.jsonl` and `test.jsonl` remain empty. No model evaluation result from this benchmark is available yet.

Start with [evaluation-design.md](docs/evaluation-design.md) for scope, policy and metrics; [annotation-guidelines.md](docs/annotation-guidelines.md) for case authoring; [dataset-validation.md](docs/dataset-validation.md) for validation commands; and [corpus-inspection.md](docs/corpus-inspection.md) for source inspection and human review. The [dataset card](docs/dataset-card.md), runner, evaluators and metric configuration are placeholders.

From `ai-tutor/`, run the structural checks and synthetic validator tests:

```powershell
uv run python evaluation/scripts/check_test_case_schema.py
uv run python -m pytest -q tests/evaluation/test_dataset_validator.py tests/evaluation/test_prepare_fixtures.py tests/evaluation/test_corpus_inspection.py
uv run python evaluation/scripts/prepare_fixtures.py check --require-approved
uv run python evaluation/scripts/validate_dataset.py evaluation/datasets/raw/pilot/ml.jsonl evaluation/datasets/raw/pilot/dsa.jsonl evaluation/datasets/raw/pilot/math.jsonl --fixtures evaluation/fixtures/registry.json --mode golden
```

The manifest-bound [corpus review checklist](corpus/review.json) has 18 approved entries for private, noncommercial, text-only evaluation, including `MATH-005` and `MATH-006` on the project owner's confirmation of use in Viet Nam. The corpus is frozen at version 1.0.0, and an exact private snapshot is preserved outside the repository on drive E. Public redistribution remains unverified for every source; the source directories are ignored by Git. `scripts/inspect_evidence.py` verifies local hashes and locators; `scripts/review_corpus.py` records the freeze. The collector refuses frozen snapshots. The project owner confirmed that the changed `ML-001` file is the version retained in corpus 1.0.0.

Use `evaluation/scripts/validate_dataset.py` as described in the validation guide. Its `golden` mode checks all 20 approved ML/DSA pilot records against the frozen corpus and logical fixtures; `golden` requires approved cases and fixture sources. Validation checks declared data and source spans; human reviewers still decide whether the evidence supports the answer and whether a supposedly absent answer is truly absent. The project owner confirmed review of all ten final serialized records, including the full permitted-scope answerability judgments for ML-Q008 and ML-Q009. The project owner also confirmed the final DSA records, including the DSA-Q006 corrected PDF excerpt and the full permitted-scope no-evidence judgment for DSA-Q008. The project owner confirmed the final Math records, including the corrected PDF excerpts, the interpretation of MATH-Q006 and the full permitted-scope no-evidence judgment for MATH-Q008. Runtime evaluation remains incomplete.

The [example fixture registry](fixtures/registry.example.json) uses invented IDs and is only a format example. The private diagnostic trace client is in `scripts/trace_client.py`; it does not exercise the public Student authorization path. Earlier N1 evaluation results belong to a separate historical effort and are not scores for this benchmark.
