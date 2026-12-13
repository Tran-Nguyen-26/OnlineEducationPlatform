"""M5.2 DeepSeek bulk CLI with explicit live authorization and review gates."""
from __future__ import annotations
import argparse
import json
import os
from pathlib import Path
import sys

ROOT=Path(__file__).resolve().parents[2]
if str(ROOT) not in sys.path: sys.path.insert(0,str(ROOT))
from evaluation.generation.bulk_scenarios import digest, propose_expansion, merge_expansion, scenario_inventory
from evaluation.generation.bulk_authorization import build_batch, authorization_template, validate_authorization


def private(directory, path):
    raw=Path(path)
    value=(raw if raw.is_absolute() else (directory / raw if len(raw.parts)==1 else ROOT / raw)).resolve()
    if not value.is_relative_to(directory.resolve()) or value==directory.resolve():
        raise ValueError('Private bulk path required')
    return value


def live_args(command, *, plan=False, auth=False, report=False):
    command.add_argument('--config',default='evaluation/configs/generation-deepseek.yaml')
    command.add_argument('--owner',required=True)
    for flag in ('fixture-proposal','fixture-review','expanded-registry'):
        command.add_argument('--'+flag)
    if plan: command.add_argument('--plan',required=True)
    if auth: command.add_argument('--authorization',required=True)
    if report: command.add_argument('--smoke-report')


def runtime(a, *, create=False):
    from evaluation.generation.bulk_runtime import context, state
    from evaluation.generation.bulk_session import BulkSession
    from evaluation.generation.bulk_authorization import verify_smoke_checkpoint
    from types import SimpleNamespace

    ctx=context(a.config,proposal=a.fixture_proposal,review=a.fixture_review,expanded=a.expanded_registry)
    smoke_report=read(a.smoke_report) if getattr(a,'smoke_report',None) else read(ctx.smoke_report_path)
    if create:
        # Verify the accepted smoke record before creating an irreversible checkpoint.
        shadow=SimpleNamespace(mode='live',path=ctx.checkpoint,limiter=ctx.smoke_state.limiter,builder=ctx.builder)
        verify_smoke_checkpoint(ctx.smoke_state,shadow,smoke_report,a.owner)
    opened=state(ctx,create=create)
    return ctx,BulkSession(opened,owner_id=a.owner),smoke_report


def authorized_inputs(a, ctx, smoke_report):
    plan_path=private(ctx.directory,a.plan)
    auth_path=private(ctx.directory,a.authorization)
    plan,auth=read(plan_path),read(auth_path)
    return plan,auth,auth_path


def dispatch(a, ctx, session, smoke_report, plan, auth, auth_path):
    from evaluation.generation.bulk_client import AuthorizedBulkDeepSeekClient
    from evaluation.generation.retry import RetryCoordinator
    if not a.confirm_live:
        raise ValueError('Explicit --confirm-live required')
    if not os.environ.get('DEEPSEEK_API_KEY','').strip():
        raise ValueError('DEEPSEEK_API_KEY missing')
    gate=session.make_attempt_gate(plan,auth,smoke_report,
        base_builder=ctx.base_builder,base_artifacts=ctx.base_artifacts,
        smoke_state=ctx.smoke_state,read_current_authorization=lambda:read(auth_path))
    client=AuthorizedBulkDeepSeekClient(session.state,gate)
    return client,RetryCoordinator(session.state.builder.config,client,session.state.limiter)


def read(path):
    return json.loads(Path(path).read_text(encoding='utf-8-sig'))


def write(path, value):
    path=Path(path).resolve()
    # Private results and fixtures are already project-local. Exclusive write.
    if not any(path.is_relative_to(ROOT / p) for p in ('evaluation/results/generation','evaluation/fixtures')):
        raise ValueError('Private evaluation output path required')
    path.parent.mkdir(parents=True,exist_ok=True)
    with path.open('x',encoding='utf-8',newline='\n') as f:
        json.dump(value,f,ensure_ascii=False,indent=2,allow_nan=False); f.write('\n')


