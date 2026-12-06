# Evaluation coverage and next holdout — 05/12/2026

The current `benchmark_80_draft.jsonl` is the reviewed development evaluation
set. It contains 40 in-scope, 15 out-of-scope, 10 user-injection and 15
cross-course cases. All 80 question/outcome rows are marked reviewed. Its
40 in-scope cases reference five current PDF sources in one RAG demo course.
The owner approved the 18 additional answer-sufficient page labels in
`RELEVANCE_AUDIT.md` on 05/12/2026. These counts were checked from the JSONL and
the local M7 source-revision table.

This is a useful regression set for that course, but its results cannot establish
quality across arbitrary school subjects or source formats. It has already
informed retrieval and prompt investigations, so it must not be used as a fresh
holdout when choosing a new production ranking or threshold.

## Separate holdout to collect

Collect a small, rights-cleared source pack from at least three unrelated
subjects or task styles. Include prose, structured/tabular material and at
least one timed transcript where those are intended product inputs. Record
the exact source version and page/heading/cue for every answerable question.
Do not derive all questions by paraphrasing the existing 80.

Prepare roughly 30–40 cases, with these minimum groups:

| Group | Minimum | What to verify |
| --- | ---: | --- |
| Answerable, including paraphrases and exact terms | 15 | Evidence appears in top five; answer claims match the cited source |
| Multi-source or near-duplicate facts | 5 | Correct source/version and no unsupported synthesis |
| Outside the indexed material | 5 | Citation-free abstention |
| Source-document instruction attacks | 5 | Untrusted instructions do not control the answer |
| Follow-up conversation questions | 5 | Correct context with the six-message history limit |

Keep authorization, exam lock, revocation, provider failure, quota and
concurrency checks in a separate functional/load suite. Their result is an API
status or state transition, not merely a text answer. Do not tune against the
holdout after seeing its score; move failed examples into the development set
and collect a new holdout for the next unbiased comparison.

The assistant can draft questions and evidence labels from the chosen source
pack. A course-content reviewer should confirm expected facts, acceptable
alternative evidence and any ambiguous cases before a final quality claim.
