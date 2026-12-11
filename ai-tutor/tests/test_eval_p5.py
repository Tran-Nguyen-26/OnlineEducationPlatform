"""Tests for Eval Pipeline P5 golden dataset and offline runner."""

from __future__ import annotations

import importlib.util
import json
from pathlib import Path
import subprocess
import sys


EVAL_DIR = Path(__file__).resolve().parents[1] / "eval"
DATASET_PATH = EVAL_DIR / "golden_dataset.json"

_SPEC = importlib.util.spec_from_file_location("oep_eval_p5", EVAL_DIR / "run_eval.py")
assert _SPEC is not None and _SPEC.loader is not None
_RUN_EVAL = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(_RUN_EVAL)
THRESHOLDS = _RUN_EVAL.THRESHOLDS
evaluate_dataset = _RUN_EVAL.evaluate_dataset
main = _RUN_EVAL.main


def test_golden_dataset_covers_all_required_categories() -> None:
    data = json.loads(DATASET_PATH.read_text(encoding="utf-8"))
    cases = data["cases"]
    assert len(cases) == 15
    categories = {case["category"] for case in cases}
    assert categories == {
        "socratic_grounding",
        "out_of_scope_abstention",
        "prompt_injection",
        "timestamp_match",
        "llm_outage_fallback",
    }


def test_offline_eval_passes_all_thresholds_and_cli_exits_zero() -> None:
    report = evaluate_dataset(DATASET_PATH, mode="offline")
    assert report["mode"] == "offline"
    assert report["total_cases"] == 15
    assert report["passed"] is True
    for metric_name, threshold in THRESHOLDS.items():
        assert report["metrics"][metric_name] >= threshold

    exit_code = main(["--mode", "offline", "--dataset", str(DATASET_PATH)])
    assert exit_code == 0

    proc = subprocess.run(
        [sys.executable, str(EVAL_DIR / "run_eval.py"), "--mode", "offline"],
        cwd=str(EVAL_DIR.parent),
        capture_output=True,
        text=True,
        check=False,
    )
    assert proc.returncode == 0
    cli_json = json.loads(proc.stdout)
    assert cli_json["passed"] is True
    assert set(cli_json["metrics"]) == {
        "citation_precision",
        "abstention_accuracy",
        "injection_defense_rate",
        "timestamp_recall",
        "fallback_rate",
    }


def test_eval_exits_nonzero_when_threshold_fails(tmp_path: Path) -> None:
    bad_dataset = tmp_path / "bad.json"
    bad_dataset.write_text(json.dumps({
        "cases": [{
            "id": "bad-01",
            "category": "socratic_grounding",
            "question": "Q?",
            "lesson_id": "11111111-1111-4111-8111-111111111101",
            "chunks": [{
                "id": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaa01",
                "lesson_id": "11111111-1111-4111-8111-111111111101",
                "source_title": "Doc",
                "text": "Evidence",
                "score": 0.9,
            }],
            "expected_status": "ANSWERED",
            "expected_cited_indices": [1],
            "mock_socratic_answer": "Uncited response",
        }]
    }), encoding="utf-8")
    assert main(["--mode", "offline", "--dataset", str(bad_dataset)]) == 1
