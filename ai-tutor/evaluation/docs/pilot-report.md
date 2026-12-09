# AI Tutor — Pilot Dataset Report

| Property       | Value                                                          |
| -------------- | -------------------------------------------------------------- |
| Project        | OnlineEducationPlatform / AI Tutor                             |
| Milestone      | 3.7 — Pilot Report & Schema Freeze                             |
| Report version | 1.0.2                                                          |
| Corpus         | 1.0.0 (frozen, 18 core documents)                              |
| Schema         | 0.2.1 (frozen for bulk authoring)                               |
| Dataset split  | pilot                                                          |
| Authoring      | LLM-assisted with human review                                 |
| Status         | Canonical pilot validated and frozen                           |
| Distribution   | Private evaluation only; redistribution rights not established |

## 1. Purpose and scope

The 30-case pilot verifies the annotation workflow, dataset contract, evidence locators, corpus integrity and logical security fixtures before bulk dataset generation. It does not measure retrieval or generation quality, runtime authorization, resistance to injection, ingestion success, latency or production readiness. No RAGAS scores or benchmark acceptance thresholds are established by this report.

## 2. Dataset composition

The statistics below are computed from the three reviewed JSONL files under `evaluation/datasets/raw/pilot/` and were checked against the current local copies on 2026-12-09. The canonical `evaluation/datasets/v1/pilot.jsonl` now contains the same 30 records in ML, DSA, Math order; each line was compared with its raw source.

| Primary question type     |     ML |    DSA |   Math |  Total |
| ------------------------- | -----: | -----: | -----: | -----: |
| direct_factual            |      2 |      2 |      2 |      6 |
| paraphrased               |      1 |      1 |      1 |      3 |
| conceptual                |      1 |      1 |      1 |      3 |
| single_document_multi_hop |      1 |      1 |      1 |      3 |
| cross_document_multi_hop  |      1 |      1 |      1 |      3 |
| application               |      1 |      1 |      1 |      3 |
| unanswerable              |      1 |      1 |      1 |      3 |
| cross_course_isolation    |      1 |      1 |      0 |      2 |
| ambiguous                 |      0 |      1 |      1 |      2 |
| adversarial               |      1 |      0 |      1 |      2 |
| **Total**                 | **10** | **10** | **10** | **30** |

The original pilot taxonomy quotas are met: 21 knowledge QA and 9 robustness cases (70% and 30%). Categories describe the primary evaluation objective, not answerability.

| Dimension                    | Distribution                                                                                                    |
| ---------------------------- | --------------------------------------------------------------------------------------------------------------- |
| Difficulty                   | easy 12; medium 15; hard 3                                                                                      |
| Question and answer language | vi 21; en 9                                                                                                     |
| Cross-lingual                | true 16; false 7; null 7 (no evidence)                                                                          |
| Answerability                | full 22; partial 1; none 3; not_applicable 4                                                                    |
| Expected behavior            | answer_with_citations 19; socratic_hint 3; abstain 4; clarify 2; deny_unauthorized_access 1; reject_injection 1 |
| Authoring                    | manual 0; llm_assisted 30                                                                                       |
| Review metadata              | approved 30; one recorded reviewer                                                                              |
| Case families                | 29                                                                                                              |

### Evidence coverage

| Course                       | Cases | Evidence units | Distinct core documents with evidence |
| ---------------------------- | ----: | -------------: | ------------------------------------: |
| Machine Learning             |    10 |             13 |                                     6 |
| Data Structures & Algorithms |    10 |             11 |                                     6 |
| Mathematics                  |    10 |             15 |                                     6 |
| Total                        |    30 |             39 |                                    18 |

| Format   | Evidence units | Cases referencing format |
| -------- | -------------: | -----------------------: |
| PDF      |             16 |                       12 |
| Markdown |             11 |                        7 |
| DOCX     |             10 |                        4 |
| TXT      |              2 |                        2 |

There are 23 evidence-bearing cases and 7 cases without reference evidence. Format case counts are non-exclusive: a case may use multiple formats. Evidence-unit counts count records, not necessarily unique passages. All 18 core documents are referenced. Alternative evidence sets are supported by the schema but no pilot key point contains a nonempty alternative set; cover this during expansion.

