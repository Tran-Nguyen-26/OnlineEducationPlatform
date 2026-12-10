"""Private offline checkpoint store and operation orchestration (M4.4.6).

SQLite transactions protect local transitions, not remote exactly-once calls.
The rate ledger remains the sole usage authority. Never reset it on resume.
No approval, live dispatch, semantic validation or CSV export in this module.
"""
from __future__ import annotations

from collections import Counter
from contextlib import contextmanager
from copy import deepcopy
from dataclasses import asdict
import hashlib
import json
import os
from pathlib import Path
import re
import sqlite3
import time
from typing import Mapping

from .candidate_builder import (AbsenceCheck, AbsenceReviewRequired, BuiltCandidate,
                                CandidateBuilder, content_hash)
from .llm_client import AttemptMetadata, GenerationResult, TokenUsage
from .prompt_builder import json_text, validate_output
from .rate_limiter import RateLimiter, RatePolicy
from .retry import RetryCoordinator, RetryPolicy
from .selector import Selection

STATE_VERSION = '0.1.0'
RUN_ID = re.compile(r'[A-Za-z0-9_.-]{1,100}')
EXECUTABLE = {'ready', 'paused'}
UNRESOLVED = EXECUTABLE | {'in_flight', 'dto_ready', 'awaiting_absence_review'}
REGENERABLE = {'candidate_rejected', 'retry_exhausted', 'impossible', 'run_exhausted',
               'abandoned_unknown', 'absence_rejected'}
OUTCOMES = {'succeeded', 'paused', 'retry_exhausted', 'run_exhausted', 'impossible',
            'candidate_rejected', 'fatal'}


class StateError(RuntimeError):
    """Unsafe or incompatible checkpoint; operator inspection required."""


def require(condition, message):
    if not condition:
        raise StateError(message)


