"""M5.4 offline handoff verification and initial private Test batch proposal."""
import argparse
import json
from pathlib import Path
import sys
ROOT=Path(__file__).resolve().parents[2]
if str(ROOT) not in sys.path: sys.path.insert(0,str(ROOT))
from evaluation.generation.heldout import verify_development_snapshot, heldout_plan
from evaluation.scripts.bulk_dataset import load, read, write


def main(argv=None):
    p=argparse.ArgumentParser(description=__doc__)
    for name in ('config','owner','development-snapshot','manifest-sha256','out','specs-out'):
        p.add_argument('--'+name,required=True)
    for name in ('scenario-specs','fixture-proposal','fixture-review','expanded-registry'):
        p.add_argument('--'+name)
    p.add_argument('--confirm-empty-test-inventory',action='store_true')
    a=p.parse_args(argv)
    try:
        if not a.confirm_empty_test_inventory: raise ValueError('Explicit baseline confirmation required')
        private=(ROOT/'evaluation/results/generation').resolve()
        for path in (a.development_snapshot,a.out,a.specs_out):
            if not Path(path).resolve().is_relative_to(private): raise ValueError('Private generation paths required')
        i=load(a.config,proposal=a.fixture_proposal,review=a.fixture_review,expanded=a.expanded_registry)
        _,pilot,dev=verify_development_snapshot(i.builder,i.artifacts,a.development_snapshot,owner_id=a.owner,expected_manifest_sha256=a.manifest_sha256)
        report=heldout_plan(i.builder,pilot,dev,specs=read(a.scenario_specs) if a.scenario_specs else (),owner_id=a.owner)
        report.update(inventory_mode='baseline_only_not_checkpoint',development_manifest_sha256=a.manifest_sha256)
        write(a.out,report); write(a.specs_out,report['next_specs'])
        print(json.dumps({k:report[k] for k in ('status','target','approved','remaining','inventory_mode','dispatch_authorized','live_api_calls')},indent=2)); return 0
    except (ValueError,KeyError,TypeError,OSError,RuntimeError,ImportError,AttributeError):
        print('ERROR: Held-out baseline planning failed; verify Development snapshot and private inputs. No dispatch.',file=sys.stderr); return 1

if __name__=='__main__': raise SystemExit(main())
