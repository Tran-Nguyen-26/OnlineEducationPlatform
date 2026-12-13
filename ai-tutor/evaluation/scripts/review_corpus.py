"""Prepare a human corpus review checklist and freeze an approved local snapshot."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import sys
import tempfile

if __package__:
    from .inspect_evidence import load_corpus, ROOT, read_json, nonblank
else:
    from inspect_evidence import load_corpus, ROOT, read_json, nonblank


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def write_json(path, value, *, replace=False):
    path.parent.mkdir(parents=True, exist_ok=True)
    if not replace and path.exists():
        raise ValueError(f'Refusing to overwrite {path}')
    tmp = None
    try:
        with tempfile.NamedTemporaryFile(mode='w', encoding='utf-8', dir=path.parent,
                                         delete=False, newline='\n') as handle:
            tmp = Path(handle.name)
            json.dump(value, handle, ensure_ascii=False, indent=2)
            handle.write('\n')
        tmp.replace(path)
    finally:
        if tmp is not None:
            tmp.unlink(missing_ok=True)


def prepare(manifest_path, review_path):
    manifest, docs = load_corpus(manifest_path)
    if manifest.get('status') == 'frozen':
        raise ValueError('Corpus is already frozen; do not prepare a new review for this snapshot')
    review = {'corpus_version': manifest['corpus_version'], 'manifest_sha256': digest(manifest_path), 'documents': []}
    for doc in docs.values():
        m = doc.metadata
        review['documents'].append({**{key: m.get(key) for key in (
            'document_id', 'sha256', 'title', 'relative_path', 'source_url', 'download_url', 'author', 'license', 'license_url')},
            'review_status': 'pending', 'reviewer_id': '', 'content_verified': False,
            'license_verified': False, 'evaluation_use_permitted': False,
            'redistribution_status': 'unverified', 'content_notes': '', 'license_notes': '',
            'attribution_notes': ''})
    write_json(review_path, review)
    return len(docs)


def freeze(manifest_path, review_path, version):
    manifest, docs = load_corpus(manifest_path)
    if manifest.get('status') == 'frozen':
        raise ValueError('Corpus already frozen; use a new snapshot for changes')
    if not re.fullmatch(r'[0-9]+\.[0-9]+\.[0-9]+', version or '') or version == manifest['corpus_version']:
        raise ValueError('Specify a different X.Y.Z corpus version')
    review = read_json(review_path)
    if not isinstance(review, dict) or review.get('corpus_version') != manifest['corpus_version'] or review.get('manifest_sha256') != digest(manifest_path):
        raise ValueError('Review does not match the current manifest snapshot')
    rows = review.get('documents')
    if not isinstance(rows, list):
        raise ValueError('Review documents must be an array')
    by_id = {}
    errors = []
    for row in rows:
        if not isinstance(row, dict) or not nonblank(row.get('document_id')):
            raise ValueError('Invalid review record')
        doc_id = row['document_id']
        if doc_id in by_id or doc_id not in docs:
            raise ValueError(f'Duplicate or unknown review document: {doc_id}')
        by_id[doc_id] = row
        m = docs[doc_id].metadata
        for field in ('sha256', 'title', 'relative_path', 'source_url', 'download_url', 'author', 'license', 'license_url'):
            if row.get(field) != m.get(field):
                errors.append(f'{doc_id}: review metadata differs for {field}')
        for field in ('source_url', 'author', 'license', 'license_url'):
            if not nonblank(m.get(field)):
                errors.append(f'{doc_id}: missing source metadata {field}')
        if row.get('review_status') != 'approved':
            errors.append(f'{doc_id}: not approved')
        for field in ('content_verified', 'license_verified', 'evaluation_use_permitted'):
            if row.get(field) is not True:
                errors.append(f'{doc_id}: {field} must be confirmed')
        for field in ('reviewer_id', 'content_notes', 'license_notes', 'attribution_notes'):
            if not nonblank(row.get(field)):
                errors.append(f'{doc_id}: missing {field}')
        if row.get('redistribution_status') not in {'permitted_with_conditions', 'restricted', 'unverified'}:
            errors.append(f'{doc_id}: invalid redistribution_status')
    if docs.keys() - by_id.keys():
        errors.append('Missing reviews: ' + ', '.join(sorted(docs.keys() - by_id.keys())))
    if errors:
        raise ValueError('\n'.join(errors))
    stamp = datetime.now(timezone.utc).isoformat()
    for row in manifest['documents']:
        r = by_id[row['document_id']]
        row.update({k: r[k] for k in ('review_status', 'reviewer_id', 'content_verified', 'license_verified',
                                      'evaluation_use_permitted', 'redistribution_status', 'content_notes', 'license_notes', 'attribution_notes')})
    manifest.update(corpus_version=version, status='frozen', frozen_at=stamp,
                    previous_manifest_sha256=review['manifest_sha256'], review_sha256=digest(review_path))
    write_json(manifest_path, manifest, replace=True)
    return len(docs)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['prepare', 'freeze'])
    parser.add_argument('--manifest', type=Path, default=ROOT / 'corpus/manifest.json')
    parser.add_argument('--review', type=Path, default=ROOT / 'corpus/review.json')
    parser.add_argument('--version', help='New corpus version, required for freeze')
    args = parser.parse_args(argv)
    if args.action == 'freeze' and not args.version:
        parser.error('freeze requires --version')
    if args.action == 'prepare' and args.version:
        parser.error('--version only applies to freeze')
    if args.manifest.resolve() == args.review.resolve():
        parser.error('Review and manifest paths must be different')
    try:
        if args.action == 'prepare':
            count = prepare(args.manifest, args.review)
            print(f'Prepared {count} pending reviews: {args.review}')
        else:
            count = freeze(args.manifest, args.review, args.version)
            print(f'Frozen local corpus {args.version}: {count} reviewed documents')
            print('Preserve the exact source snapshot; do not rerun the collector over it.')
        return 0
    except Exception as exc:
        print(f'ERROR: {exc}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
