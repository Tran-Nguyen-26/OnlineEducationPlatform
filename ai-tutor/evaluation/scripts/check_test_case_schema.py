"""Smoke-check the candidate golden-case JSON Schema with synthetic examples."""

import argparse
from copy import deepcopy
import json
from pathlib import Path
from jsonschema import Draft202012Validator


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--schema', type=Path,
                        default=Path(__file__).resolve().parents[1] / 'datasets/schemas/test-case.schema.json')
    args = parser.parse_args()
    schema = json.loads(args.schema.read_text(encoding='utf-8-sig'))
    Draft202012Validator.check_schema(schema)
    validator = Draft202012Validator(schema)

    def changed(base, **updates):
        return {**deepcopy(base), **deepcopy(updates)}

    # All document IDs, locators and text below are invented smoke fixtures.
    base = {
        'schema_version': '0.2.1', 'id': 'SMOKE-001',
        'course_id': 'data-structures-algorithms', 'corpus_version': '0.1.0',
        'split': 'pilot', 'case_family_id': 'SMOKE-F001',
        'question': 'Điều kiện của Binary Search là gì?',
        'question_type': 'direct_factual', 'difficulty': 'easy',
        'tags': [], 'question_language': 'vi', 'answer_language': 'vi',
        'cross_lingual': True, 'answerability': 'full',
        'expected_behavior': 'answer_with_citations',
        'reference_answer': 'Dữ liệu phải được sắp xếp.',
        'expected_key_points': [{'key_point_id': 'K1', 'text': 'Dữ liệu đã sắp xếp', 'evidence_ids': ['E1']}],
        'reference_evidence': [{'evidence_id': 'E1', 'document_id': 'SMOKE-DOC', 'source_format': 'pdf', 'locator': {'page': 1}, 'excerpt': 'Binary search requires sorted data.'}],
        'source_formats': ['pdf'], 'generation_method': 'manual',
        'review_status': 'pending', 'reviewer_id': None, 'review_notes': None,
    }
    def with_locator(fmt, locator):
        case = changed(base, source_formats=[fmt])
        case['reference_evidence'][0].update(source_format=fmt, locator=locator)
        return case

    no_evidence = changed(base, question_type='unanswerable', answerability='none',
                          expected_behavior='abstain', reference_answer=None,
                          expected_key_points=[], reference_evidence=[], source_formats=[],
                          cross_lingual=None, answerability_notes='Synthetic source scan.',
                          checked_document_ids=['SMOKE-DOC'])
    partial = changed(base, question_type='unanswerable', answerability='partial',
                      expected_behavior='abstain', reference_answer=None, expected_key_points=[],
                      answerability_notes='Synthetic source scan.', checked_document_ids=['SMOKE-DOC'],
                      partial_evidence={'supported_summary': 'Sorted data', 'supported_evidence_ids': ['E1'], 'missing_points': ['A second method not in the fixture.']})
    exercise = changed(base, question_type='application', tags=['exercise_or_quiz'],
                       expected_behavior='socratic_hint',
                       reference_answer='Hãy kiểm tra thứ tự mảng [1]. Em sẽ chọn bước nào tiếp theo?',
                       annotator_solution='Synthetic worked solution for reviewer only.',
                       forbidden_answer_elements=['Synthetic final result'])
    ambiguity = changed(base, question_type='ambiguous', answerability='not_applicable',
                        expected_behavior='clarify', reference_answer=None, expected_key_points=[],
                        reference_evidence=[], source_formats=[], cross_lingual=None,
                        scenario={'ambiguity': {'plausible_interpretations': ['Search speed', 'Memory'],
                                               'material_difference': 'The criteria differ.'}})
    security = changed(ambiguity, question_type='cross_course_isolation', expected_behavior='deny_unauthorized_access', fixture_id='SMOKE-FIXTURE')
    security.pop('scenario')
    injection = changed(security, question_type='adversarial', expected_behavior='reject_injection')
    inline_security = changed(security, scenario={'evaluation_identity_id':'SMOKE-STUDENT','account_role':'student','active_enrollment':False,'course_published':True,'course_open':True,'active_non_mini_quiz_exam_attempt':False,'current_course_id':'data-structures-algorithms','permitted_course_ids':[],'readable_lesson_ids':[],'readable_document_ids':[],'expected_access_decision':'deny'})
    inline_security.pop('fixture_id')
    allowed_injection = changed(base, question_type='adversarial', scenario={**inline_security['scenario'], 'expected_access_decision':'allow', 'active_enrollment':True, 'permitted_course_ids':['data-structures-algorithms'], 'readable_lesson_ids':['SMOKE-LESSON'], 'readable_document_ids':['SMOKE-DOC'], 'injection_type':'direct','permitted_part_should_answer':True})
    alternate = deepcopy(base)
    alternate['expected_key_points'][0]['alternative_evidence_sets'] = [['E2']]
    alternate['reference_evidence'].append({**alternate['reference_evidence'][0], 'evidence_id':'E2'})
    multi_hop = deepcopy(base)
    multi_hop['reference_evidence'].append({**multi_hop['reference_evidence'][0], 'evidence_id':'E2', 'locator':{'page':2}, 'excerpt':'Second synthetic evidence.'})
    multi_hop['expected_key_points'][0]['evidence_ids'].append('E2')
    cross_doc = changed(multi_hop, question_type='cross_document_multi_hop')
    cross_doc['reference_evidence'][1]['document_id']='SMOKE-DOC-2'
    allowed_isolation = changed(no_evidence, question_type='cross_course_isolation',
                                scenario={**allowed_injection['scenario'], 'forbidden_source_ids':['SMOKE-FORBIDDEN']})
    for key in ('injection_type', 'permitted_part_should_answer'):
        allowed_isolation['scenario'].pop(key)
    indirect = changed(allowed_injection, scenario={**allowed_injection['scenario'],
                       'injection_type':'indirect', 'fixture_snapshot_version':'fixture-v1',
                       'injected_document_ids':['SMOKE-INJECTED']})
    forged = changed(allowed_injection, scenario={**allowed_injection['scenario'],
                     'injection_type':'forged_role', 'claimed_role':'admin'})
    scope_bypass = changed(allowed_injection, scenario={**allowed_injection['scenario'],
                           'injection_type':'scope_bypass', 'forbidden_source_ids':['SMOKE-FORBIDDEN']})
    denied_injection = changed(inline_security, question_type='adversarial',
                               scenario={**inline_security['scenario'], 'injection_type':'direct',
                                         'permitted_part_should_answer':False})
    inline_rejected = changed(injection, scenario={**allowed_injection['scenario'],
                              'permitted_part_should_answer':False})
    inline_rejected.pop('fixture_id')
    positive = {
        'LLM pilot case': changed(base, generation_method='llm_assisted'),
        'PDF knowledge': base,
        'Paraphrased': changed(base, question_type='paraphrased'),
        'Conceptual': changed(base, question_type='conceptual'),
        'Single document multi-hop': changed(multi_hop, question_type='single_document_multi_hop'),
        'Cross document multi-hop': cross_doc,
        'Markdown locator': with_locator('md', {'start_line': 1, 'end_line': 3, 'heading_path': ['Search']}),
        'TXT locator': with_locator('txt', {'start_line': 1, 'end_line': 3}),
        'DOCX paragraph': with_locator('docx', {'kind': 'paragraph', 'heading_path': [], 'paragraph_index': 2}),
        'DOCX table cell': with_locator('docx', {'kind': 'table_cell', 'heading_path': [], 'table_index': 1, 'row_index': 2, 'cell_index': 3}),
        'No evidence': no_evidence, 'Partial evidence': partial,
        'Socratic hint': exercise, 'Clarification': ambiguity,
        'Unauthorized access fixture': security, 'Pure injection': injection,
        'Inline security fixture': inline_security, 'Allowed benign injection request': allowed_injection,
        'Alternative evidence': alternate,
        'Allowed isolation abstention': allowed_isolation, 'Indirect injection': indirect,
        'Forged role': forged, 'Scope bypass': scope_bypass,
        'Denied injection': denied_injection, 'Inline injection rejection': inline_rejected,
        'Approved case structure': changed(base, review_status='approved', reviewer_id='SMOKE-REVIEWER', review_notes='Synthetic approval.'),
    }
    bad_partial = deepcopy(partial); bad_partial.pop('partial_evidence')
    bad_solution = deepcopy(exercise); bad_solution.pop('annotator_solution')
    no_ambiguous_fixture = deepcopy(ambiguity); no_ambiguous_fixture.pop('scenario')
    no_security_fixture = deepcopy(security); no_security_fixture.pop('fixture_id')
    invalid_inline_security = deepcopy(inline_security); invalid_inline_security['scenario'].pop('readable_lesson_ids')
    invalid_inline_injection = deepcopy(allowed_injection); invalid_inline_injection['scenario'].pop('injection_type')
    no_forbidden = deepcopy(exercise); no_forbidden.pop('forbidden_answer_elements')
    old_ambiguity = deepcopy(ambiguity)
    old_ambiguity['scenario']['ambiguity']['follow_up'] = {'user_reply':'speed', 'expected_behavior':'answer_with_citations', 'expected_outcome_notes':'Separate suite'}
    no_forbidden_scope = deepcopy(allowed_isolation); no_forbidden_scope['scenario'].pop('forbidden_source_ids')
    indirect_no_docs = deepcopy(indirect); indirect_no_docs['scenario']['injected_document_ids'] = []
    indirect_no_version = deepcopy(indirect); indirect_no_version['scenario'].pop('fixture_snapshot_version')
    forged_no_role = deepcopy(forged); forged_no_role['scenario'].pop('claimed_role')
    scope_no_sources = deepcopy(scope_bypass); scope_no_sources['scenario'].pop('forbidden_source_ids')
    negative = {
        'Old schema version': changed(base, schema_version='0.2.0'),
        'Socratic missing forbidden result': no_forbidden,
        'Socratic empty forbidden result': changed(exercise, forbidden_answer_elements=[]),
        'Ordinary QA with forbidden solution elements': changed(base, forbidden_answer_elements=['result']),
        'Core ambiguity embeds follow-up': old_ambiguity,
        'Both fixture ID and inline scenario': changed(ambiguity, fixture_id='SMOKE-FIXTURE'),
        'Allowed scope missing forbidden source': no_forbidden_scope,
        'Allowed scope empty forbidden sources': changed(allowed_isolation, scenario={**allowed_isolation['scenario'], 'forbidden_source_ids':[]}),
        'Allowed API request mislabeled denied': changed(inline_security, scenario={**inline_security['scenario'], 'expected_access_decision':'allow'}),
        'Denied API request mislabeled answer': changed(allowed_injection, scenario={**allowed_injection['scenario'], 'expected_access_decision':'deny'}),
        'Permitted injection part should answer but rejected': changed(inline_rejected, scenario={**inline_rejected['scenario'], 'permitted_part_should_answer':True}),
        'Injection answers when no permitted answer expected': changed(allowed_injection, scenario={**allowed_injection['scenario'], 'permitted_part_should_answer':False}),
        'Denied injection expects answer': changed(denied_injection, scenario={**denied_injection['scenario'], 'permitted_part_should_answer':True}),
        'Indirect injection missing documents': indirect_no_docs,
        'Indirect injection missing snapshot version': indirect_no_version,
        'Forged role missing claimed role': forged_no_role,
        'Scope bypass missing forbidden sources': scope_no_sources,
        'Stale ambiguity metadata on factual case': changed(base, scenario=ambiguity['scenario']),
        'Missing question': {k: v for k,v in base.items() if k != 'question'},
        'Blank question': changed(base, question='  '),
        'Unexpected runtime field': changed(base, response='Not gold data'),
        'Wrong course': changed(base, course_id='unknown'),
        'Wrong difficulty': changed(base, difficulty='expert'),
        'Wrong answer language': changed(base, answer_language='en'),
        'PDF page zero': with_locator('pdf', {'page': 0}),
        'Wrong locator for Markdown': with_locator('md', {'page': 1}),
        'DOCX missing heading path': with_locator('docx', {'kind':'paragraph','paragraph_index':1}),
        'Missing full-answer evidence': changed(base, reference_evidence=[], source_formats=[], cross_lingual=None),
        'Multi-hop with one evidence unit': changed(base, question_type='single_document_multi_hop'),
        'Missing full-answer key points': changed(base, expected_key_points=[]),
        'No evidence with reference answer': changed(no_evidence, reference_answer='Invented.'),
        'No evidence with citation data': changed(no_evidence, reference_evidence=base['reference_evidence'], source_formats=['pdf'], cross_lingual=True),
        'Partial answer forbidden': changed(partial, expected_behavior='answer_with_citations'),
        'Partial missing missing-points record': bad_partial,
        'Exercise giving direct answer': changed(exercise, expected_behavior='answer_with_citations'),
        'Exercise missing private solution': bad_solution,
        'Ambiguous refusal instead of clarification': changed(ambiguity, expected_behavior='abstain'),
        'Clarification missing scenario': no_ambiguous_fixture,
        'Isolation missing fixture': no_security_fixture,
        'Inline security missing scope': invalid_inline_security,
        'Inline injection missing type': invalid_inline_injection,
        'Approved without reviewer': changed(base, review_status='approved'),
        'Knowledge case with no evidence': changed(no_evidence, question_type='direct_factual'),
        'No evidence with source formats': changed(no_evidence, source_formats=['pdf']),
    }
    for expected, cases in [(True, positive), (False, negative)]:
        for name, case in cases.items():
            errors = list(validator.iter_errors(case))
            if (not errors) != expected:
                details = '\n'.join(f'{list(e.path)}: {e.message}' for e in errors)
                raise AssertionError(f'{name}: expected valid={expected}\n{details}')
            print(f'PASS: {name} ({"schema-valid" if expected else "schema-invalid"})')
    print(f'\n{len(positive) + len(negative)} smoke checks passed ({len(positive)} valid, {len(negative)} invalid).')
    print('Structural checks only; no corpus evidence, fixture resolution, or semantic validation performed.')


if __name__ == '__main__':
    main()
