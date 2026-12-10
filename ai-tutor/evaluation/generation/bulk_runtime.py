"""Open a separate bulk checkpoint against the existing DeepSeek smoke ledger."""
from __future__ import annotations

from pathlib import Path
from types import SimpleNamespace

from .bulk_scenarios import require
from .candidate_builder import CandidateBuilder
from .prompt_builder import PromptBuilder
from .rate_limiter import RateLimiter
from .run_state import RunState


def context(config, *, proposal=None, review=None, expanded=None):
    from evaluation.scripts import bulk_dataset, smoke_generation

    frozen = bulk_dataset.load(config)
    inputs = (bulk_dataset.load(config, proposal=proposal, review=review, expanded=expanded)
              if any((proposal, review, expanded)) else frozen)
    smoke, _ = smoke_generation.session(frozen)
    live = smoke.state.builder
    base = inputs.builder
    builder = CandidateBuilder(config=live.config, slots=base.slots, pool=base.pool,
                               registry=base.registry,
                               prompt_builder=PromptBuilder(base.prompt_builder.template_dir, live.config),
                               schema_path=inputs.artifacts['schema'])
    code_dir = Path(__file__).resolve().parent
    artifacts = dict(inputs.artifacts)
    for name in ('bulk_authorization.py', 'bulk_scenarios.py', 'bulk_session.py',
                 'bulk_client.py', 'bulk_runtime.py'):
        artifacts['bulk_' + name.removesuffix('.py')] = code_dir / name
    artifacts['bulk_cli'] = Path(bulk_dataset.__file__).resolve()
    directory = frozen.state_dir.parent / 'bulk-5.2'
    require(directory.is_relative_to(frozen.state_dir.parent) and directory.name == 'bulk-5.2',
            'Private bulk directory required')
    return SimpleNamespace(base_builder=base, base_artifacts=inputs.artifacts,
                           builder=builder, artifacts=artifacts, smoke_state=smoke.state,
                           smoke_report_path=frozen.state_dir / 'smoke-report.json',
                           directory=directory,
                           checkpoint=directory / 'checkpoint.live.sqlite3',
                           ledger=smoke.state.limiter.path)


def state(ctx, *, create=False):
    limiter = RateLimiter.open(ctx.builder.config, ctx.ledger, mode='live')
    if create:
        require(not ctx.checkpoint.exists(), 'Bulk checkpoint already exists; inspect, never reset')
        return RunState.create(ctx.checkpoint, builder=ctx.builder, limiter=limiter,
                               artifacts=ctx.artifacts, mode='live')
    require(ctx.checkpoint.is_file(), 'Bulk checkpoint missing; initialize first')
    return RunState.open(ctx.checkpoint, builder=ctx.builder, limiter=limiter,
                         artifacts=ctx.artifacts, mode='live')
