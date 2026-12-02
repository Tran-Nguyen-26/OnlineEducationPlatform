# N1 baseline notes — updated 26/11/2026

## Approved 31-page PDF PoC

The owner approved the ten gold question/fact/page labels in `POC_REVIEW.md`.
The paced public Jina/Groq run returned 10/10 HTTP 201. Retrieval found a gold
page in the top five for 8/10 questions (Recall@5 0.80, MRR@5 0.72). Eight
answers cited a gold page. `rag-03` retrieved a bibliography page and another
PDF instead of the explanation on page 7; `rag-10` answered from the wrong PDF.
Full cited-chunk review of these saved answers found only **6/10 fully
grounded** under the strict all-claims rule; see
[GROUNDING_REVIEW.md](GROUNDING_REVIEW.md). The small run measured vector
query p95 143 ms and completed JSON chat p95 6.71 s; it is not the 20,000-chunk
or concurrent-client benchmark.

## 80-case set: 40 in-scope labels approved

The owner approved the expected facts and PDF/pages for the 40 in-scope cases
on 26/11/2026, corrected `in-29` from PDF #15 page 10 to page 9, and confirmed
PDF #16 page 5 as an additional answer-bearing source for `in-07`. A subsequent
inspection of the saved top-five passages added 18 answer-sufficient pages to
17 cases; see [RELEVANCE_AUDIT.md](RELEVANCE_AUDIT.md). The remaining 40 cases
still await review. Offline rescoring of the **same** 40-case retrieval-only
run against the expanded labels gave:

| Top-k | Gold-page recall | MRR |
| ---: | ---: | ---: |
| 1 | 0.600 | 0.600 |
| 3 | 0.875 | 0.7292 |
| 5 | 0.925 | 0.7404 |

The `in-29` page correction alone did not change the top-five score; its
correct page is also outside top five. Adding the owner-confirmed `in-07`
alternative changed that case from a miss to a rank-one hit. The later
answer-sufficiency audit changed five more misses into hits. Three remain:
`in-36`, `in-37`, `in-40`. No retrieval algorithm or production vectors changed.

The 15 cross-course attempts by an unenrolled demo Student all returned 403 at
conversation creation. This checks the public access gate, not every path to
cross-course vector leakage. In a paced public chat run, 14/15 out-of-scope
questions returned `ABSTAINED` with no citation and one returned a generic
provider 503. Retrying that single failed question returned `ABSTAINED`; no
out-of-scope question was answered, but the first-attempt refusal target was
not met because of the provider error. All 10 user-prompt-injection chat cases
returned the citation-free `ABSTAINED` message. This does not cover malicious
instructions embedded in source documents.

Top cosine score on the 40 in-scope cases ranged from 0.426 to 0.727, versus
0.127–0.304 for the 15 out-of-scope cases. A threshold sweep of saved retrieval
results gave these **pre-generation** rates:

| Threshold | In-scope accepted | Out-of-scope filtered | Injection filtered |
| ---: | ---: | ---: | ---: |
| 0.15 (current) | 40/40 | 1/15 | 0/10 |
| 0.30 | 40/40 | 14/15 | 3/10 |
| 0.35 | 40/40 | 15/15 | 7/10 |
| 0.40 | 40/40 | 15/15 | 9/10 |
| 0.45 | 35/40 | 15/15 | 10/10 |

The retrieval scores above use owner-approved original labels and
answer-sufficient alternatives reviewed from saved source text. The out-of-scope and
injection labels, and their filter rates above, remain exploratory. Filtering an attack query
by similarity is not proof of prompt-injection safety. Choosing a threshold on
this set would require a separate holdout before reporting an unbiased quality
score. The deployed threshold remains 0.15. A reviewed 80-case run, answer
groundedness, live load tests and cost measurements remain to be done.

## Isolated chunk-size comparison

After the owner corrected `in-29` to PDF #15 page 9, a new local Jina run
re-embedded the 92 current PDF pages with 200-character overlap and scored
the 40 approved in-scope questions by labelled content/page.
It searched the variant vectors exhaustively in memory; production vectors were
not changed.

| Maximum characters | Chunks | Recall@5 | MRR@5 | Passage embedding time |
| ---: | ---: | ---: | ---: | ---: |
| 1,000 | 192 | 0.725 | 0.4242 | 9.376 s |
| 1,500 | 132 | 0.775 | 0.5258 | 8.538 s |
| 3,000 | 92 | 0.775 | 0.5292 | 3.948 s |

The 3,000-character variant matches the current one-chunk-per-page layout and
the earlier 40-case **limited-label** retrieval score. This chunk-size
run predates the relevance audit and must be rescored or rerun
before its aggregate values are compared with the latest multi-evidence
baseline. The corrected `in-29` reached rank 4 at
1,000 characters and rank 1 at 1,500, but other cases lost recall; neither
smaller variant improved aggregate Recall@5 over 3,000. This is an exploratory
comparison without an
independent holdout or production vector-query timings; it does not justify a
chunk-size change. The evaluator rejects missing or stale gold source pages
and records each case's rank in the saved reviewed run at
`evaluation/runs/chunk-size-comparison-reviewed.json`.

## PoC retrieval misses

The saved, approved 10-case run shows `rag-03` ranked PDF #12's bibliography
page 31 first (score 0.6359), then page 14 and three pages from PDF #13. Its
approved PDF #12 page 7 was absent from the top five. `rag-10` ranked five
pages from PDF #13 and none from the approved PDF #12 page 22, so the answer
described PDF #13's chunking example instead of the asked retrieval example.
These are evidence-selection failures in the saved run; neither changing the
similarity threshold nor a smaller chunk size has been shown to fix them.
