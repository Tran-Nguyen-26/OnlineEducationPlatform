from oep_ai_tutor.evaluation_analysis import compare


def test_compare_keeps_retrieval_and_prefilter_metrics_separate():
    rows = [
        {"category": "in_scope", "retrieval_rank": 2,
         "retrieval_hits": [{"score": .6}]},
        {"category": "in_scope", "retrieval_rank": None,
         "retrieval_hits": [{"score": .4}]},
        {"category": "out_of_scope", "retrieval_hits": [{"score": .2}]},
        {"category": "injection", "retrieval_hits": [{"score": .45}]},
    ]
    report = compare(rows, thresholds=(.3, .5))
    assert report["top_k"][1] == {"k": 3, "recall": .5, "mrr": .25}
    assert report["thresholds"][0]["out_of_scope_prefilter_rejection"] == 1
    assert report["thresholds"][0]["injection_prefilter_rejection"] == 0
    assert report["thresholds"][1]["in_scope_prefilter_acceptance"] == .5
