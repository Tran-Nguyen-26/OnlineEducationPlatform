# Milestone 3.3 — ML, DSA and Math pilot integration

The new schema, ten approved ML records, ten approved DSA records and ten approved Math pilot records have been integrated locally. The dataset is private evaluation material; it includes excerpts from corpus v1.0.0 and is not cleared for public distribution.

## Schema v0.2.1

- The candidate schema now permits `manual` and `llm_assisted` in the pilot split. Other conditional rules are unchanged.
- The valid test fixtures in `tests/evaluation/test_dataset_validator.py` and `tests/evaluation/test_prepare_fixtures.py` now use `schema_version` 0.2.1. The smoke checker still tests v0.2.0 as an outdated version and accepts LLM-assisted pilot cases.
- The design, annotation guidelines and validation documentation now describe v0.2.1 and the LLM-assisted 30-case pilot. All 30 pilot cases are LLM-assisted; to retain the provisional 90 manual/210 LLM-assisted target, the 270 non-pilot cases must contain 90 manual and 180 LLM-assisted cases.
- Keep original corpus, registry and import plan unchanged.

## Verification

- The local draft and golden validators check the full frozen 18-document manifest and approved fixture registry, then validate all ten approved ML cases with 13 exact source excerpts: 10 valid, 0 errors, 0 warnings. It does not establish semantic entailment or actual LMS access.
- The structural smoke checker passes 70 checks (26 valid / 44 invalid). The integrated synthetic regression suite passed 99 tests; rerun it after further local edits.
- Review notes record the user's approval of the displayed candidates and subsequent confirmation of all ten final serialized records. All ten are now `approved`; the owner also confirmed the full permitted-scope answerability judgments for ML-Q008 and ML-Q009. The 30-case pilot is approved offline, packaged in `datasets/v1/pilot.jsonl`, and frozen with schema 0.2.1 after golden validation. Runtime evaluation remains pending. Private artifacts are retained in the `pilot-1.0.0-2026-12-09` snapshot on drive E.
- After restoring DSA-005 and DSA-006 from the frozen corpus snapshot, ten owner-approved DSA cases pass golden validation with 11 exact excerpts; combined ML/DSA golden validation passes 20 cases and 24 excerpts with no errors or warnings. DSA-Q006 E4 was corrected to the exact page-4 text of DSA-002. All ten DSA cases are `approved` after the project owner confirmed the final serialized records, the corrected E4 excerpt and the DSA-Q008 full permitted-scope absence judgment.
- Ten owner-approved Math cases pass golden validation with 15 exact excerpts; all 30 pilot records pass combined golden validation with 39 excerpts and no errors or warnings. Exact PDF excerpts in MATH-Q001, MATH-Q006 and MATH-Q007 were corrected to the frozen source. The ten Math records are `approved` after the project owner confirmed the final serialized records, corrected PDF excerpts, MATH-Q006 formula interpretation and full permitted-scope absence judgment for MATH-Q008.

Run from `ai-tutor/`:

```powershell
uv run python evaluation/scripts/check_test_case_schema.py
uv run python -m pytest -q tests/evaluation/test_dataset_validator.py tests/evaluation/test_prepare_fixtures.py
uv run python evaluation/scripts/validate_dataset.py evaluation/datasets/raw/pilot/ml.jsonl --fixtures evaluation/fixtures/registry.json --mode draft --expected-split pilot --report evaluation/results/ml-pilot-validation.json
uv run python evaluation/scripts/validate_dataset.py evaluation/datasets/raw/pilot/ml.jsonl evaluation/datasets/raw/pilot/dsa.jsonl --fixtures evaluation/fixtures/registry.json --mode golden --report evaluation/results/ml-dsa-pilot-golden-validation.json
uv run python evaluation/scripts/validate_dataset.py evaluation/datasets/raw/pilot/ml.jsonl evaluation/datasets/raw/pilot/dsa.jsonl evaluation/datasets/raw/pilot/math.jsonl --fixtures evaluation/fixtures/registry.json --mode golden --report evaluation/results/pilot-30-golden-validation.json
```
