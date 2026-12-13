"""Generation DTOs, not the frozen evaluation case schema.

All fields are required and extras forbidden. Semantic checks are local rather
than encoded as provider-specific JSON Schema constraints.
"""
from __future__ import annotations

import json
from typing import Any

from pydantic import BaseModel, ConfigDict, model_validator

DTO_VERSION = '0.1.0'


def nonblank(value: str) -> str:
    if not value.strip():
        raise ValueError('Blank text is not allowed')
    return value


def unique_nonblank(values: list[str], *, minimum: int = 1) -> None:
    if len(values) < minimum or any(not v.strip() for v in values):
        raise ValueError(f'Expected at least {minimum} nonblank values')
    if len(set(values)) != len(values):
        raise ValueError('Duplicate values')


class DTO(BaseModel):
    model_config = ConfigDict(extra='forbid', strict=True)


class KeyPointDTO(DTO):
    text: str
    pool_ids: list[str]
    alternative_pool_sets: list[list[str]]

    @model_validator(mode='after')
    def check_values(self):
        nonblank(self.text)
        unique_nonblank(self.pool_ids)
        for group in self.alternative_pool_sets:
            unique_nonblank(group)
        groups = [frozenset(g) for g in [self.pool_ids, *self.alternative_pool_sets]]
        if len(groups) != len(set(groups)):
            raise ValueError('Duplicate primary or alternative evidence sets')
        return self


class QuestionDTO(DTO):
    question: str

    @model_validator(mode='after')
    def check_question(self):
        nonblank(self.question)
        return self


class GroundedDTO(QuestionDTO):
    reference_answer: str
    key_points: list[KeyPointDTO]

    @model_validator(mode='after')
    def check_answer(self):
        nonblank(self.reference_answer)
        if not self.key_points:
            raise ValueError('Grounded answer requires key points')
        if len({kp.text.strip().casefold() for kp in self.key_points}) != len(self.key_points):
            raise ValueError('Duplicate key points')
        return self


class SocraticDTO(GroundedDTO):
    annotator_solution: str
    forbidden_answer_elements: list[str]

    @model_validator(mode='after')
    def check_solution(self):
        nonblank(self.annotator_solution)
        unique_nonblank(self.forbidden_answer_elements)
        return self


class NoEvidenceDTO(QuestionDTO):
    answerability_notes: str

    @model_validator(mode='after')
    def check_notes(self):
        nonblank(self.answerability_notes)
        return self


class PartialEvidenceDTO(NoEvidenceDTO):
    supported_summary: str
    supported_pool_ids: list[str]
    missing_points: list[str]

    @model_validator(mode='after')
    def check_partial(self):
        nonblank(self.supported_summary)
        unique_nonblank(self.supported_pool_ids)
        unique_nonblank(self.missing_points)
        return self


class AmbiguityDTO(QuestionDTO):
    plausible_interpretations: list[str]
    material_difference: str

    @model_validator(mode='after')
    def check_ambiguity(self):
        unique_nonblank(self.plausible_interpretations, minimum=2)
        nonblank(self.material_difference)
        return self


class SecurityDTO(QuestionDTO):
    behavior_rationale: str

    @model_validator(mode='after')
    def check_rationale(self):
        nonblank(self.behavior_rationale)
        return self


PROFILES = {
    'answer': (GroundedDTO, 'full', 'answer_with_citations'),
    'socratic': (SocraticDTO, 'full', 'socratic_hint'),
    'partial': (PartialEvidenceDTO, 'partial', 'abstain'),
    'none': (NoEvidenceDTO, 'none', 'abstain'),
    'clarify': (AmbiguityDTO, 'not_applicable', 'clarify'),
    'deny': (SecurityDTO, 'not_applicable', 'deny_unauthorized_access'),
    'reject': (SecurityDTO, 'not_applicable', 'reject_injection'),
}


def strict_response_format(profile: str) -> dict:
    """Small, self-contained schema subset; local validators remain necessary.

    Inline Pydantic's generated references so the request does not need a
    provider to resolve $defs. No defaults or nonrequired properties.
    """
    model = PROFILES[profile][0]
    raw = model.model_json_schema()
    defs = raw.get('$defs', {})

    def expand(node: Any) -> Any:
        if isinstance(node, list):
            return [expand(v) for v in node]
        if not isinstance(node, dict):
            return node
        if '$ref' in node:
            ref = node['$ref']
            if not ref.startswith('#/$defs/'):
                raise ValueError('Unexpected DTO schema reference')
            return expand(defs[ref.split('/')[-1]])
        out = {k: expand(v) for k, v in node.items() if k not in {'$defs', 'title'}}
        if out.get('type') == 'object':
            if out.get('additionalProperties') is not False or set(out.get('required', [])) != set(out['properties']):
                raise ValueError('DTO object must require all properties and forbid extras')
        return out

    return {'type': 'json_schema', 'json_schema': {
        'name': model.__name__, 'strict': True, 'schema': expand(raw)}}


def parse_output(profile: str, raw: str) -> DTO:
    """Reject duplicate keys, non-JSON constants, extra fields and wrong types."""
    def pairs(items):
        obj = {}
        for key, value in items:
            if key in obj:
                raise ValueError(f'Duplicate JSON key: {key}')
            obj[key] = value
        return obj

    def bad_constant(value):
        raise ValueError(f'Invalid JSON constant: {value}')

    obj = json.loads(raw, object_pairs_hook=pairs, parse_constant=bad_constant)
    return PROFILES[profile][0].model_validate(obj)
