from copy import deepcopy
import json
from collections import Counter

import pytest
import yaml

from evaluation.generation.quota_planner import build_plan, load_config, load_pilot, sha256


@pytest.fixture
def config():
    # Synthetic test configuration, independent of private source files.
    from evaluation.generation.quota_planner import CATEGORIES, PREFIX
    table = {}
    for course in PREFIX:
        table[course] = {cat: {'target': 10, 'pilot': 1, 'development': 4, 'test': 5} for cat in CATEGORIES}
    return {'config_version': '0.1.1', 'status': 'approved_for_implementation',
            'inputs': {'schema_version':'0.2.1','corpus_version':'1.0.0','pilot_count':30,
                       'require_frozen_corpus':True,'verify_source_checksums':True},
            'authoring': {'approved_target':300,'remaining_approved_target':270,'split_targets':{'pilot':30,'development':120,'test':150},
                          'generation_method':'llm_assisted','initial_review_status':'pending','human_review_required':True,'primary_reviewer_role':'project_owner','require_primary_reviewer_approval':True},
            'quotas': {'course_category':table,'difficulty':{'easy':{'target':90,'pilot':12,'remaining':78}, 'medium':{'target':150,'pilot':15,'remaining':135}, 'hard':{'target':60,'pilot':3,'remaining':57}},
                       'language':{'vi':{'target':210,'pilot':21,'remaining':189}, 'en':{'target':90,'pilot':9,'remaining':81}},
                       'coverage_targets':{},'allow_automatic_quota_changes':False},
            'generation':{'strategies':{'evidence_based':list(CATEGORIES[:3]+(CATEGORIES[5],)), 'multi_evidence_based':list(CATEGORIES[3:5]), 'scenario_based':list(CATEGORIES[6:])}},
            'evidence':{'require_exact_locator':True,'require_source_hash':True,'isolate_security_sources':True,'allow_model_generated_excerpts':False,'exclude_missing_image_dependent_spans':True,'llm_may_select_ids_only':True}}


@pytest.fixture
def pilot(config, tmp_path):
    cases = []
    for course, cells in config['quotas']['course_category'].items():
        for cat in cells:
            i = len(cases)
            lang = 'vi' if i < 21 else 'en'
            cases.append({'id':f'Q{i}', 'case_family_id':f'F{i//2}', 'course_id':course, 'question_type':cat,
                          'difficulty':'easy' if i<12 else 'medium' if i<27 else 'hard',
                          'question_language':lang,'answer_language':lang,'split':'pilot','schema_version':'0.2.1','corpus_version':'1.0.0','review_status':'approved','generation_method':'llm_assisted'})
    p = tmp_path/'pilot.jsonl'
    p.write_bytes(''.join(json.dumps(c)+'\n' for c in cases).encode())
    config['inputs']['pilot_sha256'] = sha256(p.read_bytes())
    return p, cases


def test_plan(config,pilot):
    p,cases=pilot
    assert load_pilot(p,config)==cases
    plan=build_plan(config,cases)
    assert plan == build_plan(config,cases)
    assert len(plan['slots'])==270
    assert len({s['slot_id'] for s in plan['slots']})==270
    assert Counter(s['split'] for s in plan['slots'])=={'development':120,'test':150}
    assert len(plan['excluded_pilot_family_ids'])==15
    assert all('difficulty' not in s and 'id' not in s and s['status']=='unfilled' for s in plan['slots'])


def test_hash_mismatch(config,pilot):
    p,_=pilot
    p.write_bytes(p.read_bytes()+b'\n')
    with pytest.raises(ValueError,match='SHA-256 mismatch'): load_pilot(p,config)


@pytest.mark.parametrize('field,value',[('split','test'),('review_status','pending'),('generation_method','manual'),('schema_version','0.2.0'),('answer_language','en')])
def test_pilot_policy(config,pilot,field,value):
    p,cases=pilot
    cases[0][field]=value
    p.write_bytes(''.join(json.dumps(c)+'\n' for c in cases).encode())
    config['inputs']['pilot_sha256']=sha256(p.read_bytes())
    with pytest.raises(ValueError): load_pilot(p,config)


@pytest.mark.parametrize('field,value',[('pilot',0),('development',3),('test',True),('target',-1)])
def test_bad_quota(config,pilot,field,value):
    config['quotas']['course_category']['machine-learning']['direct_factual'][field]=value
    with pytest.raises(ValueError): build_plan(config,pilot[1])


def test_soft_quota_mismatch(config,pilot):
    config['quotas']['language']['vi']['pilot']=20
    with pytest.raises(ValueError): build_plan(config,pilot[1])


def test_duplicate_yaml(tmp_path):
    p=tmp_path/'bad.yaml';p.write_text('status: a\nstatus: b\n')
    with pytest.raises(ValueError,match='Duplicate YAML'): load_config(p)


def test_approved_config(config,tmp_path):
    p=tmp_path/'config.yaml';p.write_text(yaml.safe_dump(config))
    assert load_config(p)==config
    config['status']='draft_pending_review';p.write_text(yaml.safe_dump(config))
    with pytest.raises(ValueError,match='Approve'): load_config(p)


def test_owner_review_required(config,tmp_path):
    config['authoring']['primary_reviewer_role']='peer'
    p=tmp_path/'config.yaml';p.write_text(yaml.safe_dump(config))
    with pytest.raises(ValueError,match='review policy'): load_config(p)
