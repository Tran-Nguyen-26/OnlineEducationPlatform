"""Audit the whole M4.4.7 mock checkpoint, without mutating it or invoking a provider."""
from __future__ import annotations
import argparse
import json
from pathlib import Path
import sys

PROJECT_ROOT=Path(__file__).resolve().parents[2]
if str(PROJECT_ROOT) not in sys.path: sys.path.insert(0,str(PROJECT_ROOT))
from evaluation.scripts.generate_dataset import load_inputs, open_state
from evaluation.scripts.validate_dataset import parse_json
from evaluation.generation.candidate_quality import audit_candidates, snapshot_candidates, adjudicate_pairs, QualityError


def check(inputs, state, embedding_payload=None):
    candidates,unresolved,digest=snapshot_candidates(state)
    result=audit_candidates(candidates,builder=inputs.builder,artifacts=inputs.artifacts,private_dir=inputs.state_dir,
                            unresolved=unresolved,snapshot_sha256=digest,embedding_payload=embedding_payload)
    # Recheck after expensive original-source validation; no stale report.
    _,_,after=snapshot_candidates(state)
    if digest!=after: raise QualityError('Checkpoint changed during audit; rerun')
    return result


def main(argv=None):
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--config',type=Path,default=PROJECT_ROOT/'evaluation/configs/generation.yaml')
    p.add_argument('--report',type=Path,help='New JSON report inside private mock directory')
    p.add_argument('--adjudications',type=Path,help='Optional hash-bound human pair decisions in private mock directory')
    p.add_argument('--embeddings',type=Path,help='Optional local, complete question vector index in private mock directory')
    args=p.parse_args(argv)
    try:
        inputs=load_inputs(args.config); state=open_state(inputs)
        def private(path):
            path=path.resolve()
            if not path.is_relative_to(inputs.state_dir.resolve()): raise QualityError('Report/index must be in private mock state directory')
            return path
        out=private(args.report) if args.report else None
        payload=parse_json(private(args.embeddings).read_text(encoding='utf-8-sig')) if args.embeddings else None
        report=check(inputs,state,payload)
        if args.adjudications:
            report=adjudicate_pairs(report,parse_json(private(args.adjudications).read_text(encoding='utf-8-sig')))
        if out:
            with out.open('x',encoding='utf-8',newline='\n') as f: json.dump(report,f,ensure_ascii=False,indent=2); f.write('\n')
        # Summary only; per-case report can be saved privately.
        print(json.dumps({k:report[k] for k in ('status','validation','counts','approved_slots','live_api_calls','contains_mock_candidates')},indent=2))
        return 0 if report['status']=='ready_for_human_review' else 1 if report['status']=='blocked' else 2
    except Exception as e:
        print(f'ERROR: {type(e).__name__}; inspect private inputs locally. No automatic reset.',file=sys.stderr)
        return 1

if __name__=='__main__': raise SystemExit(main())
