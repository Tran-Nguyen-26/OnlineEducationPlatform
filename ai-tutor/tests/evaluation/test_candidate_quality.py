"""Quality gate tests: real original-source validator and synthetic data only."""
from collections import Counter
from copy import deepcopy
import json
from pathlib import Path

import pytest
from evaluation.generation.candidate_builder import BuiltCandidate, content_hash
from evaluation.generation.candidate_quality import (audit_candidates, adjudicate_pairs,
    require_review_ready, snapshot_candidates, QualityError)
from evaluation.generation.deduplication import (normalize_question, question_hash,
    EmbeddingIndex, scan_pairs, vector_cosine)
from evaluation.generation.run_state import file_hash
from evaluation.scripts import check_candidate_quality as cli
from test_candidate_builder import env, prepare, SCHEMA
from test_generation_cli import harness, run
from test_retry import config as retry_config


def dump(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False), encoding='utf-8')
    return path


def edit(b, **changes):
    c,p=deepcopy(b.case),deepcopy(b.provenance); c.update(changes); p['candidate_sha256']=content_hash(c)
    return BuiltCandidate(c,p)


@pytest.fixture
def quality(env,tmp_path):
    b,_,_,_,registry,docs=env
    b.config['validation']={'mode':'draft','final_mode':'golden','exact_normalization':'NFC_casefold_whitespace',
        'semantic_similarity_threshold':None,**dict.fromkeys(('require_zero_errors','require_warning_resolution','check_against_frozen_pilot','check_all_splits','near_duplicate_review_required','family_split_isolation'),True)}
    core=[{**d.metadata,'relative_path':d.path.name} for d in docs.values() if not d.fixture]
    registry['documents']=[{**d.metadata,'relative_path':d.path.name} for d in docs.values() if d.fixture]
    manifest=dump(tmp_path/'manifest.json',{'corpus_version':'1.0.0','status':'frozen','documents':core,'document_count':len(core),'expected_documents':len(core),'format_counts':dict(Counter(r['format'] for r in core)),'errors':{}})
    reg=dump(tmp_path/'registry.json',registry)
    s,r=prepare(env,indices=(2,)); pilot=b.build(s,r,candidate_attempt=1).case
    pilot.update(id='ML-Q001',case_family_id='ML-F001',split='pilot',question='What is gamma?',review_status='approved',reviewer_id='owner',review_notes='Reviewed synthetic pilot.')
    pp=dump(tmp_path/'pilot.jsonl',pilot)
    b.config['inputs'].update(pilot_sha256=file_hash(pp),pilot_count=1)
    s,r=prepare(env); a=b.build(s,r,candidate_attempt=1)
    artifacts={'pilot':pp,'schema':SCHEMA,'manifest':manifest,'registry':reg}
    def audit(candidates,**kwargs):return audit_candidates(candidates,builder=b,artifacts=artifacts,private_dir=tmp_path,**kwargs)
    return audit,a,pilot,b,artifacts


def test_real_validator_pass_and_mock_gate(quality):
    audit,a,_,_,_=quality; r=audit([a]); assert r['status']=='ready_for_human_review',r
    assert r['validation']=={'cases':2,'valid_cases':2,'evidence_checked':2,'errors':0,'warnings':0}
    assert r['contains_mock_candidates'] and r['approved_slots']==0 and not r['candidates'][0]['gold_eligible']
    require_review_ready(r,allow_mock_inspection=True)
    with pytest.raises(QualityError):require_review_ready(r)
    assert 'Alpha principle.' not in json.dumps(r)


def test_empty_and_incomplete(quality):
    audit,a,_,_,_=quality
    assert audit([])['status']=='empty'
    assert audit([a],unresolved=['pending'])['status']=='incomplete'


def test_exact_pilot_duplicate(quality):
    audit,a,p,_,_=quality
    r=audit([edit(a,question='  '+p['question'].upper()+'  ')])
    assert r['status']=='blocked' and 'EXACT_QUESTION' in {i['code'] for i in r['issues']}


def test_cross_split_family(quality):
    audit,a,p,_,_=quality
    r=audit([edit(a,case_family_id=p['case_family_id'])])
    assert r['status']=='blocked' and 'FAMILY_LEAKAGE' in {i['code'] for i in r['issues']}


def test_duplicate_ids_and_active_slot(quality):
    audit,a,_,_,_=quality
    assert 'DUPLICATE_CANDIDATE_ID' in {i['code'] for i in audit([a,a])['issues']}
    assert 'MULTIPLE_ACTIVE_SLOT_CANDIDATES' in {i['code'] for i in audit([a,a])['issues']}


@pytest.mark.parametrize('field,value',[('review_status','approved'),('question_type','conceptual'),('split','test'),('corpus_version','2.0.0'),('reference_evidence',[])])
def test_invalid_case_blocks(quality,field,value):
    audit,a,_,_,_=quality; assert audit([edit(a,**{field:value})])['status']=='blocked'


