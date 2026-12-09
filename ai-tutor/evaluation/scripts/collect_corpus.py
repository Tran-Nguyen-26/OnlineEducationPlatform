from __future__ import annotations

import argparse
import hashlib
import io
import json
import time
from collections import Counter
from dataclasses import dataclass
from datetime import datetime, timezone
from html.parser import HTMLParser
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urljoin, urlsplit
from urllib.request import Request, urlopen
from zipfile import ZipFile, BadZipFile

MIT = 'https://ocw.mit.edu/courses/'
ML = MIT + '6-867-machine-learning-fall-2006/resources/'
DSA = MIT + '6-006-introduction-to-algorithms-spring-2020/resources/'
MS = 'https://github.com/microsoft/ML-For-Beginners/blob/main/'
CP = 'https://github.com/cp-algorithms/cp-algorithms/blob/main/'
OTS = 'https://www.opentextbookstore.com/'
GUT = 'https://www.gutenberg.org/'
MIT_TERMS = 'https://ocw.mit.edu/pages/privacy-and-terms-of-use/'
CC = 'https://creativecommons.org/licenses/by-sa/4.0/'
MAX_BYTES = 25 * 1024 * 1024
DEFAULT_OUT = Path(__file__).resolve().parents[1] / 'corpus'

@dataclass(frozen=True)
class Document:
    id: str
    course: str
    filename: str
    title: str
    source: str
    download: str
    author: str
    license: str
    license_url: str
    resource_page: bool = False


def mit_doc(id, course, filename, title, page, author):
    return Document(id, course, filename, title, page, page, author,
                    'CC BY-NC-SA 4.0', MIT_TERMS, True)


def github_doc(id, course, filename, title, base, path, author, license, license_url):
    source = base + path
    raw = source.replace('https://github.com/', 'https://raw.githubusercontent.com/', 1).replace('/blob/', '/', 1)
    return Document(id, course, filename, title, source, raw, author, license, license_url)


M = 'machine-learning'
D = 'data-structures-algorithms'
T = 'mathematics'
ML_AUTHOR = 'MIT OCW 6.867: Tommi Jaakkola, Rohit Singh, Ali Mohammad'
DSA_AUTHOR = 'MIT OCW 6.006: Erik Demaine, Jason Ku, Justin Solomon'
MS_AUTHOR = 'Microsoft ML for Beginners contributors'
CP_AUTHOR = 'CP-Algorithms contributors'
MS_LICENSE = 'https://github.com/microsoft/ML-For-Beginners/blob/main/LICENSE'
CP_LICENSE = 'https://github.com/cp-algorithms/cp-algorithms/blob/main/LICENSE'

