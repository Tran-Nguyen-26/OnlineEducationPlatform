"""Safe public presentation of saved chat turns."""

from __future__ import annotations


RETRIEVAL_ONLY_NOTICE = (
    "AI tạm thời chưa thể tạo câu trả lời. Mở nguồn tham khảo bên dưới "
    "để xem tài liệu liên quan."
)


def message_view(message: dict, citations: list[dict]) -> dict:
    """Hide raw source excerpts, including legacy RETRIEVED turns, from readers."""
    if message.get("answer_status") == "RETRIEVED":
        return {**message, "content": RETRIEVAL_ONLY_NOTICE,
                "citations": [{**citation, "excerpt": ""} for citation in citations]}
    return {**message, "citations": citations}