def load(config, *, proposal=None, review=None, expanded=None):
    # Reuse the local current DeepSeek M4.7 loader, not a new provider configuration.
    from evaluation.scripts import smoke_generation
    inputs=smoke_generation.load(Path(config),root=ROOT)
    if inputs.builder.config['provider']['name'].lower()!='deepseek':
        raise ValueError('Use current DeepSeek generation config')
    if any((proposal,review,expanded)):
        if not all((proposal,review,expanded)): raise ValueError('Provide all three expansion files')
        from evaluation.generation.candidate_builder import CandidateBuilder
        base=inputs.builder; paths=inputs.artifacts
        expanded=Path(expanded).resolve(); frozen=Path(paths['registry']).resolve()
        if expanded==frozen or expanded.parent!=frozen.parent: raise ValueError('Expansion must be beside frozen registry')
        att=read(review); merged=merge_expansion(base.registry,read(proposal),att,owner_id=att['owner_id'])
        if merged!=read(expanded): raise ValueError('Reviewed expansion differs from registry on disk')
        inputs.builder=CandidateBuilder(config=base.config,slots=base.slots,pool=base.pool,registry=merged,prompt_builder=base.prompt_builder,schema_path=paths['schema'])
        inputs.artifacts={**paths,'registry':expanded,'pilot_registry':frozen,'fixture_proposal':Path(proposal).resolve(),'fixture_review':Path(review).resolve()}
    return inputs


def parser():
    p=argparse.ArgumentParser(description=__doc__); sub=p.add_subparsers(dest='cmd',required=True)
    q=sub.add_parser('scenario-audit'); q.add_argument('--config',required=True); q.add_argument('--out',required=True)
    for flag in ('fixture-proposal','fixture-review','expanded-registry'): q.add_argument('--'+flag)
    q=sub.add_parser('fixture-propose'); q.add_argument('--registry',required=True); q.add_argument('--out',required=True)
    q=sub.add_parser('fixture-merge'); q.add_argument('--registry',required=True); q.add_argument('--proposal',required=True); q.add_argument('--review',required=True); q.add_argument('--owner',required=True); q.add_argument('--out',required=True)
    q=sub.add_parser('plan'); q.add_argument('--config',required=True); q.add_argument('--specs',required=True); q.add_argument('--split',choices=['development','test'],default='development'); q.add_argument('--owner',required=True); q.add_argument('--smoke-report',required=True); q.add_argument('--out',required=True); q.add_argument('--authorization-out',required=True)
    for flag in ('fixture-proposal','fixture-review','expanded-registry'): q.add_argument('--'+flag)
    q=sub.add_parser('preflight'); q.add_argument('--plan',required=True); q.add_argument('--authorization',required=True); q.add_argument('--smoke-report',required=True)
    q=sub.add_parser('init'); live_args(q,report=True)
    q=sub.add_parser('start-run'); live_args(q); q.add_argument('--run-id',required=True); q.add_argument('--split',choices=['development','test'],default='development')
    q=sub.add_parser('status'); live_args(q)
    q=sub.add_parser('bind'); live_args(q,plan=True,auth=True,report=True); q.add_argument('--run-id',required=True)
    q=sub.add_parser('run'); live_args(q,plan=True,auth=True,report=True); q.add_argument('--count',type=int,default=1); q.add_argument('--confirm-live',action='store_true')
    q=sub.add_parser('resume'); live_args(q,plan=True,auth=True,report=True); q.add_argument('--operation-id',required=True); q.add_argument('--confirm-live',action='store_true')
    q=sub.add_parser('absence-export'); live_args(q); q.add_argument('--operation-id',required=True); q.add_argument('--out',required=True)
    q=sub.add_parser('absence-review'); live_args(q); q.add_argument('--operation-id',required=True); q.add_argument('--file',required=True); q.add_argument('--confirm-owner',action='store_true')
    q=sub.add_parser('review-export'); live_args(q); q.add_argument('--out',required=True); q.add_argument('--audit',required=True)
    q=sub.add_parser('review-preview'); live_args(q); q.add_argument('--file',required=True)
    q=sub.add_parser('review-import'); live_args(q); q.add_argument('--file',required=True); q.add_argument('--review-sha256',required=True); q.add_argument('--approval-audit-sha256'); q.add_argument('--adjudications'); q.add_argument('--confirm-owner',action='store_true')
    q=sub.add_parser('promote-preview'); live_args(q); q.add_argument('--case-id',action='append',required=True); q.add_argument('--out',required=True); q.add_argument('--audit',required=True); q.add_argument('--allow-additive-registry-migration',action='store_true'); q.add_argument('--migration-notes',default='')
    q=sub.add_parser('promote-import'); live_args(q); q.add_argument('--file',required=True); q.add_argument('--adjudications'); q.add_argument('--confirm-owner',action='store_true')
    q=sub.add_parser('recover'); live_args(q); q.add_argument('--operation-id',required=True); q.add_argument('--confirm-no-request-in-flight',action='store_true'); q.add_argument('--notes',required=True)
    q=sub.add_parser('close-run'); live_args(q); q.add_argument('--run-id',required=True)
    q=sub.add_parser('close-failed-batch'); live_args(q); q.add_argument('--notes',required=True); q.add_argument('--confirm-owner',action='store_true')
    return p


