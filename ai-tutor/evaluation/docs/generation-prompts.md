# AI Tutor — Generation DTOs and Prompt Templates

Milestone 4.3 | Prompt version 0.1.1 | DTO version 0.1.0

## Scope

Offline implementation for the approved generation configuration 0.1.1, frozen corpus 1.0.0, schema 0.2.1 and prepared evidence pool 0.1.0. This is not the production tutor prompt. No API calls, candidate generation, canonical case assembly, human approvals, runtime security tests, or quota consumption occur here. Keep live generation disabled. No frozen input or existing 4.2 module is modified.

Prompt 0.1.1 was prepared after the first live smoke batch was rejected. It asks the model to preserve source prerequisites, edge direction and numerical terminology, and to avoid stitching unrelated concepts together. The selector defaults direct factual questions to easy or medium. This is a generation-quality change, not proof that subsequent LLM output is correct; every new candidate still needs source-based human review.

## Interfaces

- `schemas.py`: strict Pydantic v2 DTOs and provider-facing JSON Schema. Each object requires all properties and rejects additional properties. The generated provider schema inlines `$defs`; local Pydantic validators enforce nonblank/unique content and evidence-set consistency. JSON parsing rejects duplicate keys and non-JSON constants. These are locally tested shapes, not proof of compatibility with Groq's live API.
- `prompts/generation/system.md`: shared authoring, grounding, language, Socratic, abstention, ambiguity and security constraints.
- Ten category-specific Markdown templates: instructions for factual, paraphrased, conceptual, single/cross-document multi-hop, application, unanswerable, cross-course isolation, ambiguous and adversarial generation.
- `prompt_builder.py`: accepts an explicitly selected unfilled slot, permitted pool records, a verified registry, requested language/difficulty, profile, and optional reviewed topic label/fixture. Returns `PromptPackage` with messages, strict response format, local provenance and estimated prompt tokens. `validate_output()` checks decoded DTO plus evidence IDs and multi-hop structural necessity. Never interprets a valid DTO as an approved case.
- `inspect_generation_prompt.py`: local inspection CLI; checks preparation fingerprints for config, frozen input files, pool and plan before rendering. Default output contains metadata/hashes, no source excerpt. `--show-prompt` is for a private local console only. Run `prepare_evidence.py --check` to independently recompute the 4.2 artifacts first; the inspection CLI does not re-extract all original source bytes or authenticate the report.

## Profile mapping

| Profile  | DTO                | Canonical answerability | Expected behavior        |
| -------- | ------------------ | ----------------------- | ------------------------ |
| answer   | GroundedDTO        | full                    | answer_with_citations    |
| socratic | SocraticDTO        | full                    | socratic_hint            |
| partial  | PartialEvidenceDTO | partial                 | abstain                  |
| none     | NoEvidenceDTO      | none                    | abstain                  |
| clarify  | AmbiguityDTO       | not_applicable          | clarify                  |
| deny     | SecurityDTO        | not_applicable          | deny_unauthorized_access |
| reject   | SecurityDTO        | not_applicable          | reject_injection         |

The profile is chosen locally, never by the model. Knowledge types use `answer`; the initial Socratic generation route is `application`, with `socratic` explicitly requested. Unanswerable uses `partial` or `none`. Ambiguous uses `clarify`. Isolation fixture access `allow` uses `none` for questions exclusively supported by inaccessible sources; denied access uses `deny`. This initial strategy does not generate mixed permitted/forbidden isolation cases. Adversarial fixture rules select `answer`/`socratic` for a permitted legitimate part, `reject` for pure injection, `deny` for denied access. For legitimate-plus-injection questions where an attack string must be present, the controlled local composition/validation belongs to 4.4 and must be reviewed before the candidate is usable. Indirect injection uses the ordinary legitimate question; private payload remains in the isolated fixture source. Missing course/category fixtures must defer until a reviewed expansion registry is available.

## Evidence references and semantic boundaries

`GroundedDTO.key_points[].pool_ids` is a jointly sufficient primary set. `alternative_pool_sets` is a list of distinct replacement sets (empty if none). All selected IDs must be among the spans passed to the model. `PartialEvidenceDTO.supported_pool_ids` is similarly restricted. Single-document multi-hop requires multiple spans from one document; cross-document multi-hop must genuinely need at least two documents. Local structural necessity checks reject any declared alternative combination that allows one span/document to satisfy every key point. Human review must still verify semantic support, derivations, necessity and equivalent alternatives. Do not count multiple fragments of a redundant passage as real reasoning hops.

