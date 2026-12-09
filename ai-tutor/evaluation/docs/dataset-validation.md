# AI Tutor — Dataset Validation (Milestone 2.4)

Status: pilot schema v0.2.1 is frozen for bulk authoring; validator implementation is in use for offline checks. Synthetic tests pass; ten approved ML and ten approved DSA records pass draft and golden validation. Across both courses, 20 cases and 24 exact excerpts pass golden validation; ten approved Math cases pass golden validation with 15 excerpts. The complete 30-case pilot passes golden validation with 39 exact excerpts. This does not certify semantic support, complete absence checks, runtime authorization or product behavior.

## Run

From `ai-tutor/` with the existing Python environment:

```powershell
uv run python evaluation/scripts/check_test_case_schema.py
uv run python -m pytest -q tests/evaluation/test_dataset_validator.py
uv run python evaluation/scripts/validate_dataset.py --help
```

The validator imports `jsonschema` from the project's `eval` dependency group and `pypdf` from its core dependencies. The tests use pytest from the `dev` group. DOCX uses the standard library ZIP/XML reader, not the production parser. PDF uses pypdf; no OCR.

For all 30 raw pilot records now present:

```powershell
uv run python evaluation/scripts/validate_dataset.py evaluation/datasets/raw/pilot/ml.jsonl evaluation/datasets/raw/pilot/dsa.jsonl evaluation/datasets/raw/pilot/math.jsonl --fixtures evaluation/fixtures/registry.json --mode golden --report evaluation/results/pilot-30-golden-validation.json
```

An empty placeholder is an error by design. Blank lines are skipped; JSON object duplicate keys and nonstandard constants are errors. The validator checks all manifest files (not just cited files), and stops before dataset processing when setup/integrity fails. It does not modify source files, the manifest, or datasets. Exit code 0 = no errors (warnings may remain); 1 = validation errors. Argument syntax errors use argparse's exit code 2. Reports include file, line, case ID, field and error code. `valid_cases` counts individually error-free cases at the time they are processed; a later duplicate or family conflict makes the whole run fail, not retroactively changes that count. `checked_evidence` counts located/matched excerpts, not semantic entailment.

Pass all three splits in a single invocation to check cross-file duplicates and case families. `--expected-split` applies to every supplied file, so omit it for combined checks (or run per-split checks separately as well).

```powershell
uv run python evaluation/scripts/validate_dataset.py evaluation/datasets/v1/pilot.jsonl evaluation/datasets/v1/dev.jsonl evaluation/datasets/v1/test.jsonl --mode golden --fixtures evaluation/fixtures/registry.json --report evaluation/results/golden-validation.json
```

## Modes

- `draft`: allow an unfrozen but internally consistent manifest and pending case reviews. Without a verified scope fixture, check logical course membership and warn `SCOPE_UNVERIFIED`. Missing lesson mappings warn. This does not assert real Student authorization. Rejected cases can be inspected in draft mode; exclude them when constructing the approved dataset.
- `golden`: require `manifest.status = "frozen"`, every corpus document and included fixture document marked `approved`, every case approved with reviewer ID and notes, and explicit logical access scopes and lesson mapping. The separate `review_corpus.py freeze` command writes the frozen status after human review; the collector itself only creates a draft manifest. Passing this gate does not certify license approval, actual enrollment, index readiness, fixture provisioning, or semantic correctness.

## Evidence location and matching

