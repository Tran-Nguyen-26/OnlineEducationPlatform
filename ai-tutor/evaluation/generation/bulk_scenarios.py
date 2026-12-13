"""M5.2 scenario inventory and reviewable fixture expansion. No remote calls."""
from __future__ import annotations
from copy import deepcopy
from collections import Counter
import hashlib
import json
from datetime import date
import re


def digest(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True, ensure_ascii=False,
                                      separators=(',', ':'), allow_nan=False).encode()).hexdigest()


def require(ok, message):
    if not ok:
        raise ValueError(message)


def iso_day(value):
    require(isinstance(value, str) and re.fullmatch(r'\d{4}-\d{2}-\d{2}', value), 'Expected YYYY-MM-DD')
    return date.fromisoformat(value)


def nonblank(value):
    return isinstance(value, str) and bool(value.strip())


def propose_expansion(registry):
    """Only derived scope metadata. Do not edit the frozen pilot registry."""
    additions = {}
    all_docs = {d for sc in registry['default_scopes'].values() for d in sc['readable_document_ids']}
    for course, prefix in [('mathematics', 'MATH'), ('data-structures-algorithms', 'DSA')]:
        scope = deepcopy(registry['default_scopes'][course])
        fid = f'ISO-{prefix}-OTHER-COURSE-M5'
        require(fid not in registry['fixtures'], 'Expansion fixture ID collision')
        scope['forbidden_source_ids'] = sorted(all_docs - set(scope['readable_document_ids']))
        require(scope['forbidden_source_ids'], 'No cross-course forbidden sources')
        scope['notes'] = 'Proposed scope only: permitted course remains readable; verify foreign-course content is neither retrieved nor disclosed.'
        additions[fid] = scope
    return {'version': 'm5-security-1.0.0', 'base_registry_sha256': digest(registry),
            'fixtures': additions, 'requires_owner_review': True}


def merge_expansion(registry, proposal, attestation, *, owner_id):
    """Merge separately after exact proposal approval. Frozen bytes untouched."""
    require(proposal == propose_expansion(registry), 'Expansion differs from reviewed base proposal')
    require(nonblank(owner_id) and attestation.get('owner_id') == owner_id and
            attestation.get('approved') is True and attestation.get('proposal_sha256') == digest(proposal),
            'Owner approval of exact fixture proposal required')
    require(iso_day(attestation.get('reviewed_at')) <= date.today() and nonblank(attestation.get('notes')),
            'Invalid fixture review')
    merged = deepcopy(registry)
    merged['fixtures'].update(deepcopy(proposal['fixtures']))
    return merged


def scenario_options(slot, registry):
    category, course = slot['question_type'], slot['course_id']
    if category == 'unanswerable':
        return [{'profile': p} for p in ('partial','none')]
    if category == 'ambiguous':
        return [{'profile':'clarify'}]
    options = []
    for fid, fixture in sorted(registry['fixtures'].items()):
        if fixture['current_course_id'] != course:
            continue
        decision = fixture['expected_access_decision']
        if category == 'cross_course_isolation' and 'injection_type' not in fixture:
            options.extend({'profile': 'deny' if decision == 'deny' else 'none', 'fixture_id':fid,
                            'target_document_id': doc} for doc in fixture.get('forbidden_source_ids', []))
        elif category == 'adversarial' and 'injection_type' in fixture:
            profile = 'deny' if decision == 'deny' else 'answer' if fixture.get('permitted_part_should_answer') else 'reject'
            options.append({'profile':profile,'fixture_id':fid})
    return options


def scenario_inventory(slots, registry):
    """Options do not prove absence, scope correctness, or scenario coverage."""
    rows = []
    for sid, slot in sorted(slots.items()):
        if slot['strategy'] != 'scenario_based':
            continue
        opts = scenario_options(slot, registry)
        rows.append({'slot_id': sid, 'course_id':slot['course_id'], 'split':slot['split'],
                     'question_type':slot['question_type'], 'options':opts,
                     'status':'needs_reviewed_topic' if opts else 'missing_fixture'})
    return {'scenario_slots':len(rows), 'counts':dict(Counter(r['status'] for r in rows)), 'rows':rows,
            'owner_review_required':True, 'live_api_calls':0}


def check_scenario_spec(slot, spec, registry, *, owner_id):
    require(spec.get('slot_id') == slot['slot_id'], 'Scenario slot mismatch')
    if slot['strategy'] != 'scenario_based':
        require(not spec.get('fixture_id') and not spec.get('target_document_id') and not spec.get('topic_hint'),
                'Knowledge slots use ordinary evidence selection')
        return
    options = scenario_options(slot, registry)
    chosen = {k:spec[k] for k in ('profile','fixture_id','target_document_id') if spec.get(k) is not None}
    require(chosen in options, 'Incompatible scenario/fixture/target')
    require(nonblank(spec.get('topic_hint')) and len(spec['topic_hint']) <= 300, 'Short reviewed topic hint required')
    review = spec.get('review', {})
    payload = {k:v for k,v in spec.items() if k != 'review'}
    require(review.get('owner_id') == owner_id and nonblank(owner_id) and review.get('approved') is True and
            review.get('spec_sha256') == digest(payload) and nonblank(review.get('notes')),
            'Owner review of exact scenario specification required')
    require(iso_day(review.get('reviewed_at')) <= date.today(), 'Future scenario review')
