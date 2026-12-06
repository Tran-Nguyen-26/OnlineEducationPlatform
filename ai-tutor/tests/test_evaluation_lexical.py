from uuid import uuid4

import pytest

from oep_ai_tutor.evaluation.lexical import rank


def test_bm25_ranks_matching_chunk_and_keeps_course_ids():
    first, second = uuid4(), uuid4()
    content = uuid4()
    chunks = [
        {"chunk_id": first, "content_id": content, "page_number": 2,
         "chunk_text": "Tài liệu giải thích cách chia đoạn văn bản."},
        {"chunk_id": second, "content_id": content, "page_number": 3,
         "chunk_text": "Bảng mô tả quyền sử dụng đất."},
    ]
    result = rank("Cách chia đoạn văn bản?", chunks)
    assert result[0]["chunk_id"] == str(first)
    assert result[0]["content_id"] == str(content)
    assert result[0]["page_number"] == 2
    assert rank("", chunks) == []
    with pytest.raises(ValueError):
        rank("query", chunks, limit=21)
