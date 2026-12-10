import json
from pathlib import Path

import pytest

from evaluation.generation.quota_planner import sha256
from evaluation.scripts import inspect_generation_prompt as inspector


@pytest.fixture
def prepared(tmp_path, monkeypatch):
    config_path=tmp_path/'config.yaml'; config_path.write_text('approved config', encoding='utf-8')
    inputs={k:f'{k}.json' for k in ('manifest','schema','pilot','registry','validator')}
    for k,path in inputs.items():
        (tmp_path/path).write_text('{}',encoding='utf-8')
    inputs.update(corpus_version='1.0.0',schema_version='0.2.1',pilot_sha256=sha256((tmp_path/'pilot.json').read_bytes()))
    cfg={'inputs':inputs,'evidence':{'pool_path':'evidence_pool.jsonl'}}
    monkeypatch.setattr(inspector,'load_config',lambda _:cfg)
    fingerprints={k:sha256((tmp_path/inputs[k]).read_bytes()) for k in ('manifest','schema','pilot','registry','validator')}
    fingerprints['config']=sha256(config_path.read_bytes())
    plan={'input_sha256':fingerprints,'pilot_sha256':inputs['pilot_sha256'],'corpus_version':'1.0.0','schema_version':'0.2.1','slots':[{'slot_id':str(i)} for i in range(270)]}
    (tmp_path/'generation-plan.json').write_text(json.dumps(plan),encoding='utf-8')
    (tmp_path/'evidence_pool.jsonl').write_text('{"pool_id":"EP-1"}\n',encoding='utf-8')
    report={'status':'prepared_offline','live_api_calls':0,'input_sha256':fingerprints,'slot_count':270,
            'pool_summary':{'records':1},'output_sha256':{name:sha256((tmp_path/name).read_bytes()) for name in ('generation-plan.json','evidence_pool.jsonl')}}
    (tmp_path/'evidence-preparation-report.json').write_text(json.dumps(report),encoding='utf-8')
    return config_path,tmp_path


def test_load_prepared_consistency(prepared):
    _,slots,pool,registry=inspector.load_prepared(*prepared)
    assert len(slots)==270 and list(pool)==['EP-1'] and registry=={}


@pytest.mark.parametrize('name,expected',[('config.yaml','Config changed'),('pilot.json','Prepared input changed'),('evidence_pool.jsonl','Prepared artifact hash mismatch'),('generation-plan.json','Prepared artifact hash mismatch')])
def test_tampered_input_or_output(prepared,name,expected):
    config,root=prepared
    with (root/name).open('ab') as f:
        f.write(b' ')
    with pytest.raises(ValueError,match=expected):
        inspector.load_prepared(config,root)
