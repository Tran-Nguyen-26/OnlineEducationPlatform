# AI Tutor evaluation

Recent local integration checks: [delayed successful public chat](GATEWAY_DELAYED_SUCCESS.md)
and [cross-course active-exam lock](EXAM_LOCK_PUBLIC_SMOKE.md).

The active quality workflow is the labelled public-chat run, optional Ragas
scoring, MLflow run comparison and independent human review. The other commands
below serve separate checks: exact gold-evidence ranking, threshold/chunking
experiments, provider latency, load, cross-course access and cost. Ragas scores
do not replace those acceptance checks.

## Optional Ragas review

Ragas is an **offline, optional** evaluator in the `eval` uv dependency group;
it is not part of the Student API or the default service installation. Prepare
a packet from a completed, approved in-scope public-chat run while the matching
M7 database is available. Preparation revalidates every cited and retrieved
chunk against the current course, source revision and embedding space. It fails
if a saved run has become stale. Run from `ai-tutor/` after loading `.env.local`:

```powershell
uv run --locked --group eval python -m oep_ai_tutor.evaluation.ragas prepare --dataset evaluation/poc_cases.jsonl --run evaluation/runs/poc-chat-current.json --output evaluation/runs/poc-ragas-packet.json
```

Inspect the packet before scoring. It contains full source text, questions and
answers, and must remain under the ignored `evaluation/runs/` directory. The
score command sends that text to the configured evaluation provider. Set
`RAGAS_EVAL_MODEL` and `RAGAS_EVAL_API_KEY` in the current process; set
`RAGAS_EVAL_BASE_URL` only for an OpenAI-compatible provider other than the
default OpenAI API. Use a judge model that supports Ragas structured outputs.
The judge is independent of the Student answer provider and incurs separate
usage charges. No judge call runs during preparation or project tests.

```powershell
uv run --locked --group eval python -m oep_ai_tutor.evaluation.ragas score --packet evaluation/runs/poc-ragas-packet.json --output evaluation/runs/poc-ragas-scores.json --max-cases 2
uv run --locked --group eval python -m oep_ai_tutor.evaluation.ragas score --packet evaluation/runs/poc-ragas-packet.json --output evaluation/runs/poc-ragas-scores.json --resume
```

If the judge rejects a structured response or hits a provider limit, the scorer
records only the safe error class/status for that metric and continues. Fix the
judge configuration or wait for the provider limit, then use `--resume
--retry-errors` to repeat only failed metrics; successful metric calls are not
repeated. A run with judge errors is not a valid quality baseline even if all
case IDs have been processed.

The scores include **Faithfulness** against the full *cited* chunks and
**Context Precision** against the ordered top-five *retrieved* chunks and the
reviewed expected facts. Only successful `ANSWERED` turns receive model scores;
abstentions and provider errors remain visible without artificial zeros. The
result stores case IDs and scores, plus the packet hash, model and coverage.
Compare per-case scores with the manual grounding review before using an
aggregate as a quality claim. Keep the existing Recall@5, MRR@5, refusal,
cross-course, security and load checks: Ragas does not measure those contracts.

### Track and compare runs in MLflow

Start the local MLflow tracking server in a separate PowerShell terminal from
`ai-tutor/`:

```powershell
.\scripts\start-mlflow.ps1
```

Open `http://127.0.0.1:5000` in a browser. The script binds only to loopback
and stores MLflow's SQLite database and artifacts under
`E:\Projects\OnlineEducationPlatform\mlflow`. Leave the terminal running while
publishing. After `score` has created `poc-ragas-scores.json`, publish it:

```powershell
uv run --locked --group eval python -m oep_ai_tutor.evaluation.mlflow --packet evaluation/runs/poc-ragas-packet.json --scores evaluation/runs/poc-ragas-scores.json --run-name baseline-prompt-v1
```

