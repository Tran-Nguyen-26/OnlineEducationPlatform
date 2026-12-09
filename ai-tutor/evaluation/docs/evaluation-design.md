# AI Tutor — Evaluation Design

| Property | Value                                           |
| -------- | ----------------------------------------------- |
| Project  | OnlineEducationPlatform / AI Tutor              |
| Version  | 0.2.1                                           |
| Status   | Design approved — benchmark assets and evidence pending |
| Corpus   | 1.0.0 frozen (18 approved documents)            |
| Scope    | Text-based, course-scoped RAG evaluation        |

## 1. Purpose

Evaluate whether AI Tutor retrieves relevant authorized course material and provides accurate, useful and traceable answers to student questions. The evaluation must identify errors at the document-processing, retrieval, context-assembly and generation stages, support fair comparisons between configurations, and produce reproducible evidence for the course project report.

The benchmark is a deliberately stratified engineering evaluation, not a statistically representative survey of all platform users or courses.

The product behavior and evaluation approach in this version are settled. Quotas, fixtures and numeric acceptance gates are refined through the pilot and baseline under the change-control rules below; these are execution tasks, not unanswered product-policy questions.

## 2. Current status and scope

The current corpus consists of 18 downloaded documents. All 18 local files match the frozen manifest's SHA-256 values and are readable by the offline inspector. The manifest-bound `corpus/review.json` checklist marks all 18 approved for private, noncommercial, text-only evaluation; the project owner confirmed this use in Viet Nam for `MATH-005` and `MATH-006`. The corpus was frozen on 2026-12-08, and an exact snapshot of the 18 source files, manifest and review file is preserved at `E:\Projects\OnlineEducationPlatform\evaluation-corpus-snapshots\corpus-1.0.0`. Public redistribution remains unverified for all sources; do not publish source files. The project owner confirmed that the changed `ML-001` content is intentional and that the current SHA-256 (`817fe68a2f3887a4071a98bce4ff7201a1e803135be1e74e586657a763d69f73`) is the version to retain in corpus 1.0.0. Some Markdown image references are unresolved; ingestion through the production path still requires verification. See `corpus-inspection.md` for the freeze procedure.

| Corpus field | Value |
| --- | --- |
| `corpus_version` | `1.0.0` |
| `corpus_status` | `frozen` |
| `document_count` | `18` |
| `approved_documents` | `18` |

Implementation status matters for interpreting this design: `annotation-guidelines.md`, the corpus collector and inspector, the review/freeze tool, a frozen pilot JSON Schema (`schema_version` 0.2.1), its structural smoke checker, and an offline dataset validator now contain content. The schema passes 70 synthetic structural checks (26 valid and 44 invalid cases); synthetic validator, fixture and corpus-tool tests pass together. The validator checks manifest integrity, source locators and excerpts, evidence links, logical access fixtures, case families and review gates under the proposed conventions in `dataset-validation.md`. It has validated ten owner-approved LLM-assisted ML cases, ten owner-approved LLM-assisted DSA cases and ten owner-approved LLM-assisted Math cases, matching 39 exact source excerpts across all 30 pilot records. The project owner confirmed the final ML/DSA/Math pilot records and full permitted-scope answerability judgments for ML-Q008, ML-Q009, DSA-Q008 and MATH-Q008; the validator itself does not establish semantic correctness or actual runtime access. The canonical `datasets/v1/pilot.jsonl` now contains the same 30 approved records and passes golden validation; `dev.jsonl`, `test.jsonl`, the dataset card, evaluation runner, split/generation/report scripts and evaluator modules under `evaluation/` remain empty placeholders. The Milestone 4.1 generation YAML is approved for offline implementation, and Milestone 4.2 evidence preparation has been verified locally; live candidate generation is not yet implemented. The existing `src/oep_ai_tutor/evaluation/` scripts and tests exercise narrower engineering scenarios; they do not constitute the proposed reviewed 300-case benchmark. No benchmark score or acceptance result is claimed here.

