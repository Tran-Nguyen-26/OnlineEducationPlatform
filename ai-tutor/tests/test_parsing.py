from __future__ import annotations

from io import BytesIO
import zipfile
from zipfile import ZipFile

import pytest
from pypdf import PdfWriter
from pypdf.generic import DecodedStreamObject, DictionaryObject, NameObject

from oep_ai_tutor.indexing.parsing import Chunk, Passage, UnsupportedSource, chunk_passages, parse_source


def pdf_bytes(text: str | None) -> bytes:
    writer = PdfWriter()
    page = writer.add_blank_page(width=612, height=792)
    if text is not None:
        font = DictionaryObject({
            NameObject("/Type"): NameObject("/Font"),
            NameObject("/Subtype"): NameObject("/Type1"),
            NameObject("/BaseFont"): NameObject("/Helvetica"),
        })
        font_ref = writer._add_object(font)
        page[NameObject("/Resources")] = DictionaryObject({
            NameObject("/Font"): DictionaryObject({NameObject("/F1"): font_ref}),
        })
        stream = DecodedStreamObject()
        stream.set_data(f"BT /F1 12 Tf 72 720 Td ({text}) Tj ET".encode("ascii"))
        page[NameObject("/Contents")] = writer._add_object(stream)
    output = BytesIO()
    writer.write(output)
    return output.getvalue()


def docx_bytes(xml: str) -> bytes:
    output = BytesIO()
    with ZipFile(output, "w") as archive:
        archive.writestr("word/document.xml", xml)
    return output.getvalue()


def test_docx_paragraphs_and_vtt_cues_preserve_citation_locations() -> None:
    ns = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    document = (f'<w:document xmlns:w="{ns}"><w:body>'
                '<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Unit One</w:t></w:r></w:p>'
                '<w:p><w:r><w:t>First fact</w:t></w:r></w:p>'
                '<w:tbl><w:tr><w:tc><w:p><w:r><w:t>Table fact</w:t></w:r></w:p></w:tc></w:tr></w:tbl>'
                '</w:body></w:document>')
    docx = parse_source("FILE", docx_bytes(document), file_name="lesson.docx",
                        mime_type="application/vnd.openxmlformats-officedocument.wordprocessingml.document")
    assert [(p.heading, p.text) for p in docx] == [
        ("Unit One", "Unit One"), ("Unit One", "First fact"),
        ("Unit One", "Table fact")]

    vtt = parse_source("FILE", b"WEBVTT\n\n00:01:30.000 --> 00:01:32.000\n<v Speaker>Hello</v> learners\n\n00:02:00.000 --> 00:02:03.000\nNext fact\n",
                       file_name="lesson.vtt", mime_type="text/vtt")
    assert [(p.heading, p.text) for p in vtt] == [
        ("00:01:30.000", "Hello learners"), ("00:02:00.000", "Next fact")]
    header_vtt = parse_source(
        "FILE", b"WEBVTT - captions\nKind: captions\n\ncue-1\n00:00:01.000 --> 00:00:02.000\nA &amp; B\n",
        file_name="lesson.vtt", mime_type="text/plain; charset=utf-8")
    assert [(p.heading, p.text) for p in header_vtt] == [("00:00:01.000", "A & B")]


def test_invalid_docx_and_vtt_fail_closed() -> None:
    for payload, code in [(b"bad zip", "INVALID_DOCX"),
                          (docx_bytes("<bad"), "INVALID_DOCX")]:
        with pytest.raises(UnsupportedSource) as error:
            parse_source("FILE", payload, file_name="lesson.docx",
                         mime_type="application/vnd.openxmlformats-officedocument.wordprocessingml.document")
        assert error.value.code == code
    for payload in [b"not webvtt", b"WEBVTT\n\n00:01:04.000 --> 00:01:02.000\nwrong\n"]:
        with pytest.raises(UnsupportedSource, match="INVALID_VTT"):
            parse_source("FILE", payload, file_name="lesson.vtt", mime_type="text/vtt")


def test_inline_text_and_markdown_keep_paragraph_and_heading_provenance() -> None:
    text = parse_source("TEXT", "  Xin chào\n  học viên.\n\nBài hai.  ")
    assert [passage.text for passage in text] == ["Xin chào học viên.", "Bài hai."]

    markdown = parse_source(
        "FILE",
        b"# Chapter\nIntro\n## Subsection\nDetail\n```\n# code heading\n```\n",
        file_name="lesson.MD", mime_type="text/markdown; charset=utf-8",
    )
    assert [part.heading for part in markdown] == ["Chapter", "Chapter > Subsection"]
    assert "# code heading" in markdown[1].text
    assert markdown[1].text.startswith("## Subsection")


