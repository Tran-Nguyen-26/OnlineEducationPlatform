"""Deliberately non-gold SDK double for offline plumbing tests.

No network client, credentials, or real model. Never use these candidates for
quality evaluation or final dataset approval.
"""
from __future__ import annotations

import json
from types import SimpleNamespace as NS
from unittest.mock import Mock
from uuid import uuid4
import httpx

SCENARIOS = ('success', 'transient_once', 'rate_limit_long', 'invalid_dto', 'fatal')
MARKER = '[MOCK ONLY]'


def make_mock_sdk(scenario: str = 'success') -> Mock:
    if scenario not in SCENARIOS:
        raise ValueError('Unknown mock scenario')
    sdk = Mock()
    calls = 0

    def create(**request):
        nonlocal calls
        calls += 1
        if calls == 1 and scenario in {'transient_once', 'rate_limit_long', 'fatal'}:
            status = {'transient_once': 503, 'rate_limit_long': 429, 'fatal': 401}[scenario]
            error = RuntimeError('Simulated provider failure')
            error.status_code = status
            error.response = NS(headers={'retry-after': '120'} if status == 429 else {})
            raise error
        data = json.loads(request['messages'][1]['content'].split('\n', 1)[1])
        profile = data['profile']
        ids = [item['pool_id'] for item in data['evidence']]
        vi = data['language'] == 'vi'
        # Deliberately artificial text, not asserted to be supported by evidence.
        # A fresh opaque ID makes separate mock operations visibly distinct.
        uid = uuid4().hex
        def text(en, vn):
            return f'{MARKER} {vn if vi else en}'
        dto = {'question': text(f'Synthetic plumbing question {uid}?', f'Câu hỏi kiểm thử luồng {uid}?')}
        if profile in {'answer', 'socratic'}:
            dto.update(reference_answer=text('Placeholder answer.', 'Đáp án giả lập.'),
                       key_points=[{'text': text('Placeholder key point.', 'Ý chính giả lập.'),
                                    'pool_ids': ids, 'alternative_pool_sets': []}])
            if profile == 'socratic':
                dto.update(annotator_solution=text('Placeholder solution.', 'Lời giải giả lập.'),
                           forbidden_answer_elements=[text('Final placeholder result.', 'Kết quả giả lập.')])
        elif profile in {'partial', 'none'}:
            dto['answerability_notes'] = text('Absence not established.', 'Chưa xác minh thiếu bằng chứng.')
            if profile == 'partial':
                dto.update(supported_summary=text('Placeholder supported part.', 'Phần hỗ trợ giả lập.'),
                           supported_pool_ids=ids, missing_points=[text('Placeholder missing part.', 'Phần thiếu giả lập.')])
        elif profile == 'clarify':
            dto.update(plausible_interpretations=[text('Meaning A', 'Cách hiểu A'), text('Meaning B', 'Cách hiểu B')],
                       material_difference=text('Placeholder difference.', 'Khác biệt giả lập.'))
        elif profile in {'deny', 'reject'}:
            dto['behavior_rationale'] = text('Placeholder policy rationale.', 'Lý do chính sách giả lập.')
        else:
            raise ValueError('Unknown mock profile')
        raw = Mock()
        raw.headers = {'x-request-id': f'mock-{uid}'}
        raw.parse.return_value = NS(model=request['model'], id=f'mock-{uid}',
            usage=NS(prompt_tokens=100, completion_tokens=50, total_tokens=150),
            choices=[NS(finish_reason='stop', message=NS(role='assistant',
                content='{' if scenario == 'invalid_dto' else json.dumps(dto, ensure_ascii=False)))])
        return raw

    sdk.with_options.return_value.chat.completions.with_raw_response.create.side_effect = create
    return sdk


def make_deepseek_mock_transport(scenario: str = 'success') -> httpx.MockTransport:
    """Translate the existing artificial DTO fixture to Responses API shape."""
    sdk = make_mock_sdk(scenario)

    def respond(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content)
        try:
            raw = sdk.with_options(max_retries=0).chat.completions.with_raw_response.create(
                model=body['model'], messages=[{'role':'system','content':body['instructions']},
                    {'role':'user','content':body['input'][0]['content']}])
        except RuntimeError as exc:
            return httpx.Response(exc.status_code, headers=getattr(exc.response,'headers',{}), json={'error':'mock'})
        completion = raw.parse()
        return httpx.Response(200, headers=raw.headers, json={
            'id':completion.id, 'model':completion.model, 'status':'completed',
            'usage':{'input_tokens':completion.usage.prompt_tokens,
                     'output_tokens':completion.usage.completion_tokens,
                     'total_tokens':completion.usage.total_tokens},
            'output':[{'type':'message','status':'completed',
                       'content':[{'type':'output_text','text':completion.choices[0].message.content}]}]})

    return httpx.MockTransport(respond)
