"""Create one temporary quiz for inspecting the wrong-answer review UI."""
from __future__ import annotations

import json
from pathlib import Path
from uuid import UUID, uuid4

import psycopg

from .mistake_review_smoke import _lms_dsn

RESULT = Path(__file__).resolve().parents[3] / "evaluation/results/mistake-review-demo.json"


def create(course_id: UUID) -> dict:
    if RESULT.exists():
        raise RuntimeError(f"Demo already exists: {RESULT}")
    quiz_id, question_id, wrong_id, right_id = (uuid4() for _ in range(4))
    with psycopg.connect(_lms_dsn()) as db:
        db.execute(
            "INSERT INTO quizzes (id, course_id, title, quiz_type, grading_policy, "
            "is_locked, max_attempts, show_correct_answers, show_score, created_at, updated_at) "
            "VALUES (%s, %s, 'Demo AI Tutor: ôn câu quiz sai', 'LEGACY', 'HIGHEST', "
            "false, 3, true, true, now(), now())", (quiz_id, course_id))
        db.execute(
            "INSERT INTO questions (id, question_type, question_text, created_at, updated_at) "
            "VALUES (%s, 'SINGLE_CHOICE', %s, now(), now())",
            (question_id, "Mỗi point trong Qdrant lưu những thành phần nào?"))
        db.execute(
            "INSERT INTO question_options (id, question_id, option_text, is_correct, position) "
            "VALUES (%s, %s, 'Chỉ vector', false, 0), "
            "(%s, %s, 'ID, vector và payload', true, 1)",
            (wrong_id, question_id, right_id, question_id))
        db.execute(
            "INSERT INTO quiz_questions (quiz_id, question_id, points, position) "
            "VALUES (%s, %s, 1, 0)", (quiz_id, question_id))
    result = {"course_id": str(course_id), "quiz_id": str(quiz_id),
              "question_id": str(question_id), "wrong_option_id": str(wrong_id),
              "right_option_id": str(right_id)}
    RESULT.parent.mkdir(parents=True, exist_ok=True)
    with RESULT.open("x", encoding="utf-8") as output:
        json.dump(result, output, ensure_ascii=False, indent=2)
        output.write("\n")
    return result


if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--course-id", required=True, type=UUID)
    args = parser.parse_args()
    print(json.dumps(create(args.course_id)))
