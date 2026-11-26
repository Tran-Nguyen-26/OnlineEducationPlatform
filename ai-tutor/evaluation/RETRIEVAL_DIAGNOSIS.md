# N1 retrieval diagnosis — 26/11/2026

This document records the **original-page** ranking investigation. A later
review of all saved top-five passages added 18 answer-sufficient pages to 17
cases. Rescoring the same retrieval output now gives Recall@5 **37/40 = 0.925**
and MRR@5 **0.7404**; `in-36`, `in-37` and `in-40` remain misses. See
[RELEVANCE_AUDIT.md](RELEVANCE_AUDIT.md). Counts and ranks below describe the
earlier label set unless explicitly stated otherwise.

## The three remaining top-five misses

I rechecked the current full indexed source pages for all three cases in the
92-page course. Each source still has the labelled version and contains the
expected answer. The ranks below are from the saved course-wide exact-cosine
diagnostic, not a new embedding or retrieval run.

| Case | Gold rank / cosine | Source evidence | Why top five is insufficient |
| --- | ---: | --- | --- |
| `in-36` | 6 / 0.5640 | PDF #16 p7 has a comparison-table column headed `pgvector (PostgreSQL)` and a row saying it filters on the PostgreSQL relational database. | Top-ranked PDF #15 p4 separately mentions PostgreSQL as an RDBMS example and `pgvector` as an extension in a broad aside. It does not directly establish the requested entry in the comparison table. The correct page misses by one rank. |
| `in-37` | 10 / 0.3605 | PDF #16 p10 explicitly introduces `PointStruct` as packaging raw Text, structured Metadata and Vector, then shows the constructor. | Top-ranked PDF #16 p5 defines a generic Qdrant Point as ID, vector and payload. It lacks the requested `PointStruct` three-part statement; the other top-five pages also lack it. |
| `in-40` | 37 / 0.2673 | PDF #16 p16's result table says top-k=1 returns the most relevant hit in the small experiment but may omit supporting context on a larger corpus. | Top-ranked PDF #13 p12 discusses context loss from short chunks, a different cause. PDF #16 p18 mentions top-k generally but not the top-k=1 observation. |

The three misses are ranking failures under the current accepted-evidence
labels, not absent source pages. The PDF #16 extraction has many joined words,
especially in the comparison table, which may weaken semantic matching; this
experiment does not isolate its effect from page-level embedding and competing
Qdrant pages. Raising the similarity threshold cannot recover a lower-ranked
page. No production retrieval setting was changed on this evidence.

## Scope and method

The owner approved the expected facts and PDF/page labels for the 40 in-scope
benchmark cases. Initial single-page scoring gave Recall@5 **31/40 = 0.775**
and MRR@5 **0.5292**. After the owner confirmed PDF #16 page 5 as another
answer-bearing page for `in-07`, offline rescoring gave **32/40 = 0.800** and
MRR@5 **0.5542**. No retrieval output changed. These are evidence-ranking
scores against an evolving set of accepted pages, not answer groundedness or a
20,000-chunk load benchmark.

I checked the nine missed gold pages against the current local M7 database:
five `READY` PDFs, 92 current pgvector chunks, one chunk per PDF page. I
re-embedded those nine questions with the configured Jina query task and ranked
all 92 eligible chunks using the production `PgvectorStore`. Scores and the
saved top-five ordering agreed to the shown precision. After the owner corrected
`in-29` from PDF #15 page 10 to page 9, I reranked that question separately.
I also repeated each
query while restricting it to the **labelled** PDF's lesson. That restriction is
an oracle diagnostic: the current course-wide chat UI does not know the labelled
PDF and does not send a preferred lesson or source.

## Findings from the original single-page labels

| Original labelled PDF | Approved cases | Original gold page in top 5 | Top result from original PDF |
| --- | ---: | ---: | ---: |
| #12 | 8 | 6 | 6 |
| #13 | 8 | 8 | 8 |
| #14 | 8 | 7 | 6 |
| #15 | 8 | 6 | 3 |
| #16 | 8 | 4 | 3 |
| **Total** | **40** | **31** | **26** |

Eight of the original nine misses ranked a **different PDF** first. The owner
then verified that the top result for `in-07`, PDF #16 page 5, also answers the
question; that case is now a rank-one hit. For the eight cases with no accepted
page yet in top five, seven rank another PDF first. Some of those pages may
also answer the question, so cross-document ranking alone is not proof of an
error. With the original labelled PDF selected before vector ranking, six of
the remaining eight original pages ranked in that PDF's top five; `in-29`
ranked 16th and `in-40` 11th. This oracle experiment shows source competition
but cannot establish actual user intent or answer quality.

| Case | Global gold rank | Rank inside labelled PDF | Observation |
| --- | ---: | ---: | --- |
| in-02 | 12 | 5 | Competing glossary/definition pages outrank PDF #12 page 2. |
| in-07 | 7 | 1 | The owner confirmed top-ranked PDF #16 page 5 as equivalent evidence; latest accepted-evidence rank is 1. |
| in-21 | 11 | 1 | PDF #13 chunking pages outrank PDF #14 page 7. |
| in-29 | 42 | 16 | The owner corrected the label to PDF #15 page 9; its relevant `PointStruct` example still ranks poorly. |
| in-30 | 7 | 2 | Other Qdrant pages outrank PDF #15 page 11. |
| in-36 | 6 | 2 | Other vector-database pages outrank PDF #16 page 7. |
| in-37 | 10 | 3 | PDF #16 page 10 is present but ranks poorly. |
| in-38 | 10 | 5 | PDF #16 page 11 is present but ranks poorly. |
| in-40 | 37 | 11 | The relevant fact is in PDF #16 page 16's dense table text. |

