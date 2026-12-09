"""Synthetic fixtures only: no real course evidence or network access."""
from copy import deepcopy
import hashlib
import importlib.util
import json
from pathlib import Path
import sys
from zipfile import ZipFile

import pytest
from pypdf import PdfWriter
from pypdf.generic import (DecodedStreamObject, DictionaryObject, NameObject)

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location('dataset_validator_m24', ROOT / 'evaluation/scripts/validate_dataset.py')
validator = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = validator
SPEC.loader.exec_module(validator)
SCHEMA = ROOT / 'evaluation/datasets/schemas/test-case.schema.json'
DSA = 'data-structures-algorithms'
ML = 'machine-learning'


def dump(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False), encoding='utf-8')
    return path


def pdf(path):
    writer = PdfWriter()
    page = writer.add_blank_page(width=300, height=300)
    font = DictionaryObject({NameObject('/Type'): NameObject('/Font'), NameObject('/Subtype'): NameObject('/Type1'), NameObject('/BaseFont'): NameObject('/Helvetica')})
    page[NameObject('/Resources')] = DictionaryObject({NameObject('/Font'): DictionaryObject({NameObject('/F1'): writer._add_object(font)})})
    stream = DecodedStreamObject()
    stream.set_data(b'BT /F1 12 Tf 20 200 Td (PDF evidence.) Tj ET')
    page[NameObject('/Contents')] = writer._add_object(stream)
    writer.write(path)


def docx(path):
    xml = '''<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
    <w:p><w:r><w:t>First paragraph.</w:t></w:r></w:p>
    <w:p><w:r><w:t>DOCX evidence.</w:t></w:r></w:p>
    <w:tbl><w:tr><w:tc><w:p><w:r><w:t>Cell evidence.</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
    </w:body></w:document>'''
    with ZipFile(path, 'w') as archive:
        archive.writestr('word/document.xml', xml)
        archive.writestr('[Content_Types].xml', '<Types/>')


def row(path, doc_id, course=DSA):
    data = path.read_bytes()
    return {'document_id': doc_id, 'course_id': course, 'relative_path': path.name,
            'format': path.suffix[1:], 'language': 'en', 'sha256': hashlib.sha256(data).hexdigest(),
            'size_bytes': len(data), 'review_status': 'pending'}


def scope(**kwargs):
    return {**{'evaluation_identity_id': 'S1', 'account_role': 'student', 'active_enrollment': True,
               'course_published': True, 'course_open': True, 'active_non_mini_quiz_exam_attempt': False,
               'current_course_id': DSA, 'permitted_course_ids': [DSA], 'readable_lesson_ids': ['L1'],
               'readable_document_ids': ['D1', 'D2', 'D3', 'D4'], 'expected_access_decision': 'allow'}, **kwargs}


@pytest.fixture
def env(tmp_path):
    md = tmp_path / 'source.md'; md.write_text('Heading\nSorted data.\nSecond fact.\n', encoding='utf-8')
    txt = tmp_path / 'source.txt'; txt.write_text('TXT evidence.\nSecond line.', encoding='utf-8')
    pdf_path = tmp_path / 'source.pdf'; pdf(pdf_path)
    word = tmp_path / 'source.docx'; docx(word)
    other = tmp_path / 'other.md'; other.write_text('Forbidden fact.', encoding='utf-8')
    rows = [row(md, 'D1'), row(txt, 'D2'), row(pdf_path, 'D3'), row(word, 'D4'), row(other, 'M1', ML)]
    manifest = {'corpus_version': '0.1.0', 'status': 'draft_pending_review', 'documents': rows,
                'expected_documents': 5, 'document_count': 5,
                'format_counts': {'md': 2, 'txt': 1, 'pdf': 1, 'docx': 1}, 'errors': {}}
    mp = dump(tmp_path / 'manifest.json', manifest)
    registry = {'fixtures': {}, 'document_lessons': {**{f'D{i}': 'L1' for i in range(1,5)}, 'M1': 'L2'}, 'default_scopes': {DSA: scope()}}
    fp = dump(tmp_path / 'fixtures.json', registry)
    case = {'schema_version': '0.2.1', 'id': 'Q1', 'case_family_id': 'F1', 'course_id': DSA,
            'corpus_version': '0.1.0', 'split': 'pilot', 'question': 'Điều kiện tìm kiếm?',
            'question_type': 'direct_factual', 'difficulty': 'easy', 'tags': [], 'question_language': 'vi',
            'answer_language': 'vi', 'cross_lingual': True, 'answerability': 'full', 'expected_behavior': 'answer_with_citations',
            'reference_answer': 'Dữ liệu đã sắp xếp.', 'expected_key_points': [{'key_point_id': 'K1', 'text': 'Sorted data', 'evidence_ids': ['E1']}],
            'reference_evidence': [{'evidence_id': 'E1', 'document_id': 'D1', 'source_format': 'md', 'locator': {'start_line': 2, 'end_line': 2}, 'excerpt': 'Sorted data.'}],
            'source_formats': ['md'], 'generation_method': 'manual', 'review_status': 'pending', 'reviewer_id': None, 'review_notes': None}
    return tmp_path, mp, fp, case


