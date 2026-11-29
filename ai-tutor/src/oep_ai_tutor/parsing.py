"""Deterministic extraction of supported course material with citation provenance."""

from __future__ import annotations

from dataclasses import dataclass
from io import BytesIO
import json
from pathlib import PurePath
import re
import xml.etree.ElementTree as ET
import xml.parsers.expat as expat
import zipfile

from pypdf import PdfReader


_MAX_DOCX_UNCOMPRESSED_BYTES = 20 * 1024 * 1024
_MAX_DOCX_ENTRIES = 2000
_DOCX_READ_CHUNK_BYTES = 65536
_DOCX_MIMES = frozenset({
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/octet-stream",
})
_VTT_MIMES = frozenset({"text/vtt", "text/plain"})
_SRT_MIMES = frozenset({"application/x-subrip", "text/srt", "text/plain"})
_MD_MIMES = frozenset({"text/markdown", "text/x-markdown", "text/plain"})
_TS_RE = re.compile(
    r"^(?:(\d{1,3}):)?([0-5]?\d):([0-5]\d)(?:[.,](\d{1,3}))?$"
)
_CUE_TAG_RE = re.compile(r"<[^>]+>")


@dataclass(frozen=True)
class Passage:
    text: str
    page_number: int | None = None
    heading: str | None = None
    json_path: str | None = None
    start_seconds: int | None = None
    end_seconds: int | None = None


@dataclass(frozen=True)
class Chunk:
    index: int
    text: str
    page_number: int | None = None
    heading: str | None = None
    json_path: str | None = None
    start_seconds: int | None = None
    end_seconds: int | None = None


class UnsupportedSource(ValueError):
    def __init__(self, code: str):
        super().__init__(code)
        self.code = code


def parse_source(content_type: str, payload: str | bytes, *,
                 file_name: str | None = None, mime_type: str | None = None) -> list[Passage]:
    """Parse M2 TEXT/PDF/DOCUMENT/VIDEO/FILE metadata; ownership is checked upstream."""
    if content_type == "TEXT":
        if not isinstance(payload, str):
            raise UnsupportedSource("INVALID_TEXT")
        passages = [Passage(normalize_text(part)) for part in re.split(r"\n\s*\n", payload)]
        passages = [part for part in passages if part.text]
        if not passages:
            raise UnsupportedSource("EMPTY_TEXT")
        return passages

    if not isinstance(payload, bytes) or not file_name or not mime_type:
        raise UnsupportedSource("INVALID_FILE_METADATA")
    suffix = PurePath(file_name).suffix.lower()
    mime = mime_type.split(";", 1)[0].strip().lower()
    if content_type == "PDF":
        if suffix != ".pdf" or mime != "application/pdf":
            raise UnsupportedSource("UNSUPPORTED_FORMAT")
        return parse_pdf(payload)
    if content_type == "DOCUMENT":
        if suffix == ".docx" and mime in _DOCX_MIMES:
            return parse_docx(payload)
        raise UnsupportedSource("UNSUPPORTED_FORMAT")
    if content_type == "VIDEO":
        if suffix == ".vtt" and mime in _VTT_MIMES:
            return parse_vtt(decode_utf8(payload))
        if suffix == ".srt" and mime in _SRT_MIMES:
            return parse_srt(decode_utf8(payload))
        raise UnsupportedSource("UNSUPPORTED_FORMAT")
    if content_type == "FILE":
        if suffix == ".md" and mime in _MD_MIMES:
            return parse_markdown(decode_utf8(payload))
        if suffix == ".json" and mime == "application/json":
            return parse_json(decode_utf8(payload))
        if suffix == ".docx" and mime in _DOCX_MIMES:
            return parse_docx(payload)
        if suffix == ".vtt" and mime in _VTT_MIMES:
            return parse_vtt(decode_utf8(payload))
        if suffix == ".srt" and mime in _SRT_MIMES:
            return parse_srt(decode_utf8(payload))
    raise UnsupportedSource("UNSUPPORTED_FORMAT")


def normalize_text(value: str) -> str:
    return " ".join(value.split())


def decode_utf8(payload: bytes) -> str:
    try:
        return payload.decode("utf-8-sig")
    except UnicodeError as exc:
        raise UnsupportedSource("INVALID_UTF8") from exc


def parse_pdf(payload: bytes) -> list[Passage]:
    try:
        reader = PdfReader(BytesIO(payload), strict=True)
        if reader.is_encrypted:
            raise UnsupportedSource("ENCRYPTED_PDF")
        passages = [Passage(normalize_text(page.extract_text() or ""), page_number=index)
                    for index, page in enumerate(reader.pages, start=1)]
    except UnsupportedSource:
        raise
    except Exception as exc:
        raise UnsupportedSource("INVALID_PDF") from exc
    passages = [part for part in passages if part.text]
    if not passages:
        raise UnsupportedSource("OCR_REQUIRED")
    return passages


