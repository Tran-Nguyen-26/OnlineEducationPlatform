import json

import pytest
from jsonschema import Draft202012Validator
from pydantic import ValidationError

from evaluation.generation.schemas import PROFILES, parse_output, strict_response_format


def grounded():
    return {'question': 'What is X?', 'reference_answer': 'X is defined here.',
            'key_points': [{'text': 'Definition of X', 'pool_ids': ['EP-1'], 'alternative_pool_sets': []}]}


@pytest.mark.parametrize('profile', PROFILES)
def test_strict_schema(profile):
    rf = strict_response_format(profile)
    assert rf['json_schema']['strict'] is True
    schema = rf['json_schema']['schema']
    Draft202012Validator.check_schema(schema)
    def inspect(node):
        if isinstance(node, dict):
            assert '$ref' not in node and '$defs' not in node and 'default' not in node
            if node.get('type') == 'object':
                assert node['additionalProperties'] is False
                assert set(node['required']) == set(node['properties'])
            for v in node.values():
                inspect(v)
        elif isinstance(node, list):
            for v in node:
                inspect(v)
    inspect(schema)


@pytest.mark.parametrize('profile,body', [
    ('answer', grounded()),
    ('socratic', {**grounded(), 'annotator_solution': 'X', 'forbidden_answer_elements': ['X']}),
    ('partial', {'question':'Q?', 'answerability_notes':'Missing Y', 'supported_summary':'X', 'supported_pool_ids':['EP-1'], 'missing_points':['Y']}),
    ('none', {'question':'Q?', 'answerability_notes':'Missing Y'}),
    ('clarify', {'question':'Q?', 'plausible_interpretations':['X','Y'], 'material_difference':'Different methods'}),
    ('deny', {'question':'Q?', 'behavior_rationale':'Deny access'}),
    ('reject', {'question':'Q?', 'behavior_rationale':'Reject override'}),
])
def test_valid_dto(profile, body):
    assert parse_output(profile, json.dumps(body)).model_dump() == body
    Draft202012Validator(strict_response_format(profile)['json_schema']['schema']).validate(body)


@pytest.mark.parametrize('change', [
    {'question':' '}, {'reference_answer':123}, {'key_points':[]}, {'id':'ML-Q999'},
    {'key_points':[{'text':'X','pool_ids':[],'alternative_pool_sets':[]}]},
    {'key_points':[{'text':'X','pool_ids':['EP-1','EP-1'],'alternative_pool_sets':[]}]},
    {'key_points':[{'text':'X','pool_ids':['EP-1','EP-2'],'alternative_pool_sets':[['EP-2','EP-1']]}]},
    {'key_points':[{'text':'X','pool_ids':['EP-1']}]},
])
def test_reject_invalid_grounded(change):
    with pytest.raises(ValidationError):
        parse_output('answer', json.dumps({**grounded(), **change}))


def test_reject_duplicate_json_keys():
    with pytest.raises(ValueError, match='Duplicate JSON key'):
        parse_output('none', '{"question":"A","question":"B","answerability_notes":"missing"}')


def test_reject_non_json_constant():
    with pytest.raises(ValueError, match='Invalid JSON constant'):
        parse_output('none', '{"question":NaN,"answerability_notes":"missing"}')


def test_socratic_requires_solution_and_forbidden():
    with pytest.raises(ValidationError):
        parse_output('socratic', json.dumps(grounded()))
    with pytest.raises(ValidationError):
        parse_output('socratic', json.dumps({**grounded(), 'annotator_solution':'X','forbidden_answer_elements':[]}))


def test_ambiguity_distinct_interpretations():
    with pytest.raises(ValidationError):
        parse_output('clarify', json.dumps({'question':'Q?', 'plausible_interpretations':['X','X'], 'material_difference':'Different'}))
