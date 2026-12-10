# AI Tutor RAG configuration evaluation — 11/12/2026

## Decision

Keep the current production settings: Jina `jina-embeddings-v5-text-small` at **1,024 dimensions**, parser chunk window **3,000 characters with 300 overlap**, exact course-scoped cosine retrieval **top 8**, minimum best-match cosine **0.15**, **3,000-character maximum excerpt** per chunk, existing tutor instructions, and DeepSeek `deepseek-flash`. The experiment found cheaper variants, but they lost supported answers or introduced incorrect behavior. No production setting was changed from this run.

The frozen private corpus contains 18 documents across ML, DSA and mathematics. The approved dev/test splits contain 120/150 cases. All retrieval comparisons used the same production parser and Jina task-specific passage/query embeddings. Full ranked hits, per-case outcomes, provider token usage, and hashes are in ignored local `evaluation/results/retrieval/` and `evaluation/results/generation_eval/`; original source files and held-out cases are not committed.

## Development comparisons

Retrieval scores below apply to 91 dev cases expected to be answerable. Hit@8 means at least one approved evidence span is found; evidence recall averages the fraction of listed evidence spans recovered. Non-PDF spans were aligned by a five-word overlap threshold (20% of the span); PDFs use their page locator. These are offline exact-cosine scores, not public API scores.

| Embedding / chunk / overlap / top-k | Hit | Evidence recall | MRR | Mean context chars |
| --- | ---: | ---: | ---: | ---: |
| Jina 1024 / 3000 / 300 / 8 (baseline) | 90/91 | 0.978 | 0.826 | 8,625 |
| Jina 1024 / 1000 / 200 / 8 | 89/91 | 0.962 | 0.843 | 5,267 |
| Jina 1024 / 1000 / 300 / 12 | 90/91 | 0.973 | 0.834 | 7,893 |
| Jina 1024 / 1800 / 200 / 8 | 89/91 | 0.967 | 0.827 | 7,425 |
| Jina 512 / 3000 / 300 / 8 | 87/91 | 0.945 | 0.809 | 8,448 |

Thresholds 0–0.30 produced the same baseline hit/MRR and rejected **0/12** `unanswerable` dev cases at the retrieval gate. Raising the threshold to 0.40 rejected 1/12 but lost two answerable hits; 0.60 rejected 11/12 and lost 15 answerable hits. A cosine gate alone cannot determine whether a question is fully answerable from semantically related material. The 3,000/300/top-8 baseline missed one answerable dev case involving two mathematics documents; the 1,000/200/top-8 variant additionally missed one DSA direct fact.

The generation diagnostic uses the production prompt/provider against the retrieved snippets, without public authorization or database freshness checks. `status match` tests answer/abstain/clarify behavior and citation marker validity, not factual correctness. Provider-reported token totals cover all 108 eligible dev cases per run. Twelve fixture/access cases were excluded from the offline generator.

| Dev configuration | Status match | Input tokens | Change from baseline | Model-judged grounded |
| --- | ---: | ---: | ---: | ---: |
| Baseline | 104/108 | 317,918 | — | 91/92 answered |
| 1000/200, top 8 | 102/108 | 212,600 | −33.1% | not judged |
| 1000/300, top 12 | 105/108 | 298,534 | −6.1% | 87/90 answered |
| 1800/200, top 8 | 104/108 | 279,084 | −12.2% | not judged |
| 3000/300, top 5 | 100/108 | 219,581 | −30.9% | not judged |
| Baseline, excerpt cut to 1000 | 94/108 | 219,299 | −31.0% | not judged |
| Baseline, stricter ambiguity/partial-answer prompt | 103/108 | 325,694 | +2.4% | not judged |

The 1,000/300/top-12 variant improved automated status by one case, but its model-judged grounding fell by four answered cases, and it saved only 6.1% input tokens. The 1,000/200 variant met the 20% token-saving goal but introduced an extra unsupported answer and refused two answerable cases. Keeping 1,024 dimensions avoided three additional retrieval misses versus 512. The existing configuration therefore offers the strongest measured quality balance; **the N3 ≥20% quality-preserving cost-reduction target is not met**.