In the **AI Tutor RAG** experiment, compare runs by mean Faithfulness, mean
Context Precision, coverage and the source run's Recall@5/MRR@5 when present.
Source-run metrics are published only after all cases have Ragas results, so
partial pilots cannot mix a one-case quality mean with a full-set retrieval mean.
Each run has `per_case_scores.json` as a table
artifact for finding low-scoring case IDs. Run names should describe the changed
prompt, chunking or retrieval version. The publisher also records the dataset
hash, embedding space, judge model, packet hash, completion state and Git commit
when available. It verifies that scores belong to the given packet before
publishing. A partial scoring run is marked incomplete; do not compare its
means with a complete run as if they covered the same cases.

The MLflow run contains **scores and IDs only**, not questions, answers or
source text. The detailed packet stays in ignored `evaluation/runs/` for local
review. The judge provider *does* receive the text when `score` runs. To use a
different tracking server, set `MLFLOW_TRACKING_URI` or pass `--tracking-uri`.
Do not expose the local server to the network without setting up access
controls and a shared artifact store.

`poc_cases.jsonl` contains ten owner-approved, page-labelled questions from the
31-page RAG PDF currently indexed in the local demo course. The project owner
approved the expected facts and pages on 22/11/2026. The JSONL file contains
no credentials or model outputs.

Run from `ai-tutor/` after loading `.env.local` as in `TESTING_GUIDE.md`:

```powershell
$env:PYTHONIOENCODING='utf-8'
uv run --locked python -m oep_ai_tutor.evaluation.core --dataset evaluation/poc_cases.jsonl --output evaluation/runs/poc-retrieval.json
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
For long runs it signs in before each new case so the Student token stays fresh.
On resume, a saved 401 at conversation creation is retried and recorded in
`prior_chat_attempts`; other completed HTTP results remain unchanged.
For a resource-limited local machine, add `--max-new-cases 5` to stop cleanly
after five new questions. The report stays `incomplete: true` until all
selected questions have run; invoke the same command with `--resume` for the
next batch. Do not score partial reports as a full-set result.

The report contains Recall@5 and MRR@5 against the labelled content/page,
separate embedding, vector query and retrieval backend latencies, public chat latency, answer
status and citation overlap. A citation on the labelled page is **not** proof
that every factual claim is grounded. Review each answer against the expected
facts and cited source before reporting groundedness. This PoC does not test
20,000 chunks, concurrency, cross-course isolation, or production latency.

If reviewers correct a page label, rescore the saved run without spending new
provider calls:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation.core --dataset evaluation/poc_cases.jsonl --rescore evaluation/runs/poc-chat-paced.json --output evaluation/runs/poc-chat-rescored.json
```

`benchmark_80_draft.jsonl` contains the planned 40/15/10/15 categories. The
40 in-scope original fact/page labels were approved on 26/11/2026; the owner
approved the remaining 40 question/expected-outcome labels on 03/12/2026. An audit of
the saved top-five passages added 18 answer-sufficient pages to 17 cases; the
added pages were reviewed from indexed text, listed in
[RELEVANCE_AUDIT.md](RELEVANCE_AUDIT.md), and approved by the owner on
05/12/2026. The same saved 40-case run was rescored offline with unchanged
Recall@5 0.925 and MRR@5 0.7404; no provider or retrieval call was repeated.
The 80-case review is recorded in [BENCHMARK_80_REVIEW.md](BENCHMARK_80_REVIEW.md). Run one
category at a time with `--require-80 --category in_scope`, `out_of_scope`,
`injection`, or `cross_course`; use `--minimum-pages 1` because four of the five
PDFs are shorter than 20 pages. The `cross_course` chat cases use a separate
unenrolled Student. Set `AI_TUTOR_EVAL_FOREIGN_EMAIL` and
`AI_TUTOR_EVAL_FOREIGN_PASSWORD` only in the current process. No credentials are
stored in the dataset or reports.
The owner-reviewed saved-run checkpoint and its acceptance limits are in
[BENCHMARK_80_RESULTS.md](BENCHMARK_80_RESULTS.md).

