"""Verify frozen M4 inputs and print the M5 baseline inventory. No dispatch."""
import argparse
import json
from pathlib import Path
import sys

ROOT=Path(__file__).resolve().parents[2]
if str(ROOT) not in sys.path:
    sys.path.insert(0,str(ROOT))
from evaluation.generation.golden_plan import inventory
from evaluation.generation.run_state import input_fingerprint, _restore
from evaluation.scripts import smoke_generation as smoke


def main(argv=None):
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--config',type=Path,default=ROOT/'evaluation/configs/generation-deepseek.yaml')
    args=parser.parse_args(argv)
    try:
        inputs=smoke.load(args.config,root=ROOT)
        plan_path,_=smoke.plan_files(inputs)
        plan=None
        if plan_path.exists():
            plan=smoke.read(plan_path)
            if plan['base_fingerprint']!=input_fingerprint(inputs.builder,inputs.artifacts):
                raise ValueError('Smoke plan fingerprint mismatch')
            for recipe in plan['recipes']:
                _restore(inputs.builder,recipe)
        b=inputs.builder
        result=inventory(b.slots,b.pool,b.config,plan)
        print(json.dumps(result,ensure_ascii=False,indent=2))
        return 0
    except (ValueError,KeyError,TypeError,OSError,RuntimeError):
        print('ERROR: M5 offline input/plan verification failed; inspect local artifacts. No dispatch.',file=sys.stderr)
        return 1


if __name__=='__main__':
    raise SystemExit(main())