DOCUMENTS = [
    github_doc('ML-001', M, '01-introduction-to-ml.md', 'Introduction to Machine Learning', MS, '1-Introduction/1-intro-to-ML/README.md', MS_AUTHOR, 'MIT', MS_LICENSE),
    mit_doc('ML-002', M, '02-svm-and-regularization.pdf', 'The Support Vector Machine and regularization', ML+'lec4/', ML_AUTHOR),
    mit_doc('ML-003', M, '03-linear-regression-and-active-learning.pdf', 'Linear regression, active learning', ML+'lec5/', ML_AUTHOR),
    mit_doc('ML-004', M, '04-kernel-optimization-and-model-selection.pdf', 'Kernel optimization & Model Selection', ML+'lec9/', ML_AUTHOR),
    github_doc('ML-005', M, '05-introduction-to-classification.md', 'Introduction to Classification', MS, '4-Classification/1-Introduction/README.md', MS_AUTHOR, 'MIT', MS_LICENSE),
    github_doc('ML-006', M, '06-k-means-clustering.md', 'K-Means Clustering', MS, '5-Clustering/2-K-Means/README.md', MS_AUTHOR, 'MIT', MS_LICENSE),
    mit_doc('DSA-001', D, '01-sorting.pdf', 'Sorting', DSA+'mit6_006s20_lec3/', DSA_AUTHOR),
    mit_doc('DSA-002', D, '02-hashing.pdf', 'Hashing', DSA+'mit6_006s20_lec4/', DSA_AUTHOR),
    mit_doc('DSA-003', D, '03-binary-trees.pdf', 'Binary Trees', DSA+'mit6_006s20_lec6/', DSA_AUTHOR),
    github_doc('DSA-004', D, '04-binary-search.md', 'Binary Search', CP, 'src/num_methods/binary_search.md', CP_AUTHOR, 'CC BY-SA 4.0', CP_LICENSE),
    github_doc('DSA-005', D, '05-breadth-first-search.md', 'Breadth-First Search', CP, 'src/graph/breadth-first-search.md', CP_AUTHOR, 'CC BY-SA 4.0', CP_LICENSE),
    github_doc('DSA-006', D, '06-dynamic-programming.md', 'Introduction to Dynamic Programming', CP, 'src/dynamic_programming/intro-to-dp.md', CP_AUTHOR, 'CC BY-SA 4.0', CP_LICENSE),
    mit_doc('MATH-001', T, '01-matrices.pdf', 'Multiplication and Inverse Matrices', MIT+'18-06sc-linear-algebra-fall-2011/resources/mit18_06scf11_ses1-3sum/', 'MIT OCW 18.06SC: Gilbert Strang'),
    mit_doc('MATH-002', T, '02-derivatives-and-limits.pdf', 'Slope and Derivative; Limits and Continuity', MIT+'18-01-single-variable-calculus-fall-2005/resources/lecture_2/', 'MIT OCW 18.01: Jason Starr'),
    Document('MATH-003', T, '03-functions.docx', 'Precalculus: Chapter 1 Functions', OTS+'precalc/', OTS+'precalc/current2.php?chapter=1&format=docx', 'David Lippman and Melonie Rasmussen', 'CC BY-SA 4.0', CC),
    Document('MATH-004', T, '04-probability.docx', 'Math in Society: Probability', OTS+'mathinsociety/', OTS+'mathinsociety/current2.php?chapter=Probability.docx', 'David Lippman', 'CC BY-SA 4.0', CC),
    Document('MATH-005', T, '05-essay-on-probabilities.txt', 'A Philosophical Essay on Probabilities', GUT+'ebooks/58881', GUT+'ebooks/58881.txt.utf-8', 'Pierre-Simon Laplace; F. W. Truscott and F. L. Emory (translators)', 'Public domain in US; check local law and Gutenberg terms', GUT+'policy/license.html'),
    Document('MATH-006', T, '06-logic-of-chance.txt', 'The Logic of Chance', GUT+'ebooks/57359', GUT+'ebooks/57359.txt.utf-8', 'John Venn', 'Public domain in US; check local law and Gutenberg terms', GUT+'policy/license.html'),
]


def fetch(url: str) -> tuple[bytes, str]:
    """Download with bounded size and retries on transient failures."""
    for attempt in range(3):
        try:
            req = Request(url, headers={'User-Agent': 'AI-Tutor-Academic-Evaluation/1.0', 'Accept': '*/*'})
            with urlopen(req, timeout=45) as response:
                data = response.read(MAX_BYTES + 1)
                if not data or len(data) > MAX_BYTES:
                    raise ValueError(f'Empty file or larger than {MAX_BYTES} bytes')
                return data, response.geturl()
        except (URLError, TimeoutError) as exc:
            if isinstance(exc, HTTPError) and exc.code not in (408, 429, 500, 502, 503, 504):
                raise
            if attempt == 2:
                raise
            time.sleep(2 ** attempt)
    raise RuntimeError('Unreachable')


class PDFLinks(HTMLParser):
    def __init__(self, base: str):
        super().__init__()
        self.base = base
        self.links: list[str] = []

    def handle_starttag(self, tag, attrs):
        if tag != 'a':
            return
        href = dict(attrs).get('href')
        if not href:
            return
        url = urljoin(self.base, href)
        p = urlsplit(url)
        if p.hostname in ('ocw.mit.edu', 'www.ocw.mit.edu') and p.path.lower().endswith('.pdf'):
            if url not in self.links:
                self.links.append(url)


def resolve_pdf(page: str) -> str:
    html, final_url = fetch(page)
    parser = PDFLinks(final_url)
    parser.feed(html.decode('utf-8', errors='replace'))
    if len(parser.links) != 1:
        raise ValueError(f'Expected exactly one MIT PDF link, found {len(parser.links)}: {page}')
    return parser.links[0]