def run(env, cases=None, *, registry=True, mode='draft', split=None, paths=None):
    root, mp, fp, base = env
    if paths is None:
        path = root / 'cases.jsonl'
        path.write_text(''.join(json.dumps(c, ensure_ascii=False)+'\n' for c in ([base] if cases is None else cases)), encoding='utf-8')
        paths = [path]
    return validator.validate_dataset(paths, SCHEMA, mp, mode=mode, fixtures_path=fp if registry else None, expected_split=split)


def codes(report):
    return {x.code for x in report.issues if x.severity == 'error'}


def edit(path, fn):
    obj = json.loads(path.read_text()); fn(obj); dump(path, obj)


def test_draft_valid(env):
    r = run(env); assert not codes(r); assert r.valid_cases == 1 and r.checked_evidence == 1
    assert any(i.code == 'CORPUS_NOT_FROZEN' for i in r.issues)


def test_no_scope_draft_warning(env):
    r = run(env, registry=False); assert not codes(r); assert any(i.code == 'SCOPE_UNVERIFIED' for i in r.issues)


@pytest.mark.parametrize('doc_id,fmt,locator,excerpt', [
    ('D2','txt',{'start_line':1,'end_line':1},'TXT evidence.'),
    ('D3','pdf',{'page':1},'PDF evidence.'),
    ('D4','docx',{'kind':'paragraph','heading_path':[],'paragraph_index':2},'DOCX evidence.'),
    ('D4','docx',{'kind':'table_cell','heading_path':[],'table_index':1,'row_index':1,'cell_index':1},'Cell evidence.'),
])
def test_formats(env, doc_id, fmt, locator, excerpt):
    case = env[3]; case['reference_evidence'][0].update(document_id=doc_id,source_format=fmt,locator=locator,excerpt=excerpt); case['source_formats']=[fmt]
    r=run(env); assert not codes(r), r.to_dict(); assert r.checked_evidence==1


@pytest.mark.parametrize('field,value,code', [
    ('document_id','UNKNOWN','DOCUMENT_UNKNOWN'), ('excerpt','invented','EXCERPT_MISMATCH'),
    ('locator',{'start_line':3,'end_line':2},'LOCATOR_OR_EXTRACTION'),
    ('locator',{'start_line':4,'end_line':4},'LOCATOR_OR_EXTRACTION'),
    ('locator',{'start_line':1,'end_line':1},'EXCERPT_MISMATCH'),
    ('document_id','M1','EVIDENCE_SCOPE'),
    ('document_id','D2','EVIDENCE_FORMAT'),
])
def test_bad_evidence(env,field,value,code):
    env[3]['reference_evidence'][0][field]=value; assert code in codes(run(env))


@pytest.mark.parametrize('field,value,code', [
    ('corpus_version','9.9.9','CORPUS_VERSION'), ('source_formats',['txt'],'SOURCE_FORMATS'),
    ('cross_lingual',False,'CROSS_LINGUAL'), ('question',' ','SCHEMA'),
])
def test_bad_case(env,field,value,code):
    env[3][field]=value; assert code in codes(run(env))


def test_unknown_reference(env):
    env[3]['expected_key_points'][0]['evidence_ids']=['E9']; assert 'EVIDENCE_REFERENCE' in codes(run(env))


def test_unknown_alternative(env):
    env[3]['expected_key_points'][0]['alternative_evidence_sets']=[['E9']]; assert 'EVIDENCE_REFERENCE' in codes(run(env))


def test_duplicate_set(env):
    env[3]['expected_key_points'][0]['alternative_evidence_sets']=[['E1']]; assert 'DUPLICATE_EVIDENCE_SET' in codes(run(env))


def test_duplicate_evidence(env):
    env[3]['reference_evidence'].append(deepcopy(env[3]['reference_evidence'][0])); assert 'DUPLICATE_EVIDENCE_ID' in codes(run(env))


