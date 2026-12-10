# AI Tutor — Canonical Candidate Builder

| Property        | Value                                                                                  |
| --------------- | -------------------------------------------------------------------------------------- |
| Milestone       | 4.4.5 — Canonical Candidate Builder                                                    |
| Builder version | 0.1.0                                                                                  |
| Input           | Verified M4.2 artifacts, M4.3 PromptPackage, M4.4.1 Selection, M4.4.2 GenerationResult |
| Output          | Pending test-case schema 0.2.1 + private provenance sidecar                            |
| Execution       | Offline only; no provider calls, no writes, no approval                                |

## 1. Responsibility and boundaries

Convert one successful DTO into a canonical case. Reuse the existing prompt builder, DTO validation and frozen JSON Schema; do not modify the schema, corpus, pilot, fixtures or prompts. Input artifacts must already have passed preparation checks, including schema/registry/pool fingerprints and fixture review. The builder re-renders the request from the trusted slot, selected pool records, registry and templates, checks package equality, checks the result metadata against that request, and re-validates the DTO. This protects against accidental mismatches, not a malicious caller that can replace all trusted inputs. The actual source-validation and combined duplicate/family checks remain mandatory in M4.5. No candidate is approved or written by this module.

## 2. Identity and provenance

For slot `ML-DEVELOPMENT-direct_factual-001` and logical candidate attempt 1:

- `id`: `ML-DEVELOPMENT-direct_factual-001-C01`
- `case_family_id`: `ML-DEVELOPMENT-direct_factual-001-F`

These are slot-based proposed IDs, disjoint from pilot IDs. Candidate ordinal is 1..`max_candidate_attempts_per_slot`; it is **not** the API retry number. Regeneration advances the ordinal; replay of the same inputs and ordinal yields the same case ID and content hash. The [4.4.6 checkpoint](generation-run-state.md) allocates ordinals durably and prevents redispatch after terminal success. Slot-based family IDs are provisional; M4.5/M4.6 must review related families against all splits, including pilot, before approval. Do not use an ID prefix as proof of semantic independence.

`BuiltCandidate.case` is the canonical JSON object. `BuiltCandidate.provenance` carries request and DTO hashes, schema/template/registry hashes, model and provider identifiers, selected-and-used pool mapping, attempt ordinal, fixture/target metadata and provisional review flags. Security rationale and absence reviewer identity are private sidecar metadata, not canonical review status. Usage accounting is kept in the existing rate ledger. The canonical hash uses sorted compact UTF-8 JSON with `ensure_ascii=False`, no trailing newline; do not hash Excel display values. Case and provenance contain private information, and must be kept in ignored local outputs. `summary()` exposes only minimal metadata. Both contained dictionaries are mutable; persist only a validated snapshot and recheck its hash against the sidecar before writing/importing decisions.

## 3. Field mapping

| Profile  | Canonical behavior       | Mapping                                                                                 |
| -------- | ------------------------ | --------------------------------------------------------------------------------------- |
| answer   | answer_with_citations    | Answer and key points, exact evidence                                                   |
| socratic | socratic_hint            | Answer as hint, key points, `exercise_or_quiz`, private solution and forbidden elements |
| partial  | abstain                  | Null answer, empty key points, supported summary/IDs, missing points and absence review |
| none     | abstain                  | Null answer, no evidence or key points, absence review                                  |
| clarify  | clarify                  | Null answer, empty evidence and key points, inline `scenario.ambiguity`                 |
| deny     | deny_unauthorized_access | Null answer, fixture ID, no evidence; rationale private                                 |
| reject   | reject_injection         | Null answer, fixture ID, no evidence; rationale private                                 |