def live_main(a):
    from evaluation.generation.bulk_authorization import verify_smoke_checkpoint
    from evaluation.generation.bulk_scenarios import require
    from evaluation.generation.candidate_quality import audit_candidates
    from evaluation.generation.candidate_builder import content_hash, AbsenceCheck

    ctx,session,smoke_report=runtime(a,create=a.cmd=='init')
    state=session.state
    if a.cmd=='init':
        initial=session.status()
        return {'status':'bulk_checkpoint_initialized','shared_ledger':str(ctx.ledger),
                'approved_slots':initial['approved_slots'],'remaining_slots':initial['remaining_slots']}
    if a.cmd=='start-run':
        state.start_run(a.run_id,split=a.split)
        return {'status':'run_started','run_id':a.run_id,'split':a.split}
    if a.cmd=='status':
        return {'state':state.summary(),'bulk':session.status()}
    if a.cmd=='close-run':
        state.close_run(a.run_id)
        return {'status':'run_closed','run_id':a.run_id}
    if a.cmd=='close-failed-batch':
        return session.close_failed_batch(confirm_owner=a.confirm_owner,notes=a.notes)
    if a.cmd=='recover':
        return state.recover_unknown(a.operation_id,confirm_no_request_in_flight=a.confirm_no_request_in_flight,notes=a.notes)
    if a.cmd=='bind':
        plan,auth,_=authorized_inputs(a,ctx,smoke_report)
        return session.bind_batch(a.run_id,plan,auth,smoke_report,base_builder=ctx.base_builder,
            base_artifacts=ctx.base_artifacts,smoke_state=ctx.smoke_state)
    if a.cmd in {'run','resume'}:
        plan,auth,auth_path=authorized_inputs(a,ctx,smoke_report)
        client,coordinator=dispatch(a,ctx,session,smoke_report,plan,auth,auth_path)
        try:
            if a.cmd=='resume':
                op=state.operation_summary(a.operation_id)
                require(op['slot_id'] in {r['slot_id'] for r in plan['recipes']},'Operation outside reviewed batch')
                if op['status']=='dto_ready':
                    return {**session.assemble_saved(a.operation_id),'dispatch_authorized':False}
                if op['status'] in {'ready','paused'}:
                    op=state.execute(a.operation_id,coordinator)
                if op['status']=='dto_ready': op=session.assemble_saved(a.operation_id)
                return {**op,'dispatch_authorized':True}
            require(type(a.count) is int and 1<=a.count<=state.batch_size,'Invalid batch count')
            with state._transaction() as snapshot:
                batch=session._control(snapshot)['batch']
                require(batch and batch['plan_sha256']==digest(plan) and batch['authorization_sha256']==digest(auth),'Reviewed batch not bound')
                used={o['recipe']['slot_id'] for o in snapshot['operations'].values()}
            todo=[r['slot_id'] for r in plan['recipes'] if r['slot_id'] not in used]
            require(a.count<=len(todo),'No unprepared planned slots remain')
            results=[]
            for slot_id in todo[:a.count]:
                oid=session.prepare_slot(slot_id,plan,auth,smoke_report,
                    base_builder=ctx.base_builder,base_artifacts=ctx.base_artifacts,smoke_state=ctx.smoke_state)
                op=state.execute(oid,coordinator)
                if op['status']=='dto_ready': op=session.assemble_saved(oid)
                results.append(op)
                if op['status']!='pending_review': break
            return {'operations':results,'dispatch_authorized':True,'live_api_calls':None}
        finally:
            client.close()
    if a.cmd=='absence-export':
        proposal=state.absence_proposal(a.operation_id)
        write(private(ctx.directory,a.out),proposal)
        return {'status':'absence_exported','operation_id':a.operation_id}
    if a.cmd=='absence-review':
        require(a.confirm_owner,'Owner confirmation required')
        row=read(private(ctx.directory,a.file)); proposal=state.absence_proposal(a.operation_id)
        require(row.get('reviewer_id')==a.owner and row.get('operation_id')==a.operation_id and
                row.get('dto_sha256')==proposal['dto_sha256'] and row.get('request_sha256')==proposal['request_sha256'] and
                isinstance(row.get('notes'),str) and row['notes'].strip(),'Stale or missing absence review')
        if row.get('decision')=='rejected':
            state.reject_absence(a.operation_id,reviewer_id=a.owner,notes=row['notes'])
            return state.operation_summary(a.operation_id)
        require(row.get('decision')=='confirmed' and isinstance(row.get('checked_document_ids'),list),'Expected reviewed full scope')
        return session.assemble_saved(a.operation_id,absence_check=AbsenceCheck(row['dto_sha256'],row['request_sha256'],tuple(row['checked_document_ids']),a.owner,row['notes']))
    if a.cmd=='review-export':
        audit=session.export_review(private(ctx.directory,a.out))
        write(private(ctx.directory,a.audit),audit)
        return {'status':'review_exported','rows':state.summary()['pending_review'],'quality_status':audit['status']}
    if a.cmd=='review-preview':
        return session.preview_import(private(ctx.directory,a.file))
    if a.cmd=='review-import':
        return session.import_review(private(ctx.directory,a.file),confirm_owner=a.confirm_owner,
            review_sha256=a.review_sha256,approval_audit_sha256=a.approval_audit_sha256,
            adjudications=read(private(ctx.directory,a.adjudications)) if a.adjudications else None)
    if a.cmd=='promote-preview':
        from evaluation.generation.bulk_session import promotion_candidate
        verify_smoke_checkpoint(ctx.smoke_state,state,smoke_report,a.owner)
        require(1<=len(a.case_id)<=5 and len(set(a.case_id))==len(a.case_id),'Promotion cap or duplicate IDs')
        with ctx.smoke_state._transaction() as source:
            ctx.smoke_state._check_ledger(source)
            snapshot_sha=digest(source)
            selected=[promotion_candidate(ctx.smoke_state._candidate(source['operations'][cid]),
                smoke_registry=ctx.smoke_state.builder.registry,bulk_registry=state.builder.registry,
                owner_id=a.owner,allow_additive_registry_migration=a.allow_additive_registry_migration,
                migration_notes=a.migration_notes) for cid in a.case_id]
            require(all(source['operations'][cid]['status']=='smoke_approved' for cid in a.case_id),'Smoke approval required')
        with state._transaction() as target:
            previous=session._records(target)
            audit=audit_candidates([r.original for r in previous]+selected,builder=state.builder,
                artifacts=state.artifacts,private_dir=ctx.directory)
        rows=[{'case_id':b.case['id'],'candidate_sha256':digest(b.case),
               'provenance_sha256':digest(b.provenance),'audit_sha256':digest(audit),
               'decision':'','reviewer_id':'','notes':'',
               **{k:False for k in ('content_checked','evidence_checked','policy_checked','family_checked','labels_checked')}} for b in selected]
        template={'source_snapshot_sha256':snapshot_sha,'case_ids':a.case_id,'decisions':rows,
                  'allow_additive_registry_migration':a.allow_additive_registry_migration,
                  'migration_notes':a.migration_notes}
        write(private(ctx.directory,a.out),template); write(private(ctx.directory,a.audit),audit)
        return {'status':'promotion_previewed','cases':len(rows),'quality_status':audit['status']}
    if a.cmd=='promote-import':
        require(a.confirm_owner,'Owner confirmation required')
        row=read(private(ctx.directory,a.file))
        require(all(d.get('decision')=='approved' and d.get('reviewer_id')==a.owner and
                    isinstance(d.get('notes'),str) and d['notes'].strip() and
                    all(d.get(k) is True for k in ('content_checked','evidence_checked','policy_checked','family_checked','labels_checked'))
                    for d in row['decisions']),'Complete owner promotion review required')
        return session.promote_smoke(ctx.smoke_state,row['case_ids'],row['decisions'],
            confirm_owner=True,source_snapshot_sha256=row['source_snapshot_sha256'],
            adjudications=read(private(ctx.directory,a.adjudications)) if a.adjudications else None,
            allow_additive_registry_migration=row.get('allow_additive_registry_migration') is True,
            migration_notes=row.get('migration_notes',''))
    raise ValueError('Unsupported live command')


