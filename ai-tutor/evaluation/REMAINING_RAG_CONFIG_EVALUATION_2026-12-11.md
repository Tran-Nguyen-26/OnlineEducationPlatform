# Remaining RAG configuration evaluation — 11 December 2026

## Scope and decision

The earlier configuration and embedding evaluations already selected Jina v5 small at 1,024 dimensions, 3,000/300-character chunks, top 8, 3,000-character excerpts and DeepSeek Flash. This run evaluated the remaining retrieval and output-limit choices. **Keep dense exact search, the 0.15 score gate and the 1,024-token ordinary-answer limit for now.** The gate is not a reliable no-answer detector; retaining it is not a claim that abstention is solved. Do not enable hybrid or HNSW globally from these results. A conservative conversation-query fix now includes the prior question only when the new question explicitly refers back to it.

## Paired retrieval and no-answer gate

The repeatable runner `evaluation/scripts/compare_remaining_retrieval.py` used the same approved 120-case dev and 150-case test splits, production 3,000/300 parser output and cached Jina passage/query vectors. It ranked within the authorized course, using the production-like cosine baseline, word-level BM25, and reciprocal rank fusion (RRF) of the top 40 candidates per method. RRF lexical weights 0.25, 0.5 and 1 were tried on dev; only 0.25 was carried to the fixed test comparison. Scores are offline retrieval measurements, not generated-answer verdicts.

| Retrieval | Dev Hit@8 | Dev evidence recall | Test Hit@8 | Test evidence recall | Test MRR |
| --- | ---: | ---: | ---: | ---: | ---: |
| Dense cosine (current) | **90/91** | **0.978** | **113/116** | **0.944** | **0.7979** |
| BM25 | 75/91 | 0.8022 | 91/116 | 0.7457 | 0.6573 |
| RRF, lexical weight 0.25 | 89/91 | 0.967 | 113/116 | 0.9353 | 0.7890 |

Weights 0.5 and 1 yielded 89/91 and 88/91 dev hits. The 0.25 variant increased dev MRR from 0.8262 to 0.8401, but lost one hit and one complete-evidence case; on test it did not improve Hit@8 and lost evidence recall and MRR. It also supplied longer context (9,221 versus 8,928 characters per answerable test question), increasing likely generation input cost. No hybrid variant met the quality-preserving adoption rule. The measured Python ranking time excludes PostgreSQL, index maintenance and network, so it is not a production latency comparison.

The top-score gate was compared at 0.15, 0.30, 0.40, 0.50 and 0.60. At 0.15 it rejected **0/12 dev and 0/15 test** unanswerable questions. At 0.40 it rejected 1/12 and 2/15 while also rejecting 2/91 and 2/116 answerable questions. At 0.60 it rejected 11/12 and 12/15, but also rejected 15/91 and 22/116 answerable questions. No tested scalar threshold gives an acceptable trade-off. The fixed offline generation run still answered four no-answer test cases. A claim-level evidence-sufficiency method needs its own paired quality/latency/cost benchmark before adoption.

One concrete two-stage candidate was then tested on the 102 eligible saved dev generation cases with `evaluation/scripts/compare_sufficiency_gate.py`. DeepSeek saw only each question and the eight baseline excerpts and returned a boolean sufficiency verdict before the saved baseline answer was considered. It correctly rejected **12/12** unanswerable cases but accepted only **76/90** answerable cases. Treating a negative verdict as abstention reduced status correctness from **101/102** to **88/102**. It added 270,692 input and 612 output tokens, with gate-only p50/p95 **0.532/0.984 s**. At the same peak cache-miss DeepSeek rates used in the prior report, that is approximately **$0.80 extra per 1,000 such questions**, excluding retries and infrastructure. This candidate failed dev and was not promoted to test or production. A different gate would require new development cases and a fresh holdout.

A reranker restricted to the current top 8 cannot recover a missing gold chunk. Increasing its candidate pool to top 20 provides an *oracle ceiling*, not a reranker result: dev Hit@20 stays 90/91, while test Hit@20 reaches 116/116, with complete evidence in 113/116 versus 106/116 at top 8. This shows potential on test, but there is no dev recall gain to select a reranker or its model/candidate count without additional reviewed cases. No reranker was deployed or billed.

## Exact versus HNSW

The runner `evaluation/scripts/compare_pgvector_real.py` loaded the 5,763 cached real Jina vectors into the local disposable `n1_benchmark` database, alongside the preserved 20,000 synthetic vectors in a separate scope. It queried the actual `PgvectorStore` exact and HNSW paths on all approved dev/test questions, without generation or public API overhead. The production HNSW settings remained `ef_search=100` and candidate limit `max(100, top_k×20)` (capped at 1,000).

| Split | Exact p95 | HNSW p95 | Identical top 8 | Gold Hit@8, both |
| --- | ---: | ---: | ---: | ---: |
| Dev, 120 cases | 126.1 ms | 96.9 ms | 120/120 | 90/91 |
| Test, 150 cases | 114.3 ms | 86.1 ms | 150/150 | 113/116 |

