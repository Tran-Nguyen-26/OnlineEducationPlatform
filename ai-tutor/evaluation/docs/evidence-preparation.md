# AI Tutor — Offline Evidence Preparation (Milestone 4.2)

## Scope

Implements offline quota planning and a private evidence pool against approved generation configuration v0.1.1. No Groq SDK, network requests, provider credentials, prompts, candidate generation, approval, or production RAG changes. Frozen corpus 1.0.0, schema 0.2.1 and pilot release remain unchanged. Live generation remains disabled.

## Files

- `evaluation/generation/quota_planner.py`: strict YAML parsing, pilot byte-hash verification, quota consistency checks and 270 deterministic slots. Uses course/category/split as hard constraints; difficulty, language and supplemental coverage remain planning targets. Existing pilot families are excluded from future dev/test authoring. No canonical case IDs, family IDs or evidence assignments are manufactured. The slot order is split, course and taxonomy order; scheduling/sampling is deferred to generation.
- `evaluation/generation/evidence_pool.py`: uses existing `Document.content()`, `Document.span()` and `inspect_evidence.iter_locators()`. PDF physical pages and DOCX physical paragraphs/table cells retain their original locator; MD/TXT use inclusive source line ranges. Long units are split into exact contiguous substrings, with a default 1,800-character ceiling (not a token estimate). Pool ID is `EP-` plus SHA-256 of canonical JSON containing corpus version, document ID, locator, source hash and excerpt hash. Hash of each excerpt uses its original extracted UTF-8 bytes. All records require human review and have `external_processing_cleared=false`. `select_permitted()` filters a supplied logical scope only; this is not runtime authorization or permission to transmit data.
- `evaluation/scripts/prepare_evidence.py`: checks frozen pilot hash, 30-case quota counts, verified corpus and golden validation against the actual registry, builds the plan/pool and writes four private artifacts. `--check` recomputes and byte-compares all outputs. Existing outputs are never overwritten; use a new private output directory for a new run. Only one preparer should write to a given directory. Interrupted runs may leave incomplete artifacts; use a new directory or manually remove incomplete outputs after inspection. The report records input/output hashes and extraction dependency versions. Reproduction requires compatible dependencies and identical inputs.

## Run from `ai-tutor/`

`evaluation/configs/generation.yaml` now has `status: approved_for_implementation` and the real frozen pilot SHA-256 from the release. PyYAML is declared in the development dependency group because the preparation CLI imports it directly. Existing `pypdf`, `jsonschema`, `pytest` are reused.

```powershell
uv run python evaluation/scripts/prepare_fixtures.py check --require-approved
uv run python -m pytest -q tests/evaluation/test_quota_planner.py tests/evaluation/test_evidence_pool.py
uv run python evaluation/scripts/prepare_evidence.py
uv run python evaluation/scripts/prepare_evidence.py --check
uv run python -m pytest -q tests/evaluation
```

If a file already exists, use `--check` to verify it or select a fresh directory with `--out-dir evaluation/results/generation/preparation-v2`. Use the same options for both preparation and check. Never change the frozen pilot hash to make an unexpected local file pass; restore the actual frozen release.

## Private outputs

By default these are adjacent to the configured `evidence.pool_path` (`evaluation/datasets/raw/evidence_pool.jsonl`):

- `evidence_pool.jsonl`: source-derived candidate evidence records, source format/language, original locator/excerpt, hashes and review/clearance flags.
- `generation-plan.json`: 270 unfilled slots, 120 dev and 150 test; 90 per course; pilot case/family exclusion list, remaining soft/coverage targets, input fingerprints.
- `evidence-skipped.jsonl`: locator and skip reason, without rejected excerpts.
- `evidence-preparation-report.json`: counts, skip summary, golden validation, input/output hashes, dependency versions, zero live calls and limitations.

Confirm repository ignore rules cover all four outputs and any override directory before generation. Never commit source excerpts, pilot data, private fixture material or generated pools. Commit tooling, tests and documentation only. If an output is already tracked, ignore rules do not untrack it.

## Evidence limitations and next phase

Obvious image references/markup and extraction replacement characters are filtered. Empty units, unsupported merged/nested table cells and exact duplicate span IDs are logged. This is heuristic, not semantic detection of all image dependencies, figure references, boilerplate or broken formulas. DOCX heading paths are left empty rather than invented; inspect and supply verified headings when selecting final gold evidence. Single table-cell fragments may need header/neighbor context. Some chunks may split sentences or code; preserve text and use adjacent spans where necessary. Never infer answerability/absence from this pool alone. The reference extractor intentionally omits some non-text material. Pool records are not approved questions, and exact matching does not establish meaningful evidence. Do not send uncleared spans or fixture payloads to Groq. For selection in later phases, stratify by course/document/topic rather than sampling uniformly across all pool records; long Math documents dominate the pool.

## Verification

The approved configuration passed 23 focused tests and the full 122-test evaluation suite. On the actual frozen pilot, manifest, registry and 18 source files, the CLI passed golden validation for 30/30 pilot cases, wrote 270 unfilled slots and 3,241 candidate evidence records, and recorded 2,170 skipped text segments. `--check` recomputed and byte-compared all four private outputs successfully. The preparation report records zero live API calls and no validation errors. All four outputs are ignored by Git under `evaluation/datasets/raw/`. Pool records are candidate spans, not approved case evidence or a separate frozen evidence schema.

Milestone 4.2 offline preparation is verified on the actual project. Milestone 4.3 will implement prompts and DTO contracts; no live generation is enabled by this milestone. Before sending any source text to Groq, the separate document-level processing clearance, provider data-control review and actual account limits remain required.