def main(argv=None):
    a=parser().parse_args(argv)
    try:
        if a.cmd=='fixture-propose':
            result=propose_expansion(read(a.registry)); write(a.out,result); result={'proposed_fixtures':sorted(result['fixtures']),'proposal_sha256':digest(result)}
        elif a.cmd=='fixture-merge':
            source=Path(a.registry).resolve(); dest=Path(a.out).resolve()
            if dest.parent!=source.parent or dest==source: raise ValueError('Expansion must be a new registry beside the frozen registry')
            value=merge_expansion(read(source),read(a.proposal),read(a.review),owner_id=a.owner); write(dest,value); result={'registry_sha256':digest(value),'frozen_registry_unchanged':True}
        elif a.cmd=='scenario-audit':
            i=load(a.config,proposal=a.fixture_proposal,review=a.fixture_review,expanded=a.expanded_registry); report=scenario_inventory(i.builder.slots,i.builder.registry); write(a.out,report); result={k:v for k,v in report.items() if k!='rows'}
        elif a.cmd=='plan':
            i=load(a.config,proposal=a.fixture_proposal,review=a.fixture_review,expanded=a.expanded_registry); value=build_batch(i.builder,i.artifacts,read(a.specs),owner_id=a.owner,split=a.split)
            auth=authorization_template(value,smoke_report_sha256=digest(read(a.smoke_report)))
            destinations=[Path(a.out).resolve(),Path(a.authorization_out).resolve()]
            if destinations[0]==destinations[1] or any(p.exists() for p in destinations):
                raise ValueError('Use two distinct new output paths')
            write(destinations[0],value); write(destinations[1],auth)
            result={'status':'planned_offline','slots':len(value['recipes']),'plan_sha256':digest(value),'authorization_required':True}
        elif a.cmd=='preflight':
            result=validate_authorization(read(a.plan),read(a.authorization),read(a.smoke_report))
        else:
            result=live_main(a)
        print(json.dumps({'live_api_calls':0,'dispatch_authorized':False,**result},ensure_ascii=False,indent=2)); return 0
    except (ValueError,KeyError,TypeError,OSError,RuntimeError,ImportError,AttributeError):
        print('ERROR: M5.2 offline check failed. Inspect local inputs/adapter contract; no live dispatch.',file=sys.stderr); return 1

if __name__=='__main__': raise SystemExit(main())
