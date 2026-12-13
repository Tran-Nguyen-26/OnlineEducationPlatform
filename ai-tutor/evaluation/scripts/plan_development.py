"""M5.3 Development planning from the current verified bulk checkpoint."""
import argparse
import json
from pathlib import Path
import sys
ROOT=Path(__file__).resolve().parents[2]
if str(ROOT) not in sys.path: sys.path.insert(0,str(ROOT))
from evaluation.scripts.bulk_dataset import load, read, write
from evaluation.generation.development import development_plan, from_session
from evaluation.generation.bulk_runtime import context, state
from evaluation.generation.bulk_session import BulkSession
from evaluation.generation.bulk_scenarios import require
from evaluation.generation.quota_planner import load_pilot


def main(argv=None):
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--config',required=True); p.add_argument('--out',required=True)
    p.add_argument('--specs-out',required=True); p.add_argument('--owner',required=True)
    p.add_argument('--scenario-specs'); p.add_argument('--fixture-proposal'); p.add_argument('--fixture-review'); p.add_argument('--expanded-registry')
    p.add_argument('--confirm-empty-approved-inventory',action='store_true')
    a=p.parse_args(argv)
    try:
        destinations=[Path(a.out).resolve(),Path(a.specs_out).resolve()]
        require(destinations[0]!=destinations[1] and all(not path.exists() for path in destinations),
                'Use distinct new private output paths')
        specs=read(a.scenario_specs) if a.scenario_specs else ()
        ctx=context(a.config,proposal=a.fixture_proposal,review=a.fixture_review,expanded=a.expanded_registry)
        if a.confirm_empty_approved_inventory:
            require(not ctx.checkpoint.exists(), 'Bulk checkpoint exists; use live inventory planning')
            i=load(a.config,proposal=a.fixture_proposal,review=a.fixture_review,expanded=a.expanded_registry)
            pilot=load_pilot(i.artifacts['pilot'],i.builder.config)
            report=development_plan(i.builder,pilot,specs=specs,owner_id=a.owner)
            report['inventory_mode']='baseline_only_not_checkpoint'
        else:
            session=BulkSession(state(ctx),owner_id=a.owner)
            report=from_session(session,specs=specs)
            report['inventory_mode']='verified_bulk_checkpoint'
        write(a.out,report); write(a.specs_out,report['next_specs'])
        print(json.dumps({k:report[k] for k in ('status','target','approved','remaining','inventory_mode','dispatch_authorized','live_api_calls')},indent=2)); return 0
    except (ValueError,KeyError,TypeError,OSError,RuntimeError,ImportError,AttributeError):
        print('ERROR: Development planning failed; inspect verified local inputs and checkpoint. No dispatch.',file=sys.stderr); return 1

if __name__=='__main__': raise SystemExit(main())