def _parse_xml_xxe_safe(xml_bytes: bytes) -> ET.Element:
    builder = ET.TreeBuilder()
    parser = expat.ParserCreate(namespace_separator="|")

    def _forbid_dtd(*_args: object) -> None:
        raise UnsupportedSource("INVALID_DOCX")

    parser.StartDoctypeDeclHandler = _forbid_dtd
    parser.EntityDeclHandler = _forbid_dtd
    parser.UnparsedEntityDeclHandler = _forbid_dtd
    parser.ExternalEntityRefHandler = lambda *_args: 0
    parser.StartElementHandler = builder.start
    parser.EndElementHandler = builder.end
    parser.CharacterDataHandler = builder.data
    try:
        parser.Parse(xml_bytes, True)
        return builder.close()
    except UnsupportedSource:
        raise
    except (expat.ExpatError, ET.ParseError, ValueError) as exc:
        raise UnsupportedSource("INVALID_DOCX") from exc


def _local_name(tag: str) -> str:
    return tag.rsplit("|", 1)[-1]


def _docx_paragraph_text_and_style(paragraph: ET.Element) -> tuple[str, str | None]:
    style: str | None = None
    parts: list[str] = []
    for child in paragraph.iter():
        name = _local_name(child.tag)
        if name == "pStyle":
            for attr_key, attr_val in child.attrib.items():
                if _local_name(attr_key) == "val":
                    style = attr_val
                    break
        elif name == "t" and child.text:
            parts.append(child.text)
        elif name == "tab":
            parts.append(" ")
        elif name in ("br", "cr"):
            parts.append("\n")
    return normalize_text("".join(parts)), style


def _docx_heading_level(style: str | None) -> int | None:
    if not style:
        return None
    normalized = style.strip().lower()
    if normalized == "title":
        return 1
    match = re.fullmatch(r"heading\s*([1-6])", normalized)
    if match:
        return int(match.group(1))
    return None


def _docx_table_text(table: ET.Element) -> str:
    rows: list[str] = []
    for elem in table:
        if _local_name(elem.tag) != "tr":
            continue
        cells: list[str] = []
        for cell in elem:
            if _local_name(cell.tag) != "tc":
                continue
            cell_paras = [
                _docx_paragraph_text_and_style(p)[0]
                for p in cell
                if _local_name(p.tag) == "p"
            ]
            cell_text = " ".join(text for text in cell_paras if text)
            if cell_text:
                cells.append(cell_text)
        if cells:
            rows.append(" | ".join(cells))
    return "\n".join(rows)


def parse_docx(payload: bytes) -> list[Passage]:
    """Extract paragraphs and tables from a .docx archive with zip-bomb and XXE guards."""
    try:
        with zipfile.ZipFile(BytesIO(payload)) as archive:
            infos = archive.infolist()
            if len(infos) > _MAX_DOCX_ENTRIES:
                raise UnsupportedSource("DOCX_TOO_LARGE")
            if sum(max(0, info.file_size) for info in infos) > _MAX_DOCX_UNCOMPRESSED_BYTES:
                raise UnsupportedSource("DOCX_TOO_LARGE")
            if "word/document.xml" not in archive.namelist():
                raise UnsupportedSource("INVALID_DOCX")
            # Enforce real uncompressed byte cap even if zip entry headers were forged.
            total_read = 0
            doc_chunks: list[bytes] = []
            for info in infos:
                if info.is_dir():
                    continue
                with archive.open(info, "r") as handle:
                    while True:
                        block = handle.read(_DOCX_READ_CHUNK_BYTES)
                        if not block:
                            break
                        total_read += len(block)
                        if total_read > _MAX_DOCX_UNCOMPRESSED_BYTES:
                            raise UnsupportedSource("DOCX_TOO_LARGE")
                        if info.filename == "word/document.xml":
                            doc_chunks.append(block)
            document_xml = b"".join(doc_chunks)
    except UnsupportedSource:
        raise
    except (zipfile.BadZipFile, zipfile.LargeZipFile, OSError, RuntimeError, ValueError) as exc:
        raise UnsupportedSource("INVALID_DOCX") from exc

    root = _parse_xml_xxe_safe(document_xml)
    body = next((child for child in root if _local_name(child.tag) == "body"), None)
    if body is None:
        raise UnsupportedSource("INVALID_DOCX")

    headings: list[str] = []
    buffer: list[str] = []
    passages: list[Passage] = []

    def flush() -> None:
        content = "\n".join(buffer).strip()
        if content:
            heading = " > ".join(headings) or None
            if heading is not None and len(heading) > 255:
                heading = heading[:255]
            passages.append(Passage(content, heading=heading))
        buffer.clear()

    def visit_block(node: ET.Element) -> None:
        tag = _local_name(node.tag)
        if tag == "p":
            text, style = _docx_paragraph_text_and_style(node)
            if not text:
                return
            level = _docx_heading_level(style)
            if level is not None:
                flush()
                headings[:] = headings[:level - 1]
                headings.append(text)
                buffer.append(text)
            else:
                buffer.append(text)
        elif tag == "tbl":
            table_text = _docx_table_text(node)
            if table_text:
                buffer.append(table_text)
        elif tag == "sdt":
            for child in node:
                if _local_name(child.tag) == "sdtContent":
                    for nested in child:
                        visit_block(nested)

    for child in body:
        visit_block(child)
    flush()
    if not passages:
        raise UnsupportedSource("EMPTY_DOCX")
    return passages


