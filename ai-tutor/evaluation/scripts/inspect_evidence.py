"""Inspect original corpus evidence using the Milestone 2.4 reference extractor."""
from __future__ import annotations

import argparse
from collections import Counter
import json
from pathlib import Path
import sys

# Support direct script execution and python -m evaluation.scripts.inspect_evidence.
if __package__:
    from .validate_dataset import ROOT, W, Report, load_documents, read_json, nonblank
else:
    from validate_dataset import ROOT, W, Report, load_documents, read_json, nonblank


def load_corpus(path: Path):
    """Verify the entire snapshot before using any source location."""
    manifest = read_json(path)
    if not isinstance(manifest, dict) or not nonblank(manifest.get('corpus_version')):
        raise ValueError('Invalid corpus manifest or version')
    rows = manifest.get('documents')
    report = Report()
    documents = load_documents(rows, path.parent, report)
    if report.errors:
        raise ValueError('; '.join(i.message for i in report.issues))
    if not rows or manifest.get('document_count') != len(rows) or manifest.get('expected_documents') != len(rows):
        raise ValueError('Manifest is empty or counts are inconsistent')
    if manifest.get('format_counts') != dict(Counter(d.metadata['format'] for d in documents.values())):
        raise ValueError('Manifest format_counts mismatch')
    if manifest.get('errors') != {}:
        raise ValueError('Manifest contains collection errors')
    return manifest, documents


def summary(doc):
    content = doc.content()
    fmt = doc.metadata['format']
    result = {'document_id': doc.metadata['document_id'], 'format': fmt,
              'relative_path': doc.metadata['relative_path']}
    if fmt == 'pdf':
        result['pages'] = len(content.pages)
    elif fmt in {'md', 'txt'}:
        result['lines'] = len(content)
    else:
        result['paragraphs'] = len(content.findall(W + 'p'))
        result['tables'] = [
            {'table_index': i, 'cells_per_row': [len(r.findall(W + 'tc')) for r in t.findall(W + 'tr')]}
            for i, t in enumerate(content.findall(W + 'tbl'), 1)
        ]
    return result


def iter_locators(doc):
    """Enumerate the same physical units accepted by Document.span()."""
    info = summary(doc)
    fmt = info['format']
    if fmt == 'pdf':
        for i in range(1, info['pages'] + 1):
            yield {'page': i}
    elif fmt in {'md', 'txt'}:
        for i in range(1, info['lines'] + 1):
            yield {'start_line': i, 'end_line': i}
    else:
        for i in range(1, info['paragraphs'] + 1):
            yield {'kind': 'paragraph', 'heading_path': [], 'paragraph_index': i}
        for table in info['tables']:
            for row, cells in enumerate(table['cells_per_row'], 1):
                for cell in range(1, cells + 1):
                    yield {'kind': 'table_cell', 'heading_path': [], 'table_index': table['table_index'],
                           'row_index': row, 'cell_index': cell}


def evidence_record(doc, locator, evidence_id='E1'):
    excerpt = doc.span(locator)
    if not excerpt.strip() or not excerpt.replace('\ufffc', '').strip():
        raise ValueError('Selected span has no extractable text; inspect the original source')
    return {'evidence_id': evidence_id, 'document_id': doc.metadata['document_id'],
            'source_format': doc.metadata['format'], 'locator': locator, 'excerpt': excerpt}


