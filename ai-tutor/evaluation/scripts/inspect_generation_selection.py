"""Offline selection inspection; outputs only local metadata, never raw prompts."""
from __future__ import annotations
import argparse
import json
from pathlib import Path
import sys

PROJECT_ROOT = Path(__file__).resolve().parents[2]
if str(PROJECT_ROOT) not in sys.path: sys.path.insert(0,str(PROJECT_ROOT))
from evaluation.scripts.inspect_generation_prompt import load_prepared
from evaluation.scripts.validate_dataset import parse_json
from evaluation.generation.prompt_builder import PromptBuilder
from evaluation.generation.selector import Selector, SelectionDeferred
from evaluation.generation.schemas import PROFILES


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--config',type=Path,default=PROJECT_ROOT/'evaluation/configs/generation.yaml')
    p.add_argument('--slot-id')
    p.add_argument('--split',choices=['development','test'],default='development',help='For automatic next-slot selection only')
    p.add_argument('--history',type=Path,help='Private JSON array of active selection summaries (not approval ledger)')
    p.add_argument('--language',choices=['vi','en'])
    p.add_argument('--difficulty',choices=['easy','medium','hard'])
    p.add_argument('--profile',choices=PROFILES)
    p.add_argument('--fixture-id')
    p.add_argument('--target-document-id',help='Owner-reviewed forbidden document ID for isolation; metadata only')
    p.add_argument('--topic-hint',default='',help='Short reviewed topic label; no private payload or excerpts')
    p.add_argument('--topic-reviewed',action='store_true',help='Attest project owner reviewed the topic label and target')
    args=p.parse_args(argv)
    try:
        config,slots,pool,registry=load_prepared(args.config,PROJECT_ROOT)
        history=parse_json(args.history.read_text(encoding='utf-8-sig')) if args.history else []
        if not isinstance(history,list): raise ValueError('History must be a JSON array')
        selector=Selector(config=config,slots=slots,pool=pool,registry=registry,builder=PromptBuilder(PROJECT_ROOT/config['paths']['prompts'],config),history=history)
        result=selector.select(args.slot_id or selector.next_slot(args.split),language=args.language,difficulty=args.difficulty,profile=args.profile,fixture_id=args.fixture_id,topic_hint=args.topic_hint,topic_reviewed=args.topic_reviewed,target_document_id=args.target_document_id)
        print(json.dumps(result.summary(),ensure_ascii=False,indent=2))
        print('SELECTION INSPECTION PASS')
        return 0
    except SelectionDeferred as exc:
        print(f'DEFERRED: {exc}',file=sys.stderr); return 2
    except (ValueError, KeyError, TypeError, OSError) as exc:
        print(f'ERROR: {exc}',file=sys.stderr); return 1


if __name__=='__main__': raise SystemExit(main())