def validate(data: bytes, filename: str) -> None:
    """Reject obvious wrong formats; not a substitute for content review."""
    ext = Path(filename).suffix.lower()
    if ext == '.pdf':
        if not data.startswith(b'%PDF-') or b'%%EOF' not in data[-4096:]:
            raise ValueError('Invalid PDF header or missing EOF')
    elif ext == '.docx':
        try:
            with ZipFile(io.BytesIO(data)) as z:
                if not {'[Content_Types].xml', 'word/document.xml'}.issubset(z.namelist()):
                    raise ValueError('ZIP is not a DOCX document')
                if z.getinfo('word/document.xml').file_size == 0:
                    raise ValueError('Empty Word document')
        except BadZipFile as exc:
            raise ValueError('Invalid DOCX ZIP container') from exc
    elif ext in ('.md', '.txt'):
        text = data.decode('utf-8-sig')
        start = text.lstrip()[:400].lower()
        if not text.strip() or '\x00' in text or start.startswith(('<!doctype html', '<html', '<?xml', '<head', '<body')):
            raise ValueError('Not valid UTF-8 plain text/Markdown (possibly HTML)')
    else:
        raise ValueError(f'Unsupported extension: {ext}')


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def atomic_write(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(path.name + '.part')
    tmp.write_bytes(data)
    tmp.replace(path)


def save_manifest(path: Path, rows: dict, errors: dict) -> None:
    records = [rows[d.id] for d in DOCUMENTS if d.id in rows]
    manifest = {
        'corpus_version': '0.1.0',
        'status': 'draft_pending_review' if len(records) == len(DOCUMENTS) and not errors else 'incomplete',
        'expected_documents': len(DOCUMENTS),
        'document_count': len(records),
        'format_counts': dict(Counter(r['format'] for r in records)),
        'documents': records,
        'errors': errors,
    }
    atomic_write(path, (json.dumps(manifest, ensure_ascii=False, indent=2)+'\n').encode('utf-8'))


def collect(out: Path, course: str | None = None) -> int:
    manifest_path = out / 'manifest.json'
    previous = json.loads(manifest_path.read_text(encoding='utf-8-sig')) if manifest_path.exists() else {}
    if previous.get('status') == 'frozen':
        raise ValueError('Corpus is frozen. Use a new --out directory.')
    specs = {d.id: d for d in DOCUMENTS}
    rows = {}
    for row in previous.get('documents', []):
        d = specs.get(row.get('document_id'))
        if not d or row.get('relative_path') != f'{d.course}/{d.filename}' or row.get('source_url') != d.source:
            raise ValueError('Existing manifest does not match this corpus. Use a new --out directory.')
        rows[d.id] = row
    errors = dict(previous.get('errors', {}))
    selected = [d for d in DOCUMENTS if course is None or d.course == course]
    for d in selected:
        relative = f'{d.course}/{d.filename}'
        target = out / relative
        print(f'[{d.id}] {relative}', flush=True)
        try:
            if target.exists():
                data = target.read_bytes()
                validate(data, d.filename)
                if d.id not in rows or rows[d.id]['sha256'] != sha256(data):
                    raise ValueError('Existing file is untracked or checksum differs. Move it aside before retrying.')
                print('  SKIP: already downloaded, checksum verified')
            elif d.id in rows:
                # Re-fetch only if it matches the recorded snapshot.
                data, resolved = fetch(rows[d.id]['download_url'])
                validate(data, d.filename)
                if sha256(data) != rows[d.id]['sha256']:
                    raise ValueError('Upstream content changed. Restore original snapshot or use a new --out.')
                atomic_write(target, data)
                print('  RESTORED: checksum verified')
            else:
                url = resolve_pdf(d.download) if d.resource_page else d.download
                data, resolved = fetch(url)
                validate(data, d.filename)
                atomic_write(target, data)
                rows[d.id] = {
                    'document_id': d.id, 'course_id': d.course, 'title': d.title,
                    'relative_path': relative, 'format': target.suffix[1:], 'language': 'en',
                    'source_url': d.source, 'download_url': resolved,
                    'author': d.author, 'license': d.license, 'license_url': d.license_url,
                    'retrieved_at': datetime.now(timezone.utc).isoformat(),
                    'sha256': sha256(data), 'size_bytes': len(data),
                    'conversion': 'none', 'review_status': 'pending',
                }
                print(f'  OK: {len(data):,} bytes')
            errors.pop(d.id, None)
        except (OSError, ValueError, KeyError) as exc:
            errors[d.id] = str(exc)
            print(f'  FAILED: {exc}')
        save_manifest(manifest_path, rows, errors)
    print(f'\nManifest: {manifest_path}\nRecorded documents: {len(rows)}/{len(DOCUMENTS)}')
    print('Format counts:', dict(Counter(r['format'] for r in rows.values())))
    if errors:
        print('Unresolved errors:', ', '.join(errors))
    return 1 if any(d.id in errors for d in selected) else 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--out', type=Path, default=DEFAULT_OUT)
    parser.add_argument('--course', choices=[M, D, T], help='Download just one course (optional)')
    args = parser.parse_args()
    return collect(args.out.resolve(), args.course)


if __name__ == '__main__':
    raise SystemExit(main())
