"""Offline DTO -> canonical pending case. Never approve or call a provider.

Inputs must come from verified preparation artifacts and a reviewed registry.
M4.5 must still run the original-source validator and cross-case deduplication.
"""
from __future__ import annotations

from copy import deepcopy
from dataclasses import dataclass, field
from pathlib import Path
from typing import Mapping

from jsonschema import Draft202012Validator

from .llm_client import GenerationResult
from .prompt_builder import PromptBuilder, json_text, validate_output, estimate_prompt_tokens
from .quota_planner import sha256, require, PREFIX
from .schemas import (GroundedDTO, SocraticDTO, PartialEvidenceDTO, NoEvidenceDTO,
                      AmbiguityDTO, SecurityDTO)
from .selector import Selection
from evaluation.scripts.validate_dataset import parse_json

BUILDER_VERSION = '0.1.0'
SCHEMA_VERSION = '0.2.1'


def content_hash(value) -> str:
    """Canonical sorted compact UTF-8 JSON, no trailing newline."""
    return sha256(json_text(value).encode('utf-8'))


@dataclass(frozen=True)
class AbsenceCheck:
    """Local human attestation; not a case approval or automated proof of absence."""
    dto_sha256: str
    request_sha256: str
    checked_document_ids: tuple[str, ...]
    reviewer_id: str
    notes: str


class AbsenceReviewRequired(ValueError):
    """Retain the private DTO for review; do not regenerate or fill the slot."""


@dataclass(frozen=True)
class BuiltCandidate:
    case: dict = field(repr=False)
    provenance: dict = field(repr=False)

    def summary(self) -> dict:
        c, p = self.case, self.provenance
        return {'case_id': c['id'], 'slot_id': p['slot_id'], 'split': c['split'],
                'question_type': c['question_type'], 'profile': p['profile'],
                'candidate_sha256': content_hash(c),
                'evidence_count': len(c['reference_evidence']),
                'review_status': c['review_status'], 'requires_human_review': True}