def test_json_flattens_scalar_leaves_with_stable_escaped_paths() -> None:
    passages = parse_source(
        "FILE", '{"unit/a":{"title":"Học AI","flags":[true,null,3]},"x~y":0}'.encode(),
        file_name="lesson.json", mime_type="application/json",
    )
    assert [(part.json_path, part.text) for part in passages] == [
        ("$/unit~1a/title", '$/unit~1a/title: "Học AI"'),
        ("$/unit~1a/flags/0", "$/unit~1a/flags/0: true"),
        ("$/unit~1a/flags/1", "$/unit~1a/flags/1: null"),
        ("$/unit~1a/flags/2", "$/unit~1a/flags/2: 3"),
        ("$/x~0y", "$/x~0y: 0"),
    ]


def test_text_pdf_preserves_page_and_empty_pdf_requires_ocr() -> None:
    extracted = parse_source(
        "PDF", pdf_bytes("Inheritance reuses parent methods"),
        file_name="lesson.pdf", mime_type="application/pdf",
    )
    assert len(extracted) == 1
    assert extracted[0].page_number == 1
    assert "Inheritance reuses parent methods" in extracted[0].text

    with pytest.raises(UnsupportedSource, match="OCR_REQUIRED"):
        parse_source("PDF", pdf_bytes(None), file_name="scan.pdf", mime_type="application/pdf")

    encrypted = PdfWriter()
    encrypted.add_blank_page(width=612, height=792)
    encrypted.encrypt("secret")
    output = BytesIO()
    encrypted.write(output)
    with pytest.raises(UnsupportedSource, match="ENCRYPTED_PDF"):
        parse_source("PDF", output.getvalue(), file_name="locked.pdf", mime_type="application/pdf")


@pytest.mark.parametrize("content_type,payload,file_name,mime_type,code", [
    ("TEXT", "  ", None, None, "EMPTY_TEXT"),
    ("FILE", b"{}", "empty.json", "application/json", "EMPTY_JSON"),
    ("FILE", b"{bad}", "broken.json", "application/json", "INVALID_JSON"),
    ("FILE", b"\xff", "broken.md", "text/markdown", "INVALID_UTF8"),
    ("FILE", b"hello", "lesson.md", "application/json", "UNSUPPORTED_FORMAT"),
    ("FILE", b"hello", "payload.exe", "application/octet-stream", "UNSUPPORTED_FORMAT"),
    ("FILE", ("# " + "x" * 256 + "\nbody").encode(), "long.md", "text/markdown", "HEADING_TOO_LONG"),
    ("FILE", ('{"' + "x" * 501 + '":1}').encode(), "long.json", "application/json", "JSON_PATH_TOO_LONG"),
    ("PDF", b"not a PDF", "lesson.pdf", "application/pdf", "INVALID_PDF"),
])
def test_unsupported_or_bad_source_cannot_be_parsed(
    content_type: str, payload: str | bytes, file_name: str | None,
    mime_type: str | None, code: str,
) -> None:
    with pytest.raises(UnsupportedSource) as error:
        parse_source(content_type, payload, file_name=file_name, mime_type=mime_type)
    assert error.value.code == code


def test_chunk_windows_are_deterministic_and_never_mix_citation_locations() -> None:
    passages = [
        Passage("Alpha " * 30, page_number=1),
        Passage("Beta " * 30, page_number=2),
    ]
    chunks = chunk_passages(passages, max_chars=60, overlap_chars=10)
    assert chunks == chunk_passages(passages, max_chars=60, overlap_chars=10)
    assert [chunk.index for chunk in chunks] == list(range(len(chunks)))
    assert all(len(chunk.text) <= 60 for chunk in chunks)
    assert all("Beta" not in chunk.text for chunk in chunks if chunk.page_number == 1)
    assert all("Alpha" not in chunk.text for chunk in chunks if chunk.page_number == 2)
    assert len(chunks) > 2


