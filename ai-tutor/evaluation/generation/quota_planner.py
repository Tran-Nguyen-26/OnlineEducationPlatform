"""Verify the frozen pilot and plan immutable category/split slots offline."""
from __future__ import annotations

from collections import Counter
import hashlib
import json
from pathlib import Path

import yaml
from evaluation.scripts.validate_dataset import COURSES, parse_json

CATEGORIES = ('direct_factual', 'paraphrased', 'conceptual',
              'single_document_multi_hop', 'cross_document_multi_hop',
              'application', 'unanswerable', 'cross_course_isolation',
              'ambiguous', 'adversarial')
PREFIX = {'machine-learning': 'ML', 'data-structures-algorithms': 'DSA', 'mathematics': 'MATH'}
SPLITS = ('development', 'test')
DIFFICULTIES = ('easy', 'medium', 'hard')
LANGUAGES = ('vi', 'en')


class UniqueLoader(yaml.SafeLoader):
    """Reject duplicate keys instead of silently overriding quotas."""


def _mapping(loader, node):
    result = {}
    for key_node, value_node in node.value:
        key = loader.construct_object(key_node)
        if key in result:
            raise ValueError(f'Duplicate YAML key: {key}')
        result[key] = loader.construct_object(value_node)
    return result


UniqueLoader.add_constructor(yaml.resolver.BaseResolver.DEFAULT_MAPPING_TAG, _mapping)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def load_config(path: Path) -> dict:
    config = yaml.load(path.read_text(encoding='utf-8-sig'), Loader=UniqueLoader)
    require(isinstance(config, dict), 'Configuration must be a mapping')
    require(config.get('config_version') == '0.1.1', 'Expected generation config 0.1.1')
    require(config.get('status') == 'approved_for_implementation', 'Approve configuration for implementation first')
    inputs, authoring = config['inputs'], config['authoring']
    require(inputs['corpus_version'] == '1.0.0' and inputs['schema_version'] == '0.2.1', 'Unexpected frozen versions')
    require(inputs['require_frozen_corpus'] is True and inputs['verify_source_checksums'] is True, 'Frozen corpus checks cannot be disabled')
    require(authoring['generation_method'] == 'llm_assisted' and authoring['initial_review_status'] == 'pending' and authoring['human_review_required'] is True and authoring['primary_reviewer_role'] == 'project_owner' and authoring['require_primary_reviewer_approval'] is True, 'Invalid review policy')
    require(config['quotas']['allow_automatic_quota_changes'] is False, 'Automatic quota changes must be disabled')
    require(config['evidence']['require_exact_locator'] is True and config['evidence']['require_source_hash'] is True and config['evidence']['isolate_security_sources'] is True and config['evidence']['allow_model_generated_excerpts'] is False and config['evidence']['exclude_missing_image_dependent_spans'] is True and config['evidence']['llm_may_select_ids_only'] is True, 'Invalid evidence policy')
    return config


def load_pilot(path: Path, config: dict) -> list[dict]:
    raw = path.read_bytes()
    require(sha256(raw) == config['inputs']['pilot_sha256'].lower(), 'Frozen pilot SHA-256 mismatch; restore the release, do not bypass')
    cases = [parse_json(line) for line in raw.decode('utf-8-sig').splitlines() if line.strip()]
    require(len(cases) == config['inputs']['pilot_count'] == 30, 'Expected exactly 30 pilot cases')
    ids = set()
    for case in cases:
        require(isinstance(case, dict), 'Pilot record must be an object')
        require(case['id'] not in ids, f"Duplicate pilot case ID: {case['id']}")
        ids.add(case['id'])
        require(case['split'] == 'pilot' and case['review_status'] == 'approved' and case['generation_method'] == 'llm_assisted', 'Pilot case not approved, LLM-assisted or pilot split')
        require(case['schema_version'] == config['inputs']['schema_version'] and case['corpus_version'] == config['inputs']['corpus_version'], 'Pilot version mismatch')
        require(case['course_id'] in COURSES and case['question_type'] in CATEGORIES and case['difficulty'] in DIFFICULTIES and case['question_language'] in LANGUAGES, 'Unknown pilot labels')
        require(case['answer_language'] == case['question_language'], 'Pilot language policy mismatch')
    return cases