def select_locator(args, fmt):
    if args.heading and args.paragraph is None and args.table is None:
        raise ValueError('--heading is only for DOCX paragraph/table locators')
    if args.page is not None and fmt == 'pdf':
        return {'page': args.page}
    if args.start_line is not None and fmt in {'md', 'txt'}:
        return {'start_line': args.start_line, 'end_line': args.end_line if args.end_line is not None else args.start_line}
    if args.paragraph is not None and fmt == 'docx':
        return {'kind': 'paragraph', 'heading_path': args.heading or [], 'paragraph_index': args.paragraph}
    if args.table is not None and fmt == 'docx':
        if args.row is None or args.cell is None:
            raise ValueError('--table requires --row and --cell')
        return {'kind': 'table_cell', 'heading_path': args.heading or [], 'table_index': args.table,
                'row_index': args.row, 'cell_index': args.cell}
    raise ValueError(f'Selected locator does not match {fmt} format')


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--manifest', type=Path, default=ROOT / 'corpus/manifest.json')
    target = parser.add_mutually_exclusive_group(required=True)
    target.add_argument('--list', action='store_true', help='List all verified documents')
    target.add_argument('--document-id')
    action = parser.add_mutually_exclusive_group()
    action.add_argument('--summary', action='store_true', help='Show locator bounds (default)')
    action.add_argument('--search', help='Case-insensitive literal search within physical units')
    action.add_argument('--page', type=int)
    action.add_argument('--start-line', type=int)
    action.add_argument('--paragraph', type=int)
    action.add_argument('--table', type=int)
    parser.add_argument('--end-line', type=int)
    parser.add_argument('--row', type=int)
    parser.add_argument('--cell', type=int)
    parser.add_argument('--heading', action='append', help='Verified DOCX heading path; repeat for each level')
    parser.add_argument('--limit', type=int, default=10, help='Maximum search hits')
    parser.add_argument('--json', action='store_true', help='Print one evidence object for selected span')
    args = parser.parse_args(argv)
    selected = any(v is not None for v in (args.page, args.start_line, args.paragraph, args.table))
    if args.end_line is not None and args.start_line is None:
        parser.error('--end-line requires --start-line')
    if (args.row is not None or args.cell is not None) and args.table is None:
        parser.error('--row/--cell require --table')
    if args.heading and args.paragraph is None and args.table is None:
        parser.error('--heading requires --paragraph or --table')
    if args.list and (selected or args.summary or args.search is not None):
        parser.error('--list cannot be combined with an inspection action')
    if args.json and not selected:
        parser.error('--json requires a selected span')
    if args.limit < 1 or (args.search is not None and not args.search.strip()):
        parser.error('Search must be nonblank and limit positive')
    try:
        manifest, docs = load_corpus(args.manifest)
        if args.list:
            print(f"Corpus {manifest['corpus_version']} | {manifest['status']} | {len(docs)} documents")
            for doc in docs.values():
                m = doc.metadata
                print(f"{m['document_id']} | {m['format']} | {m['course_id']} | {m.get('title', m['relative_path'])} | {m.get('review_status', 'unknown')}")
            return 0
        if args.document_id not in docs:
            raise ValueError(f'Unknown document ID: {args.document_id}')
        doc = docs[args.document_id]
        if args.search is not None:
            hits = skipped = 0
            for locator in iter_locators(doc):
                try:
                    text = doc.span(locator)
                except Exception as exc:
                    skipped += 1
                    print(f'SKIP {locator}: {exc}', file=sys.stderr)
                    continue
                if args.search.casefold() in text.casefold():
                    print(f'{json.dumps(locator, ensure_ascii=False)}\n{text[:300]}\n')
                    hits += 1
                    if hits >= args.limit:
                        break
            print(f'Search hits shown: {hits}; unreadable units encountered: {skipped}. Not proof of absence.')
        elif selected:
            locator = select_locator(args, doc.metadata['format'])
            record = evidence_record(doc, locator)
            if args.json:
                print(json.dumps(record, ensure_ascii=False, indent=2))
            else:
                print(f"{record['document_id']} | {json.dumps(locator, ensure_ascii=False)}")
                if 'start_line' in locator:
                    for i, line in enumerate(record['excerpt'].split('\n'), locator['start_line']):
                        print(f'{i:5d} | {line}')
                else:
                    print(record['excerpt'])
            if '\ufffc' in record['excerpt']:
                print('WARNING: non-text boundary in DOCX; choose a supported text-only excerpt.', file=sys.stderr)
            if doc.metadata['format'] == 'docx' and not args.heading:
                print('NOTE: heading_path is empty; verify and supply actual headings if present.', file=sys.stderr)
        else:
            print(json.dumps(summary(doc), ensure_ascii=False, indent=2))
        return 0
    except Exception as exc:
        print(f'ERROR: {exc}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8')
        sys.stderr.reconfigure(encoding='utf-8')
    raise SystemExit(main())