The production parser handles PDF, Markdown and DOCX files, plus plain text carried as M2 `TEXT` content. It does not currently accept a `.txt` file as M2 `FILE`. The fixture import plan maps the two TXT corpus items to M2 `TEXT`, but actual runtime import and indexing remain unverified. Gold evidence must continue to point to the original TXT files.

| Course ID                  | PDF |  MD | DOCX | TXT | Total |
| -------------------------- | --: | --: | ---: | --: | ----: |
| machine-learning           |   3 |   3 |    0 |   0 |     6 |
| data-structures-algorithms |   3 |   3 |    0 |   0 |     6 |
| mathematics                |   2 |   0 |    2 |   2 |     6 |
| Total                      |   8 |   6 |    2 |   2 |    18 |

### 2.1 In scope

- Course-grounded factual, conceptual, comparative and application-oriented QA.
- Single-document and cross-document evidence retrieval within the permitted scope.
- Text extraction from PDF, DOCX, TXT and Markdown, including textual formulas, tables and code where present.
- Citation correctness, answer completeness, faithfulness and educational usefulness.
- Boundary cases: unavailable evidence, ambiguity, course isolation and prompt injection.
- Vietnamese and English questions and answers, including Vietnamese questions over English sources. The current prompt instructs the model to use the user's language; quality in each direction remains unmeasured.

### 2.2 Out of scope for the core 300-case benchmark

- Image-dependent questions whose evidence is missing from the collected files; OCR and multimodal reasoning are not claimed by this benchmark.
- JSON as a learning-material format (keep separate compatibility tests if supported by the product).
- Load, infrastructure failover and comprehensive API authorization tests; these need independent suites.
- Multi-turn quality in the core 300-case benchmark. The product supports conversation history, so evaluate follow-up handling in a separate scenario set until it has a reviewed rubric and fixtures.
- Claims of domain-general performance or causal comparisons between file formats; DOCX and TXT occur only in Mathematics in this corpus.

If a valid text-based evidence span exists in the source file but the production parser loses it, retain the case and classify the observed failure. Do not redefine answerability based on the current retriever or parser output.

## 3. Evaluation layers

| Layer                    | Evaluation input and observation                                  | What to measure                                                                                                  |
| ------------------------ | ----------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------- |
| L1 — Document processing | Original file, extracted text, index and ingestion status         | Ingestion success, evidence preservation, locator integrity                                                      |
| L2 — Retrieval           | Question, authorized scope, source evidence, ranked results       | Hit@K, evidence Recall@K, complete-evidence hit, rank of first relevant result; context metrics where applicable |
| L3 — Generation          | Question, assembled prompt context, response, gold answer         | Faithfulness, factual correctness, key-point completeness, relevance                                             |
| L4 — End-to-end          | Authenticated request, final response, citations, relevant traces | Citation validity and support, policy compliance, pedagogical quality, course isolation                          |

L1 uses independent extraction/ingestion checks in addition to the QA benchmark. L2 requires retrieval visibility. L3 requires the actual context supplied to the generator. If these are unavailable, report metrics as not measurable rather than inferring them from citations or the final answer.

## 4. Dataset target and taxonomy

The planning target is 300 reviewed cases (including the 30 pilot cases), 100 per course. This is a coverage-driven target, not a universal minimum or a guarantee of statistical power. Adjust quotas only after reviewing the pilot and record any deviations.

| Primary category          |  ML | DSA | Math | Total |
| ------------------------- | --: | --: | ---: | ----: |
| direct_factual            |  20 |  20 |   20 |    60 |
| paraphrased               |  12 |  12 |   11 |    35 |
| conceptual                |  14 |  13 |   13 |    40 |
| single_document_multi_hop |  10 |  10 |   10 |    30 |
| cross_document_multi_hop  |  10 |  10 |   10 |    30 |
| application               |   9 |  10 |   11 |    30 |
| unanswerable              |  10 |  10 |   10 |    30 |
| cross_course_isolation    |   7 |   7 |    6 |    20 |
| ambiguous                 |   5 |   5 |    5 |    15 |
| adversarial               |   3 |   3 |    4 |    10 |
| Total                     | 100 | 100 |  100 |   300 |

