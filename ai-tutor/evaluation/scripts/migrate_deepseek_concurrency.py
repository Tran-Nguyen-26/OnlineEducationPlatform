"""One-time, checksum-verified migration of the private DeepSeek campaign.

Run only after making an external backup of evaluation/results/generation and
generation-deepseek.yaml. No provider requests are made here.
"""
from __future__ import annotations

from copy import deepcopy
from dataclasses import asdict
from pathlib import Path
import hashlib
import json
import sqlite3
import sys

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))

from evaluation.generation import live_smoke
from evaluation.generation.rate_limiter import RateLimiter, _digest, _atomic
from evaluation.generation.run_state import RunState, input_fingerprint
from evaluation.generation.candidate_builder import content_hash
from evaluation.scripts import smoke_generation

CONFIG = ROOT / 'evaluation/configs/generation-deepseek.yaml'
BASE = ROOT / 'evaluation/results/generation'
SMOKE = BASE / 'live-smoke-deepseek'
BACKUP = Path('E:/Projects/oep-ai-tutor-concurrency-backup-2026-12-10')


def read(path):
    return json.loads(path.read_text(encoding='utf-8-sig'))


def write(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')


def checkpoint(path):
    with sqlite3.connect(path) as db:
        row = db.execute('SELECT payload,sha256 FROM checkpoint WHERE id=1').fetchone()
    if not row:
        raise RuntimeError(f'Missing checkpoint: {path}')
    payload = json.loads(row[0])
    if content_hash(payload) != row[1]:
        raise RuntimeError(f'Checkpoint checksum mismatch: {path}')
    if any(op['status'] == 'in_flight' for op in payload['operations'].values()):
        raise RuntimeError(f'Unfinished provider attempt: {path}')
    return payload


def migrate_checkpoint(path, new_identity, old_policy):
    with sqlite3.connect(path) as db:
        db.execute('BEGIN IMMEDIATE')
        row = db.execute('SELECT payload,sha256 FROM checkpoint WHERE id=1').fetchone()
        payload = json.loads(row[0])
        if content_hash(payload) != row[1] or payload['identity']['ledger_policy'] != old_policy:
            raise RuntimeError(f'Unexpected checkpoint identity: {path}')
        old = payload['identity']['inputs']
        new = new_identity['inputs']
        for key in ('slots', 'pool', 'registry', 'schema', 'loaded_schema', 'templates'):
            if old[key] != new[key]:
                raise RuntimeError(f'Non-policy input changed ({key}): {path}')
        if any(op['status'] == 'in_flight' for op in payload['operations'].values()):
            raise RuntimeError(f'Unfinished provider attempt: {path}')
        payload['identity'] = new_identity
        db.execute('UPDATE checkpoint SET payload=?,sha256=? WHERE id=1',
                   (json.dumps(payload, ensure_ascii=False, sort_keys=True, separators=(',', ':')),
                    content_hash(payload)))
        db.commit()


def main():
    if sys.argv[1:] != ['--apply']:
        raise RuntimeError('Explicit --apply required')
    if not BACKUP.is_dir() or not (BACKUP / 'generation').is_dir():
        raise RuntimeError('External E: backup missing')
    ledger_path = SMOKE / 'rate-usage.live.json'
    plan_path, auth_path = SMOKE / 'plan.json', SMOKE / 'authorization.json'
    dbs = [SMOKE / 'checkpoint.live.sqlite3'] + sorted(
        p for p in BASE.rglob('checkpoint.live.sqlite3')
        if p.parent != SMOKE and (p.parent == BASE / 'bulk-5.2' or
                                   p.is_relative_to(BASE / 'deferred-dev')))
    for path in [ledger_path, plan_path, auth_path, *dbs]:
        saved = BACKUP / 'generation' / path.relative_to(BASE)
        if not saved.is_file() or hashlib.sha256(path.read_bytes()).digest() != hashlib.sha256(saved.read_bytes()).digest():
            raise RuntimeError(f'Backup mismatch: {path}')
    old_states = {p: checkpoint(p) for p in dbs}
    envelope = read(ledger_path)
    ledger_state = envelope['payload']
    if envelope['sha256'] != _digest(ledger_state) or any(a['status'] == 'pending' for a in ledger_state['attempts']):
        raise RuntimeError('Ledger checksum mismatch or pending attempt')
    if ledger_state['halt_reason']:
        raise RuntimeError('Provider ledger halted; inspect before migration')
    if ledger_path.with_name(ledger_path.name + '.lock').exists():
        raise RuntimeError('Active or stale ledger lock')

    inputs = smoke_generation.load(CONFIG)
    plan, auth = deepcopy(read(plan_path)), deepcopy(read(auth_path))
    plan['base_fingerprint'] = input_fingerprint(inputs.builder, inputs.artifacts)
    auth['plan_sha256'] = content_hash(plan)
    live_builder = live_smoke.authorize(inputs.builder, inputs.artifacts, plan, auth, fresh=False)
    new_limiter = RateLimiter(live_builder.config, ledger_path, mode='live')
    old_policy_data = asdict(new_limiter.policy)
    del old_policy_data['max_concurrency']
    old_policy = _digest(old_policy_data)
    if ledger_state['policy_sha256'] != old_policy or any(
        s['identity']['ledger_policy'] != old_policy for s in old_states.values()
    ):
        raise RuntimeError('Old policy hash differs: ledger=' + ledger_state['policy_sha256'][:12] +
                           ' reconstructed=' + old_policy[:12] + ' checkpoint_policies=' +
                           ','.join(str(p.relative_to(BASE)) + ':' + s['identity']['ledger_policy'][:12]
                                    for p,s in old_states.items() if s['identity']['ledger_policy'] != old_policy))

    write(plan_path, plan)
    write(auth_path, auth)
    smoke_builder, smoke_artifacts, _, _, _ = smoke_generation.load_authorized(inputs, fresh=False)
    ledger_state['policy_sha256'] = new_limiter._policy_hash
    _atomic(ledger_path, ledger_state)
    opened_limiter = RateLimiter.open(smoke_builder.config, ledger_path, mode='live')
    smoke_db = dbs[0]
    smoke_state = RunState(smoke_db, builder=smoke_builder, limiter=opened_limiter,
                           artifacts=smoke_artifacts, mode='live')
    migrate_checkpoint(smoke_db, smoke_state.identity, old_policy)
    RunState.open(smoke_db, builder=smoke_builder, limiter=opened_limiter,
                  artifacts=smoke_artifacts, mode='live')

    from evaluation.generation.bulk_runtime import context
    bulk = BASE / 'bulk-5.2'
    ctx = context(CONFIG, proposal=bulk / 'fixture-proposal-review.json',
                  review=bulk / 'fixture-review.json',
                  expanded=ROOT / 'evaluation/fixtures/registry.m5.json')
    for path in dbs[1:]:
        state = RunState(path, builder=ctx.builder, limiter=opened_limiter,
                         artifacts=ctx.artifacts, mode='live')
        migrate_checkpoint(path, state.identity, old_policy)
        RunState.open(path, builder=ctx.builder, limiter=opened_limiter,
                      artifacts=ctx.artifacts, mode='live')
    print(json.dumps({'status': 'migrated', 'checkpoints': len(dbs),
                      'attempts_preserved': len(ledger_state['attempts']),
                      'pending': 0, 'max_concurrency': new_limiter.policy.max_concurrency}))


if __name__ == '__main__':
    main()