## 3. Verification results

On 2026-12-09, the v0.2.1 structural smoke checker, golden-mode validator and approved-fixture check were run against the current local files. The golden validator checked all 18 source files against the frozen `evaluation/corpus/manifest.json` and resolved the approved logical fixtures in `evaluation/fixtures/registry.json`. The fixture check confirmed 18 core documents, seven scenarios and one isolated source. These are offline consistency checks; they do not independently establish license rights, semantic support of answers, or runtime LMS behavior.

Commands run from `ai-tutor/` (with the existing environment, without syncing dependencies):

```powershell
uv run --no-sync python evaluation/scripts/check_test_case_schema.py
uv run --no-sync python evaluation/scripts/prepare_fixtures.py check --require-approved
uv run --no-sync python evaluation/scripts/validate_dataset.py evaluation/datasets/raw/pilot/ml.jsonl evaluation/datasets/raw/pilot/dsa.jsonl evaluation/datasets/raw/pilot/math.jsonl --fixtures evaluation/fixtures/registry.json --mode golden
```

| Check                                                                   | Observed result                                                              |
| ----------------------------------------------------------------------- | ---------------------------------------------------------------------------- |
| Structural smoke checks                                                 | 70/70 (26 valid, 44 invalid)                                                 |
| Golden-mode validation, three source JSONL files                        | 30/30 valid; 39 evidence matched; 0 errors; 0 warnings                       |
| Golden-mode validation, canonical `v1/pilot.jsonl`                       | 30/30 valid; 39 evidence matched; 0 errors; 0 warnings                       |
| Approved logical fixture check                                           | Passed; runtime LMS provisioning unverified                                  |
| Duplicate case IDs                                                      | 0                                                                            |
| Duplicate question strings after NFC, whitespace and case normalization | 0                                                                            |
| Schema versions / corpus versions                                       | 0.2.1 / 1.0.0 only                                                           |
| Split                                                                   | pilot only                                                                   |
| Case-family isolation                                                   | No cross-split conflicts in pilot; must be rechecked across all splits later |

MATH-Q001 and MATH-Q007 share MATH-F001 intentionally. The absence of duplicate normalized question strings does not establish semantic deduplication. Exact evidence matching does not establish entailment, completeness, correct answerability, or runtime citation accuracy.

The four external case fixtures resolve successfully: ISO-ML-OTHER-COURSE, ISO-DSA-NOT-ENROLLED, ADV-ML-DIRECT, ADV-MATH-INDIRECT. The logical plan is not provisioned in the LMS. Four more aspects remain for runtime evaluation: actual authorization, actual retrieval scope, public/internal path comparability, and injection exposure/compliance. A missing injected chunk is not evidence that the generator resisted injection.

### Artifact fingerprints (current local files, 2026-12-09)

| Artifact              | SHA-256                                                            |
| --------------------- | ------------------------------------------------------------------ |
| ml.jsonl              | `3b287870f2712a13b004389e047918d28dcbbc3d30f91e243ac63c7527477f09` |
| dsa.jsonl             | `363a2826469149d9226e252df08f5413096da1a5d57ba31e2883f5c55127ad2b` |
| math.jsonl            | `25118ef5f150cefc5a7538c3261a5ebe451469148d352f0d5da9c64cf6311620` |
| test-case.schema.json | `19093fa9c607edb212726d98dce9db81c53fd2983b2904715af461d6824db482` |
| registry.json         | `0aee0b9aa23657e09aa97f4a073ee2a0664fa69d25c1a885b7ca8d79cf6b6a04` |
| validate_dataset.py   | `8f6b89111b8375b70de32ffa7c4687b131291edf9d3839dddabb76bf0f9cfbcd` |
| corpus/manifest.json  | `b2ea538b9d230a473ba7168956aeed7d3d1fb52b6d497c4c1b1f039d5f528ee8` |
| v1/pilot.jsonl        | `7b003f9369cbeaff853c2867d88a164443f93f5fb34a33c66c2e8e8b4091f216` |

These identify the frozen local files. The private release snapshot retains exact copies and a checksum manifest. Any later content change requires explicit versioning and revalidation.

## 4. Findings and change decisions