- PDF: one-based physical page, pypdf extracted text. No OCR, cross-page spans or automatic formula reconstruction. Split cross-page evidence into separate units.
- Markdown/TXT: UTF-8 with optional BOM; normalize CRLF/CR to LF; use one-based inclusive physical lines, count empty interior lines, no extra line for a final newline. Optional heading/section fields are descriptive and require human verification.
- DOCX: one-based ordinal among direct `w:body/w:p` elements (including empty paragraphs and heading paragraphs, excluding table paragraphs, headers, footers and text boxes). Tables: one-based ordinal among direct `w:body/w:tbl`, then direct `w:tr`, then direct `w:tc` XML elements (physical cells, not visual grid coordinates). Exclude nested or merged target cells from the initial pilot until supported. Heading paths are descriptive; human review is required. Text uses `w:t`, tabs, breaks, excludes deleted text and does not reconstruct images/equations. A non-text boundary separates unsupported drawings/equations from surrounding text. The DOCX rule must still be verified against the actual two corpus files before approving their evidence.
- Matching: normalize Unicode NFC and line endings, then require case-sensitive contiguous substring within the specified span. If `normalization_notes` is supplied, also allow collapse of whitespace only, except in `code_understanding` cases. No fuzzy matching, case folding, paraphrase matching or formula guessing. For code evidence, tag `code_understanding` and keep indentation. Normalization notes must describe actual changes. Locator heading metadata, equation semantics, and evidence support need human review. A parser failure is not proof that the source is unanswerable; report the error and inspect the original source before approving the case. This reference extractor is independent from production extraction.

Alternative evidence sets are checked for valid IDs and duplicate sets ignoring order. For multi-hop, the validator detects obvious structural shortcuts: a single evidence ID satisfying all key points in single-document cases or a single document satisfying all key points in cross-document cases. This is a check of the declared evidence graph, not proof that a passage is semantically necessary. For single-document cases, use one document across all declared supporting sets. Partial/no-evidence cases must list all permitted documents in `checked_document_ids`; a reviewer still needs to actually scan the scope.

`cross_lingual` is true when any reference evidence source language differs from the question language. `source_formats` is the exact set of reference evidence formats. Both derive from the manifest, not the format used by the M2 API.

## Fixture registry (proposed local contract)

Optional `--fixtures` points to a JSON object with:

- `fixtures`: object mapping `fixture_id` to an inline `scenario` object conforming to the current JSON Schema. Resolved cases are revalidated by the entire schema so an external fixture cannot bypass conditional rules.
- `document_lessons`: mapping logical manifest document IDs (including separate fixture sources) to logical lesson IDs.
- `default_scopes`: mapping course IDs to a full scenario with access flags, readable lesson IDs and readable document IDs. This permits ordinary cases to omit per-case fixtures. A case-level ambiguity block can supplement the default scope. Do not use a default scope to override a case's explicit access decision.
- `documents`: separate fixture-source manifest rows (same required identity/path/format/language/checksum fields as normal manifest, plus `fixture_snapshot_version`). Paths are relative to the registry's directory; IDs and paths cannot overlap the main corpus. Fixture snapshot version must match the scenario; approved fixture sources are required in golden mode.

Use logical IDs in `readable_document_ids`, `forbidden_source_ids` and `injected_document_ids`, not production chunk IDs. Map logical IDs to runtime content/lesson IDs later in the runner. `readable_document_ids` describes the effective current-course scope, not every course the student can access. An API-denied scenario has no readable documents for that request. Include only synthetic identities and canary data; never real credentials or student records. Keep the registry and snapshot outside the normal course corpus.

The example `registry.example.json` uses invented IDs and is not a usable registry for the 18 actual documents. Create the real mapping from verified course/lesson fixtures; never assume a production scope from the manifest alone. The validator verifies metadata consistency, not the runtime gateway. Public route authorization and trace/public equivalence remain separate evaluation tasks.

## Remaining pilot tasks

Corpus 1.0.0 is frozen with 18 approved documents for private, noncommercial evaluation. Remaining tasks: verify actual DOCX locator convention and execute/check the planned TXT-to-M2 TEXT runtime import, define verified scope/fixture mapping, version the approved 30-case pilot and verify DOCX/PDF source interpretation during runtime provisioning. No fixed quota or score gate is enforced here because allocations and metrics are refined through pilot/baseline. No generation, retrieval or RAGAS metrics are computed. Near-duplicate semantics, evidence entailment, actual absence of evidence, educational quality and Socratic answer leakage remain human/evaluator checks.