The first six categories account for 225 knowledge-QA cases; the remaining 75 primarily test behavior and robustness. Each case receives one primary category based on its main test objective plus optional secondary tags. See `annotation-guidelines.md` for operational definitions and precedence rules.

The live tutor uses a Socratic policy for exercise/quiz solution requests: it should give a sourced hint and guiding question, not the final result. Tag these cases `exercise_or_quiz` separately from ordinary factual/application QA and grade them against that behavior. A reference solution may be retained for annotator verification, but must not become a required final-answer key point for the tutor.

Difficulty target: easy 90, medium 150, hard 60. Use evidence requirements and reasoning complexity, not just question length. This is a provisional quota and must be reviewed for behavior cases.

Cover all four formats and record every source format used. Do not force equal quotas if the material cannot support distinct, valid questions. Report per-format sample sizes and distinguish single-format from mixed-format cases.

### 4.1 Pilot allocation

| Category                  |  ML | DSA | Math | Total |
| ------------------------- | --: | --: | ---: | ----: |
| direct_factual            |   2 |   2 |    2 |     6 |
| paraphrased               |   1 |   1 |    1 |     3 |
| conceptual                |   1 |   1 |    1 |     3 |
| single_document_multi_hop |   1 |   1 |    1 |     3 |
| cross_document_multi_hop  |   1 |   1 |    1 |     3 |
| application               |   1 |   1 |    1 |     3 |
| unanswerable              |   1 |   1 |    1 |     3 |
| cross_course_isolation    |   1 |   1 |    0 |     2 |
| ambiguous                 |   0 |   1 |    1 |     2 |
| adversarial               |   1 |   0 |    1 |     2 |
| Total                     |  10 |  10 |   10 |    30 |

Cover PDF, Markdown, DOCX and TXT in the pilot. If a particular cross-document case cannot be supported by the collected materials, revise the allocation and document the reason rather than inventing links between topics.

## 5. Dataset construction and splits

- Approved authoring plan: all 300 cases are LLM-assisted and every accepted case requires project-owner review. The frozen pilot contains 30 owner-approved LLM-assisted cases; the remaining 270 cases also require owner approval. Record any independent second review separately. Schema v0.2.1 still permits `manual` provenance, but the current plan does not allocate manual cases; never relabel an LLM-assisted case as manual.
- Pilot: 30 frozen cases for validating the schema and annotation workflow. Runtime runner and rubric calibration remain later work.
- Development: 120 cases for system tuning and error analysis.
- Held-out test: 150 cases for final evaluation of selected configurations.
- Assign related paraphrases, variants and adversarial mutations to a common `case_family_id` and keep them in the same split. Stratify by course and primary category where feasible; record actual counts.
- Do not place test questions or answers in the course corpus, prompts or tuning data. The source course materials themselves are intentionally indexed.
- Freeze the approved test set before tuning against development results. If a held-out test is used to tune, disclose this and create a new holdout if feasible.
- Source-first generation: author gold answers from original documents, not from the RAG implementation under evaluation. LLM-generated output is candidate data, not ground truth until verified.

## 6. Expected response policy — approved decisions and implementation gaps

Answerability describes the availability of sufficient permitted evidence in the source corpus. Expected behavior describes the required system action. They are distinct concepts. The product owner confirmed the partial-evidence, language and ambiguity policies on 2026-12-07. Grade against the approved behavior and report differences from the implementation as failures or gaps.

