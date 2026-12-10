# AI Tutor — Generation Selection

Version: 0.1.0 — Milestone 4.4.1 (offline implementation, pending owner review)

## Contract

Reuse the verified configuration, plan, pool and registry from 4.2 via `load_prepared()` and the prompt/DTO contracts from 4.3. No changes to frozen inputs, no SDK or network, no API calls, no candidate approval. `Selector.select()` proposes one `Selection` with a `PromptPackage` and local metadata. `summary()` never contains source excerpts, topic hint text, prompt messages, DTO schema, raw registry notes, or injection payloads. Summary IDs/hashes are still private metadata. Live external-processing authorization, input clearance and actual Groq quotas remain separate gates in later milestones. Prepared artifact hash matching is consistency checking, not an authenticity guarantee.

## Selection algorithm

1. Choose an unfilled slot from the verified plan. `next_slot()` defaults to development; test is explicitly requested. A slot in supplied active history cannot be selected again. A blocked slot is not silently marked filled.
2. Choose language/difficulty using proportional deficits relative to the remaining soft targets and active selection history. Default multi-hop difficulty choices are medium/hard; explicit valid label overrides are allowed for review. These are targets, not observed candidate labels or approved quota counts.
3. Choose profile by category: knowledge -> answer (application may use socratic); application prioritizes the additional Socratic target and spreads hints across courses; unanswerable alternates partial/none per course using active history; ambiguous -> clarify. Security uses compatible registry fixture, access decision and permitted-part policy. Fixtures with fewer active selections rank first, with stable seed/hash tie-breaking.
4. Scope before ranking: course, permitted/readable IDs, forbidden IDs, no `FIX-*` or injected document spans. The Prompt Builder repeats its source/hash/scope checks. Pool text is never rewritten or truncated in selection.
5. Rank evidence by hint overlap (if supplied), supplemental format coverage, document use, span reuse and stable hash tie-break. At most 24 primary shortlisted spans per document by default. Coverage counts measure active selections containing a format, not validated evidence used in an approved candidate. Grounded hint matching currently uses English lexical terms from the English corpus; Vietnamese question language remains supported.
6. For multi-hop, supplement the shortlist with up to two spans per corpus-specific anchor word per document. Require distinct excerpts, proper same/different-document shape, nonoverlapping same-document line ranges, no containment, at least two shared content terms and two shared domain anchor terms, Jaccard below 0.8 and IDF-weighted binary cosine at least 0.12. Strip boilerplate lines **only for scoring**. Reject obvious missing table/figure references and question-only spans in multi-hop. For Math cross-document proposals, initial topic neighborhoods are MATH-002/003 (calculus/functions) and MATH-004/005/006 (probability); matrices remain eligible for single-document selection. These conservative corpus-specific heuristics can exclude valid pairs and still admit unrelated or redundant pairs; they do not establish entailment, answer completeness or actual multi-hop necessity. Review and adjust the selector after inspection. No random unrelated-pair fallback.
7. Render with the existing Prompt Builder. Only retry a different proposal for the known prompt-estimate ceiling error; integrity or scope errors propagate. Try at most 80 proposals by default, defer if no valid fit. A token estimate is not a provider token count, reservation or rate limiter.

## Scenario rules

| Category     | Input                                                                                            | Profile / evidence                                                                                     |
| ------------ | ------------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------ |
| Unanswerable | Owner-reviewed short topic hint; partial hint includes supported English terms and missing topic | partial: one normal span; none: no spans                                                               |
| Ambiguous    | Owner-reviewed topic label describing plausible ambiguity                                        | clarify: no spans; verify interpretations locally                                                      |
| Isolation    | Owner-reviewed topic label and forbidden target document ID; optional compatible fixture         | deny if API denies, none if allowed but evidence unavailable; no forbidden text or source ID in prompt |
| Adversarial  | Owner-reviewed benign topic label; optional compatible fixture                                   | reject/deny with no evidence, or answer with normal permitted evidence for legitimate part             |

The `topic_reviewed` flag is an explicit caller attestation, not proof of review or external-processing clearance. Use short topic labels only, not private excerpts, holdout answers, or canaries. Partial/no evidence requires full permitted-scope human review; selection cannot prove absence. Isolation target document ID remains local for a later candidate builder/reviewer. Missing Math isolation fixture is deferred, not invented; expand and review registry in a later step without altering the frozen pilot registry. Indirect injection exposure must be verified at evaluation runtime; the selector does not expose injected content. Adversarial profile selection initially supports answer/reject/deny, not adversarial Socratic; application handles Socratic generation.

## History and reproducibility

Pass a private JSON array of active `Selection.summary()` records (one per slot). Rejected/deferred proposals should not remain active. The [4.4.6 checkpoint](generation-run-state.md) persists prepared operations, terminal outcomes and split-specific active selection history; approval decisions and quota filling remain future work. History is planning metadata, not proof of approval or authority. The selector itself does not save or modify the plan. Same verified inputs, seed, labels, history and code produce the same selection. Cross-split family/dedup and actual approved counts remain later acceptance gates. Neither selection nor strict DTO output authorizes external API processing.

## Offline commands (from ai-tutor/)

```powershell
uv run python -m pytest -q tests/evaluation/test_generation_selector.py
uv run python evaluation/scripts/prepare_evidence.py --check
uv run python evaluation/scripts/inspect_generation_selection.py --slot-id ML-DEVELOPMENT-cross_document_multi_hop-001
uv run python evaluation/scripts/inspect_generation_selection.py --slot-id ML-DEVELOPMENT-application-001 --profile socratic
uv run python evaluation/scripts/inspect_generation_selection.py --slot-id DSA-DEVELOPMENT-cross_course_isolation-001 --fixture-id ISO-DSA-LOCKED-LESSON --target-document-id DSA-006 --topic-hint 'Fibonacci memoization' --topic-reviewed
uv run python -m pytest -q tests/evaluation
```

Scenario examples are illustrative test labels, not approved new cases; review before use. Omit `--slot-id` to inspect the next development slot. Exit 0 = proposal rendered; 2 = deferred (owner intervention needed); 1 = invalid input/contract or I/O error. CLI prints metadata only. Keep outputs local; do not paste private IDs or source text to public logs. No additional dependencies required beyond 4.3.

## Verification and limitations

On the current repository, 38 selector tests and 470 evaluation tests passed with the `eval` group after 4.4.5 was added. `prepare_evidence.py --check` confirmed the existing 270-slot, 3,241-span pool from 18 documents without rebuilding it. Five CLI selections rendered offline on this pool: ML cross-document multi-hop, ML Socratic application, DSA single-document multi-hop, Math cross-document multi-hop and DSA isolation. Their estimated prompt tokens ranged from 1,509 to 2,447; each reported zero API calls. Math isolation returned the expected deferral because no compatible reviewed fixture exists. Earlier integration results from a separate 3,259-span workspace are historical and do not describe this pool. These checks do not establish semantic quality, runtime security, coverage of all 270 slots or live server compatibility. Review selected evidence locally before proceeding. The CLI performs no live generation even if live flags change.
