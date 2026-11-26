# Preliminary grounding review of the approved 10-case PoC

Reviewed against `evaluation/runs/poc-chat-rescored.json` and the owner-approved
facts in `POC_REVIEW.md`. This is a manual inspection of saved answers and their
stored citation excerpts, not an automated score or a new model run. The saved
excerpts are capped at 1,000 characters, so a full-source review is still
needed before claiming the N1 groundedness target.

| Case | Preliminary finding | Evidence and remaining concern |
| --- | --- | --- |
| rag-01 | Supported in excerpt | PDF #12 page 5 defines RAG and external knowledge; the answer also claims improved accuracy, which needs checking against the rest of the cited page. |
| rag-02 | Supported in excerpt | PDF #12 page 6 describes separate, updateable external knowledge without retraining and its cost benefit. |
| rag-03 | Unsupported as cited | The cited PDF #12 page 31 is a bibliography. PDF #13 page 5 supports the splitter description, but the saved citations do not substantiate the detailed PyPDFLoader workflow claimed in the answer. The approved PDF #12 page 7 was absent from retrieval. |
| rag-04 | Supported in excerpt | PDF #12 page 8 explicitly describes the indexing and question-answering stages. |
| rag-05 | Supported in excerpt | PDF #12 page 9 assigns the three named files the roles stated in the answer. |
| rag-06 | Largely supported in excerpts | PDF #12 pages 14–15 describe the listed PDF cleanup operations and why they help retrieval. Check the full cited pages for the answer's stronger wording about semantic chunk quality. |
| rag-07 | Supported in excerpt | PDF #12 page 16 contains the before/after spacing example for Điều 29. |
| rag-08 | Needs full-source review | PDF #14 page 5 and PDF #15 page 6 are accepted gold pages, but the stored excerpts end before the specific unit-vector/dot-product statement. Citation-page overlap alone does not establish support for each claim. |
| rag-09 | Main fact supported | PDF #12 page 20 states that `TOP_K=3` returns three highest-scoring chunks. The answer's extra filtering detail needs full-source review. |
| rag-10 | Incorrect answer | The answer gives pages and a Hit@1 limitation from PDF #13's separate chunking example. The approved answer concerns PDF #12 page 22 and its pages 8, 21 and 14; that page was absent from retrieval. |

Do not turn this table into a groundedness percentage yet. The review flags
unsupported or unverified claims, and the excerpts are not the full text that
the model saw. The clear next retrieval task is to restore the correct source
for `rag-03` and `rag-10`, then rerun the approved cases and inspect full cited
chunks. The 40 in-scope benchmark labels are now approved; the other 40 cases
remain unreviewed.