def _parse_timestamp_seconds(raw: str) -> int:
    match = _TS_RE.fullmatch(raw.strip())
    if match is None:
        raise ValueError(f"Invalid timestamp: {raw!r}")
    hours = int(match.group(1) or 0)
    minutes = int(match.group(2))
    seconds = int(match.group(3))
    return hours * 3600 + minutes * 60 + seconds


def _format_mmss(total_seconds: int) -> str:
    minutes, seconds = divmod(max(0, total_seconds), 60)
    return f"{minutes:02d}:{seconds:02d}"


def _group_cues(cues: list[tuple[int, int, str]], *,
                max_chars: int = 1200,
                max_window_seconds: int = 60) -> list[Passage]:
    passages: list[Passage] = []
    group_texts: list[str] = []
    group_start: int | None = None
    group_end: int | None = None
    current_len = 0

    def flush() -> None:
        nonlocal group_start, group_end, current_len
        if group_texts and group_start is not None and group_end is not None:
            heading = f"{_format_mmss(group_start)}\u2013{_format_mmss(group_end)}"
            passages.append(Passage(
                text=" ".join(group_texts),
                heading=heading[:255],
                start_seconds=group_start,
                end_seconds=group_end,
            ))
        group_texts.clear()
        group_start = None
        group_end = None
        current_len = 0

    for start, end, text in cues:
        clean = normalize_text(_CUE_TAG_RE.sub(" ", text))
        if not clean:
            continue
        norm_end = max(start, end)
        if group_start is not None and (
            current_len + len(clean) + 1 > max_chars
            or norm_end - group_start > max_window_seconds
        ):
            flush()
        if group_start is None:
            group_start = start
        group_end = max(group_end or norm_end, norm_end)
        group_texts.append(clean)
        current_len += len(clean) + (1 if len(group_texts) > 1 else 0)
    flush()
    return passages


def _parse_cue_times(timing_line: str) -> tuple[int, int] | None:
    if "-->" not in timing_line:
        return None
    left, right = timing_line.split("-->", 1)
    start_raw = left.strip().split()[0] if left.strip() else ""
    end_raw = right.strip().split()[0] if right.strip() else ""
    try:
        return _parse_timestamp_seconds(start_raw), _parse_timestamp_seconds(end_raw)
    except ValueError:
        return None


def parse_vtt(text: str) -> list[Passage]:
    lines = text.splitlines()
    if not lines or not lines[0].lstrip().startswith("WEBVTT"):
        raise UnsupportedSource("INVALID_VTT")
    cues: list[tuple[int, int, str]] = []
    idx = 1
    while idx < len(lines):
        line = lines[idx].strip()
        if not line:
            idx += 1
            continue
        if line.startswith(("NOTE", "STYLE", "REGION")):
            idx += 1
            while idx < len(lines) and lines[idx].strip():
                idx += 1
            continue
        times = _parse_cue_times(line)
        if times is None and idx + 1 < len(lines):
            next_times = _parse_cue_times(lines[idx + 1].strip())
            if next_times is not None:
                idx += 1
                times = next_times
        if times is None:
            idx += 1
            continue
        idx += 1
        cue_lines: list[str] = []
        while idx < len(lines) and lines[idx].strip():
            cue_lines.append(lines[idx])
            idx += 1
        cues.append((times[0], times[1], " ".join(cue_lines)))
    passages = _group_cues(cues)
    if not passages:
        raise UnsupportedSource("EMPTY_VTT")
    return passages