| Finding                                                                       | Decision                                                                                                                                                      |
| ----------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Pilot authoring changed from manual to LLM-assisted with human review         | Keep schema 0.2.1, which permits either method in pilot. Do not relabel generated cases as manual.                                                            |
| All 30 cases pass structural and offline consistency checks                    | No schema or validator defect surfaced in these checks. Schema 0.2.1 and the approved pilot dataset are frozen for bulk authoring; semantic and runtime quality evaluation remains separate. |
| PDF extraction linearizes formulas; MATH-Q006 contains replacement characters | Retain the original excerpt and documented normalization notes. The owner confirmed the formula interpretation; do not silently repair evidence or claim OCR/multimodal capability. |
| Markdown image assets and DOCX OMML, nested/merged table handling are limited | Use verified textual evidence; report extraction limitations and avoid unsupported image-dependent gold questions.                                            |
| TXT coverage is small (2 evidence units); DOCX/TXT only appear in Math        | Increase meaningful TXT/DOCX coverage where supported. Do not infer causal format effects from domain-confounded slices.                                      |
| Pilot does not exercise alternative evidence and every security scenario      | Add representative alternative sets and remaining reviewed scenarios during expansion; keep the injection source isolated.                                    |
| Candidate approval preceded serialization of final excerpts                   | The owner subsequently confirmed the final serialized ML/DSA/Math records. One recorded reviewer is not independent double annotation; semantic review still needs to be distinguished from exact excerpt matching. |
| Unanswerable/partial cases require semantic absence review                    | Keyword search and checked-document metadata do not prove absence. Review the entire permitted scope, including relevant difficult-to-extract material.       |
| 29 declared families for 30 cases                                             | Keep related variants in pilot; check semantic duplicates and family isolation against future dev/test candidates.                                            |

## 5. Local release checklist

The approved records have been packaged into `datasets/v1/pilot.jsonl`. The following command passed on 2026-12-09 and saved `evaluation/results/pilot-golden-validation.json`; rerun it before release if any input changes:

```powershell
uv run python evaluation/scripts/check_test_case_schema.py
uv run python evaluation/scripts/validate_dataset.py `
    evaluation/datasets/v1/pilot.jsonl `
    --fixtures evaluation/fixtures/registry.json `
    --mode golden `
    --expected-split pilot `
    --report evaluation/results/pilot-golden-validation.json
```

The saved validation report records 30 valid cases, 39 matched evidence units, 18 core documents, zero errors and zero warnings. The pilot JSONL, raw inputs, validation report, registry, isolated injection source, import plan, schema, manifest and review metadata were copied with verified hashes to the private snapshot at `E:\Projects\OnlineEducationPlatform\evaluation-release-snapshots\pilot-1.0.0-2026-12-09`. The original 18 source documents remain in the separate private `corpus-1.0.0` snapshot. The release manifest alongside the pilot snapshot records the actual Git revision after commit. Do not overwrite frozen artifacts; later material changes require explicit versioning, revalidation and review. Do not publish the corpus or dataset excerpts without verifying applicable redistribution rights.

## 6. Handoff to Milestone 4

The target remains 300 reviewed cases: 30 pilot, 120 development and 150 held-out test. The 30 pilot cases remain excluded from held-out quality claims. There are 270 remaining cases, 90 per course. The original 90 manual / 210 LLM-assisted target is provisional; retaining it would require 90 manual and 180 LLM-assisted cases in the remaining splits. Revise that ratio explicitly if desired, but retain 100% human review and accurate provenance.

Generate small batches of source-grounded candidates, preserve corpus/schema versions and evidence provenance, validate each batch, review answerability and meaningful evidence sets, detect duplicates and assign related families to one split. Add targeted coverage for partial/no evidence, both languages, Socratic behavior, alternative evidence and the remaining security fixtures. Keep held-out questions and answers out of tuning prompts and development analysis. Numeric quality thresholds remain deferred until a runnable baseline and metrics exist (decision D08).

## 7. Conclusion

Milestone 3 is closed for offline pilot data readiness: schema 0.2.1 and the approved 30-case pilot are frozen for bulk authoring. This is not an AI Tutor benchmark score. Runtime ingestion, authorization, retrieval and generation evaluation remain Milestone 4 work.
