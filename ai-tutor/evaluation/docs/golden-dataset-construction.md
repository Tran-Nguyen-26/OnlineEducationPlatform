# M5 — Golden Dataset Construction (proposed execution plan)

## 5.1 — Baseline inventory and handoff (offline)

Run from ai-tutor:

```powershell
uv run python -m pytest -q tests/evaluation/test_golden_plan.py
uv run python evaluation/scripts/plan_golden_dataset.py
```

The CLI reuses M4.7 input loading and original source checksum checks, verifies the stored smoke plan fingerprint and reconstructs its prompt recipes if present. It prints metadata only and does not dispatch, create a checkpoint, modify the frozen plan, or approve/promote cases. Its zero-approved slot counts are the original baseline, not a dynamic report of later approvals. A plan is not authorization. A smoke plan without scenario coverage is a coverage gap, not a proof that robustness live testing passed. Do not replace an existing plan/checkpoint to conceal failed or incomplete tests.

The command defaults to the active DeepSeek profile. The historical Groq profile can be supplied explicitly, but its retired smoke plan may fail fingerprint verification; do not rewrite it to force a pass. The private DeepSeek smoke report currently records `smoke_passed` with 10/10 owner-approved smoke candidates, zero unknown attempts and zero pending reservations. These candidates are not promoted: the M5.1 inventory correctly starts with 270 unfilled slots, and the smoke plan section describes planned coverage only. Review `evaluation/results/generation/live-smoke-deepseek/smoke-report.json` separately for the live outcome. The current ten-request smoke did not cover scenario-based cases.

Hard targets: 30 frozen pilot, 120 development, 150 test. Each course has 10 pilot, 40 development, 50 test. Remaining strategy counts: 150 evidence-based, 54 multi-evidence, 66 scenario-based. Language/difficulty targets are soft; retain accurate labels. All candidates must be owner-reviewed; independent review target is 15% of all 300 where feasible, with actual coverage and adjudication recorded.

## 5.2 — Live acceptance and bulk authoring prerequisites

- The DeepSeek M4.7 smoke passed with 10/10 owner-approved candidates. Recheck authorization freshness, account limits, pricing and provider data controls before bulk live dispatch; the smoke approval alone does not authorize 270 requests.
- The completed smoke covered knowledge strategies and DOCX, Markdown and TXT sources, but no scenario-based cases. Plan a separately authorized scenario diagnostic or record an explicit reviewed deviation before broad generation. Preserve actual usage, costs, rejection reasons and review time.
- Review and version additional security fixtures, notably mathematics isolation, without changing the frozen pilot registry. Approve scenario hints and verify full permitted original scope for absence claims.
- The guarded DeepSeek bulk adapter, shared-ledger checkpoint path, per-run budgets, resumable candidate lifecycle, mixed approve/revise/reject and cross-batch quality checks completed M5.2 acceptance on 2026-12-10. The owner approved the two-fixture scenario overlay, exact two-request bulk plan and both resulting candidates. The run is closed with two approved development slots, two settled attempts, no pending reservations or halt, and 676 passing evaluation regression tests. The remaining 268 slots and smoke promotion belong to subsequent Milestone 5 authoring; the limited M4.7 smoke CLI is not a bulk generation tool. Preserve the shared ledger and offline base configuration.
- The explicit, hash-bound smoke promotion path validates approved records, slots, source/evidence, review and leakage checks. An ephemeral local probe promoted all ten into a disposable checkpoint; no smoke candidate has been promoted into the actual golden dataset. Promotion under a changed registry requires an explicit reviewed migration.

## 5.3 — Development dataset construction

Fill remaining Development slots with small owner-reviewed batches (maximum five pending). Count only unique validated approved quota-compatible cases, not responses or attempts. Stop for rejections, review, quota exhaustion or authorization expiry. Track coverage deficits against approved cases; use all source formats, both partial and none per course, Socratic, alternative evidence and all required fixtures. Freeze dev for later tuning; no held-out content in tuning.

## 5.4 — Held-out test dataset construction

Fill 150 test slots in a private workflow. Compare against pilot/dev for duplicate questions and family leakage without exposing held-out content to tuning participants. Record reviewer separation limitations and independent review. No test-driven optimization.

## 5.5 — Combined validation and coverage audit

Validate full canonical v0.2.1 cases against original frozen sources and the reviewed fixture versions. Require zero errors, resolve warnings, verify exact/near duplicate and family adjudication, scope/answerability/behavior, quotas, language/difficulty labels and provenance. Record any unmet soft targets and independent review coverage; never relabel or silently change hard quotas.

## 5.6 — Dataset release

Export approved development and held-out JSONL separately, keep pilot bytes unchanged, produce a release manifest with counts, checksums, artifact versions and audit/review reports. Run golden validation per split and combined cross-split checks. Freeze privately with a reproducible release snapshot. Do not commit corpus/excerpts/candidates, authorization, review CSV or held-out cases to public Git. Evaluation runner and production metrics are outside M5.
