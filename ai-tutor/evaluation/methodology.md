# Evaluation methodology

The frozen v0.2.1 dataset contains 30 pilot, 120 development and 150 held-out cases across machine learning, data structures and algorithms, and mathematics (100 per course). It covers factual, paraphrased, conceptual, multi-hop and application questions plus unanswerable, cross-course, ambiguous and adversarial cases. The [schema](datasets/schemas/test-case.schema.json) defines each record; [baseline settings](configs/baseline.yaml) and [metrics](configs/metrics.yaml) define the offline run.

## Case review

1. Verify the source file, version, course, lesson and readable scope against the frozen manifest. Record exact evidence spans and stable locators. A question is not answerable merely because a retriever found a similar passage.
2. For answerable cases, independently write required facts and link each substantive point to evidence. Check calculations separately. For unanswerable cases, inspect the whole permitted source scope and record what was checked. For exercise or quiz requests, evaluate the tutor's sourced hint and guiding question rather than a revealed solution.
3. Give each case one primary category, difficulty, language and source format. Group paraphrases or variants into a shared family so related cases cannot leak across development and test splits.
4. Validate structure, source hashes, evidence locators, fixture scope, family separation and approval status with `evaluation/scripts/validate_dataset.py --mode golden`. A human then reviews source support, absence, educational quality and intended behavior. Model-generated candidates and model-judge scores are diagnostics, not approval.

The source corpus and raw model outputs are private and ignored by Git. The reports identify local assumptions, sample size and provider costs; no offline score proves public authorization, current-source invalidation, SSE behavior or production load. Use the [implementation plan](../IMPLEMENTATION_PLAN.md) for those gates.
