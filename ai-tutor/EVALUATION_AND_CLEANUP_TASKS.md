# AI Tutor — Evaluation, integration and documentation tracker

Updated: 2026-12-11. Tick a task only after its evidence and checks are saved. The acceptance criteria for N1–N3 remain in [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md).

## RAG configuration

- [x] Validate the 300-case dev/test dataset and save the audit results.
- [x] Compare chunk length/overlap, embedding dimensions, top-k, threshold, excerpt length and prompt on dev; freeze one configuration and evaluate it on test. See [configuration evaluation](evaluation/CONFIG_OPTIMIZATION_2026-12-11.md).
- [x] Add a per-configuration quality, latency, token and estimated USD comparison with explicit prices and assumptions. The saved aggregate is `evaluation/results/cost/config-tradeoffs-2026-12-11.json`; the table and decision are in [configuration evaluation](evaluation/CONFIG_OPTIMIZATION_2026-12-11.md).
- [x] Run a paired DeepSeek Flash versus Groq GPT-OSS 120B generation benchmark on the same frozen questions, retrieved evidence and prompt. Per-case outputs, retries, latency, tokens and quality/cost metrics are saved locally; the decision and limits are in [provider comparison](evaluation/PROVIDER_COMPARISON_2026-12-11.md).

## Integration and delivery

- [x] Commit the previously uncommitted AI Tutor work locally (`db90770`).
- [x] Resolve integration conflicts with `origin/dev-2`; Python 918 passed, focused exam-lock Java tests passed, frontend AI Tutor/auth tests and build passed. Full-suite infrastructure/timeouts are documented in [non-functional status](docs/nonfunctional-status-2026-12-11.md).
- [x] Complete merge commit `0158272` and push AI Tutor work to `dev-2` without rewriting remote history.

## Non-functional requirements

- [x] Audit N1–N3, finish the feasible browser-cache isolation fix and saved evaluation measurements, and leave unmet production or independent-review gates open. See [non-functional status](docs/nonfunctional-status-2026-12-11.md).
- [ ] Save measurements and update checked subitems with evidence in the plan; create and push a separate commit for this phase.

## Documentation cleanup

- [ ] Inventory AI Tutor docs, references and current validity; identify obsolete/duplicate files.
- [ ] Consolidate or remove obsolete docs, use consistent professional names and structure, repair links, and keep historical evidence discoverable.
- [ ] Check links, tests affected by renames, commit and push the cleanup; update this tracker.