def test_tampered_candidate_hash(quality):
    audit,a,_,_,_=quality; a.case['question']='Changed'; assert audit([a])['status']=='blocked'


def test_tampered_pool_mapping(quality):
    audit,a,_,_,_=quality; a.provenance['pool_mapping'][0]['excerpt_sha256']='f'*64
    assert audit([a])['status']=='blocked'


def test_original_source_modified(quality):
    audit,a,_,_,files=quality; (files['manifest'].parent/'ML-001.md').write_text('changed')
    r=audit([a]); assert r['status']=='blocked' and r['validation']['errors']>0


def test_frozen_pilot_modified(quality):
    audit,a,_,_,files=quality; files['pilot'].write_text('{}')
    with pytest.raises(QualityError):audit([a])


def test_policy_fail_closed(quality):
    audit,a,_,b,_=quality;b.config['validation']['check_all_splits']=False
    with pytest.raises(QualityError):audit([a])


def test_near_duplicate_and_adjudication(quality):
    audit,a,p,_,_=quality; r=audit([edit(a,question='What is gamma now?')]); assert r['status']=='needs_duplicate_review',r
    rows=[{'left_id':m['left_id'],'right_id':m['right_id'],'decision':'distinct','notes':'Different intent checked.'} for m in r['pairs'] if m['severity']=='review']
    decisions={'audit_sha256':content_hash(r),'reviewer_id':'owner','pairs':rows}
    ready=adjudicate_pairs(r,decisions); require_review_ready(ready,allow_mock_inspection=True)
    with pytest.raises(QualityError):require_review_ready(ready)
    with pytest.raises(QualityError):adjudicate_pairs(r,{**decisions,'audit_sha256':'x'})
    with pytest.raises(QualityError):adjudicate_pairs(r,{**decisions,'pairs':[]})
    for x in rows:x['decision']='related'
    assert adjudicate_pairs(r,decisions)['status']=='blocked'


def case(cid,question,split='development',family=None):
    return {'id':cid,'question':question,'split':split,'case_family_id':family or cid,'reference_evidence':[]}


def test_normalization_preserves_vietnamese_diacritics():
    assert normalize_question('  ĐA\u0301P\tÁN  ')=='đáp án'
    assert normalize_question('ma')!=normalize_question('má')


def test_exact_and_family_pair_flags():
    rows=[case('a','Same?',split='pilot',family='F'),case('b',' SAME? ',family='F')]
    matches,stats=scan_pairs(rows,{'b'}); assert matches[0].severity=='error' and {'EXACT_QUESTION','FAMILY_LEAKAGE'}<=set(matches[0].reasons)
    assert stats['comparisons']==1


def test_cross_split_and_candidate_pairs():
    rows=[case('a','one',split='pilot'),case('b','two',split='pilot'),case('c','two',split='test'),case('d','two')]
    matches,stats=scan_pairs(rows,{'c','d'}); assert stats['comparisons']==5 and len(matches)==3


def payload(cases):
    return {'version':'0.1.0','model':'synthetic-vectors','rows':[{'case_id':c['id'],'question_sha256':question_hash(c['question']),'vector':[1.,0.]} for c in cases]}


def test_semantic_cross_language():
    rows=[case('a','What is hashing?',split='pilot'),case('b','Băm là gì?',split='test')]
    e=EmbeddingIndex(payload(rows),rows)
    m,s=scan_pairs(rows,{'b'},embeddings=e,semantic_threshold=.85)
    assert m[0].semantic_similarity==1 and 'SEMANTIC_NEAR_DUPLICATE' in m[0].reasons
    assert m[0].severity=='review' and s['semantic_status']=='threshold_applied'
    _,s=scan_pairs(rows,{'b'},embeddings=e); assert s['semantic_status']=='advisory_only'
    assert vector_cosine([1,0],[-1,0])==-1


@pytest.mark.parametrize('bad',['stale','missing','duplicate','dimension','zero','nan'])
def test_invalid_embeddings(bad):
    rows=[case('a','a'),case('b','b')]; p=payload(rows)
    if bad=='stale':p['rows'][0]['question_sha256']='x'
    if bad=='missing':p['rows'].pop()
    if bad=='duplicate':p['rows'].append(p['rows'][0])
    if bad=='dimension':p['rows'][0]['vector']=[1]
    if bad=='zero':p['rows'][0]['vector']=[0,0]
    if bad=='nan':p['rows'][0]['vector']=[float('nan'),0]
    with pytest.raises(ValueError):EmbeddingIndex(p,rows)


def test_threshold_requires_vectors():
    with pytest.raises(ValueError):scan_pairs([case('a','a'),case('b','b')],{'b'},semantic_threshold=.9)


def test_checkpoint_snapshot_read_only(harness):
    _,_,state=harness; run(harness,count=2)
    a,u,d=snapshot_candidates(state); assert len(a)==2 and not u
    assert snapshot_candidates(state)[2]==d and state.limiter.summary('run')['run_attempts']==2
