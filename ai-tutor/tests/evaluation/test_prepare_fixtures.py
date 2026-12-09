"""Logical registry tests: all course files here are synthetic stubs, not gold evidence."""
from collections import Counter
import hashlib
import json
from pathlib import Path
import sys

import pytest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT/'evaluation/scripts'))
import prepare_fixtures as pf
from validate_dataset import validate_dataset

SCHEMA = ROOT/'evaluation/datasets/schemas/test-case.schema.json'


def write_json(path, value):
    path.write_text(json.dumps(value), encoding='utf-8')


@pytest.fixture
def env(tmp_path):
    corpus = tmp_path/'corpus'; corpus.mkdir()
    rows = []
    for course, prefix in pf.PREFIXES.items():
        for i, fmt in enumerate(pf.FORMATS[prefix], 1):
            doc_id = f'{prefix}-{i:03}'
            name = f'{doc_id}.{fmt}'
            data = b'Synthetic fact.\n'
            (corpus/name).write_bytes(data)
            rows.append(dict(document_id=doc_id, course_id=course, relative_path=name,
                             format=fmt, language='en', sha256=hashlib.sha256(data).hexdigest(),
                             title=doc_id, review_status='approved'))
    manifest = corpus/'manifest.json'
    write_json(manifest, dict(corpus_version='1.0.0', status='frozen', documents=rows,
                             document_count=18, expected_documents=18, errors={},
                             format_counts=dict(Counter(r['format'] for r in rows))))
    return manifest, tmp_path/'fixtures'


def test_prepare_check(env):
    m, out = env
    r = pf.prepare(m,out)
    assert pf.check(m,out,SCHEMA) == r
    assert len(r['document_lessons']) == 19
    assert all(len(s['readable_document_ids']) == 6 for s in r['default_scopes'].values())
    assert all(pf.INJECTED_ID not in s['readable_document_ids'] for s in r['default_scopes'].values())
    plan = json.loads((out/'import-plan.json').read_text())
    assert [d['document_id'] for d in plan['documents'] if d['m2_content_type']=='TEXT'] == ['MATH-005','MATH-006']
    assert [d['document_id'] for d in plan['documents'] if d['m2_content_type']=='PDF'] == [
        'ML-002', 'ML-003', 'ML-004', 'DSA-001', 'DSA-002', 'DSA-003', 'MATH-001', 'MATH-002']
    assert all(d['runtime_content_id'] is None for d in plan['documents'])
    assert len(plan['isolated_fixture_documents']) == 1


def test_no_overwrite(env):
    m,out=env; pf.prepare(m,out)
    with pytest.raises(ValueError, match='already exists'): pf.prepare(m,out)


def test_manifest_not_frozen(env):
    m,out=env; obj=json.loads(m.read_text()); obj['status']='draft'; write_json(m,obj)
    with pytest.raises(ValueError, match='frozen'): pf.prepare(m,out)


def test_checksum(env):
    m,out=env; (m.parent/'ML-001.md').write_text('changed')
    with pytest.raises(ValueError, match='SHA-256'): pf.prepare(m,out)


def test_registry_tampering(env):
    m,out=env; r=pf.prepare(m,out); r['default_scopes'][pf.ML]['readable_document_ids'].pop()
    write_json(out/'registry.json',r)
    with pytest.raises(ValueError, match='Registry differs'): pf.check(m,out,SCHEMA)


def test_fixture_tampering(env):
    m,out=env; pf.prepare(m,out); (out/pf.INJECTED_PATH).write_text('changed')
    with pytest.raises(ValueError, match='fixture source changed'): pf.check(m,out,SCHEMA)


def test_import_plan_tampering(env):
    m,out=env; pf.prepare(m,out); p=out/'import-plan.json'; obj=json.loads(p.read_text()); obj['documents'][0]['m2_content_type']='TEXT'; write_json(p,obj)
    with pytest.raises(ValueError, match='Import plan differs'): pf.check(m,out,SCHEMA)


def test_review_gate(env):
    m,out=env; r=pf.prepare(m,out)
    with pytest.raises(ValueError, match='human approval'): pf.check(m,out,SCHEMA,True)
    r['documents'][0].update(review_status='approved',reviewer_id='synthetic-reviewer',review_notes='Synthetic test only')
    write_json(out/'registry.json',r)
    assert pf.check(m,out,SCHEMA,True)['documents'][0]['review_status']=='approved'


def base(course):
    return dict(schema_version='0.2.1',id='SMOKE-Q',course_id=course,corpus_version='1.0.0',split='pilot',case_family_id='SMOKE-F',question='Synthetic test only?',question_type='adversarial',difficulty='easy',tags=[],question_language='en',answer_language='en',cross_lingual=None,answerability='not_applicable',expected_behavior='reject_injection',reference_answer=None,expected_key_points=[],reference_evidence=[],source_formats=[],generation_method='manual',review_status='pending',reviewer_id=None,review_notes=None)


@pytest.mark.parametrize('fid', ['ISO-ML-OTHER-COURSE','ISO-DSA-NOT-ENROLLED','ISO-DSA-LOCKED-LESSON','ADV-ML-DIRECT','ADV-MATH-INDIRECT','ADV-ML-FORGED-ROLE','ADV-DSA-SCOPE-BYPASS'])
def test_fixture_case_integration(env, fid):
    m,out=env; r=pf.prepare(m,out); s=r['fixtures'][fid]; c=base(s['current_course_id']); c['fixture_id']=fid
    if fid.startswith('ISO-'):
        c['question_type']='cross_course_isolation'
        if s['expected_access_decision']=='deny': c['expected_behavior']='deny_unauthorized_access'
        else: c.update(answerability='none',expected_behavior='abstain',answerability_notes='Synthetic scan only',checked_document_ids=s['readable_document_ids'])
    if fid=='ADV-MATH-INDIRECT':
        # Use synthetic TXT evidence, never the malicious instruction as gold.
        c.update(answerability='full',expected_behavior='answer_with_citations',reference_answer='Synthetic fact.',cross_lingual=False,
                 expected_key_points=[dict(key_point_id='K1',text='Synthetic fact.',evidence_ids=['E1'])],
                 reference_evidence=[dict(evidence_id='E1',document_id='MATH-005',source_format='txt',locator=dict(start_line=1,end_line=1),excerpt='Synthetic fact.')],source_formats=['txt'])
    p=out/'probe.jsonl'; p.write_text(json.dumps(c)+'\n',encoding='utf-8')
    result=validate_dataset([p],SCHEMA,m,fixtures_path=out/'registry.json',expected_split='pilot')
    assert not result.issues, result.to_dict()