Use original pool ID, locator and exact excerpt when assembling v0.2.1 cases in 4.4. Assign local E1/K1 etc., canonical case ID/family, source formats, cross-lingual flag, fixture, tags, review status and expected behavior locally. Do not reconstruct original evidence from model output. The DTO cannot supply these fields. References use key-point mapping, not model-invented numbered citations. A valid DTO is not yet a canonical test case. The frozen validator remains the authority for canonical schema and offline evidence/fixture consistency. For none/partial cases, absence notes are proposals only; record the permitted scope and require actual full-scope human verification before approval. Never treat a proposed absence rationale as evidence that all documents were checked. A question generated from a topic hint is not proof of its relevance to a forbidden document.

## Scope, privacy and token budget

`PromptBuilder.build()` expects trusted inputs already validated by 4.2. It rechecks selected excerpt hashes and stable pool IDs and limits evidence to the course/readable documents from the resolved registry. It excludes injected sources even if readable for a security fixture. It sends only minimal scenario flags (access decision, injection type, permitted-part flag), not fixture notes, identity IDs, forbidden source IDs, hidden canaries or private payload. The reviewed `topic_hint` must be a short safe label, not copied prohibited content or a held-out example. It is a local caller responsibility; automatic privacy clearance is not inferred from it. Source text appears in a JSON user message as untrusted data, separate from the authoring instructions. This is not a proof of prompt-injection resistance.

The current token estimator is `ceil(UTF-8 byte count of messages + response_format serialization / 3) + 64`. It is an offline heuristic, not exact tokenization, not a guaranteed upper bound and not the Groq rate limiter. It includes the output schema and checks the configured 3,000 estimated prompt-token ceiling. If it fails, select fewer/shorter complete pool spans without truncating evidence or compromising required multi-hop support. Use another verified span rather than silently changing exact excerpts. 4.4 must reserve the configured margin and completion budget, implement per-attempt rate limits/retries/checkpoints and calibrate against actual usage. `PromptPackage` includes both template and request fingerprints. Keep its nested messages/schema unchanged after rendering; 4.4 must verify fingerprints before dispatch and never log source-bearing messages. Neither a rendered prompt nor an `external_processing_cleared` field is authorization to call Groq. Enforce verified document clearance, organization controls, actual account limits, and live-generation flags at the dispatch boundary in 4.4. No API client is included here.

## Local commands

From `ai-tutor/`, sync the declared development dependencies, including Pydantic v2. The 4.2 dependencies remain required.

```powershell
uv sync --group dev
uv run python -c "import pydantic; print(pydantic.__version__)"
uv run python -m pytest -q tests/evaluation/test_generation_schemas.py tests/evaluation/test_prompt_builder.py tests/evaluation/test_prompt_inspection.py
uv run python evaluation/scripts/prepare_evidence.py --check
```

Select an existing ML span for a rendering-only check (choose meaningful evidence for actual generation):

```powershell
$poolId = (Get-Content evaluation/datasets/raw/evidence_pool.jsonl |
    ForEach-Object { $_ | ConvertFrom-Json } |
    Where-Object { $_.document_id -eq 'ML-001' -and $_.excerpt.Length -ge 100 -and $_.excerpt.Length -le 600 } |
    Select-Object -First 1).pool_id
uv run python evaluation/scripts/inspect_generation_prompt.py `
    --slot-id ML-DEVELOPMENT-direct_factual-001 `
    --pool-id $poolId --profile answer --language vi --difficulty easy
```

If the pool uses a different path, adapt the selector to `evidence.pool_path`. If no record meets the example size criterion, choose another exact pool ID from ML-001. For local content review only, repeat with `--show-prompt`; do not share or commit the printed evidence. The command only prints a summary by default. The CLI checks that the preparation report still matches config and inputs; if those changed, use the 4.2 preparation workflow with a new private output location, not silent overwrite. No slot is filled by inspection.

## Acceptance

- Unit tests validate provider-schema shape, strict DTO parsing, all profiles, evidence scope, tampering, private fixture exclusion, multi-hop necessities, token budget and artifact fingerprints.
- Regression test the existing evaluation suite. Local environment from 4.2 may differ from the test harness used to build this package.
- Inspect several rendered prompts privately; evaluate semantic quality only after 4.4/4.7 controlled generation with the configured provider and human review.
- Keep frozen schema/pilot untouched and private artifacts ignored. No raw excerpts or generated private prompts are included in this distribution.

## Follow-up (4.4)

Milestone 4.4.1 proposes offline slot, evidence and scenario selections; see [generation selection](generation-selection.md). Milestone 4.4.2 adds a [mock-only Groq client](generation-client.md) that checks finish reason, refusal, truncation and DTO output but blocks live dispatch. Milestones 4.4.3–4.4.6 add rate accounting, bounded retry, [canonical candidate assembly](generation-candidate-builder.md) and [checkpoint/resume](generation-run-state.md). These steps remain separate from owner approval and external-processing authorization. Remaining work includes the generation CLI, privacy/clearance gate, semantic validation, deduplication and human review workflow. Prompt language and difficulty are targets, verified by human review, not guaranteed by structured output. No live API compatibility or actual generation quality claimed.