The source text for all nine labelled pages is present in M7. PDF #15
and #16 have visibly run-together extracted words in several pages, including
`in-40`; their average space fractions are 12.86% and 13.19%, versus 18.18%
for PDF #12. This may hurt the embedding, but the data do not isolate that
effect: PDF #13 also has a low 13.68% space fraction and scored 8/8. The
page-preserving 1,000/1,500/3,000-character experiment was rerun after the
`in-29` correction and scored 0.725/0.775/0.775 Recall@5. `in-29` itself
recovered at the smaller sizes, but other cases lost recall, so simply
shortening every chunk did not improve the aggregate score.

The `in-29` label originally pointed to PDF #15 page 10 for a question about
what `PointStruct` contains. M7's full extracted page 10 discusses semantic
search and metadata filtering; `PointStruct(id, vector, payload)` appears on
page 9. The owner confirmed page 9 as the correct label. Rescoring the saved
top-five run leaves aggregate Recall@5 and MRR@5 unchanged because neither
page appeared in that case's top five. The corrected gold page ranks 42nd
course-wide and 16th within PDF #15 in a new query run, so this remains a
retrieval miss.

## Why an answer-bearing page can rank below five

The current pgvector adapter sorts eligible chunks by exact cosine similarity
between the query embedding and **one embedding for the whole PDF-page chunk**.
It does not check whether a page entails every requested fact before ranking.
All current labelled pages are present in the database, so the observed ranks
are not caused by a missing indexing job. They reflect the embedding scores
on the stored page text.

- `in-02`: PDF #13 page 1, which also defines chunking, scored 0.6637 and
  ranked first; the originally labelled PDF #12 page 2 scored about 0.4868
  and ranked 12th. This may be another valid answer page, not a retrieval
  defect; it needs owner review before adding it as accepted evidence.
- `in-29`: the corrected PDF #15 page 9 is a 2,068-character chunk containing
  legal examples and the `PointStruct` construction. It scored about 0.3152
  and ranked 42nd, while a page about Qdrant `Point`/vector/payload scored
  about 0.6485 and ranked first. In the isolated 1,500-character chunk-size
  experiment, the corrected page reached rank 1, evidence that whole-page
  context can dilute this specific fact. Other questions lost recall, so this
  does not justify changing chunk size globally.
- `in-40`: the relevant PDF #16 page 16 is a dense, partly run-together
  extracted table. Its score was about 0.2673 (rank 37), while PDF #13 page 12
  discussing context loss scored about 0.4453 (rank 1). That page is related
  to the topic but does not by itself demonstrate the requested `top-k=1`
  example. Smaller chunks did not recover `in-40` in the saved experiment.

These examples show both incomplete accepted-evidence labels and genuine
ranking limitations. PDF extraction quality and embedding behavior are
plausible contributors; the current data do not quantify their separate
effects. A topic-related top result should be accepted only if its text
actually supports the expected answer.

The configured cosine gate is 0.15 and checks only the highest returned score
before answer generation. Every in-scope question's top score in the saved run
exceeded 0.426. Raising that gate cannot move a missing gold page into top
five; threshold tuning addresses abstention, not these ranking misses. The
production pgvector query uses exact cosine ranking of a materialized eligible
set. A simplified `EXPLAIN ANALYZE` on the 92-chunk local course used a
sequential scan and sort, with no HNSW index. Thus approximate-nearest-neighbor
error is not supported as the cause of these quality misses. The same query
shape may become a latency issue at 20,000 chunks, which has not been tested.

The saved 40-case run measured vector-query p95 **60.187 ms**, retrieval-backend
p95 **62.915 ms**, and query-embedding p95 **488.577 ms** on 92 chunks. These
figures cannot establish the 20,000-chunk or 20-client targets. A later synthetic 20,000-chunk vector-query baseline is recorded in `SCALE_BENCHMARK.md`. The separate
10-question public chat PoC measured completed JSON answer p95 **6.71 s**;
SSE first-token timing does not apply to the current JSON endpoint.

## Next experiments

1. Review other top-ranked passages for equivalent answer-bearing pages. Count
   only pages that support the answer, not merely pages on the same topic.
   The accepted-evidence score must be updated before treating every remaining
   top-five miss as a retrieval failure.
2. Evaluate an explicit current-lesson/source choice against **all 40** approved
   cases, including cases where the user has not selected a source. The current
   `preferred_lesson_id` parameter only reorders the already selected matches;
   it is not passed by the public UI and cannot recover a page outside top-k.
3. Compare a source-aware ranking or hybrid lexical/vector reranker with the
   existing course-wide exact cosine baseline. Use a separate holdout before
   choosing weights or thresholds. Verify full answer grounding, not just page
   recall.
4. Inspect extraction quality for PDFs #15/#16 and test a targeted repair on
   copies of their source text; preserve page citations and do not rewrite
   production vectors before measuring benefit.
5. Separately benchmark the exact pgvector query at 20,000 chunks and 20 chat
   clients. The present small-course timings do not answer the scale question.

The nine-query rank diagnostic is saved locally under the ignored
`evaluation/runs/miss-diagnosis-current.json`. It contains ranks and scores,
not source text or credentials.
