"""Offline synthetic fixtures for corpus inspection and review (not gold cases)."""
from copy import deepcopy
import hashlib
import json
from pathlib import Path
import contextlib
import io
from types import SimpleNamespace
import sys
from zipfile import ZipFile

import pytest
from pypdf import PdfWriter
from pypdf.generic import DecodedStreamObject, DictionaryObject, NameObject

SCRIPTS = Path(__file__).resolve().parents[2] / 'evaluation/scripts'


sys.path.insert(0, str(SCRIPTS))
try:
    import collect_corpus
    import inspect_evidence
    import review_corpus
finally:
    sys.path.pop(0)

def run(script, manifest, *args):
    module = inspect_evidence if script == 'inspect_evidence.py' else review_corpus
    stdout, stderr = io.StringIO(), io.StringIO()
    with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
        try:
            code = module.main(['--manifest', str(manifest), *args])
        except SystemExit as exc:
            code = exc.code
    return SimpleNamespace(returncode=code, stdout=stdout.getvalue(), stderr=stderr.getvalue())


def dump(path, obj):
    path.write_text(json.dumps(obj, ensure_ascii=False), encoding='utf-8')


@pytest.fixture
def corpus(tmp_path):
    (tmp_path / 'a.md').write_bytes(b'# Search\r\n\r\nSorted data.\r\n')
    (tmp_path / 'b.txt').write_bytes('First\nXác suất\n'.encode())
    writer = PdfWriter()
    page = writer.add_blank_page(width=300, height=300)
    font = DictionaryObject({NameObject('/Type'): NameObject('/Font'), NameObject('/Subtype'): NameObject('/Type1'), NameObject('/BaseFont'): NameObject('/Helvetica')})
    page[NameObject('/Resources')] = DictionaryObject({NameObject('/Font'): DictionaryObject({NameObject('/F1'): writer._add_object(font)})})
    stream = DecodedStreamObject(); stream.set_data(b'BT /F1 12 Tf 20 200 Td (PDF evidence.) Tj ET')
    page[NameObject('/Contents')] = writer._add_object(stream)
    writer.write(tmp_path / 'c.pdf')
    with ZipFile(tmp_path / 'd.docx', 'w') as z:
        z.writestr('word/document.xml', '''<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>Heading</w:t></w:r></w:p><w:p/><w:tbl><w:tr><w:tc><w:p><w:r><w:t>Cell evidence.</w:t></w:r></w:p></w:tc></w:tr></w:tbl><w:p><w:r><w:t>Last paragraph.</w:t></w:r></w:p></w:body></w:document>''')
    rows = []
    for i, name in enumerate(('a.md', 'b.txt', 'c.pdf', 'd.docx'), 1):
        data = (tmp_path / name).read_bytes()
        rows.append({'document_id': f'D{i}', 'course_id': 'mathematics', 'relative_path': name,
                     'format': name.split('.')[-1], 'language': 'en', 'sha256': hashlib.sha256(data).hexdigest(),
                     'size_bytes': len(data), 'review_status': 'pending', 'title': f'Synthetic {i}',
                     'source_url': 'https://example.invalid/source', 'download_url': 'https://example.invalid/file',
                     'author': 'Synthetic author', 'license': 'Synthetic license', 'license_url': 'https://example.invalid/license'})
    manifest = tmp_path / 'manifest.json'
    dump(manifest, {'corpus_version': '0.1.0', 'status': 'draft_pending_review', 'documents': rows,
                    'expected_documents': 4, 'document_count': 4, 'errors': {},
                    'format_counts': {'md': 1, 'txt': 1, 'pdf': 1, 'docx': 1}})
    return manifest


def inspect(corpus, *args):
    return run('inspect_evidence.py', corpus, *args)


def review(corpus, *args):
    return run('review_corpus.py', corpus, '--review', str(corpus.parent / 'review.json'), *args)


def test_list(corpus):
    result = inspect(corpus, '--list')
    assert result.returncode == 0 and '4 documents' in result.stdout and 'D4' in result.stdout


@pytest.mark.parametrize('doc,args,expected', [
    ('D1', ['--start-line', '2', '--end-line', '3'], '\nSorted data.'),
    ('D2', ['--start-line', '2'], 'Xác suất'),
    ('D3', ['--page', '1'], 'PDF evidence.'),
    ('D4', ['--paragraph', '3'], 'Last paragraph.'),
    ('D4', ['--table', '1', '--row', '1', '--cell', '1'], 'Cell evidence.'),
])
def test_excerpt(corpus, doc, args, expected):
    result = inspect(corpus, '--document-id', doc, *args, '--json')
    assert result.returncode == 0, result.stderr
    record = json.loads(result.stdout)
    assert record['document_id'] == doc and expected in record['excerpt']