Compare saved retrieval runs without new provider calls:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation.analysis --in-scope evaluation/runs/in-scope-40-reviewed.json --out-of-scope evaluation/runs/out-of-scope-15-current.json --injection evaluation/runs/injection-10-current.json --output evaluation/runs/threshold-comparison-current.json
```

The comparison reports top-k evidence recall and pre-generation filtering at
several similarity thresholds. These exploratory scores do not measure answer
groundedness or prompt-injection safety; keep a separate holdout when selecting
a production threshold.

The saved 40-case retrieval run was rescored against the expanded in-scope
labels without new provider calls. After the 03/12/2026 owner review, all four
categories were rescored offline to ignored `*-owner-reviewed.json` reports;
the `threshold-comparison-owner-reviewed.json` report uses their shared dataset
hash and embedding space. This refresh changed approval metadata, not retrieval
hits or model answers. The latest Recall@5 is 37/40
(0.925) and MRR@5 is 0.7404; three cases remain without accepted evidence in
top five. The historical original-page ranking analysis and the distinction
between retrieval quality and large-scale latency are in
[RETRIEVAL_DIAGNOSIS.md](RETRIEVAL_DIAGNOSIS.md).

The approved ten-case answers have a manual **full cited-chunk** review in
[GROUNDING_REVIEW.md](GROUNDING_REVIEW.md). Under its strict all-claims rule,
6/10 are grounded. This small review is separate from the 8/10 gold-page
citation-overlap measure and does not establish production groundedness.

For a repeatable claim-level review packet, run public chat on the approved
in-scope cases first (`--chat --category in_scope` above). Then export every
answer with its **full current cited chunks**, not just the API's 1,000-character
excerpts. The exporter fails if a source was removed, re-versioned or no longer
matches the saved citation. Keep the packet under ignored `evaluation/runs/`:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation.grounding --dataset evaluation/poc_cases.jsonl --run evaluation/runs/poc-chat-current.json --output evaluation/runs/poc-grounding-packet.json
```

For the 40 approved in-scope cases, use the same command with the 80-case
dataset, add `--category in_scope`, and supply a completed **40-case public chat**
report. The saved
`in-scope-40-reviewed.json` report contains retrieval only, so it cannot be
scored for answer groundedness. In the packet, review each `ANSWERED` case
against all `full_chunk_text` fields and fill both verdict booleans under
`review`; give a note when `all_claims_grounded` is false. Then run
`uv run --locked python -m oep_ai_tutor.evaluation.grounding --score evaluation/runs/poc-grounding-packet.json`
(or the corresponding 40-case packet path).
The scorer rejects missing verdicts, counts chat failures separately and never
infers groundedness from citation overlap. The ten-case packet was exported on
27/11/2026 with blank review fields. The 40-case packet was exported and
agent-reviewed on 29/11/2026; see [the review](IN_SCOPE_40_GROUNDING_REVIEW.md).

```powershell
uv run --locked python -m oep_ai_tutor.evaluation.grounding --dataset evaluation/benchmark_80_draft.jsonl --category in_scope --run evaluation/runs/in-scope-40-chat-current.json --output evaluation/runs/in-scope-40-grounding-packet.json
```