def parse_srt(text: str) -> list[Passage]:
    blocks = re.split(r"\r?\n\s*\r?\n", text.strip())
    cues: list[tuple[int, int, str]] = []
    for block in blocks:
        block_lines = [line.strip() for line in block.splitlines() if line.strip()]
        if not block_lines:
            continue
        timing_idx = 0
        times = _parse_cue_times(block_lines[0])
        if times is None and len(block_lines) >= 2 and block_lines[0].isdigit():
            timing_idx = 1
            times = _parse_cue_times(block_lines[1])
        if times is None:
            continue
        cue_text = " ".join(block_lines[timing_idx + 1:])
        cues.append((times[0], times[1], cue_text))
    passages = _group_cues(cues)
    if not passages:
        raise UnsupportedSource("EMPTY_SRT")
    return passages


def parse_markdown(text: str) -> list[Passage]:
    heading_pattern = re.compile(r"^(#{1,6})\s+(.+?)\s*#*\s*$")
    headings: list[str] = []
    lines: list[str] = []
    sections: list[Passage] = []
    in_fence = False

    def flush() -> None:
        content = "\n".join(lines).strip()
        if content:
            heading = " > ".join(headings) or None
            if heading is not None and len(heading) > 255:
                raise UnsupportedSource("HEADING_TOO_LONG")
            sections.append(Passage(content, heading=heading))
        lines.clear()

    for line in text.splitlines():
        stripped = line.lstrip()
        if stripped.startswith("```") or stripped.startswith("~~~"):
            in_fence = not in_fence
        match = None if in_fence else heading_pattern.match(line)
        if match:
            flush()
            level = len(match.group(1))
            headings[:] = headings[:level - 1]
            headings.append(match.group(2).strip())
            lines.append(line)
        else:
            lines.append(line)
    flush()
    if not sections:
        raise UnsupportedSource("EMPTY_MARKDOWN")
    return sections


def parse_json(text: str) -> list[Passage]:
    try:
        data = json.loads(text)
    except (json.JSONDecodeError, RecursionError) as exc:
        raise UnsupportedSource("INVALID_JSON") from exc
    passages: list[Passage] = []

    def walk(value: object, path: str, depth: int) -> None:
        if depth > 32:
            raise UnsupportedSource("JSON_TOO_DEEP")
        if isinstance(value, dict):
            for key, child in value.items():
                escaped = key.replace("~", "~0").replace("/", "~1")
                walk(child, path + "/" + escaped, depth + 1)
        elif isinstance(value, list):
            for index, child in enumerate(value):
                walk(child, path + "/" + str(index), depth + 1)
        else:
            if len(path) > 500:
                raise UnsupportedSource("JSON_PATH_TOO_LONG")
            rendered = json.dumps(value, ensure_ascii=False, separators=(",", ":"))
            passages.append(Passage(f"{path}: {rendered}", json_path=path))

    walk(data, "$", 0)
    if not passages:
        raise UnsupportedSource("EMPTY_JSON")
    return passages


def chunk_passages(passages: list[Passage], *, max_chars: int = 3000,
                   overlap_chars: int = 300) -> list[Chunk]:
    """Bound each passage without merging citation locations across pages or paths."""
    if max_chars < 2 or not 0 <= overlap_chars < max_chars // 2:
        raise ValueError("Invalid chunk window")
    # Coalesce tiny adjacent JSON scalar leaves sharing the same parent container (AI-07)
    grouped: list[Passage] = []
    group_parent: str | None = None
    for passage in passages:
        curr_parent = passage.json_path.rsplit("/", 1)[0] if passage.json_path else None
        if (grouped and curr_parent is not None and group_parent == curr_parent
                and len(grouped[-1].text) < 200 and len(passage.text) < 200
                and len(grouped[-1].text) + len(passage.text) + 1 <= min(1500, max_chars)):
            grouped[-1] = Passage(
                f"{grouped[-1].text}\n{passage.text}",
                json_path=curr_parent or "$",
            )
            continue
        grouped.append(passage)
        group_parent = curr_parent
    chunks: list[Chunk] = []
    for passage in grouped:
        text = passage.text.strip()
        if not text:
            continue
        start = 0
        while start < len(text):
            end = min(start + max_chars, len(text))
            if end < len(text):
                boundary = text.rfind(" ", start + max_chars // 2, end + 1)
                if boundary > start:
                    end = boundary
            piece = text[start:end].strip()
            if piece:
                chunks.append(Chunk(
                    len(chunks),
                    piece,
                    passage.page_number,
                    passage.heading,
                    passage.json_path,
                    passage.start_seconds,
                    passage.end_seconds,
                ))
            if end == len(text):
                break
            start = max(start + 1, end - overlap_chars)
    return chunks
