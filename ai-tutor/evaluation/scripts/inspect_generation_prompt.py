"""Inspect one prepared prompt locally. This command never calls an API."""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import sys

PROJECT_ROOT = Path(__file__).resolve().parents[2]
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from evaluation.generation.prompt_builder import PromptBuilder
from evaluation.generation.quota_planner import load_config, require, sha256
from evaluation.generation.schemas import PROFILES
from evaluation.scripts.validate_dataset import parse_json


def load_prepared(config_path: Path, root: Path):
    """Check the preparation fingerprints before reading a slot or pool record.

    This checks artifact consistency, not signature authenticity; use
    prepare_evidence.py --check to independently recompute the offline artifacts.
    """
    config = load_config(config_path)
    pool_path = root / config['evidence']['pool_path']
    plan_path = pool_path.parent / 'generation-plan.json'
    report = parse_json((pool_path.parent / 'evidence-preparation-report.json').read_text(encoding='utf-8-sig'))
    require(report['status'] == 'prepared_offline' and report['live_api_calls'] == 0, 'Expected offline preparation report')
    for name in ('manifest', 'schema', 'pilot', 'registry', 'validator'):
        path = root / config['inputs'][name]
        require(sha256(path.read_bytes()) == report['input_sha256'][name], f'Prepared input changed: {name}; reprepare offline')
    require(sha256(config_path.read_bytes()) == report['input_sha256']['config'], 'Config changed since preparation; reprepare offline')
    blobs = {p.name: p.read_bytes() for p in (pool_path, plan_path)}
    for name, data in blobs.items():
        require(sha256(data) == report['output_sha256'][name], f'Prepared artifact hash mismatch: {name}')
    plan = parse_json(blobs[plan_path.name].decode('utf-8-sig'))
    require(plan['input_sha256'] == report['input_sha256'], 'Plan/report input fingerprints differ')
    require(plan['pilot_sha256'] == config['inputs']['pilot_sha256'], 'Pilot hash mismatch')
    require(plan['corpus_version'] == config['inputs']['corpus_version'] and plan['schema_version'] == config['inputs']['schema_version'], 'Plan version mismatch')
    records = [parse_json(line) for line in blobs[pool_path.name].decode('utf-8-sig').splitlines() if line.strip()]
    pool = {r['pool_id']: r for r in records}
    slots = {s['slot_id']: s for s in plan['slots']}
    require(len(slots) == len(plan['slots']) == report['slot_count'] == 270, 'Slot count mismatch')
    require(len(pool) == len(records) == report['pool_summary']['records'], 'Pool count mismatch')
    registry = parse_json((root / config['inputs']['registry']).read_text(encoding='utf-8-sig'))
    return config, slots, pool, registry


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--config', type=Path, default=PROJECT_ROOT/'evaluation/configs/generation.yaml')
    parser.add_argument('--slot-id', required=True)
    parser.add_argument('--pool-id', action='append', default=[], help='Repeat for each selected span')
    parser.add_argument('--profile', choices=PROFILES, default='answer')
    parser.add_argument('--language', choices=['vi','en'], default='vi')
    parser.add_argument('--difficulty', choices=['easy','medium','hard'], default='easy')
    parser.add_argument('--fixture-id')
    parser.add_argument('--topic-hint', default='', help='Short owner-reviewed topic label, never private payload')
    parser.add_argument('--show-prompt', action='store_true', help='PRIVATE: print source-bearing prompt in local console')
    args = parser.parse_args(argv)
    try:
        config, slots, pool, registry = load_prepared(args.config, PROJECT_ROOT)
        require(args.slot_id in slots, 'Unknown slot ID')
        require(all(p in pool for p in args.pool_id), 'Unknown selected pool ID')
        package = PromptBuilder(PROJECT_ROOT/config['paths']['prompts'], config).build(
            slot=slots[args.slot_id], evidence=[pool[p] for p in args.pool_id], registry=registry,
            language=args.language, difficulty=args.difficulty, profile=args.profile,
            fixture_id=args.fixture_id, topic_hint=args.topic_hint)
        summary = {k: getattr(package, k) for k in ('slot_id','question_type','profile','answerability','expected_behavior','estimated_prompt_tokens','prompt_version','dto_version','template_sha256','request_sha256')}
        summary.update(evidence_count=len(package.selected_evidence), live_api_calls=0, status='rendered_offline')
        if args.show_prompt:
            summary.update(messages=package.messages, response_format=package.response_format)
        print(json.dumps(summary, ensure_ascii=False, indent=2))
        print('PROMPT INSPECTION PASS')
        return 0
    except (ValueError, KeyError, TypeError, OSError) as exc:
        print(f'ERROR: {exc}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
