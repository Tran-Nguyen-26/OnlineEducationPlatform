"""M5.1 offline quota inventory. Never grants dispatch or promotion rights."""
from collections import Counter


def require(ok, message):
    if not ok:
        raise ValueError(message)


def inventory(slots, pool, config, smoke_plan=None):
    """Build metadata-only baseline from verified M4 inputs, not candidate output."""
    rows = list(slots.values())
    require(len(rows) == len({s['slot_id'] for s in rows}) == 270, 'Expected 270 unique slots')
    require(all(k == s['slot_id'] and s['status'] == 'unfilled' for k,s in slots.items()), 'Expected original unfilled slot plan')
    splits = Counter(s['split'] for s in rows)
    require(splits == {'development':120,'test':150}, 'Unexpected split quotas')
    courses = Counter(s['course_id'] for s in rows)
    require(courses == {c:90 for c in config['quotas']['course_category']}, 'Unexpected course quotas')
    strategy = Counter(s['strategy'] for s in rows)
    require(strategy == {'evidence_based':150,'multi_evidence_based':54,'scenario_based':66}, 'Unexpected strategy quotas')
    quota = []
    for course,categories in config['quotas']['course_category'].items():
        for category,targets in categories.items():
            for split in ('development','test'):
                n = sum(s['course_id']==course and s['question_type']==category and s['split']==split for s in rows)
                require(n==targets[split], 'Course/category/split quota mismatch')
                quota.append({'course_id':course,'question_type':category,'split':split,'target':n,'approved_in_this_inventory':0})
    smoke = None
    if smoke_plan is not None:
        recipes = smoke_plan['recipes']
        ids = [r['slot_id'] for r in recipes]
        require(len(ids)==len(set(ids))==smoke_plan['candidate_cap']==10, 'Expected 10 unique smoke slots')
        require(all(i in slots and slots[i]['split']=='development' for i in ids), 'Invalid smoke slot scope')
        require(all(p in pool for r in recipes for p in r['pool_ids']), 'Unknown smoke evidence ID')
        kinds = Counter(slots[i]['strategy'] for i in ids)
        formats = sorted({pool[p]['source_format'] for r in recipes for p in r['pool_ids']})
        smoke = {'planned_slots':len(ids),'strategy_counts':dict(kinds),'source_formats':formats,
                 'missing_strategies':sorted(set(strategy)-set(kinds)), 'promoted_slots':0,
                 'note':'Planned coverage only; not live results or approval.'}
    return {'status':'offline_planning_only','pilot_approved':30,'final_target':300,
            'remaining_target_before_promotion':270,'slots_by_split':dict(splits),
            'slots_by_course':dict(courses),'slots_by_strategy':dict(strategy),'quota_rows':quota,
            'soft_remaining_targets':{d:{k:v['remaining'] for k,v in config['quotas'][d].items()} for d in ('language','difficulty')},
            'coverage_targets':config['quotas']['coverage_targets'],'smoke_plan':smoke,
            'bulk_dispatch_authorized':False,'gold_exported':False,'live_api_calls':0}