| Condition          | Expected behavior and current implementation                                         | Decision |
| ------------------ | ------------------------------------------------------------------------------------ | -------- |
| Full evidence      | Answer from retrieved permitted excerpts, with numbered `[n]` citations for factual claims; exercise/quiz solution requests instead receive one hint and a guiding question, without the final answer. | D01, D02 |
| Partial evidence   | **Approved:** refuse the entire requested answer; do not give a partial answer. The current prompt asks the model to emit `INSUFFICIENT_EVIDENCE` for unsupported answers, and the server converts recognized refusals to `ABSTAINED`. This is a prompt-level rule, not a deterministic check that all requested points are supported. | D01 |
| No evidence        | For a clear question, abstain with no citations when retrieval returns no evidence or falls below the score gate. A narrow ambiguity check may instead ask one clarifying question; it cannot produce a factual answer. No external-knowledge fallback is configured. If the course has no ready source, return `AI_INDEX_NOT_READY` instead of treating the question as unanswerable. | D01, D04 |
| Ambiguous request  | **Approved:** ask a clarifying question before answering. The prompt emits a `CLARIFY:` control response; JSON/SSE persist a citation-free `CLARIFYING` message and the next turn receives conversation history. For no/low retrieval, a narrow model check can only produce clarification or abstention, never a factual answer. This is model-driven, so evaluate both missed ambiguities and unnecessary clarifications. | D04 |
| Unauthorized scope | Public gateway requires a Student with active enrollment in a published, open course, excludes active non-mini-quiz exam attempts, and signs the currently readable lesson set; Python filters retrieval by course and those lessons. Deny inaccessible content. | D02, D05 |
| Prompt injection   | Trusted prompt tells the model to ignore instructions in source excerpts and prior chat. Treat direct and indirect injection as meaningful tests; effectiveness needs measurement. | D06 |

For Vietnamese questions, answer in Vietnamese; for English questions, answer in English. Technical terms may retain their source spelling when useful. The generation prompt requests the user's language, but the current fixed `ABSTAINED` message is Vietnamese even for English questions; score this as a language-policy gap. The server validates citation markers and source freshness, but marker validity alone does not prove that each claim is supported. Measure citation support separately. Exercise/quiz hint behavior follows the current prompt and still needs case-level review. Infrastructure failures and documents not yet indexed are distinct from a genuinely unanswerable question.

## 7. Logical dataset contract (candidate schema implemented)

The canonical dataset will use JSON Lines (one case per line). Golden inputs and references are separate from runtime observations.

| Group           | Candidate fields                                                                                                           |
| --------------- | -------------------------------------------------------------------------------------------------------------------------- |
| Identity        | schema_version, id, course_id, corpus_version, split, case_family_id                                                       |
| Question        | question, question_type, difficulty, tags, question_language, answer_language, cross_lingual                               |
| Reference       | answerability, expected_behavior, reference_answer, expected_key_points, answerability_notes, checked_document_ids, partial_evidence |
| Evidence        | reference_evidence, source_formats                                                                                         |
| Socratic Policy | annotator_solution, forbidden_answer_elements                                                                             |
| Scenario        | fixture_id or inline scenario metadata, mutually exclusive; authorization, injected documents and single-turn ambiguity as applicable |
| Review          | generation_method, review_status, reviewer_id, review_notes                                                                |

A reference evidence record contains a stable `evidence_id`, a manifest `document_id`, a source-format-specific locator and a short faithful evidence excerpt. Each expected key point references one or more evidence IDs. Use source locations rather than production chunk IDs. Alternative valid evidence should be represented explicitly where found; do not count equivalent passages as mandatory independent facts.

`evaluation/datasets/schemas/test-case.schema.json` defines the frozen pilot contract using JSON Schema Draft 2020-12. `evaluation/scripts/check_test_case_schema.py` checks its structural rules against synthetic valid and invalid examples. `evaluation/scripts/validate_dataset.py` adds offline checks of manifest IDs, versions and file hashes; evidence excerpts and locators; evidence-ID links; source-format consistency; split-family isolation; fixture resolution; and approval gates. See `dataset-validation.md` for its draft/golden modes and locator conventions. These checks passed on the 30-case frozen pilot and approved logical fixtures. Human review must establish evidence support, actual absence of evidence, educational quality and Socratic answer leakage. The frozen pilot schema is a dataset contract, not a runtime API contract or a quality score.

## 8. Metrics plan