def test_docx_summary(corpus):
    result = inspect(corpus, '--document-id', 'D4', '--summary')
    data = json.loads(result.stdout)
    assert data['paragraphs'] == 3 and data['tables'] == [{'table_index': 1, 'cells_per_row': [1]}]


def test_search(corpus):
    result = inspect(corpus, '--document-id', 'D1', '--search', 'SORTED')
    assert result.returncode == 0 and '"start_line": 3' in result.stdout


@pytest.mark.parametrize('doc,args', [
    ('D1', ['--start-line', '3', '--end-line', '2']),
    ('D1', ['--start-line', '1', '--end-line', '0']),
    ('D1', ['--start-line', '4']),
    ('D1', ['--page', '1']),
    ('D3', ['--page', '2']),
    ('D4', ['--paragraph', '2']),
    ('D4', ['--table', '1']),
    ('UNKNOWN', ['--summary']),
])
def test_invalid_span(corpus, doc, args):
    assert inspect(corpus, '--document-id', doc, *args).returncode != 0


def test_corrupt_corpus(corpus):
    (corpus.parent / 'a.md').write_text('Changed', encoding='utf-8')
    result = inspect(corpus, '--list')
    assert result.returncode == 1 and 'SHA-256 mismatch' in result.stderr


def approve(corpus):
    assert review(corpus, 'prepare').returncode == 0
    path = corpus.parent / 'review.json'
    data = json.loads(path.read_text(encoding='utf-8'))
    for row in data['documents']:
        row.update(review_status='approved', reviewer_id='synthetic-reviewer', content_verified=True,
                   license_verified=True, evaluation_use_permitted=True, redistribution_status='unverified',
                   content_notes='Synthetic content check', license_notes='Synthetic internal evaluation only',
                   attribution_notes='Synthetic attribution')
    dump(path, data)
    return path, data


def test_prepare_pending_and_no_overwrite(corpus):
    assert review(corpus, 'prepare').returncode == 0
    path = corpus.parent / 'review.json'
    original = path.read_bytes()
    assert all(r['review_status'] == 'pending' for r in json.loads(original)['documents'])
    assert review(corpus, 'prepare').returncode != 0
    assert path.read_bytes() == original


def test_pending_cannot_freeze(corpus):
    assert review(corpus, 'prepare').returncode == 0
    old = corpus.read_bytes()
    assert review(corpus, 'freeze', '--version', '1.0.0').returncode != 0
    assert corpus.read_bytes() == old


@pytest.mark.parametrize('change', ['missing', 'hash', 'license', 'reviewer', 'duplicate', 'source', 'manifest'])
def test_invalid_review(corpus, change):
    path, data = approve(corpus)
    if change == 'missing': data['documents'].pop()
    elif change == 'hash': data['documents'][0]['sha256'] = '0' * 64
    elif change == 'license': data['documents'][0]['evaluation_use_permitted'] = False
    elif change == 'reviewer': data['documents'][0]['reviewer_id'] = ' '
    elif change == 'duplicate': data['documents'].append(deepcopy(data['documents'][0]))
    elif change == 'source': data['documents'][0]['source_url'] = 'https://example.invalid/changed'
    else: corpus.write_bytes(corpus.read_bytes() + b'\n')
    dump(path, data)
    old = corpus.read_bytes()
    assert review(corpus, 'freeze', '--version', '1.0.0').returncode != 0
    assert corpus.read_bytes() == old


def test_freeze(corpus):
    path, _ = approve(corpus)
    before = json.loads(corpus.read_text(encoding='utf-8'))
    result = review(corpus, 'freeze', '--version', '1.0.0')
    assert result.returncode == 0, result.stderr
    after = json.loads(corpus.read_text(encoding='utf-8'))
    assert after['status'] == 'frozen' and after['corpus_version'] == '1.0.0'
    assert all(r['review_status'] == 'approved' for r in after['documents'])
    assert [r['sha256'] for r in after['documents']] == [r['sha256'] for r in before['documents']]
    assert after['review_sha256'] == hashlib.sha256(path.read_bytes()).hexdigest()
    assert inspect(corpus, '--list').returncode == 0
    assert review(corpus, 'freeze', '--version', '1.0.1').returncode != 0


def test_collector_refuses_frozen_snapshot(corpus):
    path, _ = approve(corpus)
    assert review(corpus, 'freeze', '--version', '1.0.0').returncode == 0
    before_manifest = corpus.read_bytes()
    before_review = path.read_bytes()
    with pytest.raises(ValueError, match='Corpus is frozen'):
        collect_corpus.collect(corpus.parent)
    assert corpus.read_bytes() == before_manifest
    assert path.read_bytes() == before_review