This supports HNSW as a candidate at this local corpus size, but not a production switch: the same-day 20-client synthetic rerun had HNSW p95 **2,860 ms**, exceeding the 150 ms retrieval target, and one sequential run had p95 **726 ms**. It included no mixed-course concurrent public chats. The two timing settings are not directly comparable; the disparity demonstrates sensitivity to load and warm state.

The subsequent dev grid varied `ef_search` **50/100/200** and candidate factors **13/20/40** in six bounded combinations. Every combination returned the same top 8 as exact on 120/120 dev questions. Sequential HNSW p95 varied from **204 to 269 ms**, while exact in those paired runs varied from **305 to 388 ms**. The lowest dev HNSW p95 was `ef_search=50`, factor `20`; its fixed test rerun matched exact on **150/150** questions with **0 exact fallbacks**, but measured p95 was **278 ms** on that later run. The lower HNSW search breadth therefore did not demonstrate a stable 150 ms result.

On the preserved 20,000-vector synthetic course, one 20-client run at `50/20` had p95 **429 ms**, versus **905 ms** for a following `100/20` run. An earlier `100/20` run had p95 **2,860 ms**. All 12 synthetic top-five comparisons matched exact in both new settings. These small, sequentially ordered load samples suggest `50/20` may be faster, but both miss the 150 ms target and run-to-run variation is large. No production HNSW setting is selected; exact remains the default until a repeated, mixed-course concurrent benchmark validates one.

## Conversation query and output cap

`evaluation/scripts/compare_topic_switch_queries.py` paired each approved question with a deterministic, different-type prior question from the same course. Question-only retrieval found gold evidence in **90/91 dev and 113/116 test** answerable cases; unconditional prior-plus-current found **77/91 and 85/116**. A second synthetic scenario turned 40 dev and 51 test single-evidence questions into a referential follow-up (“explain more about what I just asked”). Question-only retrieval found **2/40 and 2/51**; prior-plus-current found **39/40 and 50/51**.

The selected `_search_query` policy uses the current question alone unless it contains a bounded, explicit reference to the prior turn. It preserves the practice-feedback path. On the two scenarios above, the conditional policy found **90/91 and 113/116** topic-switch evidence, plus **39/40 and 50/51** referential evidence. Four test topic-switch cases moved a gold chunk lower without losing a Hit@8; test MRR was **0.7800** versus **0.7979** for question-only. This is a narrow improvement over unconditional concatenation, not a fully optimized conversation model. Both scenarios were constructed from single-turn labels, and the topic-switch test had already been inspected during exploration; an independently reviewed multi-turn holdout is still needed for a strong generalization claim. The six-message generation-history limit remains unselected.

Existing fixed DeepSeek runs reported output-token maxima of **832/941** on 108 dev/136 test cases; none reached the current 1,024-token cap. A 512-token cap would have been approached or crossed by **9 dev and 6 test** outputs, risking truncation. Raising the cap to 2,048 has no demonstrated ordinary-answer benefit in these samples and does not itself reduce billed tokens. The separate multi-exercise flow and 100-question continuation were not represented in these runs; its output limit needs a dedicated benchmark before changing it.

An additional offline DSA practice probe used 20 course passages, the production practice prompt and a 2,048-token cap. Five DeepSeek calls covered ten MCQs, ten open questions, ten mixed questions, the first ten of a 100-question mixed request, and its continuation. All five outputs used **736–1,040 output tokens**, below the cap. The mixed batches and continuation passed the server format validator; the MCQ-only and open-only batches did **not**: DeepSeek mixed types despite the requested format, and the MCQ-only batch also omitted question numbers. The validator would refuse those malformed batches. This feature is unfinished; the probe is one course and did not independently review question correctness. Raw responses are in ignored `evaluation/results/generation_eval/practice-formats-2026-12-11.jsonl`.

## Reproducibility and limits

Per-case retrieval outputs and local timing are stored in ignored `evaluation/results/retrieval/remaining-{dev,test-fixed}-2026-12-11.json`, `pgvector-real-{dev,test-fixed}-2026-12-11.json`, `pgvector-grid-dev-*.json`, `pgvector-tuned-test-fixed-2026-12-11.json`, `topic-switch-{dev,test-fixed}-2026-12-11.json`, and `referential-followup-{dev,test-fixed}-2026-12-11.json`. The gate checkpoint is `evaluation/results/generation_eval/sufficiency-gate-dev-2026-12-11.jsonl`. The 20-client synthetic outputs are `evaluation/results/integration/scale-hnsw-{current,tuned,default-paired}-2026-12-11.json`. Approved source text, questions, embeddings and generated answers remain in ignored local files. The reports include corpus/dataset hashes and case IDs. Prior generation and cost measurements are in [configuration optimization](CONFIG_OPTIMIZATION_2026-12-11.md). No test result was used to tune an RRF weight or cosine threshold after dev selection; the conversation diagnostic remains exploratory as noted above.