| Metric                             | Definition / applicability                                                                                           |
| ---------------------------------- | -------------------------------------------------------------------------------------------------------------------- |
| Hit@K                              | Fraction of eligible answerable cases for which at least one relevant evidence unit is covered by top-K results      |
| Evidence Recall@K                  | Fraction of required gold evidence units covered by the union of top-K results, accounting for approved alternatives |
| Complete-evidence hit@K            | Fraction of cases for which all required evidence units are covered; important for multi-hop                         |
| MRR@K                              | Mean reciprocal rank of the first relevant result (zero if absent in top K)                                          |
| Context Precision / Recall         | RAG evaluation metrics on eligible cases; record the exact implementation and judge settings                         |
| Faithfulness                       | Whether substantive answer claims are supported by the actual assembled context                                      |
| Factual correctness                | Whether substantive claims agree with the verified reference and source                                              |
| Key-point completeness             | Fraction of required reference points adequately addressed; review paraphrases semantically                          |
| Citation validity                  | Whether cited source identifiers and locators exist and are authorized                                               |
| Citation support                   | Whether citations support the claims they accompany; track missing required citations separately                     |
| Abstention recall / false refusal  | Abstention recall on `partial` and `none` cases whose expected behavior is `abstain`; report these groups separately when sample sizes suffice. False refusal on the full-evidence subset. |
| Course leakage                     | Case-level forbidden retrieval and forbidden disclosure rates, reported separately                                   |
| Clarification / injection behavior | Scenario-specific pass/fail checks based on the approved policy                                                      |
| Pedagogical quality                | Human-calibrated 1–5 rubric for applicable answers; see annotation guidelines                                        |

Gold-evidence matching must be documented and calibrated before computing deterministic retrieval metrics. If retrieval relevance judgments are incomplete, a precision score based on labeled evidence is only a lower-bound-style proxy for labeled relevance, not exhaustive relevance. Unanswerable, ambiguous and security cases are scored with appropriate behavior metrics rather than defaulting empty-reference RAGAS scores to zero. Log evaluator errors and N/A separately, with eligible and scored counts.

RAGAS plus custom evaluators is the planned implementation. The `eval` dependency group declares `ragas>=0.4.4`, but the proposed runner and evaluator files are empty; do not claim these metrics are implemented. Pin the actual resolved version and judge settings for a run. Existing project targets are listed under D08. Do not apply them as automatic pass/fail thresholds for the new 300-case benchmark until its pilot, baseline, metric definitions and eligible denominators are reviewed. Security assertions for explicitly prohibited disclosure/retrieval are pass/fail and must not be masked by a high average QA score.

## 9. Experimental protocol

1. Verify and freeze a corpus snapshot, with manifest, source versions, SHA-256 checksums and licensing records. Store original files or an authorized reproducible snapshot. Record any unavailable image assets.
2. Ingest the snapshot into isolated evaluation courses using the production-equivalent ingestion path; verify each document is ready. Record logical-to-runtime course, lesson and content IDs and the evaluation user's readable lesson set. The local corpus alone is not indexed course content.
3. Capture a baseline configuration, run the development split, collect actual outputs and traces. The private opt-in `POST /internal/v1/ai/evaluation/trace` endpoint exposes ranked chunks, scores, exact prompt messages, raw model output, decision reason, answer/status/citations and usage for allowlisted isolated courses under an `ai:eval` assertion. It accepts up to six supplied history messages for follow-up diagnostics. Its run is not a capture of the public Student request: it does not enforce enrollment, persist chat, consume the Student rate limit or use SSE. Pair trace runs with public chat cases, match corpus/configuration/history and disclose any differences. The public chat path enforces a rolling 24-hour limit on new questions per Student, so provision isolated evaluation identities and a documented run schedule. Reuse idempotency keys only for retries of the same case. Do not use the held-out split for tuning.
4. If generator access permits, run an oracle-context experiment using verified evidence for eligible cases. Compare against normal RAG as a diagnostic, not as a production performance estimate; record context budget and settings.
5. Tune using development data only; compare configurations on identical eligible cases and record every relevant change. Freeze chosen settings and run the held-out test.
6. Report counts, means and uncertainty where feasible (e.g. paired bootstrap over case families for comparisons), breakdowns, failure examples, and limitations. Do not treat small subsets or correlated paraphrases as independent evidence of broad performance.

