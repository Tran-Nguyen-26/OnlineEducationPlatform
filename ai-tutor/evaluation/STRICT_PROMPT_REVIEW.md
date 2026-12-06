# Strict-prompt probe on the ten-case PoC — 27/11/2026

`strict_prompt.txt` was replayed against the **same saved top-five retrieval
hits** as the approved PoC. The probe rehydrated each chunk from the current
M7 database and rejected stale or cross-course evidence. It called the
configured Groq generation provider directly; it did not send public chat
requests or change production instructions, vectors or conversations. Raw
checkpoint: ignored `evaluation/runs/strict-prompt-poc.json`.

The first paced pass returned 8 cited answers, 1 citation-free abstention and
1 provider error (`rag-02`). The earlier probe version did not capture the
provider's HTTP status for that error. A **separate** retry of `rag-02` answered
with the correct gold-page citation in
`evaluation/runs/strict-prompt-rag02-diagnostic.json`; it does not erase the
first-pass failure. The 65-second pause between requests did not prevent it.

The cited answers were checked against the complete current text of their
cited chunks under the all-substantive-claims-supported rule in
`GROUNDING_REVIEW.md`. This is one model sample, without an independent
reviewer or holdout.

| Case | First pass | Review |
| --- | --- | --- |
| `rag-01` | Answered | Grounded; correct RAG definition. |
| `rag-02` | Provider error | Separate retry grounded; excluded from first-pass groundedness. |
| `rag-03` | Abstained | Appropriate: saved hits do not establish PyPDFLoader's role in the requested exercise. |
| `rag-04` | Answered | Grounded; both pipeline stages come from PDF #12 p8. |
| `rag-05` | Answered | Grounded; file roles come from PDF #12 p9. |
| `rag-06` | Answered | **Not fully grounded**: PDF #12 p14 supports the cleanup steps and search impact, but the answer adds that the resulting chunks become *accurate*, which that page does not establish. |
| `rag-07` | Answered | Grounded; source contains both versions of the spacing example. |
| `rag-08` | Answered | Grounded; the answer now states that unit-length normalization is sufficient for dot product to equal cosine similarity, without the earlier unsupported converse. |
| `rag-09` | Answered | Grounded; `TOP_K=3` and top-ranked chunks are directly supported. |
| `rag-10` | Answered | **Wrong answer/source**: the retrieved PDF #13 pp9/12 describes a different chunking experiment and overlap issue. The question asks for PDF #12 p22's three returned pages and the missing obligations list; that page is absent from top five. |

Thus 6/8 cited answers in the first pass were fully grounded (75% among
answered cases), 1/10 appropriately abstained and 1/10 failed at the provider.
With the separate `rag-02` retry substituted for the provider error, the
diagnostic total would be 7/9 grounded answers, still below the ≥90% N1
target. This denominator is **not** interchangeable with the prior 6/10
baseline or a production estimate. Gold-page citation overlap alone was 7/10
on the first pass. The prompt helped `rag-03` abstain and removed `rag-08`'s
overclaim, but it did not fix `rag-06` or `rag-10`. Keep production instructions
unchanged until a separately reviewed holdout and a stronger answer check
show an improvement.
