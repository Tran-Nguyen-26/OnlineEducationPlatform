from oep_ai_tutor.chat.routes import (
    _instructions, _practice_format, _practice_mode, _validated_practice_answer,
)
from oep_ai_tutor.generation.provider import GenerationMessage


def _mcq(number: int) -> str:
    return (f"{number}. [Trắc nghiệm] Khi nào dùng tìm kiếm nhị phân trong trường hợp {number}? [1]\n"
            "A) Khi dữ liệu có thứ tự\nB) Khi dữ liệu không có thứ tự\n"
            "C) Khi không có mảng\nD) Khi không có điều kiện")


def _open(number: int) -> str:
    return f"{number}. [Tự luận] Vì sao tìm kiếm nhị phân giảm số bước ở trường hợp {number}? [1]"


def test_practice_request_selects_multiple_choice_open_or_mixed():
    for question, expected in (("Tạo 10 câu trắc nghiệm", "mcq"),
                               ("Tạo 10 câu tự luận", "open"),
                               ("Tạo 10 câu hỏi ôn tập", "mixed"),
                               ("Tạo 10 câu trắc nghiệm và tự luận", "mixed")):
        assert _practice_mode(question, []) == "generate"
        assert _practice_format(question, [], "generate") == expected


def test_practice_instructions_describe_only_the_requested_question_type():
    mcq = _instructions("generate", "Tạo 10 câu trắc nghiệm")
    open_ended = _instructions("generate", "Tạo 10 câu tự luận")
    mixed = _instructions("generate", "Tạo 10 câu trắc nghiệm và tự luận")
    assert "Every question must be multiple choice" in mcq
    assert "[Tự luận]" not in mcq
    assert "Never put citations on option lines" in mcq
    assert "distractor expression that produces the same result" in mcq
    assert "Every question must be open ended" in open_ended
    assert "[Trắc nghiệm]" not in open_ended
    assert "odd numbers use [Trắc nghiệm]" in mixed
    assert "even numbers use [Tự luận]" in mixed


def test_multiple_choice_batch_requires_four_distinct_options():
    request = "Tạo 2 câu trắc nghiệm"
    batch = ("Bài tập (1-2/2):\nHình thức: trắc nghiệm\n" + _mcq(1) + "\n" +
             _mcq(2).replace("trường hợp 2", "trường hợp 1"))
    assert _validated_practice_answer(batch, request, [], "generate") == "INSUFFICIENT_EVIDENCE"
    distinct = "Bài tập (1-2/2):\nHình thức: trắc nghiệm\n" + _mcq(1) + "\n" + _mcq(2)
    assert _validated_practice_answer(distinct, request, [], "generate") == distinct
    without_label = distinct.replace("Hình thức: trắc nghiệm\n", "")
    assert _validated_practice_answer(without_label, request, [], "generate") == distinct
    assert _validated_practice_answer(
        distinct.replace("Hình thức: trắc nghiệm", "Hình thức: tự luận"),
        request, [], "generate") == "INSUFFICIENT_EVIDENCE"
    assert _validated_practice_answer(distinct.replace("D) Khi không có điều kiện", ""),
                                      request, [], "generate") == "INSUFFICIENT_EVIDENCE"
    assert _validated_practice_answer(distinct.replace("A) Khi dữ liệu có thứ tự",
                                                       "A) Khi dữ liệu có thứ tự [1]"),
                                      request, [], "generate") == "INSUFFICIENT_EVIDENCE"
    assert "one and only one fully correct option" in _instructions("generate", request)


def test_mixed_batch_and_continuation_keep_format():
    request = "Tạo 100 câu hỏi ôn tập"
    first = ("Bài tập (1-10/100):\nHình thức: kết hợp\n" +
             "\n".join(_mcq(number) if number % 2 else _open(number)
                       for number in range(1, 11)))
    assert _validated_practice_answer(first, request, [], "generate") == first
    history = [GenerationMessage("assistant", first)]
    assert _practice_mode("tiếp", history) == "continue"
    assert _practice_format("tiếp", history, "continue") == "mixed"
    second = ("Bài tập (11-20/100):\nHình thức: kết hợp\n" +
              "\n".join(_mcq(number) if number % 2 else _open(number)
                        for number in range(11, 21)))
    assert _validated_practice_answer(second, "tiếp", history, "continue") == second
    assert "Hình thức: kết hợp" in _instructions("continue", "tiếp", history)


def test_feedback_instructions_cover_letters_and_open_answers():
    instructions = _instructions("feedback")
    assert "selected letter" in instructions
    assert "open answer" in instructions
