# Full-source grounding review of the 10-case PoC — 26/11/2026

The saved answers in the ignored `evaluation/runs/poc-chat-rescored.json` were
checked against the **full current indexed text** of all 16 distinct cited
chunks, rather than the report's 1,000-character citation excerpts. All 17
citations resolved to the recorded chunk ID, page and source version. This was
a manual review of one already generated answer per question; no provider or
retrieval call was repeated.

**Strict case-level rule:** count an answer as grounded only when every
substantive factual claim it makes is supported by at least one of its cited
chunks, including claims beyond the expected short answer. A related page or a
correct fact known from outside the cited chunks is insufficient. Elementary
paraphrase and direct inference from source text are allowed. A partial answer
fails this all-claims rule. This rule is distinct from gold-page citation
overlap and from whether the short expected fact was answered.

| Case | All claims grounded? | Full-source finding |
| --- | --- | --- |
| `rag-01` | Yes | PDF #12 p5 defines RAG, external retrieval, model context and reduced hallucination; the accuracy wording is a direct inference from the source-aligned answer description. |
| `rag-02` | Yes | PDF #12 p6 states that external knowledge is supplied at question time and can be updated without changing weights or retraining; it also mentions cost. |
| `rag-03` | **No** | PDF #12 p31 only lists a PyPDFLoader reference. PDF #13 p5 supports the recursive splitter, but none of the cited chunks explains PyPDFLoader's role or the claimed LangChain `Document` conversion. |
| `rag-04` | Yes | PDF #12 p8 explicitly gives the indexing and question-answering stages. |
| `rag-05` | Yes | PDF #12 p9 assigns the stated roles to `ingest.py`, `rag.py` and `app.py`. |
| `rag-06` | **No** | PDF #12 pp14–15 supports the PDF noise and all listed cleanup steps, and says errors affect search. The answer additionally guarantees semantically correct chunks after normalization; those pages do not establish that stronger result. |
| `rag-07` | Yes | PDF #12 p16 contains both versions of the land-law spacing example. |
| `rag-08` | **No** | PDF #14 p5 supports that unit-length normalization makes cosine equal dot product. The answer's final **“only when both vectors are unit length”** is a converse that the page does not state and is not generally true. PDF #15 p6 discusses identical ranking after normalization, which is not proof of that converse. |
| `rag-09` | Yes | PDF #12 p20 says `TOP_K=3` requests three highest-scoring chunks; PDF #16 p6 describes top-k after metadata filtering. |
| `rag-10` | **No** | The cited PDF #13 pages discuss a different chunking experiment. The answer gives the wrong source/pages and Hit@1 limitation instead of the requested three pages and missing obligation list in PDF #12 p22. |

Under this strict rule, **6/10 answers are fully grounded** in their cited
chunks. This is below the N1 ≥90% target and is based on a small, manually
reviewed PoC, not a representative production estimate. The previous 8/10
gold-page-citation overlap is a separate measure and must not be reported as
groundedness. `rag-03` and `rag-10` need better evidence selection; `rag-06`
and `rag-08` need answer wording constrained to what the citations establish.
An independent reviewer and a larger, fully reviewed answer set remain open.
