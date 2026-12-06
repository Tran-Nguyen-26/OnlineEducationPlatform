# N1 40-question public-chat grounding review — 29/11/2026

The approved 40 in-scope questions were sent through the local gateway, M2 and
M7 with the default Jina/Groq configuration and production answer instructions.
The paced runner resumed its existing 14-case checkpoint and completed all 40.
The ignored raw run is `evaluation/runs/in-scope-40-chat-current.json`; the
ignored full-source review packet is `evaluation/runs/in-scope-40-grounding-packet.json`.
The packet exporter checked every saved citation against the current M7 course,
source version, metadata and full chunk text before review. This is an agent
review against the owner-approved expected facts and the indexed source text;
it has not had an independent reviewer or a separate holdout.

| Measure | Result |
| --- | ---: |
| Public chat HTTP 201 | 40/40 |
| Retrieval Recall@5 with expanded accepted pages | 37/40 (0.925) |
| Retrieval MRR@5 | 0.7404 |
| Answers with a gold-page citation | 38/40 |
| Answers with every substantive claim supported by cited full chunks | 37/40 (0.925) |
| Answers matching all expected facts | 36/40 |
| Completed JSON chat p50 / p95 | 3.598 s / 22.417 s |
| Vector query p95 / retrieval backend p95 on this course | 2.020 s / 2.086 s |

The review treats each factual claim separately from expected-fact coverage.
An answer can be grounded while omitting a requested detail. The two answer
metrics above come from explicit verdicts in the ignored packet, scored with
`oep_ai_tutor.evaluation.grounding --score`; they are not inferred from citation
overlap. This run used the local 92-chunk course, not a 20,000-chunk load test.
The p95 timings include the resource-constrained local full stack and do not
establish the N1 latency targets.

| Case | Grounded | Expected facts | Review finding |
| --- | --- | --- | --- |
| `in-05` | Yes | No | Says CPU is usable, but omits the slower runtime and use of system RAM. |
| `in-16` | No | Yes | Calls 4/5 retrieval Hit@1 results correctly answered questions; the cited experiment measured evidence in the top chunk, not generated answers. |
| `in-21` | Yes | No | Gives overlap and context enrichment; the approved answer asks for overlap and Parent-Child retrieval. |
| `in-28` | No | Yes | Adds a same-normalization requirement that the cited chunks do not establish. |
| `in-37` | Yes | No | Lists ID, vector and payload, but omits the requested text inside the payload. The approved evidence was absent from top five. |
| `in-40` | No | No | Uses the separate five-query chunking experiment to answer a question about the large-corpus top-k table; the requested evidence was absent from top five. |

The runner's single 401 at conversation creation for `in-33` came from an
expired Student token during the long run. The runner now signs in before each
case. The resumed successful attempt keeps the earlier 401 in
`prior_chat_attempts`; the final 40/40 success count does not erase that event.
There were no provider HTTP failures in the completed attempts.

The 0.925 claim-grounding score exceeds the proposed 0.90 target on this one
reviewed set. It does not settle general quality. The other 40 draft cases in
the 80-case benchmark still need owner review, and answer changes need a fresh,
fully reviewed holdout. Production prompt, threshold and ranking remain as they
were for this measurement.