def _count(value, label):
    require(type(value) is int and value >= 0, f'{label}: expected nonnegative integer')
    return value


def build_plan(config: dict, pilot: list[dict]) -> dict:
    """Hard slots are course/category/split. Soft targets are not assigned labels."""
    quotas = config['quotas']
    authors = config['authoring']
    observed = Counter((c['course_id'], c['question_type']) for c in pilot)
    require(len(pilot) == 30 and authors['approved_target'] == 300 and authors['remaining_approved_target'] == 270, 'Unexpected dataset targets')
    require(authors['split_targets'] == {'pilot': 30, 'development': 120, 'test': 150}, 'Unexpected split targets')
    table = quotas['course_category']
    require(set(table) == set(PREFIX), 'Unexpected course keys')
    strategies = config['generation']['strategies']
    expected = {'evidence_based': set(CATEGORIES[:3] + (CATEGORIES[5],)),
                'multi_evidence_based': set(CATEGORIES[3:5]),
                'scenario_based': set(CATEGORIES[6:])}
    require(set(strategies) == set(expected) and all(set(strategies[k]) == expected[k] and len(strategies[k]) == len(expected[k]) for k in expected), 'Generation strategy/category mapping mismatch')
    strategy_for = {category: strategy for strategy, categories in strategies.items() for category in categories}
    slots = []
    allocation = {}
    for course, prefix in PREFIX.items():
        cells = table[course]
        require(set(cells) == set(CATEGORIES), f'{course}: category mismatch')
        totals = Counter()
        for category in CATEGORIES:
            row = cells[category]
            require(set(row) == {'target', 'pilot', *SPLITS}, f'{course}/{category}: invalid quota keys')
            row = {k: _count(v, f'{course}/{category}/{k}') for k, v in row.items()}
            require(row['pilot'] == observed[course, category], f'{course}/{category}: pilot count mismatch')
            require(row['target'] == row['pilot'] + row['development'] + row['test'], f'{course}/{category}: inconsistent target')
            totals.update(row)
        require(dict(totals) == {'target': 100, 'pilot': 10, 'development': 40, 'test': 50}, f'{course}: invalid split totals')
        allocation[course] = {k: totals[k] for k in ('pilot', *SPLITS)}
    # Split first; within each split, stable course and taxonomy order.
    # No canonical case ID/family or evidence is assigned at planning time.
    for split in SPLITS:
        for course, prefix in PREFIX.items():
            for category in CATEGORIES:
                for index in range(1, table[course][category][split] + 1):
                    slots.append({'slot_id': f'{prefix}-{split.upper()}-{category}-{index:03}',
                                  'course_id': course, 'split': split, 'question_type': category,
                                  'strategy': strategy_for[category], 'status': 'unfilled'})
    soft = {}
    for dimension, field, labels in (('difficulty', 'difficulty', DIFFICULTIES), ('language', 'question_language', LANGUAGES)):
        rows = quotas[dimension]
        require(set(rows) == set(labels), f'{dimension}: unknown labels')
        actual = Counter(c[field] for c in pilot)
        for label in labels:
            row = rows[label]
            require(set(row) == {'target', 'pilot', 'remaining'}, f'{dimension}/{label}: invalid keys')
            for k, v in row.items():
                _count(v, f'{dimension}/{label}/{k}')
            require(row['pilot'] == actual[label] and row['target'] == row['pilot'] + row['remaining'], f'{dimension}/{label}: inconsistent target or pilot count')
        require(sum(r['target'] for r in rows.values()) == 300 and sum(r['remaining'] for r in rows.values()) == 270, f'{dimension}: invalid totals')
        soft[dimension] = {label: rows[label]['remaining'] for label in labels}
    require(len(slots) == len({s['slot_id'] for s in slots}) == 270, 'Expected 270 unique slots')
    return {'plan_version': '0.1.0', 'corpus_version': config['inputs']['corpus_version'],
            'schema_version': config['inputs']['schema_version'], 'pilot_sha256': config['inputs']['pilot_sha256'],
            'pilot_case_ids': sorted(c['id'] for c in pilot),
            'excluded_pilot_family_ids': sorted({c['case_family_id'] for c in pilot}),
            'allocation': allocation, 'soft_remaining_targets': soft,
            'coverage_targets': quotas['coverage_targets'], 'slots': slots}
