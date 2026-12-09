"""Prepare private evidence pool and generation slot plan (no API requests)."""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import sys
from collections import Counter

# Direct script invocation on Windows/uv as well as python -m.
PROJECT_ROOT = Path(__file__).resolve().parents[2]
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from evaluation.generation.quota_planner import build_plan, load_config, load_pilot, require, sha256
from evaluation.generation.evidence_pool import build_pool, MAX_CHARS
from evaluation.scripts.inspect_evidence import load_corpus
from importlib.metadata import version as dependency_version
from evaluation.scripts.validate_dataset import validate_dataset


def json_bytes(value):
    return (json.dumps(value, ensure_ascii=False, indent=2, sort_keys=True) + '\n').encode('utf-8')


def jsonl_bytes(rows):
    return ''.join(json.dumps(row, ensure_ascii=False, sort_keys=True, separators=(',', ':')) + '\n' for row in rows).encode('utf-8')


def within(root, relative):
    path = (root / relative).resolve()
    require(path.is_relative_to(root), f'Configured path outside project: {relative}')
    return path


def prepare(config_path, *, root=PROJECT_ROOT, out_dir=None, max_chars=MAX_CHARS, check_only=False):
    root = root.resolve()
    config = load_config(config_path)
    inputs = config['inputs']
    paths = {k: within(root, inputs[k]) for k in ('manifest', 'schema', 'pilot', 'registry', 'validator')}
    # Verify the implementation actually used is the configured validator.
    from evaluation.scripts import validate_dataset as validator_module
    require(Path(validator_module.__file__).resolve() == paths['validator'], 'Configured validator differs from imported validator')
    pilot = load_pilot(paths['pilot'], config)
    plan = build_plan(config, pilot)
    manifest, documents = load_corpus(paths['manifest'])
    require(manifest['corpus_version'] == inputs['corpus_version'] and manifest['status'] == 'frozen', 'Expected frozen corpus version')
    expected = {f'{prefix}-{i:03}': course for course, prefix in (('machine-learning','ML'),('data-structures-algorithms','DSA'),('mathematics','MATH')) for i in range(1,7)}
    require({k: d.metadata['course_id'] for k, d in documents.items()} == expected, 'Expected 18 approved core document IDs/courses')
    # Re-run the existing golden validator; it resolves actual fixture sources.
    validation = validate_dataset([paths['pilot']], paths['schema'], paths['manifest'],
                                  mode='golden', fixtures_path=paths['registry'], expected_split='pilot')
    require(not validation.issues and validation.cases == validation.valid_cases == 30, 'Frozen pilot golden validation failed: ' + json.dumps(validation.to_dict(), ensure_ascii=False))
    records, skipped, summary = build_pool(documents, inputs['corpus_version'], max_chars=max_chars)
    require(set(summary['by_format']) == {'pdf','md','docx','txt'}, 'Missing source format coverage')
    pool_path = within(root, config['evidence']['pool_path'])
    if out_dir is not None:
        pool_path = out_dir.resolve() / pool_path.name
    base = pool_path.parent
    outputs = {'evidence_pool.jsonl': pool_path, 'generation-plan.json': base/'generation-plan.json',
               'evidence-skipped.jsonl': base/'evidence-skipped.jsonl', 'evidence-preparation-report.json': base/'evidence-preparation-report.json'}
    require(len(set(outputs.values())) == len(outputs) and not (set(outputs.values()) & set(paths.values())), 'Output paths overlap protected inputs')
    fingerprints = {k: sha256(p.read_bytes()) for k, p in paths.items()}
    fingerprints['config'] = sha256(config_path.read_bytes())
    from evaluation.generation import quota_planner, evidence_pool
    from evaluation.scripts import inspect_evidence
    for name, file in (('quota_planner', quota_planner.__file__), ('evidence_pool', evidence_pool.__file__),
                       ('inspect_evidence', inspect_evidence.__file__), ('prepare_evidence', __file__)):
        fingerprints[name] = sha256(Path(file).read_bytes())
    plan['input_sha256'] = fingerprints
    plan['evidence_pool_version'] = '0.1.0'
    payloads = {'evidence_pool.jsonl': jsonl_bytes(records), 'generation-plan.json': json_bytes(plan),
                'evidence-skipped.jsonl': jsonl_bytes(skipped)}
    report = {'status': 'prepared_offline', 'input_sha256': fingerprints,
              'pool_summary': summary, 'pilot_validation': validation.to_dict(),
              'dependency_versions': {name: dependency_version(name) for name in ('pypdf', 'jsonschema', 'PyYAML')},
              'slot_count': len(plan['slots']), 'slots_by_split': dict(Counter(s['split'] for s in plan['slots'])),
              'slots_by_strategy': dict(Counter(s['strategy'] for s in plan['slots'])),
              'output_sha256': {k: sha256(v) for k,v in payloads.items()},
              'live_api_calls': 0, 'limitations': ['Text-only candidate pool; human semantic/image-dependence review required.',
                 'DOCX heading paths are empty unless verified separately.', 'No external processing clearance inferred.',
                 'No slot has been filled or assigned a canonical case ID/family.']}
    if check_only:
        for k, data in payloads.items():
            require(outputs[k].read_bytes() == data, f'Output differs: {outputs[k]}')
        require(outputs['evidence-preparation-report.json'].read_bytes() == json_bytes(report), 'Preparation report differs')
        return report
    payloads['evidence-preparation-report.json'] = json_bytes(report)
    require(not any(p.exists() for p in outputs.values()), 'Output already exists; use --check or a new --out-dir (never overwrite)')
    base.mkdir(parents=True, exist_ok=True)
    created = []
    try:
        for k, data in payloads.items():
            path = outputs[k]
            with path.open('xb') as handle:
                created.append(path)
                handle.write(data)
    except Exception:
        for path in created:
            path.unlink(missing_ok=True)
        raise
    return report


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--config', type=Path, default=PROJECT_ROOT/'evaluation/configs/generation.yaml')
    parser.add_argument('--out-dir', type=Path, help='Private directory for a separate preparation run')
    parser.add_argument('--max-chars', type=int, default=MAX_CHARS, help='Maximum excerpt characters; not a token budget')
    parser.add_argument('--check', action='store_true', help='Recompute and compare outputs without writing')
    args = parser.parse_args(argv)
    try:
        report = prepare(args.config, out_dir=args.out_dir, max_chars=args.max_chars, check_only=args.check)
        print(json.dumps({k: report[k] for k in ('status','slot_count','slots_by_split','slots_by_strategy','pool_summary','live_api_calls')}, ensure_ascii=False, indent=2))
        print('CHECK PASS' if args.check else 'PREPARATION PASS')
        return 0
    except Exception as exc:
        print(f'ERROR: {exc}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
