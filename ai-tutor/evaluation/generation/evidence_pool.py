"""Build a private text-only evidence pool from original, verified documents.

Pool records are candidates for source-based authoring, not gold evidence.
No model, production retrieval, OCR, or network is used here.
"""
from __future__ import annotations

from collections import Counter
import json
import re
from typing import Iterator

from evaluation.scripts.inspect_evidence import iter_locators
from evaluation.scripts.validate_dataset import canonical
from .quota_planner import require, sha256

POOL_VERSION = '0.1.0'
MAX_CHARS = 1800
# Obvious non-text markers are excluded; semantic dependence on an image still
# needs source review. Do not normalize math, indentation or other content.
NON_TEXT = re.compile(r'[\ufffc\ufffd]')
IMAGE_MARKUP = re.compile(r'!\[[^\]]*\]\s*(?:\(|\[)|<\s*img\b', re.I)
IMAGE_REFERENCE = re.compile(r'\b(?:figure|image|diagram|graph|illustration|picture)\s+(?:\d+|above|below|shown)\b|\b(?:see|shown in|as shown in)\s+(?:the\s+)?(?:figure|image|diagram|graph|picture)\b', re.I)


def _chunks(text: str, limit: int) -> Iterator[str]:
    """Contiguous substrings; prefer paragraph/newline/space boundaries."""
    start = 0
    while start < len(text):
        end = min(start + limit, len(text))
        if end < len(text):
            for separator in ('\n\n', '\n', ' '):
                pos = text.rfind(separator, start + limit // 2, end)
                if pos >= 0:
                    end = pos + len(separator)
                    break
        yield text[start:end]
        start = end


def _line_locators(doc, limit):
    """Group adjacent source lines; do not invent new lines or line numbers."""
    lines = doc.content()
    start = 1
    size = 0
    for index, line in enumerate(lines, 1):
        if size and size + len(line) + 1 > limit:
            yield {'start_line': start, 'end_line': index - 1}
            start, size = index, 0
        # Separate visibly non-text lines from surrounding readable prose.
        if IMAGE_MARKUP.search(line) or NON_TEXT.search(line):
            if start < index:
                yield {'start_line': start, 'end_line': index - 1}
            yield {'start_line': index, 'end_line': index}
            start, size = index + 1, 0
            continue
        size += len(line) + 1
        if not line.strip() and size >= limit // 2:
            yield {'start_line': start, 'end_line': index}
            start, size = index + 1, 0
    if start <= len(lines):
        yield {'start_line': start, 'end_line': len(lines)}


def _text_units(text, limit):
    # Split at unreadable lines rather than treating an entire formula-heavy
    # page as unusable. Each result remains a contiguous substring of span().
    buffer = []
    for line in text.splitlines(keepends=True):
        if NON_TEXT.search(line) or IMAGE_MARKUP.search(line):
            if buffer:
                yield from _chunks(''.join(buffer), limit)
                buffer = []
            yield line
        else:
            buffer.append(line)
    if buffer:
        yield from _chunks(''.join(buffer), limit)


def pool_id(version, document_id, locator, source_hash, excerpt_hash):
    identity = {'corpus_version': version, 'document_id': document_id, 'locator': locator,
                'source_sha256': source_hash, 'excerpt_sha256': excerpt_hash}
    payload = json.dumps(identity, ensure_ascii=False, sort_keys=True, separators=(',', ':')).encode('utf-8')
    return 'EP-' + sha256(payload)


def build_pool(documents, corpus_version, *, max_chars=MAX_CHARS):
    """Return records, skipped span metadata and a deterministic coverage report."""
    require(type(max_chars) is int and 200 <= max_chars <= 4000, 'max_chars must be 200..4000')
    records, skipped, seen = [], [], set()
    for doc_id, doc in sorted(documents.items()):
        m = doc.metadata
        require(not doc.fixture and not doc_id.startswith('FIX-'), f'{doc_id}: fixture source cannot enter ordinary evidence pool')
        require(m.get('review_status') == 'approved', f'{doc_id}: document not approved')
        require(sha256(doc.data) == m['sha256'].lower(), f'{doc_id}: source SHA-256 mismatch')
        fmt = m['format']
        locators = _line_locators(doc, max_chars) if fmt in {'md', 'txt'} else iter_locators(doc)
        def skip(locator, reason, index=None):
            skipped.append({'document_id': doc_id, 'locator': locator, 'reason': reason, 'segment_index': index})
        for locator in locators:
            try:
                original = doc.span(locator)
            except ValueError as exc:
                if fmt == 'docx' and 'Nested/merged target cells' in str(exc):
                    skip(locator, 'unsupported_nested_or_merged_cell')
                    continue
                raise  # unexpected extraction errors must fail preparation
            if not original.strip():
                skip(locator, 'empty_text')
                continue
            # For PDF/DOCX, physical locator covers multiple optional substrings.
            for index, excerpt in enumerate(_text_units(original, max_chars), 1):
                if not excerpt.strip():
                    skip(locator, 'empty_text', index)
                    continue
                if NON_TEXT.search(excerpt):
                    skip(locator, 'non_text_or_replacement_character', index)
                    continue
                if IMAGE_MARKUP.search(excerpt) or IMAGE_REFERENCE.search(excerpt):
                    skip(locator, 'possible_image_dependent_text', index)
                    continue
                if not any(c.isalnum() for c in excerpt):
                    skip(locator, 'no_alphanumeric_text', index)
                    continue
                require(len(excerpt) <= max_chars, f'{doc_id}: excerpt exceeds size limit')
                require(excerpt in original and canonical(excerpt) in canonical(original), f'{doc_id}: exact evidence mismatch')
                h = sha256(excerpt.encode('utf-8'))
                pid = pool_id(corpus_version, doc_id, locator, m['sha256'].lower(), h)
                if pid in seen:
                    skip(locator, 'duplicate_exact_span', index)
                    continue
                seen.add(pid)
                records.append({'pool_id': pid, 'pool_version': POOL_VERSION,
                                'corpus_version': corpus_version, 'document_id': doc_id,
                                'course_id': m['course_id'], 'source_format': fmt,
                                'source_language': m['language'], 'source_sha256': m['sha256'].lower(),
                                'locator': locator, 'excerpt': excerpt, 'excerpt_sha256': h,
                                'requires_human_review': True, 'external_processing_cleared': False})
    counts = Counter(r['document_id'] for r in records)
    require(set(counts) == set(documents), f'No usable text in documents: {sorted(set(documents) - set(counts))}')
    return records, skipped, {'records': len(records), 'documents_covered': len(counts),
                              'by_document': dict(sorted(counts.items())),
                              'by_format': dict(sorted(Counter(r['source_format'] for r in records).items())),
                              'by_course': dict(sorted(Counter(r['course_id'] for r in records).items())),
                              'skipped_segments': len(skipped),
                              'skip_reasons': dict(sorted(Counter(r['reason'] for r in skipped).items())),
                              'max_chars': max_chars}


def select_permitted(records, *, course_id, readable_document_ids, access_decision):
    """Offline scope filter, not an authorization or external clearance check."""
    require(access_decision in {'allow', 'deny'}, 'Invalid access decision')
    if access_decision == 'deny':
        return []
    allowed = set(readable_document_ids)
    return [r for r in records if r['course_id'] == course_id and r['document_id'] in allowed]