def file_hash(path: Path) -> str:
    h = hashlib.sha256()
    with Path(path).open('rb') as f:
        for block in iter(lambda: f.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


def input_fingerprint(builder: CandidateBuilder, artifacts: Mapping[str, Path]) -> dict:
    """Hash trusted loaded inputs and caller-supplied verified release artifacts.

    M4.4.7 must supply manifest, pilot, schema, registry, generation plan,
    evidence pool and preparation report paths after verifying the M4.2 bundle.
    Tests may supply synthetic input paths. No credentials or excerpts in digest.
    """
    pb = builder.prompt_builder
    templates = {name: file_hash(pb.template_dir / f'{name}.md') for name in pb.templates}
    require(all((pb.template_dir / f'{name}.md').read_text(encoding='utf-8-sig').strip() == text
                for name, text in pb.templates.items()), 'Loaded templates differ from disk')
    schema = builder.validator.schema
    code_root = Path(__file__).parent
    code = {name: file_hash(code_root / name) for name in (
        'quota_planner.py', 'evidence_pool.py', 'schemas.py', 'prompt_builder.py', 'selector.py',
        'llm_client.py', 'deepseek_client.py', 'rate_limiter.py', 'retry.py', 'candidate_builder.py', 'run_state.py')}
    return {'config': content_hash(builder.config), 'slots': content_hash(builder.slots),
            'pool': content_hash(builder.pool), 'registry': content_hash(builder.registry),
            'schema': builder.schema_sha256, 'loaded_schema': content_hash(schema),
            'templates': templates, 'code': code,
            'artifacts': {name: file_hash(path) for name, path in sorted(artifacts.items())}}


def _recipe(selection: Selection) -> dict:
    p = selection.package
    try:
        hint = json.loads(p.messages[1]['content'].split('\n', 1)[1])['topic_hint']
    except (ValueError, KeyError, IndexError, TypeError):
        raise StateError('Cannot extract selection recipe') from None
    return {'slot_id': p.slot_id, 'pool_ids': [x[0] for x in p.selected_evidence],
            'language': p.language, 'difficulty': p.target_difficulty, 'profile': p.profile,
            'fixture_id': p.fixture_id, 'topic_hint': hint,
            'target_document_id': selection.target_document_id,
            'shared_term_count': selection.shared_term_count, 'selection_attempts': selection.attempts,
            'request_sha256': p.request_sha256, 'package_sha256': content_hash(asdict(p))}


def _restore(builder: CandidateBuilder, recipe: dict) -> Selection:
    try:
        p = builder.prompt_builder.build(slot=builder.slots[recipe['slot_id']],
            evidence=[builder.pool[pid] for pid in recipe['pool_ids']], registry=builder.registry,
            language=recipe['language'], difficulty=recipe['difficulty'], profile=recipe['profile'],
            fixture_id=recipe['fixture_id'], topic_hint=recipe['topic_hint'])
        s = Selection(p, recipe['target_document_id'], recipe['shared_term_count'], recipe['selection_attempts'])
        require(p.request_sha256 == recipe['request_sha256'] and
                content_hash(asdict(p)) == recipe['package_sha256'], 'Rebuilt package hash mismatch')
        builder._rebuild_package(s)  # same trusted-input verification as M4.4.5
        return s
    except (KeyError, ValueError, TypeError, AttributeError):
        raise StateError('Stored selection cannot be reconstructed') from None


def _restore_result(selection: Selection, payload: dict, mode='mock') -> GenerationResult:
    try:
        require(payload['sha256'] == content_hash(payload['data']), 'Stored DTO/metadata checksum mismatch')
        data = payload['data']
        dto = validate_output(selection.package, json_text(data['dto']))
        m = dict(data['metadata'])
        m['usage'] = TokenUsage(**m['usage']) if m['usage'] is not None else None
        meta = AttemptMetadata(**m)
        require(meta.mode == mode and meta.request_sha256 == selection.package.request_sha256
                and meta.slot_id == selection.package.slot_id, 'Stored result identity mismatch')
        return GenerationResult(dto, meta)
    except (KeyError, ValueError, TypeError, AttributeError):
        raise StateError('Stored DTO/metadata invalid') from None


class RunState:
    """One private SQLite checkpoint per frozen generation project, all splits/runs.

    The same rate ledger and immutable input fingerprint must be used on reopen.
    Use a local filesystem, not a shared/network/sync folder. Never delete state
    to bypass caps. No method marks a case approved or fills a quota slot.
    """
    def __init__(self, path, *, builder: CandidateBuilder, limiter: RateLimiter,
                 artifacts: Mapping[str, Path] | None = None, clock=time.time, mode='mock'):
        require(isinstance(builder, CandidateBuilder) and isinstance(limiter, RateLimiter), 'Expected builder and limiter')
        cfg = builder.config
        require(mode in {'mock','live'} and limiter.mode == mode and cfg['status'] == 'approved_for_implementation' and cfg['privacy']['live_generation_enabled'] is (mode == 'live'), 'Checkpoint mode mismatch')
        self.mode = mode
        require(RatePolicy.from_config(cfg, use_reference_limits=limiter.policy.limit_source == 'mock_reference', mode=mode)
                == limiter.policy, 'Builder and ledger policies differ')
        g = cfg['generation']
        require(type(g['max_candidate_attempts_per_slot']) is int and g['max_candidate_attempts_per_slot'] > 0,
                'Invalid candidate cap')
        require(type(g['review_batch_size']) is int and g['review_batch_size'] > 0 and
                g['require_approved_batch_before_next'] is True, 'Invalid batch review gate')
        self.path = Path(path).resolve()
        self.builder, self.limiter, self.artifacts, self.clock = builder, limiter, dict(artifacts or {}), clock
        self.cap, self.batch_size = g['max_candidate_attempts_per_slot'], g['review_batch_size']
        self.identity = self._identity()

    def _identity(self):
        return {'inputs': input_fingerprint(self.builder, self.artifacts),
                'ledger_path': str(self.limiter.path), 'ledger_policy': self.limiter._policy_hash,
                'mode': self.mode}

    @classmethod
    def create(cls, path, **kwargs):
        self = cls(path, **kwargs)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        try:
            fd = os.open(self.path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
            os.close(fd)
        except FileExistsError:
            raise StateError('Checkpoint already exists; use open') from None
        # If initialization fails, keep the file for inspection, never auto-recreate.
        with self._connect() as db:
            db.execute('CREATE TABLE checkpoint (id INTEGER PRIMARY KEY CHECK(id=1), payload TEXT NOT NULL, sha256 TEXT NOT NULL)')
            state = {'version': STATE_VERSION, 'identity': self.identity, 'runs': {}, 'operations': {}}
            db.execute('INSERT INTO checkpoint VALUES (1,?,?)', (json_text(state), content_hash(state)))
            db.commit()
        return self

    @classmethod
    def open(cls, path, **kwargs):
        self = cls(path, **kwargs)
        with self._transaction() as state:
            self._check_ledger(state, permit_unknown=True)
        return self

    @contextmanager
    def _connect(self):
        # mode=rw refuses missing DB rather than creating an empty checkpoint.
        try:
            db = sqlite3.connect(self.path.as_uri() + '?mode=rw', uri=True, timeout=5, isolation_level=None)
        except sqlite3.Error:
            raise StateError('Cannot open existing checkpoint') from None
        try:
            db.execute('PRAGMA synchronous=FULL')
            yield db
        except sqlite3.Error:
            raise StateError('Checkpoint database error; inspect before continuing') from None
        finally:
            db.close()

    @contextmanager
    def _transaction(self):
        require(self._identity() == self.identity, 'Generation inputs changed; explicit migration required')
        with self._connect() as db:
            db.execute('BEGIN IMMEDIATE')
            try:
                row = db.execute('SELECT payload,sha256 FROM checkpoint WHERE id=1').fetchone()
                require(row is not None, 'Checkpoint record missing')
                try:
                    state = json.loads(row[0])
                    require(content_hash(state) == row[1], 'Checkpoint checksum mismatch')
                    require(state['version'] == STATE_VERSION and state['identity'] == self.identity,
                            'Checkpoint inputs/version/ledger mismatch')
                    require(isinstance(state['runs'], dict) and isinstance(state['operations'], dict), 'Invalid checkpoint structure')
                except (ValueError, TypeError, KeyError):
                    raise StateError('Invalid checkpoint payload') from None
                before = row[1]
                yield state
                digest = content_hash(state)
                if digest != before:
                    db.execute('UPDATE checkpoint SET payload=?,sha256=? WHERE id=1', (json_text(state), digest))
                db.commit()
            except BaseException:
                db.rollback()
                raise

    def _check_ledger(self, state, *, permit_unknown=False):
        """Detect lost/replaced ledger or out-of-band requests by count mismatch.

        A crashed in_flight operation may have extra attempts; explicit recovery
        accounts for them. Counts do not protect against adversarial file edits.
        """
        counts = Counter()
        operations = state['operations']
        for row in self.limiter.attempt_index():
            rid = row['run_id']
            if rid not in state['runs']:
                continue  # other tracked organizations/projects may share a rate ledger
            oid = row['operation_id']
            require(oid in operations, 'Untracked run attempts')
            op = operations[oid]
            require(op['run_id'] == rid and op['recipe']['request_sha256'] == row['request_sha256'],
                    'Rate ledger operation identity mismatch')
            counts[oid] += 1
        for oid, op in operations.items():
            if permit_unknown and op['status'] == 'in_flight':
                require(counts[oid] >= op['total_attempts'], 'Ledger lost attempts for in-flight operation')
            else:
                require(counts[oid] == op['total_attempts'], 'Rate ledger/checkpoint attempt mismatch')

    def start_run(self, run_id: str, *, split: str = 'development'):
        require(isinstance(run_id, str) and RUN_ID.fullmatch(run_id), 'Invalid run ID')
        require(split in {'development', 'test'}, 'Invalid split; pilot is frozen')
        with self._transaction() as s:
            self._check_ledger(s)
            require(run_id not in s['runs'], 'Run ID already exists')
            require(not any(r['status'] != 'closed' for r in s['runs'].values()), 'Close active run first')
            require(not any(o['status'] in UNRESOLVED | {'pending_review', 'fatal'} for o in s['operations'].values()),
                    'Unresolved batch or fatal operation; review/correction required')
            require(self.limiter.summary(run_id)['run_attempts'] == 0, 'Run ID already has rate ledger usage')
            s['runs'][run_id] = {'split': split, 'status': 'active', 'created_at': self.clock()}

    def prepare(self, run_id: str, selection: Selection) -> str:
        """Allocate a logical candidate ordinal once, before any API attempt."""
        self.builder._rebuild_package(selection)
        p = selection.package
        recipe = _recipe(selection)
        _restore(self.builder, recipe)
        with self._transaction() as s:
            self._check_ledger(s)
            run = s['runs'].get(run_id)
            require(run and run['status'] == 'active' and run['split'] == p.split, 'Run/split not active')
            ops = list(s['operations'].values())
            require(not any(o['status'] in UNRESOLVED | {'fatal'} for o in ops), 'Resolve current operation first')
            require(sum(o['status'] == 'pending_review' for o in ops) < self.batch_size, 'Review batch full')
            previous = [o for o in ops if o['recipe']['slot_id'] == p.slot_id]
            require(all(o['status'] in REGENERABLE for o in previous), 'Slot already has a candidate or unresolved operation')
            ordinal = len(previous) + 1
            require(ordinal <= self.cap, 'Candidate attempt cap reached')
            # Each regeneration gets its own persisted operation ID. Its API
            # retry budget is independent even when the prompt hash is identical.
            oid = f'{p.slot_id}-C{ordinal:02d}'
            require(oid not in s['operations'], 'Candidate ID collision')
            s['operations'][oid] = {'operation_id': oid, 'run_id': run_id, 'candidate_attempt': ordinal,
                'recipe': recipe, 'status': 'ready', 'total_attempts': 0, 'outcomes': [],
                'created_at': self.clock(), 'result': None, 'candidate': None, 'provenance': None}
            return oid

    def execute(self, operation_id: str, coordinator: RetryCoordinator) -> dict:
        """Run only ready/paused jobs; checkpoint outcome BEFORE building case.

        Unknown exceptions/interrupts deliberately leave in_flight. No automatic
        replay even if the ledger shows a settled 200 but the DTO was lost.
        """
        require(isinstance(coordinator, RetryCoordinator) and coordinator.limiter is self.limiter,
                'Coordinator must use this shared rate ledger')
        require(coordinator.client._config == self.builder.config and
                coordinator.policy == RetryPolicy.from_config(self.builder.config, mode=self.mode), 'Coordinator configuration mismatch')
        with self._transaction() as s:
            self._check_ledger(s)
            op = self._op(s, operation_id)
            require(op['status'] in EXECUTABLE and s['runs'][op['run_id']]['status'] == 'active', 'Operation not executable')
            require(not any(o['status'] == 'in_flight' for o in s['operations'].values()), 'Another operation in flight')
            selection = _restore(self.builder, op['recipe'])
            rid = op['run_id']
            # Validate the client request before claiming the operation.
            provider_hash = content_hash(coordinator.client.build_request(selection.package))
            require(op.get('provider_request_sha256', provider_hash) == provider_hash, 'Provider request changed on resume')
            op['provider_request_sha256'] = provider_hash
            op['status'] = 'in_flight'
        outcome = coordinator.execute(rid, selection.package, operation_id=operation_id)
        with self._transaction() as s:
            op = self._op(s, operation_id)
            require(op['status'] == 'in_flight', 'Operation claim lost')
            require(outcome.status in OUTCOMES and outcome.run_id == rid and
                    outcome.request_sha256 == selection.package.request_sha256 and outcome.operation_id == operation_id, 'Outcome identity mismatch')
            actual = self.limiter.request_attempt_count(rid, outcome.request_sha256, operation_id=operation_id)
            require(actual == outcome.total_attempts and actual >= op['total_attempts'], 'Outcome/ledger attempt mismatch')
            op['total_attempts'] = actual
            op['outcomes'].append(outcome.summary())
            if outcome.status == 'succeeded':
                require(outcome.result is not None and outcome.result.metadata.provider_request_sha256 == op['provider_request_sha256'],
                        'Successful outcome missing DTO or provider request mismatch')
                data = {'dto': outcome.result.dto.model_dump(mode='json'), 'metadata': asdict(outcome.result.metadata)}
                payload = {'data': data, 'sha256': content_hash(data)}
                _restore_result(selection, payload, self.mode)
                op['result'] = payload
                op['status'] = 'dto_ready'
            else:
                require(outcome.result is None, 'Unexpected result for failed operation')
                op['status'] = outcome.status
                if outcome.status == 'run_exhausted':
                    s['runs'][rid]['status'] = 'exhausted'
            self._check_ledger(s)
        return self.operation_summary(operation_id)

    def assemble(self, operation_id: str, *, absence_check: AbsenceCheck | None = None) -> dict:
        """Build from stored DTO, never call provider. Idempotent pending read."""
        with self._transaction() as s:
            self._check_ledger(s)
            op = self._op(s, operation_id)
            if op['status'] == 'pending_review':
                self._candidate(op)
                return self._summary(op)
            require(op['status'] in {'dto_ready', 'awaiting_absence_review'}, 'No saved DTO ready for assembly')
            selection = _restore(self.builder, op['recipe'])
            result = _restore_result(selection, op['result'], self.mode)
            try:
                built = self.builder.build(selection, result, candidate_attempt=op['candidate_attempt'], absence_check=absence_check)
            except AbsenceReviewRequired:
                op['status'] = 'awaiting_absence_review'
                return self._summary(op)
            require(built.case['id'] == operation_id and built.case['review_status'] == 'pending', 'Invalid built candidate identity/status')
            require(built.provenance['candidate_sha256'] == content_hash(built.case), 'Candidate hash mismatch')
            op['candidate'], op['provenance'] = built.case, built.provenance
            op['status'] = 'pending_review'
            return self._summary(op)

    def absence_proposal(self, operation_id: str) -> dict:
        """Private reviewer input only, never log/print by default."""
        with self._transaction() as s:
            op = self._op(s, operation_id)
            require(op['status'] == 'awaiting_absence_review', 'Operation not awaiting absence review')
            sel = _restore(self.builder, op['recipe']); result = _restore_result(sel, op['result'], self.mode)
            dto = result.dto.model_dump(mode='json')
            return {'operation_id': operation_id, 'dto': dto, 'dto_sha256': content_hash(dto),
                    'request_sha256': sel.package.request_sha256,
                    'permitted_document_ids': list(sel.package.permitted_document_ids)}

    def reject_absence(self, operation_id: str, *, reviewer_id: str, notes: str):
        require(isinstance(reviewer_id, str) and reviewer_id.strip() and isinstance(notes, str) and notes.strip(), 'Reviewer and reason required')
        with self._transaction() as s:
            op = self._op(s, operation_id)
            require(op['status'] == 'awaiting_absence_review', 'Operation not awaiting absence review')
            op['status'] = 'absence_rejected'
            op['absence_rejection'] = {'reviewer_id': reviewer_id, 'notes': notes, 'at': self.clock()}

    def recover_unknown(self, operation_id: str, *, confirm_no_request_in_flight: bool, notes: str):
        """Operator-only abandonment. Recover pending rate reservation separately.

        Do not call while the old worker is alive. No result can be reconstructed
        from a rate ledger, even a recorded status 200. Keep all usage charged.
        """
        require(confirm_no_request_in_flight is True and isinstance(notes, str) and notes.strip(), 'Confirm stopped worker and record reason')
        with self._transaction() as s:
            self._check_ledger(s, permit_unknown=True)
            op = self._op(s, operation_id)
            require(op['status'] == 'in_flight', 'Only unknown in-flight operations may be abandoned')
            rid = op['run_id']
            require(self.limiter.summary(rid)['pending'] == 0, 'Recover pending rate ledger reservation first')
            op['total_attempts'] = self.limiter.request_attempt_count(rid, op['recipe']['request_sha256'], operation_id=op['operation_id'])
            op['status'] = 'abandoned_unknown'
            op['recovery'] = {'notes': notes, 'at': self.clock()}
            self._check_ledger(s)

    def close_run(self, run_id: str):
        with self._transaction() as s:
            self._check_ledger(s)
            require(run_id in s['runs'] and s['runs'][run_id]['status'] in {'active', 'exhausted'}, 'Run not active/exhausted')
            require(not any(o['run_id'] == run_id and o['status'] in UNRESOLVED for o in s['operations'].values()), 'Resolve operations before closing run')
            s['runs'][run_id].update(status='closed', closed_at=self.clock())

    @staticmethod
    def _op(state, operation_id):
        require(operation_id in state['operations'], 'Unknown operation ID')
        return state['operations'][operation_id]

    @staticmethod
    def _candidate(op):
        case, prov = op['candidate'], op['provenance']
        require(isinstance(case, dict) and isinstance(prov, dict) and case['id'] == op['operation_id']
                and case['review_status'] == 'pending' and prov['candidate_sha256'] == content_hash(case), 'Stored candidate integrity mismatch')
        return BuiltCandidate(deepcopy(case), deepcopy(prov))

    def _summary(self, op):
        last = op['outcomes'][-1] if op['outcomes'] else {}
        return {'operation_id': op['operation_id'], 'slot_id': op['recipe']['slot_id'],
                'run_id': op['run_id'], 'candidate_attempt': op['candidate_attempt'],
                'request_sha256': op['recipe']['request_sha256'], 'status': op['status'],
                'total_attempts': op['total_attempts'], 'decision': last.get('decision'),
                'candidate_sha256': op['provenance']['candidate_sha256'] if op['provenance'] else None,
                'live_api_calls': None if self.mode == 'live' else 0}

    def operation_summary(self, operation_id: str) -> dict:
        with self._transaction() as s:
            return self._summary(self._op(s, operation_id))

    def summary(self) -> dict:
        with self._transaction() as s:
            return {'state_version': STATE_VERSION, 'mode': self.mode, 'runs': deepcopy(s['runs']),
                    'operations': [self._summary(o) for o in s['operations'].values()],
                    'pending_review': sum(o['status'] == 'pending_review' for o in s['operations'].values()),
                    'approved_slots': 0, 'smoke_approved': sum(o['status'] == 'smoke_approved' for o in s['operations'].values()), 'live_api_calls': None if self.mode == 'live' else 0}

    def selection_history(self, *, split: str) -> list[dict]:
        """Metadata-only active selections for Selector; never mix split histories.

        For now this covers prepared/unresolved/pending cases, not approvals
        (M4.6). Failed/rejected operations are not counted as approved coverage.
        """
        require(split in {'development', 'test'}, 'Invalid history split')
        with self._transaction() as s:
            return [_restore(self.builder, o['recipe']).summary() for o in s['operations'].values()
                    if s['runs'][o['run_id']]['split'] == split
                    and o['status'] in UNRESOLVED | {'pending_review'}]

    def unavailable_slots(self, *, split: str) -> tuple[str, ...]:
        """Do not select completed/unresolved slots or those at candidate cap."""
        require(split in {'development', 'test'}, 'Invalid slot split')
        with self._transaction() as s:
            ops = [o for o in s['operations'].values() if s['runs'][o['run_id']]['split'] == split]
            counts = Counter(o['recipe']['slot_id'] for o in ops)
            return tuple(sorted({o['recipe']['slot_id'] for o in ops
                                 if o['status'] not in REGENERABLE or counts[o['recipe']['slot_id']] >= self.cap}))

    def candidate(self, operation_id: str) -> BuiltCandidate:
        """Private canonical/provenance objects for M4.5 and M4.6; no auto-approval."""
        with self._transaction() as s:
            op = self._op(s, operation_id)
            require(op['status'] == 'pending_review', 'Candidate not assembled')
            return self._candidate(op)