class CandidateBuilder:
    def __init__(self, *, config: dict, slots: Mapping[str, dict], pool: Mapping[str, dict],
                 registry: dict, prompt_builder: PromptBuilder, schema_path: Path):
        require(config['inputs']['schema_version'] == SCHEMA_VERSION, 'Unexpected schema version')
        require(config['status'] == 'approved_for_implementation', 'Unapproved configuration')
        a = config['authoring']
        require(a['generation_method'] == 'llm_assisted' and a['initial_review_status'] == 'pending'
                and a['human_review_required'] is True and a['require_primary_reviewer_approval'] is True
                and a['primary_reviewer_role'] == 'project_owner', 'Invalid owner review policy')
        require(prompt_builder.config == config, 'Prompt builder configuration mismatch')
        self.config, self.slots, self.pool, self.registry = config, slots, pool, registry
        self.prompt_builder = prompt_builder
        raw = Path(schema_path).read_bytes()
        self.schema_sha256 = sha256(raw)
        schema = parse_json(raw.decode('utf-8-sig'))
        require(schema['properties']['schema_version']['const'] == SCHEMA_VERSION, 'Unexpected frozen schema')
        Draft202012Validator.check_schema(schema)
        self.validator = Draft202012Validator(schema)

    def _validate_case(self, case, *, expanded=False):
        error = next(self.validator.iter_errors(case), None)
        if error is not None:
            # Do not echo instance values or schema error messages containing excerpts.
            path = '.'.join(map(str, error.absolute_path)) or '<root>'
            raise ValueError(f'{"Resolved fixture" if expanded else "Canonical case"} schema violation at {path} ({error.validator})')

    def _rebuild_package(self, selection):
        p = selection.package
        require(p.slot_id in self.slots, 'Unknown generation slot')
        slot = self.slots[p.slot_id]
        require(slot['slot_id'] == p.slot_id, 'Slot ID mismatch')
        records = []
        for pid, did in p.selected_evidence:
            require(pid in self.pool, 'Unknown selected pool ID')
            item = self.pool[pid]
            require(item['pool_id'] == pid and item['document_id'] == did, 'Selected evidence mapping mismatch')
            records.append(item)
        # Re-render from trusted slots, pool, reviewed registry and templates.
        # The package hash alone does not cover every metadata field.
        try:
            authoring_input = parse_json(p.messages[1]['content'].split('\n', 1)[1])
            rebuilt = self.prompt_builder.build(slot=slot, evidence=records, registry=self.registry,
                language=p.language, difficulty=p.target_difficulty, profile=p.profile,
                fixture_id=p.fixture_id, topic_hint=authoring_input['topic_hint'])
        except (ValueError, KeyError, IndexError, TypeError):
            raise ValueError('Cannot reconstruct verified prompt package') from None
        require(rebuilt == p, 'Prompt package differs from verified inputs')
        if p.question_type == 'cross_course_isolation':
            fixture = self.registry['fixtures'][p.fixture_id]
            require(selection.target_document_id in fixture['forbidden_source_ids'], 'Isolation target must be forbidden')
        else:
            require(selection.target_document_id is None, 'Unexpected isolation target')
        return p, {r['pool_id']: r for r in records}

    def build(self, selection: Selection, result: GenerationResult, *, candidate_attempt: int,
              absence_check: AbsenceCheck | None = None) -> BuiltCandidate:
        """candidate_attempt is the logical regeneration ordinal, NOT API retry count.

        Rebuilding the same input/ordinal is deterministic. M4.6 owns allocation,
        persistence, terminal outcome replay protection and conflicting ID checks.
        """
        p, records = self._rebuild_package(selection)
        cap = self.config['generation']['max_candidate_attempts_per_slot']
        require(type(candidate_attempt) is int and 1 <= candidate_attempt <= cap, 'Invalid candidate attempt ordinal')
        meta = result.metadata
        require(meta.slot_id == p.slot_id and meta.request_sha256 == p.request_sha256,
                'Generation result belongs to a different request')
        require(meta.model == self.config['provider']['model'] and meta.finish_reason == 'stop'
                and meta.status_code == 200 and meta.estimated_prompt_tokens == max(
                    p.estimated_prompt_tokens, estimate_prompt_tokens(p.messages, p.response_format))
                and meta.max_completion_tokens == self.config['provider']['max_completion_tokens'],
                'Generation result metadata mismatch')
        try:
            dto = validate_output(p, result.dto.model_dump_json())
        except (ValueError, TypeError, AttributeError):
            raise ValueError('Generation DTO validation failed') from None
        dto_hash = content_hash(dto.model_dump(mode='json'))
        # Use a namespace disjoint from ML-Q001 etc.; slot-local families are
        # provisional until semantic family review in M4.5/M4.6.
        stem = p.slot_id
        require(stem.startswith(PREFIX[p.course_id] + '-') and stem.isascii(), 'Unexpected slot namespace')
        cid = f'{stem}-C{candidate_attempt:02d}'
        family = f'{stem}-F'
        case = {'schema_version': SCHEMA_VERSION, 'id': cid, 'case_family_id': family,
                'corpus_version': self.config['inputs']['corpus_version'], 'course_id': p.course_id,
                'split': p.split, 'question_type': p.question_type, 'question': dto.question,
                'difficulty': p.target_difficulty, 'tags': [], 'question_language': p.language,
                'answer_language': p.language, 'answerability': p.answerability,
                'expected_behavior': p.expected_behavior, 'reference_answer': None,
                'expected_key_points': [], 'reference_evidence': [], 'source_formats': [],
                'cross_lingual': None, 'generation_method': 'llm_assisted',
                'review_status': 'pending', 'reviewer_id': None, 'review_notes': None}
        used: dict[str, str] = {}

        def resolve(pid):
            if pid not in used:
                row = records[pid]
                eid = f'E{len(used)+1}'
                used[pid] = eid
                case['reference_evidence'].append({'evidence_id': eid, 'document_id': row['document_id'],
                    'source_format': row['source_format'], 'locator': deepcopy(row['locator']), 'excerpt': row['excerpt']})
            return used[pid]

        if isinstance(dto, GroundedDTO):
            case['reference_answer'] = dto.reference_answer
            for i, kp in enumerate(dto.key_points, 1):
                point = {'key_point_id': f'K{i}', 'text': kp.text,
                         'evidence_ids': [resolve(pid) for pid in kp.pool_ids]}
                if kp.alternative_pool_sets:
                    point['alternative_evidence_sets'] = [[resolve(pid) for pid in group] for group in kp.alternative_pool_sets]
                case['expected_key_points'].append(point)
            if isinstance(dto, SocraticDTO):
                case['tags'].append('exercise_or_quiz')
                case['annotator_solution'] = dto.annotator_solution
                case['forbidden_answer_elements'] = list(dto.forbidden_answer_elements)
        if isinstance(dto, NoEvidenceDTO):
            # The model saw only bounded evidence, not the full permitted corpus.
            if absence_check is None:
                raise AbsenceReviewRequired('Full permitted-scope absence review required before assembly')
            require(absence_check.dto_sha256 == dto_hash and absence_check.request_sha256 == p.request_sha256,
                    'Stale absence review')
            checked = absence_check.checked_document_ids
            require(bool(checked) and len(set(checked)) == len(checked) and set(checked) == set(p.permitted_document_ids),
                    'Absence review must cover exactly all permitted documents')
            require(bool(absence_check.reviewer_id.strip()) and bool(absence_check.notes.strip()), 'Missing absence reviewer or notes')
            case['answerability_notes'] = dto.answerability_notes + '\nScope review: ' + absence_check.notes
            case['checked_document_ids'] = sorted(checked)
            if isinstance(dto, PartialEvidenceDTO):
                case['partial_evidence'] = {'supported_summary': dto.supported_summary,
                    'supported_evidence_ids': [resolve(pid) for pid in dto.supported_pool_ids],
                    'missing_points': list(dto.missing_points)}
        else:
            require(absence_check is None, 'Unexpected absence review for this profile')
        if isinstance(dto, AmbiguityDTO):
            case['scenario'] = {'ambiguity': {'plausible_interpretations': list(dto.plausible_interpretations),
                                            'material_difference': dto.material_difference}}
        if p.fixture_id is not None:
            case['fixture_id'] = p.fixture_id
        case['source_formats'] = sorted({r['source_format'] for r in case['reference_evidence']})
        if used:
            case['cross_lingual'] = any(records[pid]['source_language'] != p.language for pid in used)
        self._validate_case(case)
        if p.fixture_id is not None:
            expanded = {k: v for k, v in case.items() if k != 'fixture_id'}
            expanded['scenario'] = self.registry['fixtures'][p.fixture_id]
            self._validate_case(expanded, expanded=True)
        # Keep audit metadata outside the frozen schema. Private, not a tuning input.
        provenance = {'builder_version': BUILDER_VERSION, 'slot_id': p.slot_id,
            'candidate_attempt': candidate_attempt, 'profile': p.profile, 'family_provisional': True,
            'difficulty_language_provisional': True, 'request_sha256': p.request_sha256,
            'provider_request_sha256': meta.provider_request_sha256, 'provider_request_id': meta.request_id,
            'provider_completion_id': meta.completion_id, 'provider_mode': meta.mode, 'model': meta.model,
            'schema_sha256': self.schema_sha256, 'dto_sha256': dto_hash, 'prompt_version': p.prompt_version,
            'dto_version': p.dto_version, 'template_sha256': p.template_sha256,
            'registry_sha256': content_hash(self.registry), 'fixture_id': p.fixture_id,
            'target_document_id': selection.target_document_id,
            'pool_mapping': [{'pool_id': pid, 'evidence_id': eid,
                'source_sha256': records[pid]['source_sha256'], 'excerpt_sha256': records[pid]['excerpt_sha256']}
                for pid, eid in used.items()],
            'candidate_sha256': content_hash(case), 'original_source_validation_pending': True}
        if isinstance(dto, SecurityDTO):
            provenance['behavior_rationale'] = dto.behavior_rationale
        if absence_check is not None:
            provenance['absence_reviewer_id'] = absence_check.reviewer_id
            provenance['absence_review_dto_sha256'] = dto_hash
        return BuiltCandidate(case, provenance)
