"""Rebind private DeepSeek checkpoints after the explicit draft Test gate change."""
from pathlib import Path
import hashlib
import json
import sqlite3
import sys

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT))
from evaluation.generation.bulk_runtime import context
from evaluation.generation.rate_limiter import RateLimiter
from evaluation.generation.run_state import RunState
from evaluation.generation.candidate_builder import content_hash

BASE=ROOT/'evaluation/results/generation'
BACKUP=Path('E:/Projects/oep-ai-tutor-bulk-session-backup-2026-12-10/generation')

def main():
    if sys.argv[1:]!=['--apply']:
        raise RuntimeError('Explicit --apply required')
    bulk=BASE/'bulk-5.2'
    ctx=context(ROOT/'evaluation/configs/generation-deepseek.yaml',
                proposal=bulk/'fixture-proposal-review.json',review=bulk/'fixture-review.json',
                expanded=ROOT/'evaluation/fixtures/registry.m5.json')
    limiter=RateLimiter.open(ctx.builder.config,ctx.ledger,mode='live')
    paths=[bulk/'checkpoint.live.sqlite3']+sorted((BASE/'deferred-dev').rglob('checkpoint.live.sqlite3'))+sorted((BASE/'deferred-test').rglob('checkpoint.live.sqlite3'))
    for p in paths:
        saved=BACKUP/p.relative_to(BASE)
        if not saved.is_file() or hashlib.sha256(saved.read_bytes()).digest()!=hashlib.sha256(p.read_bytes()).digest():
            raise RuntimeError('Backup mismatch: '+str(p))
    for p in paths:
        new=RunState(p,builder=ctx.builder,limiter=limiter,artifacts=ctx.artifacts,mode='live')
        with sqlite3.connect(p) as db:
            db.execute('BEGIN IMMEDIATE')
            row=db.execute('SELECT payload,sha256 FROM checkpoint WHERE id=1').fetchone()
            state=json.loads(row[0])
            if content_hash(state)!=row[1]:
                raise RuntimeError('Checkpoint checksum mismatch: '+str(p))
            old=state['identity']; latest=new.identity
            if old['ledger_policy']!=latest['ledger_policy'] or old['ledger_path']!=latest['ledger_path']:
                raise RuntimeError('Ledger identity changed: '+str(p))
            changed=[k for k in old['inputs']['artifacts'] if old['inputs']['artifacts'][k]!=latest['inputs']['artifacts'][k]]
            if changed!=['bulk_bulk_session'] or {k:v for k,v in old['inputs'].items() if k!='artifacts'}!={k:v for k,v in latest['inputs'].items() if k!='artifacts'}:
                raise RuntimeError('Unexpected input change: '+str(p)+' '+str(changed))
            state['identity']=latest
            db.execute('UPDATE checkpoint SET payload=?,sha256=? WHERE id=1',
                       (json.dumps(state,ensure_ascii=False,sort_keys=True,separators=(',',':')),content_hash(state)))
            db.commit()
        RunState.open(p,builder=ctx.builder,limiter=limiter,artifacts=ctx.artifacts,mode='live')
    print(json.dumps({'status':'rehash_complete','checkpoints':len(paths)}))

if __name__=='__main__':main()