## Locked held-out test

The selected baseline was fixed before inspecting test outcomes. Retrieval found at least one reference span in **113/116** answerable test cases (0.974), evidence recall **0.944**, complete-evidence rate **0.914**, MRR **0.798**. The three hit misses were `MATH-TEST-direct_factual-008-C01`, `MATH-TEST-paraphrased-003-C01`, and `ML-TEST-paraphrased-004-C01`.

The offline generator ran **136** eligible test cases: **124/136** status matches, **0** provider errors, **401,781** input and **24,721** output tokens. Its generation-only latency was p50 **1.211 s**, p95 **2.826 s**; retrieval, network gateway, storage and SSE time-to-first-token were not included. Four no-answer cases received an answer, six answerable cases were refused or unnecessarily clarified, and two ambiguous cases received a refusal or answer instead of clarification. A separate model judge marked **112/113** answered test cases grounded in their supplied excerpts and **95/113** complete for reference key points. This judge is not independent human review and does not establish the N1 90% groundedness gate.

The first test invocation accidentally computed a top-k/threshold grid in memory after the baseline was already fixed. No setting was selected or changed from that output. The runner was corrected immediately and the saved final test report contains **one** fixed top-8/0.15 configuration. This limits the purity of the held-out procedure; a future independently reviewed holdout is needed before claiming broad generalization.

## Cost and scale estimate

Using provider-reported **test** generation tokens, one sampled question averaged **2,954.3 input** and **181.8 output** tokens. At DeepSeek's published **peak cache-miss** `deepseek-flash` rates of **$0.30 / million input** and **$1.20 / million output**, the illustration is **$1.1044 per 1,000 questions**. At published off-peak miss rates the estimate is half. Account-specific cache hits, tax and invoicing are not measured. If each student asks 10 questions, the peak-miss generation estimates are **$1.10 / $5.52 / $11.04** for **100 / 500 / 1,000 students**. [DeepSeek model pricing](https://api-docs.deepseek.com/quick_start/pricing/).

Jina reported **12,285 embedding tokens** for a stratified 53-passage sample. Scaling by total corpus chunk characters gives an estimated **2,418,800 tokens for 100 documents** with the same highly uneven document-length distribution, or **$0.1209** at the public $0.05/million-token package equivalent. This excludes query embedding, vector database, retries, network and operations; it is not an invoice or a measured 100-document ingest. [Jina embedding pricing](https://jina.ai/embeddings/).

## Reproduction and limits

From `ai-tutor/`, with `.env.local` and the private frozen corpus/datasets present:

```powershell
.\.venv\Scripts\python.exe evaluation/scripts/run_evaluation.py --split dev --sizes 1000 1800 3000 --overlaps 0 200 300 --output evaluation/results/retrieval/dev-grid.json
.\.venv\Scripts\python.exe evaluation/scripts/run_evaluation.py --split test --sizes 3000 --overlaps 300 --top-k 8 --threshold 0.15 --output evaluation/results/retrieval/test-final.json
.\.venv\Scripts\python.exe evaluation/scripts/run_generation.py --split test --size 3000 --overlap 300 --top-k 8 --threshold 0.15 --output evaluation/results/generation_eval/test-final.jsonl
.\.venv\Scripts\python.exe evaluation/scripts/judge_generation.py --run evaluation/results/generation_eval/test-final.jsonl --output evaluation/results/generation_eval/test-final-judge.jsonl
```

The raw reports record corpus/dataset hashes, model, dimension, settings and per-case ranked results. Evaluation is offline and bypasses M2/M7 public authorization, source version checks, pgvector or Pinecone latency, SSE and concurrent load. The model judge is diagnostic. No security or production SLA claim follows from these results; N1–N3 aggregates remain open pending their separate public-path, load, human-review and production-operations gates.
