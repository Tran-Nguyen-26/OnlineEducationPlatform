# Milestone 4.5 — Candidate quality gate (v0.1.0)

All five M4.5 work items are implemented as a read-only post-generation gate. This is a screening tool, not a model evaluator or an approval system. No schema, configuration, checkpoint format, rate ledger, frozen pilot or existing generation code is replaced. The M4.4.7 mock namespace remains separate from any future live namespace. No provider or embedding network calls are made.

## Files and responsibilities

- `generation/deduplication.py`: NFC + casefold + whitespace exact comparison; token-count cosine, character trigram cosine, shared exact evidence spans, declared family/split checks, optional local embedding cosine. All pairs involving at least one current candidate are compared, across courses and splits; pilot-pilot pairs are not re-screened. Similarity thresholds 0.80 token and 0.82 char are provisional screening heuristics, not calibrated acceptance criteria. Shared spans alone can flag legitimate questions; they are never proof of duplication.
- `generation/candidate_quality.py`: immutable inventory snapshot, candidate/provenance/evidence mapping integrity checks; invokes the existing `validate_dataset()` in draft mode against the original documents with the frozen pilot plus all current candidates. Warnings/errors block batch readiness. Exact normalized question duplicates and family leakage block; lexical and embedding matches require human pair review. It also validates hash-bound pair decisions and exposes `require_review_ready()` for M4.6. Does not approve, delete, revise, merge, or fill slots.
- `scripts/check_candidate_quality.py`: reads the complete M4.4.7 mock checkpoint, verifies prepared artifacts using existing CLI, invokes the quality gate, checks the snapshot again and optionally writes a new private report. Only summary counts on stdout. No provider client initialization.
- `tests/evaluation/test_candidate_quality.py`: tests using the real original-source validator and synthetic inputs, plus existing generation checkpoint fixture.

## Run from ai-tutor root (PowerShell)

```powershell
uv run --group eval python -m pytest -q tests/evaluation/test_candidate_quality.py
uv run --group eval python -m pytest -q tests/evaluation
uv run --group eval python evaluation/scripts/prepare_evidence.py --check
uv run --group eval python evaluation/scripts/check_candidate_quality.py --report evaluation/results/generation/mock-4.4.7/quality-report.json
```

The checkpoint must already exist (4.4.7 `init` and `run`). Report path must be inside the existing private mock state directory. Choose a fresh filename on subsequent audits. Do not commit reports, temporary candidate JSONL, embeddings, adjudications or SQLite files. CLI exit codes: 0 = screening ready for human review (mock inspection only); 1 = blocked or error; 2 = incomplete, empty or duplicate-review required. `validation.errors=0` is not sufficient to pass the gate. `gold_eligible` is always false at M4.5. A valid mock report never authorizes a real review/export.

## Review duplicate flags

A report includes pair IDs, splits, similarity scores and reason codes, not questions/excerpts. Authorized reviewers inspect the actual candidate and pilot in a private authoring environment. Do not share held-out pair details or texts with tuning participants. No auto-delete or auto-merge. If exact duplicates or declared family leakage are found, revise/reject affected candidates through the later review workflow; never change the frozen pilot. For `needs_duplicate_review`, record one decision for every review pair using the exact report hash (not file byte hash):

```powershell
uv run --group eval python -c "import json; from pathlib import Path; from evaluation.generation.candidate_builder import content_hash; p=Path('evaluation/results/generation/mock-4.4.7/quality-report.json'); print(content_hash(json.loads(p.read_text(encoding='utf-8-sig'))))"
```

Private `pair-decisions.json` structure (replace placeholders with actual values):

```json
{
  "audit_sha256": "<canonical report hash>",
  "reviewer_id": "<reviewer>",
  "pairs": [
    {
      "left_id": "<first case id>",
      "right_id": "<second case id>",
      "decision": "distinct",
      "notes": "Different intent, answers and evidence reviewed."
    }
  ]
}
```

`decision` is `distinct` or `related`. A related cross-split pair blocks the gate. Related same-split cases need a consistent family assignment; already declared same-split families can be confirmed as related. Conflicting family declarations block. Revisions and re-audit are required; decisions cannot edit the checkpoint. Run a fresh audit with the same inputs and optional embedding index:

```powershell
uv run --group eval python evaluation/scripts/check_candidate_quality.py --adjudications evaluation/results/generation/mock-4.4.7/pair-decisions.json --report evaluation/results/generation/mock-4.4.7/quality-reviewed.json
```

The decision hash binds to the entire original audit, including checkpoint snapshot, candidate hashes, provenance, policy/results and release hashes. A changed checkpoint invalidates it. Never treat duplicate adjudication as semantic answer verification or owner approval.

## Optional semantic embedding index

The default performs deterministic offline lexical screening. No embedding model is included, downloaded or assumed installed. `semantic_similarity_threshold: null` preserves the approved configuration; if vectors are supplied, nearest semantic neighbors are advisory. With a future reviewed threshold, semantic hits become review flags, never automatic rejection. A configured threshold without complete vectors fails closed. The index can be produced separately by an authorized local multilingual encoder and must include every question in the pilot plus current candidate inventory. Format:

```json
{
  "version": "0.1.0",
  "model": "<local model identifier and revision>",
  "rows": [
    {
      "case_id": "<case id>",
      "question_sha256": "<hash of NFC/casefold/whitespace normalized question>",
      "vector": [0.1, 0.2, 0.3]
    }
  ]
}
```

Use `question_hash()` from `deduplication.py` to compute the hash; reject missing, stale or duplicate rows, inconsistent dimensions and invalid values. Model metadata is supplied by the encoder operator, not independently attested by this gate. Use `--embeddings evaluation/results/generation/mock-4.4.7/embedding-index.json` with the CLI. Keep the index private. Synthetic-vector tests verify math/contracts, not real multilingual semantic accuracy. Calibrate the model and thresholds in 4.7 on reviewed examples; do not use held-out labels for tuning.

## Integration boundary for M4.6

The standalone 4.5 CLI reads pending mock candidates only. The [4.6 review adapter](generation-human-review.md) adds previously `mock_reviewed` candidates to each fresh screening inventory and records rejected/revised attempts separately in the checkpoint. Unresolved operations prevent review readiness. The future live orchestrator must recompute the gate against its full trusted inventory at review/export/import time and bind approval to exact case/provenance/inventory and decision hashes inside its transaction. `require_review_ready()` is a guard on a freshly computed report, not authentication of an arbitrary saved JSON file. The read-only adapter reuses the private RunState transaction interface to preserve 4.4.7 fingerprints. Source validation checks schema, locator, scope and exact evidence; it does not prove entailment or absence. Final owner review and combined golden validation remain mandatory. The CLI does not implement live generation, real approval or checkpoint migrations.

On this Windows repository, 28 quality-gate tests and all 565 evaluation tests passed. The gate also checked the real frozen pilot in read-only mode: 30 valid cases, 39 matched evidence excerpts, zero errors and zero warnings. `prepare_evidence.py --check` passed for the existing 270 slots and 3,241 spans. These checks did not generate candidates or call an API.