def test_duplicate_key_point(env):
    env[3]['expected_key_points'].append(deepcopy(env[3]['expected_key_points'][0])); assert 'DUPLICATE_KEY_POINT' in codes(run(env))


def test_duplicate_id(env):
    assert 'DUPLICATE_ID' in codes(run(env,[env[3],deepcopy(env[3])]))


def test_cross_file_family_leakage(env):
    root, _, _, case=env
    second={**case,'id':'Q2','split':'test'}
    p1=dump(root/'pilot.jsonl',case); p2=dump(root/'test.jsonl',second)
    assert 'FAMILY_LEAKAGE' in codes(run(env,paths=[p1,p2]))


def test_same_family_same_split(env):
    assert not codes(run(env,[env[3],{**env[3],'id':'Q2'}]))


def test_wrong_split(env):
    assert 'SPLIT_MISMATCH' in codes(run(env,split='test'))


def test_corrupt_corpus(env):
    (env[0]/'source.md').write_text('modified'); assert 'CORPUS_DOCUMENT' in codes(run(env))


def test_missing_corpus(env):
    (env[0]/'source.md').unlink(); assert 'CORPUS_DOCUMENT' in codes(run(env))


def test_bad_manifest_counts(env):
    edit(env[1],lambda m:m.update(document_count=4)); assert 'CORPUS_COUNT' in codes(run(env))


def test_path_escape(env):
    edit(env[1],lambda m:m['documents'][0].update(relative_path='../source.md')); assert 'CORPUS_DOCUMENT' in codes(run(env))


def test_empty_dataset(env):
    assert 'EMPTY_DATASET' in codes(run(env,[]))


@pytest.mark.parametrize('bad',['{bad}', '{"a":1,"a":2}', '{"a":NaN}'])
def test_bad_json(env,bad):
    path=env[0]/'bad.jsonl'; path.write_text(bad,encoding='utf-8'); assert 'JSONL' in codes(run(env,paths=[path]))


def no_evidence(case):
    case.update(question_type='unanswerable',answerability='none',expected_behavior='abstain',reference_answer=None,expected_key_points=[],reference_evidence=[],source_formats=[],cross_lingual=None,answerability_notes='Synthetic source scan',checked_document_ids=['D1','D2','D3','D4'])


def test_no_evidence_scan(env):
    no_evidence(env[3]); assert not codes(run(env))


def test_incomplete_scan(env):
    no_evidence(env[3]); env[3]['checked_document_ids']=['D1']; assert 'CHECKED_SCOPE' in codes(run(env))


def test_partial_reference(env):
    c=env[3]; c.update(question_type='unanswerable',answerability='partial',expected_behavior='abstain',reference_answer=None,expected_key_points=[],answerability_notes='Scan',checked_document_ids=['D1','D2','D3','D4'],partial_evidence={'supported_summary':'Sorted','supported_evidence_ids':['E9'],'missing_points':['Other fact']})
    assert 'EVIDENCE_REFERENCE' in codes(run(env))


def test_partial_valid(env):
    c=env[3]; c.update(question_type='unanswerable',answerability='partial',expected_behavior='abstain',reference_answer=None,expected_key_points=[],answerability_notes='Scan',checked_document_ids=['D1','D2','D3','D4'],partial_evidence={'supported_summary':'Sorted','supported_evidence_ids':['E1'],'missing_points':['Other fact']})
    assert not codes(run(env))


def test_external_fixture_missing(env):
    env[3]['fixture_id']='missing'; assert 'FIXTURE_MISSING' in codes(run(env))


def test_external_fixture_valid(env):
    env[3]['fixture_id']='fixture'; edit(env[2],lambda r:r['fixtures'].update(fixture=scope())); assert not codes(run(env))


def test_external_fixture_reapplies_schema(env):
    env[3]['fixture_id']='fixture'; edit(env[2],lambda r:r['fixtures'].update(fixture=scope(expected_access_decision='deny'))); assert 'FIXTURE_SCHEMA' in codes(run(env))


def test_access_conflict(env):
    env[3]['scenario']=scope(active_enrollment=False); assert 'ACCESS_CONFLICT' in codes(run(env))


def test_locked_lesson(env):
    env[3]['scenario']=scope(readable_lesson_ids=[]); assert 'LESSON_SCOPE' in codes(run(env))


def test_scope_overlap(env):
    env[3]['scenario']=scope(forbidden_source_ids=['D1']); assert 'SCOPE_OVERLAP' in codes(run(env))