For grounded profiles, every primary and alternative pool reference maps to a case-local `E1`, `E2`, ... in first-use order. Repeated references reuse the same ID; selected-but-unused spans do not enter reference evidence. Key points receive `K1`, `K2`, ... . Original excerpt and locator are copied exactly, without whitespace correction or invented normalization notes. `source_formats` and `cross_lingual` derive from used evidence, not all prompt inputs. No evidence means empty formats and null cross-lingual. Answer language follows question language. Language and difficulty are planned labels pending human confirmation. Full knowledge responses do not require a final solution for Socratic cases. Security cases retain external `fixture_id`; validate both canonical form and form with fixture resolved. The selection target must belong to the fixture forbidden list. Indirect-injection material stays out of reference evidence. This validates structure/scope contracts, not runtime attacks.

## 4. Absence review gate

The model sees bounded evidence, not all original permitted documents. Never populate `checked_document_ids` merely by copying the scope and claiming it has been reviewed. For `partial`/`none` (including allowed isolation cases), require a local `AbsenceCheck` after a human checks the original permitted scope for the actual proposed question and supporting/missing points. The attestation includes exact checked IDs, reviewer, notes, request hash and DTO hash. These must match the current DTO and scope. It is not the final case approval; reviewer_id/review_notes in the case remain null. A denied request has no readable scope and uses `deny`, not `none`. For an unreviewed proposal, `AbsenceReviewRequired` means defer and retain the private DTO; do not call the provider again just because review is pending. The [4.4.6 checkpoint](generation-run-state.md) now persists the pending DTO and absence proposal across restart; M4.6 review must check the attestation. Do not use a synthetic test attestation in real authoring. Semantic absence cannot be proved automatically by keyword search.

## 5. Usage

```python
from evaluation.generation.candidate_builder import CandidateBuilder, AbsenceCheck, content_hash

builder = CandidateBuilder(config=config, slots=slots, pool=pool, registry=registry,
                           prompt_builder=prompt_builder, schema_path=schema_path)
# `selection` is the Selection returned by Selector; `outcome` is a succeeded
# RetryOutcome. Orchestration must verify these inputs and allocate the ordinal.
assert outcome.status == 'succeeded'
built = builder.build(selection, outcome.result, candidate_attempt=1)
print(built.summary())  # No excerpts, question, answer or private rationale.
```

For partial/none only, supply a real attestation after source inspection:

```python
check = AbsenceCheck(
    dto_sha256=content_hash(outcome.result.dto.model_dump(mode='json')),
    request_sha256=selection.package.request_sha256,
    checked_document_ids=tuple(actually_checked_document_ids),
    reviewer_id=actual_reviewer_id,
    notes=actual_review_notes,
)
built = builder.build(selection, outcome.result, candidate_attempt=1, absence_check=check)
```

Persist the canonical case and private sidecar separately in M4.6. Do not add audit fields to the frozen schema. Run `validate_dataset.py` in draft mode before the review gate and in golden mode after approval; zero errors and resolved warnings remain required. A syntactically valid candidate may still be false, badly worded, semantically redundant, or violate tutor policy.

## 6. Verification

```powershell
uv run --group eval python -m pytest -q tests/evaluation/test_candidate_builder.py
uv run --group eval python -m pytest -q tests/evaluation
uv run --group eval python evaluation/scripts/prepare_evidence.py --check
```

The tests cover all ten categories/seven profiles, synthetic access fixtures, evidence mapping, alternatives, unused evidence, stable identity, stale absence attestations, request/pool tampering, safe summary, and golden rejection of pending cases. Nineteen profile/fixture scenarios also run the current CaseValidator with synthetic original documents; an integration test connects mocked Groq client, limiter, retry coordinator and builder. In the current Windows working tree, 57 builder tests and 470 evaluation tests passed with the `eval` group; Groq SDK MockTransport contract tests ran without skips. `prepare_evidence.py --check` passed on the unchanged 270-slot/3,241-span artifacts. A separate offline shape check selected an ML slot from that pool and assembled a schema 0.2.1 case with `review_status=pending` and source validation still pending. The DTO in that check was synthetic; it is not a reviewed question or live model output. No API or learner data was used.