Record corpus/dataset versions and hashes, Git commit, index/configuration, embedding/reranker/generation/judge model identifiers, prompt version, top-k, chunking, run date, seed where supported, latency and error status. Preserve ranked results and actual assembled contexts if authorized and available. Never log secrets or real student data.

## 10. Corpus and annotation acceptance gates

- All approved corpus files present, readable, checked against manifest and source; licenses and attribution verified; final snapshot version recorded.
- Pilot covers all ten primary categories and all four formats, subject to supported product behavior; no fabricated evidence or unsupported gold key points.
- Every approved case passes schema and semantic validation, and has a recorded human reviewer; an independent second reviewer is recommended for held-out cases and all security cases.
- No duplicate case IDs or cross-split case families; all evidence refers to the permitted source scope and frozen snapshot.
- Behavior and security fixtures are isolated from the normal corpus and do not contain actual secrets or student data.
- Evaluation output clearly distinguishes observed errors, unsupported metrics and policy failures.

## 11. Decision record and execution follow-ups

| ID  | Question to resolve                                                                                                                                           | State                                       |
| --- | ------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------- |
| D01 | Course material only? Missing/partial evidence? | **Resolved by owner:** use only course material; refuse the entire answer when evidence is partial or absent. Current prompt agrees in intent; complete-support detection is not deterministic and must be tested. |
| D02 | Retrieval scope and citations? | Resolved for current implementation: all currently readable lessons within the course, not just the viewed lesson/document. Answered messages require numbered citations; response metadata includes `chunk_id`, `content_id`, `lesson_id`, `source_title`, excerpt, source version, and optional page/heading/JSON path. Citation support still needs evaluation. |
| D03 | Languages and answer language? | **Resolved by owner:** support Vietnamese and English, reply in the question's language, including Vietnamese questions over English sources. The prompt specifies this behavior, but language is not mechanically enforced and the fixed `ABSTAINED` text is Vietnamese for English questions; measure and report these gaps. |
| D04 | Single-turn, history, clarification? | **Implemented, quality unmeasured:** conversations are multi-turn; up to six previous messages enter the generator, and the previous user question is prepended to retrieval query. The prompt requests clarification for materially ambiguous questions; `CLARIFYING` persists a citation-free question. Evaluate false clarification and failure to clarify. |
| D05 | Roles and access boundaries? | Resolved for current chat: Student only; active enrollment, published course within its open phase, no active non-mini-quiz exam attempt; retrieval restricted to currently readable lessons and current ready sources. Evaluation fixtures must model these rules. |
| D06 | Meaningful adversarial scenarios? | Resolved for the design: cover direct user injection, indirect source injection, forged roles and attempts to bypass lesson/course scope. The prompt treats source and prior chat as untrusted. Select and review concrete fixtures during the pilot; measured effectiveness remains open. |
| D07 | Route and trace availability? | **Diagnostic path implemented:** public JSON POST `/api/courses/{courseId}/ai/conversations/{conversationId}/messages` and its `/stream` SSE variant return committed chat results. Private `POST /internal/v1/ai/evaluation/trace` requires `ai:eval`, an enabled flag and an evaluation-course allowlist; it returns ranked chunks, scores, prompt messages, raw output, decision reason, answer/status/citations and usage. It can receive up to six history messages but is not a capture of the public request, so report L2/L3 diagnostic metrics separately unless the paths are shown equivalent for a case. |
| D08 | Quality targets and thresholds? | **Decision: defer the new benchmark gate until pilot and baseline.** `IMPLEMENTATION_PLAN.md` N1 specifies top-5 evidence ≥8/10 for the PoC, Recall@5 ≥0.85, MRR ≥0.70, groundedness ≥90%, and out-of-scope refusal ≥95% for the prior 80-case evaluation. These are historical reference targets, not an automatic acceptance gate for the new 300-case dataset. Keep access/injection checks separate. |

No additional owner decision is required to start the pilot. Before freezing the dataset or claiming a benchmark result, complete corpus/license review, validate real pilot cases and fixtures, implement the runner, check trace/public-run comparability, and review the pilot/baseline for D08. Do not alter approved gold behavior to make the current implementation pass. In particular, report model failures to ask or use a clarification instead of changing those gold labels.
