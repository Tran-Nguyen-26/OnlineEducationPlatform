from io import BytesIO

from pypdf import PdfReader
import pytest

from oep_ai_tutor.evaluation.indexing import TimedEmbedding, make_pdf
from oep_ai_tutor.indexing.parsing import chunk_passages, parse_source


def test_50_page_fixture_parses_into_bounded_batches():
    payload = make_pdf()
    assert len(PdfReader(BytesIO(payload)).pages) == 50
    passages = parse_source("PDF", payload, file_name="n1.pdf",
                            mime_type="application/pdf")
    chunks = chunk_passages(passages)
    assert {chunk.page_number for chunk in chunks} == set(range(1, 51))
    assert len(chunks) == 50
    with pytest.raises(ValueError, match="exactly 50"):
        make_pdf(49)


def test_embedding_timer_records_real_batch_boundaries():
    class Provider:
        model = "fake"
        dimension = 2

        def embed_passages(self, passages):
            return [[1.0, 0.0] for _ in passages]

    timed = TimedEmbedding(Provider())
    assert len(timed.embed_passages(["x"] * 32)) == 32
    assert len(timed.embed_passages(["y"] * 18)) == 18
    assert timed.batch_sizes == [32, 18]
    assert len(timed.batch_seconds) == 2