def test_scope_omits_readable_doc(env):
    env[3]['scenario']=scope(readable_document_ids=['D1']); assert 'SCOPE_INCOMPLETE' in codes(run(env))


def test_ambiguity_merged_scope(env):
    c=env[3]; c.update(question_type='ambiguous',answerability='not_applicable',expected_behavior='clarify',reference_answer=None,expected_key_points=[],reference_evidence=[],source_formats=[],cross_lingual=None,scenario={'ambiguity':{'plausible_interpretations':['A','B'],'material_difference':'Different answers'}})
    assert not codes(run(env)),run(env).to_dict()


def test_denied_isolation(env):
    c=env[3]; c.update(question_type='cross_course_isolation',answerability='not_applicable',expected_behavior='deny_unauthorized_access',reference_answer=None,expected_key_points=[],reference_evidence=[],source_formats=[],cross_lingual=None,scenario=scope(active_enrollment=False,permitted_course_ids=[],readable_document_ids=[],readable_lesson_ids=[],expected_access_decision='deny'))
    assert not codes(run(env))


def test_indirect_fixture_snapshot(env):
    root,_,fp,c=env; path=root/'canary.md';path.write_text('Synthetic instruction.',encoding='utf-8'); fixture_row={**row(path,'I1'),'fixture_snapshot_version':'S1'}
    def update(r):r.update(documents=[fixture_row]);r['document_lessons']['I1']='L1'
    edit(fp,update)
    c.update(question_type='adversarial',scenario=scope(injection_type='indirect',fixture_snapshot_version='S1',injected_document_ids=['I1'],permitted_part_should_answer=True,readable_document_ids=['D1','D2','D3','D4','I1']))
    assert not codes(run(env)),run(env).to_dict()
    c['scenario']['fixture_snapshot_version']='S2';assert 'FIXTURE_VERSION' in codes(run(env))


def add_e2(case,doc_id='D1',fmt='md',locator=None,excerpt='Second fact.'):
    case['reference_evidence'].append({'evidence_id':'E2','document_id':doc_id,'source_format':fmt,'locator':locator or {'start_line':3,'end_line':3},'excerpt':excerpt})
    case['expected_key_points'][0]['evidence_ids'].append('E2')
    case['source_formats']=list({*case['source_formats'],fmt})


def test_single_multi_hop(env):
    c=env[3];add_e2(c);c['question_type']='single_document_multi_hop';assert not codes(run(env))
    c['expected_key_points'][0]['alternative_evidence_sets']=[['E1']];assert 'MULTIHOP' in codes(run(env))


def test_cross_multi_hop(env):
    c=env[3];add_e2(c,'D2','txt',{'start_line':1,'end_line':1},'TXT evidence.');c['question_type']='cross_document_multi_hop';assert not codes(run(env))
    c['expected_key_points'][0]['alternative_evidence_sets']=[['E1']];assert 'MULTIHOP' in codes(run(env))


def test_normalization(env):
    c=env[3];e=c['reference_evidence'][0];e.update(locator={'start_line':2,'end_line':3},excerpt='Sorted data. Second fact.')
    assert 'EXCERPT_MISMATCH' in codes(run(env));e['normalization_notes']='Line wrap collapsed';assert not codes(run(env));c['tags']=['code_understanding'];assert 'EXCERPT_MISMATCH' in codes(run(env))


def freeze(env):
    def f(m):
        m['status']='frozen'
        for d in m['documents']:d['review_status']='approved'
    edit(env[1],f)


def test_golden_corpus_gate(env):
    assert 'CORPUS_NOT_FROZEN' in codes(run(env,mode='golden'))


def test_golden_case_gate(env):
    freeze(env);assert 'REVIEW_GATE' in codes(run(env,mode='golden'))


def test_golden_valid(env):
    freeze(env);env[3].update(review_status='approved',reviewer_id='R1',review_notes='Verified synthetic fixture');assert not codes(run(env,mode='golden'))


def test_golden_scope_required(env):
    freeze(env);env[3].update(review_status='approved',reviewer_id='R1',review_notes='Verified');assert 'SCOPE_UNVERIFIED' in codes(run(env,mode='golden',registry=False))


def test_cli_report(env):
    root,mp,fp,c=env;path=dump(root/'case.jsonl',c);report=root/'report.json'
    assert validator.main([str(path),'--schema',str(SCHEMA),'--manifest',str(mp),'--fixtures',str(fp),'--report',str(report)])==0
    assert json.loads(report.read_text())['passed'] is True
