# Corpus Review and Evidence Inspection (M3.1)

Status: corpus 1.0.0 is frozen with 18 approved documents for private, noncommercial, text-only evaluation. The project owner confirmed retaining the current `ML-001` content. Source bytes, manifest and review are preserved in a private snapshot on drive E; public redistribution remains unverified. The tools were also tested on synthetic fixtures. The pilot test-case schema is frozen at v0.2.1; the frozen corpus and inspection rules are unchanged. Run from `ai-tutor/` with the existing `jsonschema`, `pypdf` and pytest dependencies.

## 1. Inspect the real files

```powershell
uv run python evaluation/scripts/inspect_evidence.py --list
uv run python evaluation/scripts/inspect_evidence.py --document-id ML-002 --summary
uv run python evaluation/scripts/inspect_evidence.py --document-id ML-002 --page 1
uv run python evaluation/scripts/inspect_evidence.py --document-id DSA-004 --search "binary search"
uv run python evaluation/scripts/inspect_evidence.py --document-id DSA-004 --start-line 1 --end-line 20
uv run python evaluation/scripts/inspect_evidence.py --document-id MATH-005 --summary
uv run python evaluation/scripts/inspect_evidence.py --document-id MATH-005 --start-line 1 --end-line 20
uv run python evaluation/scripts/inspect_evidence.py --document-id MATH-003 --summary
uv run python evaluation/scripts/inspect_evidence.py --document-id MATH-003 --paragraph 15
uv run python evaluation/scripts/inspect_evidence.py --document-id MATH-004 --summary
```

Positions above are examples, not verified gold locators. Select actual text-bearing spans based on the summaries and original documents. For DOCX tables, use `--table 1 --row 1 --cell 1` only if that table/row/cell exists. Confirm physical XML paragraph/table counting against the original two DOCX files. Empty paragraphs count but cannot supply evidence. Do not approve unsupported equations, nested or merged cells, or text dependent on missing images. Record extraction limitations rather than silently dropping valid source information. TXT remains original-file evidence; M2 TEXT import mapping is a separate M3.2 task.

`--json` returns a single evidence object with an exact excerpt and `E1`; shorten it to a contiguous necessary excerpt and assign a unique case-local ID. Supply verified DOCX heading paths using repeated `--heading` flags, or `[]` only if no heading applies. Search is case-insensitive literal discovery within individual pages, physical lines, body paragraphs and supported table cells. It may miss cross-line text and is not proof of absence. The inspector reuses `Document.content()`/`span()` from M2.4 and checks all corpus hashes before inspection. It does not call the production parser or modify the source.

## 2. Review corpus and record decisions

First verify source identity, author, license, source exceptions and rights for this specific internal evaluation; confirm the attribution notices and keep required license texts. Public redistribution is a separate decision. Fix incorrect metadata in the candidate manifest before creating the review form. Retain original snapshots and source version/commit if available. Do not use missing Markdown images as evidence.

```powershell
uv run python evaluation/scripts/review_corpus.py prepare
```

Edit `evaluation/corpus/review.json` for each of the 18 documents. Leave pending until review is complete. Set `content_verified`, `license_verified`, `evaluation_use_permitted` to true only when verified; fill `reviewer_id`, `content_notes`, `license_notes`, and `attribution_notes`. Set `redistribution_status` to `permitted_with_conditions`, `restricted`, or `unverified`. The latter two do not authorize public distribution. Use `approved` only if internal evaluation use is confirmed. If it is not, retain pending/rejected and resolve or replace the source before freeze. Document image/extraction limits and licensing terms in notes. The template binds to the candidate manifest hash; do not edit the manifest after preparation. If it changes, archive the old review, generate a new one and recheck the affected records. The tool refuses to overwrite an existing review file.

## 3. Freeze

The following command was used after all 18 records were approved and all local source bytes matched. It is shown for the procedure; do not rerun it on this frozen manifest:

```powershell
uv run python evaluation/scripts/review_corpus.py freeze --version 1.0.0
uv run python evaluation/scripts/inspect_evidence.py --list
```

The command updates manifest metadata (status `frozen`, new version, reviewer fields, original manifest and review hashes, freeze timestamp) atomically. It does not change original files, create a backup, certify rights, or enforce filesystem immutability. For corpus 1.0.0, an access-controlled snapshot of the 18 files, manifest and review is stored at `E:\Projects\OnlineEducationPlatform\evaluation-corpus-snapshots\corpus-1.0.0`, with `SNAPSHOT.sha256` for verification. Do not publish source files with unverified redistribution rights. The collector refuses a manifest whose status is `frozen`; use a new output directory for corpus revisions. On 2026-12-09, the working copies of DSA-005 and DSA-006 drifted through Markdown formatting; the changed copies were preserved at `E:\Projects\OnlineEducationPlatform\evaluation-corpus-drift\2026-12-09-dsa-005-006` and the frozen bytes were restored from the snapshot before pilot validation. Draft cases authored before freeze must be reconciled with the new corpus version.

## 4. Tests

```powershell
uv run python -m pytest -q tests/evaluation/test_corpus_inspection.py tests/evaluation/test_dataset_validator.py
```

28 corpus-tool synthetic tests plus 56 dataset-validator regression tests pass locally. No real corpus or licensing review is certified by these tests. No evaluation runner, question generation, retrieval or quality metrics are implemented in this milestone.
