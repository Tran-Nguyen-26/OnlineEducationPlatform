"""M4.6 Excel/CSV review rehearsal, no live calls and no gold export."""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import sys

PROJECT_ROOT=Path(__file__).resolve().parents[2]
if str(PROJECT_ROOT) not in sys.path: sys.path.insert(0,str(PROJECT_ROOT))
from evaluation.generation.review import ReviewWorkflow, ReviewError
from evaluation.generation.candidate_builder import content_hash
from evaluation.scripts import generate_dataset as generation
from evaluation.scripts.validate_dataset import parse_json


def parser():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--config',type=Path,default=PROJECT_ROOT/'evaluation/configs/generation.yaml')
    q=p.add_subparsers(dest='command',required=True)
    a=q.add_parser('export'); a.add_argument('--out',required=True,type=Path); a.add_argument('--embeddings',type=Path)
    a=q.add_parser('pairs-export'); a.add_argument('--out',required=True,type=Path); a.add_argument('--embeddings',type=Path)
    a=q.add_parser('audit'); a.add_argument('--out',required=True,type=Path); a.add_argument('--embeddings',type=Path)
    a=q.add_parser('import'); a.add_argument('--csv',required=True,type=Path); a.add_argument('--adjudications',type=Path); a.add_argument('--embeddings',type=Path)
    a.add_argument('--owner-id',required=True); a.add_argument('--confirm-owner',action='store_true')
    a=q.add_parser('revise'); a.add_argument('--case-id',required=True); a.add_argument('--patch',type=Path,required=True)
    a.add_argument('--owner-id',required=True); a.add_argument('--confirm-owner',action='store_true'); a.add_argument('--notes',required=True)
    a=q.add_parser('defer'); a.add_argument('--slot-id',required=True); a.add_argument('--owner-id',required=True); a.add_argument('--confirm-owner',action='store_true'); a.add_argument('--notes',required=True)
    q.add_parser('status')
    # All subsequent batches use this guarded wrapper; preserve old CLI hash.
    a=q.add_parser('run'); a.add_argument('--run-id',required=True); a.add_argument('--count',type=int,default=1); a.add_argument('--slot-id')
    a.add_argument('--language',choices=['vi','en']); a.add_argument('--difficulty',choices=['easy','medium','hard']); a.add_argument('--profile',choices=generation.PROFILES)
    a.add_argument('--fixture-id'); a.add_argument('--target-document-id'); a.add_argument('--topic-hint',default=''); a.add_argument('--topic-reviewed',action='store_true')
    a.add_argument('--mock-scenario',choices=generation.mock_provider.SCENARIOS,default='success')
    return p


def main(argv=None):
    args=parser().parse_args(argv)
    try:
        inputs=generation.load_inputs(args.config); state=generation.open_state(inputs)
        review=ReviewWorkflow(state,artifacts=inputs.artifacts,private_dir=inputs.state_dir)
        def read(path):
            return parse_json(review.private_path(path).read_text(encoding='utf-8-sig')) if path else None
        embeddings=read(getattr(args,'embeddings',None))
        if args.command=='export':
            result=review.export(args.out,embedding_payload=embeddings)
        elif args.command=='pairs-export':
            report=review.audit(embeddings)
            if report['status']!='needs_duplicate_review': raise ReviewError('No adjudicable duplicate flags; resolve blockers first')
            payload={'audit_sha256':content_hash(report),'reviewer_id':'','pairs':[{'left_id':p['left_id'],'right_id':p['right_id'],'decision':'','notes':'','reasons':p['reasons']} for p in report['pairs'] if p['severity']=='review']}
            with review.private_path(args.out).open('x',encoding='utf-8',newline='\n') as f:
                json.dump(payload,f,ensure_ascii=False,indent=2); f.write('\n')
            result={'status':'pair_template_exported','pairs':len(payload['pairs']),'live_api_calls':0}
        elif args.command=='audit':
            report=review.audit(embeddings)
            with review.private_path(args.out).open('x',encoding='utf-8',newline='\n') as f:
                json.dump(report,f,ensure_ascii=False,indent=2); f.write('\n')
            result={'status':report['status'],'audit_sha256':content_hash(report),'counts':report['counts'],'live_api_calls':0}
        elif args.command=='import':
            result=review.import_decisions(args.csv,owner_id=args.owner_id,confirm_owner=args.confirm_owner,adjudications=read(args.adjudications),embedding_payload=embeddings)
        elif args.command=='revise':
            result=review.revise(args.case_id,read(args.patch),owner_id=args.owner_id,confirm_owner=args.confirm_owner,notes=args.notes)
        elif args.command=='defer':
            result=review.defer(args.slot_id,owner_id=args.owner_id,confirm_owner=args.confirm_owner,notes=args.notes)
        elif args.command=='run':
            review.generation_guard(slot_id=args.slot_id,count=args.count)
            result=generation.generate_batch(review.generation_view(explicit_slot=args.slot_id),generation.coordinator(state,args.mock_scenario),run_id=args.run_id,count=args.count,slot_id=args.slot_id,
                **{k:getattr(args,k) for k in ('language','difficulty','profile','fixture_id','target_document_id','topic_hint','topic_reviewed')})
        else:
            result=review.summary()
        print(json.dumps(result,ensure_ascii=False,indent=2))
        if args.command in {'run','audit'}:
            status=result.get('status')
            if status in {'blocked','fatal'}:
                return 1
            if status in {'paused','selection_deferred','awaiting_absence_review','run_exhausted',
                          'retry_exhausted','impossible','candidate_rejected','no_available_slots',
                          'regeneration_required','incomplete','empty','needs_duplicate_review'}:
                return 2
        return 0
    except Exception as e:
        # Only fixed ReviewError diagnostics may be shown. Other exceptions can contain private data.
        print(f'ERROR: {e}' if isinstance(e,ReviewError) else f'ERROR: {type(e).__name__}; inspect private inputs locally',file=sys.stderr)
        return 1

if __name__=='__main__': raise SystemExit(main())
