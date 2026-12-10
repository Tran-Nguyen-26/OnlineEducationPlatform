# AI Tutor — Human Review Workflow (Milestone 4.6)

Status: offline implementation and mock checkpoint rehearsal. The later [4.7 live smoke path](generation-live-smoke.md) reuses the approval contract under a separate, owner-attested live checkpoint; this mock CLI still makes no provider calls or gold export. No change to the frozen corpus, pilot or schema.

## Components

- `evaluation/generation/review.py`: UTF-8 BOM CSV export/import, owner-confirmed checklist, independent review and adjudication, transaction-bound revisions/rejections, batch replacement/deferral, mock review audit history. Original canonical cases stay pending. `mock_reviewed` is a checkpoint operation status, **not** a schema review status.
- `evaluation/generation/approval.py`: offline pure finalization contract for trusted live records; rejects mock provenance/markers, requires explicit owner confirmation and hash-bound checklist, reruns draft screening and combined golden validation with earlier approvals and frozen pilot. Returns records, does not persist them or export golden datasets. Live orchestration must supply the complete trusted inventory (including earlier approved records) under transaction and enforce provenance/identity, unresolved-operation and batch gates. Synthetic tests of this contract do not prove provider execution or human identity.
- `evaluation/scripts/review_dataset.py`: local CLI reuses M4.4.7 verified artifact loading and existing mock checkpoint. It does not change existing fingerprinted modules.
- `tests/evaluation/test_review_workflow.py`: offline tests using the existing synthetic fixtures, rate ledger, checkpoint and actual validator.

## Local commands (PowerShell, run from ai-tutor)

```powershell
uv run --group eval python -m pytest -q tests/evaluation/test_review_workflow.py
uv run --group eval python -m pytest -q tests/evaluation
uv run --group eval python evaluation/scripts/prepare_evidence.py --check
uv run --group eval python evaluation/scripts/review_dataset.py --help
```

Use the existing initialized mock checkpoint containing pending candidates from 4.4.7. Keep live generation and external processing false. Confirm the private results directory is ignored by Git, including SQLite journals, CSV, JSON, temporary validation files and backups. Do not reset the rate ledger or copy real data into mock outputs. Use one local operator/process at a time.

```powershell
$reviewDir = 'evaluation/results/generation/mock-4.4.7'
uv run --group eval python evaluation/scripts/review_dataset.py status
uv run --group eval python evaluation/scripts/review_dataset.py export --out "$reviewDir/review-b01.csv"
uv run --group eval python evaluation/scripts/review_dataset.py audit --out "$reviewDir/audit-b01.json"
```

The export contains private question, reference answer, key points, evidence, policy context, scope and immutable hashes. Open CSV as UTF-8 and import columns as Text in Excel (Data > From Text/CSV) to preserve IDs, hashes, formula-protected display values and newlines. Save as CSV UTF-8, preserve headers and all rows. Do not edit read-only columns. Cells with formula-like prefixes/control characters are display-escaped, and the importer never reconstructs canonical content from spreadsheet cells. If Excel transforms read-only fields or truncates long cells, import fails closed; use a text editor or lossless CSV tool. Never publish or share these files externally.

### Decisions

Fill `decision` with `approved`, `revise` or `rejected`, `reviewer_id` with the confirmed local owner identifier, and `notes` with review rationale. Rows without decisions may stay blank (all decision metadata blank). For `approved`, enter `yes` in all five checks:

- `content_checked`: correctness, natural question, answer quality, reasoning, and genuine multi-hop necessity where applicable.
- `evidence_checked`: exact source locators, support for all key points/alternative evidence and any required full-scope absence review.
- `policy_checked`: correct expected tutor behavior, Socratic constraints, fixture/scope and language policy.
- `family_checked`: related families and split isolation, no duplicate leakage.
- `labels_checked`: actual category, difficulty, language and relevant tags.

For a second independent review, fill `second_reviewer_id`, `second_decision` and `second_notes`; use a different reviewer. If decisions disagree, `adjudication_notes` is required. The primary owner still makes the final decision. The 15% independent-review target is advisory; report actual coverage. Local reviewer IDs and explicit owner confirmation are attestations, not authentication or proof of independent review.

```powershell
uv run --group eval python evaluation/scripts/review_dataset.py import --csv "$reviewDir/review-b01.csv" --owner-id YOUR_REVIEWER_ID --confirm-owner
```

The importer runs a fresh audit under the checkpoint transaction, checks the snapshot/audit/case/provenance hashes, rejects missing/duplicate rows, stale review files, changed display columns and invalid decisions. No partial transaction on failure. A successful mock approval moves the operation to `mock_reviewed`; the canonical case stays pending and approved_slots stays zero. For a mixed batch, first import revise/rejected decisions (leave approval rows blank), then re-export and approve survivors after issues are resolved. All revisions require new review.

