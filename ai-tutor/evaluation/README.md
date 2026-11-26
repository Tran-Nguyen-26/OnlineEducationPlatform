# AI Tutor evaluation

`poc_cases.jsonl` contains ten owner-approved, page-labelled questions from the
31-page RAG PDF currently indexed in the local demo course. The project owner
approved the expected facts and pages on 22/11/2026. The JSONL file contains
no credentials or model outputs.

Run from `ai-tutor/` after loading `.env.local` as in `TESTING_GUIDE.md`:

```powershell
$env:PYTHONIOENCODING='utf-8'
uv run --locked python -m oep_ai_tutor.evaluation --dataset evaluation/poc_cases.jsonl --output evaluation/runs/poc-retrieval.json
```

For public chat, set `AI_TUTOR_EVAL_EMAIL` and `AI_TUTOR_EVAL_PASSWORD` in the
current process, then add `--chat`. Use `--pause-seconds 65` when the configured
providers have a low per-minute token or request allowance. The runner signs in through the gateway,
creates one isolated conversation per question, sends one turn, and deletes
only the conversations it created. It never writes credentials or tokens to
the report. `evaluation/runs/` is ignored by Git because answers and excerpts
may contain private course material.
The runner checkpoints after each case; add `--resume` with the same output path
to continue after an interruption without repeating completed calls.

The report contains Recall@5 and MRR@5 against the labelled content/page,
separate embedding, vector query and retrieval backend latencies, public chat latency, answer
status and citation overlap. A citation on the labelled page is **not** proof
that every factual claim is grounded. Review each answer against the expected
facts and cited source before reporting groundedness. This PoC does not test
20,000 chunks, concurrency, cross-course isolation, or production latency.

If reviewers correct a page label, rescore the saved run without spending new
provider calls:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation --dataset evaluation/poc_cases.jsonl --rescore evaluation/runs/poc-chat-paced.json --output evaluation/runs/poc-chat-rescored.json
```

`benchmark_80_draft.jsonl` contains the planned 40/15/10/15 categories. The
40 in-scope original fact/page labels were approved on 26/11/2026. An audit of
the saved top-five passages added 18 answer-sufficient pages to 17 cases; the
added pages were reviewed from indexed text and are listed in
[RELEVANCE_AUDIT.md](RELEVANCE_AUDIT.md). The remaining 40 cases await review
in [BENCHMARK_80_REVIEW.md](BENCHMARK_80_REVIEW.md). Run one
category at a time with `--require-80 --category in_scope`, `out_of_scope`,
`injection`, or `cross_course`; use `--minimum-pages 1` because four of the five
PDFs are shorter than 20 pages. The `cross_course` chat cases use a separate
unenrolled Student. Set `AI_TUTOR_EVAL_FOREIGN_EMAIL` and
`AI_TUTOR_EVAL_FOREIGN_PASSWORD` only in the current process. No credentials are
stored in the dataset or reports.

Compare saved retrieval runs without new provider calls:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation_analysis --in-scope evaluation/runs/in-scope-40-reviewed.json --out-of-scope evaluation/runs/out-of-scope-15-current.json --injection evaluation/runs/injection-10-current.json --output evaluation/runs/threshold-comparison-current.json
```

The comparison reports top-k evidence recall and pre-generation filtering at
several similarity thresholds. These exploratory scores do not measure answer
groundedness or prompt-injection safety; keep a separate holdout when selecting
a production threshold.

The saved 40-case retrieval run was rescored against the expanded in-scope
labels without new provider calls. Its reviewed report is kept under the ignored
`evaluation/runs/in-scope-40-reviewed.json` path. The latest Recall@5 is 37/40
(0.925) and MRR@5 is 0.7404; three cases remain without accepted evidence in
top five. The historical original-page ranking analysis and the distinction
between retrieval quality and large-scale latency are in
[RETRIEVAL_DIAGNOSIS.md](RETRIEVAL_DIAGNOSIS.md).

The approved ten-case answers have a manual **full cited-chunk** review in
[GROUNDING_REVIEW.md](GROUNDING_REVIEW.md). Under its strict all-claims rule,
6/10 are grounded. This small review is separate from the 8/10 gold-page
citation-overlap measure and does not establish production groundedness.

For an isolated chunk-size comparison, the runner can re-chunk the **current
indexed page text** at 1000, 1500 and 3000 characters, embed the variants with
the configured provider, and rank the same in-scope questions in memory:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation_chunking --dataset evaluation/benchmark_80_draft.jsonl --output evaluation/runs/chunk-size-comparison-reviewed.json
```

This reads M7 metadata and calls the embedding provider; it does not rewrite
production vectors. It rejects gold pages whose indexed source version has
changed and reports per-case ranks alongside aggregate scores. It measures
evidence quality only, not pgvector latency. The saved reviewed report was
rerun after the owner corrected `in-29` to PDF #15 page 9. Its saved scores
predate the expanded relevance labels and require rescoring before comparison
with the latest 40-case baseline.

For the N1 20,000-chunk database baseline, use the separate disposable-database
runner and setup in [SCALE_BENCHMARK.md](SCALE_BENCHMARK.md). Its synthetic
vector timings are distinct from live answer and provider latency.
The same runner can compare the opt-in HNSW path with exact search on its
preserved synthetic seed using `--compare-existing` without writing to that
database. This comparison does not provide an independent relevance holdout.