def _make_docx(document_xml: bytes, extra_entries: dict[str, bytes] | None = None) -> bytes:
    buf = BytesIO()
    with zipfile.ZipFile(buf, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("word/document.xml", document_xml)
        for name, data in (extra_entries or {}).items():
            zf.writestr(name, data)
    return buf.getvalue()


def test_docx_extracts_headings_paragraphs_and_tables_with_guards() -> None:
    doc_xml = (
        b'<?xml version="1.0" encoding="UTF-8"?>'
        b'<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">'
        b'<w:body>'
        b'<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr>'
        b'<w:r><w:t>Chuong 1</w:t></w:r></w:p>'
        b'<w:p><w:r><w:t>Kien thuc nen tang ve Python.</w:t></w:r></w:p>'
        b'<w:tbl><w:tr>'
        b'<w:tc><w:p><w:r><w:t>Bien</w:t></w:r></w:p></w:tc>'
        b'<w:tc><w:p><w:r><w:t>Luu tru gia tri</w:t></w:r></w:p></w:tc>'
        b'</w:tr></w:tbl>'
        b'</w:body></w:document>'
    )
    docx_bytes = _make_docx(doc_xml)
    docx_mime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    passages = parse_source("DOCUMENT", docx_bytes, file_name="lesson.docx", mime_type=docx_mime)
    assert len(passages) >= 3
    assert all(p.heading == "Chuong 1" for p in passages)
    joined_text = " ".join(p.text for p in passages)
    assert "Kien thuc nen tang ve Python." in joined_text
    assert "Bien" in joined_text and "Luu tru gia tri" in joined_text

    via_file = parse_source("FILE", docx_bytes, file_name="lesson.docx", mime_type=docx_mime)
    assert via_file == passages
    via_octet = parse_source("DOCUMENT", docx_bytes, file_name="lesson.docx", mime_type="application/octet-stream")
    assert via_octet == passages

    xxe_xml = (
        b'<?xml version="1.0"?>'
        b'<!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>'
        b'<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">'
        b'<w:body><w:p><w:r><w:t>&xxe;</w:t></w:r></w:p></w:body></w:document>'
    )
    with pytest.raises(UnsupportedSource, match="INVALID_DOCX"):
        parse_source("DOCUMENT", _make_docx(xxe_xml), file_name="xxe.docx", mime_type=docx_mime)

    bomb_bytes = _make_docx(doc_xml, extra_entries={"word/blob.bin": b"A" * (20 * 1024 * 1024 + 1024)})
    with pytest.raises(UnsupportedSource, match="DOCX_TOO_LARGE"):
        parse_source("DOCUMENT", bomb_bytes, file_name="bomb.docx", mime_type=docx_mime)


def test_vtt_and_srt_parse_timestamps_and_preserve_chunk_provenance() -> None:
    vtt = (
        "WEBVTT\n\n"
        "NOTE comment block\n\n"
        "00:00:05.200 --> 00:00:12.800\n"
        "<v Giảng viên>Hàm <b>đệ quy</b> tự gọi lại chính nó.\n\n"
        "00:15.000 --> 00:25.500\n"
        "Cần có điều kiện dừng.\n\n"
        "02:05.000 --> 02:20.000\n"
        "Ví dụ tính giai thừa.\n"
    ).encode("utf-8")
    vtt_passages = parse_source("VIDEO", vtt, file_name="lecture.vtt", mime_type="text/vtt")
    assert len(vtt_passages) == 3
    assert (vtt_passages[0].start_seconds, vtt_passages[0].end_seconds) == (5, 12)
    assert vtt_passages[0].heading == "00:00:05.200"
    assert "Hàm đệ quy tự gọi lại chính nó." in vtt_passages[0].text
    assert "<v" not in vtt_passages[0].text and "<b>" not in vtt_passages[0].text
    assert (vtt_passages[1].start_seconds, vtt_passages[1].end_seconds) == (15, 25)
    assert (vtt_passages[2].start_seconds, vtt_passages[2].end_seconds) == (125, 140)
    assert vtt_passages[2].heading == "02:05.000"

    vtt_chunks = chunk_passages(vtt_passages)
    assert [(c.start_seconds, c.end_seconds, c.heading) for c in vtt_chunks] == [
        (5, 12, "00:00:05.200"),
        (15, 25, "00:15.000"),
        (125, 140, "02:05.000"),
    ]

    srt = (
        "1\n"
        "00:01:00,000 --> 00:01:10,500\n"
        "<i>Vòng lặp for</i> duyệt qua từng phần tử.\n\n"
        "2\n"
        "00:03:00,000 --> 00:03:15,000\n"
        "Lệnh break dùng để thoát sớm.\n"
    ).encode("utf-8")
    srt_passages = parse_source("FILE", srt, file_name="lecture.srt", mime_type="application/x-subrip")
    assert len(srt_passages) == 2
    assert (srt_passages[0].start_seconds, srt_passages[0].end_seconds) == (60, 70)
    assert srt_passages[0].heading == "01:00\u201301:10"
    assert srt_passages[1].start_seconds == 180
    assert srt_passages[1].end_seconds == 195