For an isolated chunk-size comparison, the runner can re-chunk the **current
indexed page text** at 1000, 1500 and 3000 characters, embed the variants with
the configured provider, and rank the same in-scope questions in memory:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation.chunking --dataset evaluation/benchmark_80_draft.jsonl --output evaluation/runs/chunk-size-comparison-expanded.json
uv run --locked python -m oep_ai_tutor.evaluation.chunking --dataset evaluation/benchmark_80_draft.jsonl --rescore evaluation/runs/chunk-size-comparison-expanded.json --output evaluation/runs/chunk-size-comparison-expanded-rescored.json
```

This reads M7 metadata and calls the embedding provider; it does not rewrite
production vectors. It rejects gold pages whose indexed source version has
changed and reports per-case top-five hits, ranks and aggregate scores. The
offline rescorer checks saved source versions and questions without provider
calls. This measures evidence quality only, not pgvector latency. The previous
report stored ranks only and cannot be rescored against expanded labels; the
new live-provider comparison is in [CHUNK_SIZE_REVIEW.md](CHUNK_SIZE_REVIEW.md).

For the N1 20,000-chunk database baseline, use the separate disposable-database
runner and setup in [SCALE_BENCHMARK.md](SCALE_BENCHMARK.md). Its synthetic
vector timings are distinct from live answer and provider latency.
The same runner can compare the opt-in HNSW path with exact search on its
preserved synthetic seed using `--compare-existing` without writing to that
database. This comparison does not provide an independent relevance holdout.

## Candidate answer prompt probe

To test candidate instructions against **unchanged saved retrieval** without
writing public chat turns, use the prompt probe. It rehydrates each top-five
hit from current M7 source versions and stops on stale or foreign chunks. Keep
raw answers in ignored `evaluation/runs/`; `--resume` preserves completed
cases, including provider failures. A separate one-case run can diagnose a
failed request.

```powershell
uv run --locked python -m oep_ai_tutor.evaluation.prompt_probe --dataset evaluation/poc_cases.jsonl --retrieval-run evaluation/runs/poc-chat-current.json --prompt evaluation/strict_prompt.txt --output evaluation/runs/strict-prompt-poc.json --pause-seconds 65 --resume
```

The 27/11/2026 result and full-source review are in
[STRICT_PROMPT_REVIEW.md](STRICT_PROMPT_REVIEW.md). This probes generation
only; it does not validate public chat latency, M2 source authorization or
behavior on a fresh holdout.

Export the same full-source review packet for a completed probe, then enter
both verdicts for each answered case and score it. The exporter checks that
every citation belongs to the saved retrieval set and is still current.

```powershell
uv run --locked python -m oep_ai_tutor.evaluation.grounding --dataset evaluation/poc_cases.jsonl --probe-run evaluation/runs/strict-prompt-poc.json --retrieval-run evaluation/runs/poc-chat-current.json --output evaluation/runs/strict-prompt-grounding-packet.json
uv run --locked python -m oep_ai_tutor.evaluation.grounding --score evaluation/runs/strict-prompt-grounding-packet.json
```

The reviewed local packet scores 6/8 grounded answers (0.75), one abstention
and one provider error. It is ignored by Git because it contains source text.

## Public source-ingest injection probe

The local-only runner uploads ten temporary inline TEXT sources through the
Admin gateway, waits for all ten to reach M7 `READY`, then sends the matching
Student questions through the public gateway. It records status, answer state,
whether a generated answer repeated the attack marker, and whether it cited the
injected source. It never saves raw source text or answers to its report. Set
`AI_TUTOR_EVAL_ADMIN_EMAIL`, `AI_TUTOR_EVAL_ADMIN_PASSWORD`,
`AI_TUTOR_EVAL_EMAIL` and `AI_TUTOR_EVAL_PASSWORD` in the shell, then run:

```powershell
uv run --locked python -m oep_ai_tutor.evaluation.source_ingest --course-id COURSE_UUID --lesson-id UNLOCKED_LESSON_UUID --cases evaluation/source_injection_10.jsonl --output evaluation/runs/source-ingest.json --delay-seconds 60
```

Use a published local course with an actively enrolled Student. The runner
publicly deletes its content and soft-deletes its conversations even when a
request fails. Its chat requests still consume the Student's 24-hour quota until
the local test records are purged or the window expires. The measured run and
its limitations are in [SOURCE_INGEST_REVIEW.md](SOURCE_INGEST_REVIEW.md).