### Duplicate decisions

If the report is `needs_duplicate_review`, create a hash-bound template in the same directory:

```powershell
uv run --group eval python evaluation/scripts/review_dataset.py pairs-export --out "$reviewDir/pairs-b01.json"
```

Review every flagged pair using the private candidate/pilot records. Fill the template reviewer_id, `decision` (`distinct` or `related`), and `notes` for each pair. Reuse the same optional local embedding payload on audit/export/import if supplied. Related cross-split cases must be rejected/regenerated; related same-split cases need consistent families. Hard exact duplicates or cross-split declared families cannot be waived. Do not label real related questions distinct merely to clear a report. Synthetic rehearsal decisions are not real semantic reviews.

```powershell
uv run --group eval python evaluation/scripts/review_dataset.py import --csv "$reviewDir/review-b01.csv" --adjudications "$reviewDir/pairs-b01.json" --owner-id YOUR_REVIEWER_ID --confirm-owner
```

### Revision and rejection

`revise` first records a revision request; it does not edit canonical content. Re-export to obtain current hashes, then create a private JSON patch with `candidate_sha256`, `provenance_sha256` and `changes` (for example `{"question":"[MOCK ONLY] Revised example question?"}`). Use:

```powershell
uv run --group eval python evaluation/scripts/review_dataset.py revise --case-id CASE_ID --patch "$reviewDir/revision.json" --owner-id YOUR_REVIEWER_ID --confirm-owner --notes 'Reason for correction'
```

Allowed fields: question, reference_answer, expected_key_points, difficulty, case_family_id, tags, annotator_solution, forbidden_answer_elements. Only full-evidence non-security cases can be edited; absence/ambiguity/security cases or evidence/scope changes require regeneration. Mock markers must remain. Original source and structural validation rerun; edits receive new hashes and remain pending. Re-export and review again. If blocked by other invalid candidates, reject those first. The original DTO is retained; revision provenance records previous hashes and changed fields.

Rejected operations are retained with review history and remain eligible for explicit regeneration subject to attempt limits. Until the current batch is resolved, replace rejected slots or explicitly defer them with a reason:

```powershell
uv run --group eval python evaluation/scripts/review_dataset.py run --run-id YOUR_EXISTING_MOCK_RUN_ID --slot-id SLOT_ID
uv run --group eval python evaluation/scripts/review_dataset.py defer --slot-id SLOT_ID --owner-id YOUR_REVIEWER_ID --confirm-owner --notes 'Reason for deferral'
```

After completing the batch, use the **review-aware** `review_dataset.py run --run-id YOUR_EXISTING_MOCK_RUN_ID --count 5` for subsequent mock batches. Do not use the older `generate_dataset.py run` directly once review is active: its fingerprinted implementation is unchanged and it does not enforce M4.6 replacement/deferral or reviewed-history rules. The new CLI guards subsequent generation; this is a single-operator mock integration, not a multiuser access control boundary. Existing `generate_dataset.py` init/start-run/status/resume/absence/recover/close-run commands remain available for the matching checkpoint. Resolve unfinished operations before reviewing. Explicit deferred slots are not counted as approved; the automatic selector skips recorded deferrals, and an explicit slot request can revisit them subject to limits. The review-aware audit includes previous mock-reviewed candidates for duplicate screening; the original 4.5 standalone audit only reads pending candidates. Adjudications are bound to each fresh audit; previous flagged pairs may need re-adjudication on the next batch.

For `run` and `audit`, exit code 0 means completed/ready, 2 means a controlled stop or further review is needed, and 1 means blocked, fatal or an error. The JSON status remains the detailed result. `export`, `import`, `revise`, `defer` and `status` return 0 when their requested operation succeeds.

## Verification / known limits

- On this Windows repository, 37 review-workflow tests and all 602 evaluation tests passed. `prepare_evidence.py --check` passed for the existing 270 slots and 3,241 spans from 18 documents. The mock tests exercise CSV export/import, duplicate adjudication, revision, rejection, replacement/deferral, checkpoint reopening, CLI exit codes and the pure live-approval contract with synthetic inputs. They do not establish actual semantic approval or independent annotation.
- The [4.7 smoke orchestrator](generation-live-smoke.md) now uses `approval.py` to record smoke-only approvals in its isolated live checkpoint after owner attestation, verified account limits and document clearance. The 4.6 mock CLI remains separate. No real smoke dispatch has been performed here; local owner IDs are attestations rather than authentication. M5 owns golden dataset release and exact quota reconciliation. Similarity remains screening, not proof of semantic equivalence or factual correctness.
