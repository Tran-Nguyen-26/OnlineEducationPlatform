from oep_ai_tutor.chat.routes import _search_query
from oep_ai_tutor.generation.provider import GenerationMessage


def test_new_topic_does_not_inherit_previous_question():
    history = [GenerationMessage("user", "Explain binary search"),
               GenerationMessage("assistant", "Binary search halves the interval.")]
    question = "How does a hash table handle collisions, and what does that imply?"
    assert _search_query(question, history, None) == question


def test_explicit_followup_uses_previous_question():
    history = [GenerationMessage("user", "Explain binary search"),
               GenerationMessage("assistant", "Binary search halves the interval.")]
    question = "Bạn giải thích kỹ hơn về nội dung vừa hỏi được không?"
    assert _search_query(question, history, None) == "Explain binary search\n" + question


def test_practice_feedback_keeps_previous_exercise():
    history = [GenerationMessage("assistant", "Bài tập (1-1/1): Define a hash function")]
    assert _search_query("My answer is X", history, "feedback") == (
        "Bài tập (1-1/1): Define a hash function\nMy answer is X")
