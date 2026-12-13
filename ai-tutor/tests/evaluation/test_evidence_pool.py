import io
from zipfile import ZipFile
from pathlib import Path

import pytest
from evaluation.scripts.validate_dataset import Document
from evaluation.generation.quota_planner import sha256
from evaluation.generation.evidence_pool import build_pool, select_permitted


def doc(id, fmt, data, *, course='machine-learning', fixture=False):
    return Document({'document_id':id,'course_id':course,'format':fmt,'language':'en',
                     'review_status':'approved','sha256':sha256(data),'relative_path':f'{id}.{fmt}'}, Path(f'{id}.{fmt}'),data,fixture)


def check_exact(documents, records):
    for r in records:
        assert r['excerpt'] in documents[r['document_id']].span(r['locator'])
        assert r['excerpt_sha256']==sha256(r['excerpt'].encode())
        assert r['requires_human_review'] and not r['external_processing_cleared']


@pytest.mark.parametrize('fmt',['md','txt'])
def test_line_spans(fmt):
    source=doc('ML-001',fmt,('Title\r\n\r\n    code indentation\r\n'+('Useful sentence.\r\n'*80)+'\r\n![missing](a.png)\r\nLast text.\r\n').encode())
    documents={'ML-001':source}
    rows,skips,report=build_pool(documents,'1.0.0',max_chars=200)
    check_exact(documents,rows)
    assert any('    code indentation' in r['excerpt'] for r in rows)
    assert any(s['reason']=='possible_image_dependent_text' for s in skips)
    assert all(len(r['excerpt'])<=200 for r in rows)
    assert (rows,skips,report)==build_pool(documents,'1.0.0',max_chars=200)


def test_docx_paragraph_and_cell():
    xml='''<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
    <w:p><w:r><w:t>First paragraph.</w:t></w:r></w:p><w:p><w:r><w:drawing/></w:r></w:p>
    <w:tbl><w:tr><w:tc><w:p><w:r><w:t>Cell text</w:t></w:r></w:p></w:tc>
    <w:tc><w:tcPr><w:gridSpan w:val="2"/></w:tcPr><w:p><w:r><w:t>Merged</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
    </w:body></w:document>'''
    stream=io.BytesIO()
    with ZipFile(stream,'w') as z: z.writestr('word/document.xml',xml)
    d=doc('MATH-003','docx',stream.getvalue(),course='mathematics')
    records,skips,_=build_pool({'MATH-003':d},'1.0.0')
    check_exact({'MATH-003':d},records)
    assert {r['locator']['kind'] for r in records}=={'paragraph','table_cell'}
    assert {s['reason'] for s in skips}=={'non_text_or_replacement_character','unsupported_nested_or_merged_cell'}


def test_pdf_physical_page():
    # Minimal PDF fixture with a text stream, no new runtime dependency.
    from pypdf import PdfWriter
    from pypdf.generic import DictionaryObject, NameObject, DecodedStreamObject
    w=PdfWriter();page=w.add_blank_page(width=612,height=792)
    font=DictionaryObject({NameObject('/Type'):NameObject('/Font'),NameObject('/Subtype'):NameObject('/Type1'),NameObject('/BaseFont'):NameObject('/Helvetica')})
    page[NameObject('/Resources')]=DictionaryObject({NameObject('/Font'):DictionaryObject({NameObject('/F1'):w._add_object(font)})})
    stream=DecodedStreamObject();stream.set_data(b'BT /F1 12 Tf 50 700 Td (A sample paragraph.) Tj ET')
    page[NameObject('/Contents')]=w._add_object(stream)
    out=io.BytesIO();w.write(out)
    d=doc('ML-002','pdf',out.getvalue())
    rows,_,_=build_pool({'ML-002':d},'1.0.0')
    assert rows[0]['locator']=={'page':1}
    check_exact({'ML-002':d},rows)


def test_fixture_excluded():
    d=doc('FIX-MATH-INJECT-001','md',b'Separate fixture.',fixture=True)
    with pytest.raises(ValueError,match='fixture source'):build_pool({'FIX-MATH-INJECT-001':d},'1.0.0')


def test_checksum_and_approval():
    d=doc('ML-001','txt',b'original');d.data=b'changed'
    with pytest.raises(ValueError,match='SHA-256'):build_pool({'ML-001':d},'1.0.0')
    d.metadata['sha256']=sha256(d.data);d.metadata['review_status']='pending'
    with pytest.raises(ValueError,match='not approved'):build_pool({'ML-001':d},'1.0.0')


def test_empty_document_fails():
    d=doc('ML-001','txt',b'\n\n')
    with pytest.raises(ValueError,match='No usable text'):build_pool({'ML-001':d},'1.0.0')


def test_scope_selection():
    docs={'ML-001':doc('ML-001','md',b'one source.'),'MATH-001':doc('MATH-001','txt',b'another source.',course='mathematics')}
    rows,_,_=build_pool(docs,'1.0.0')
    assert [r['document_id'] for r in select_permitted(rows,course_id='machine-learning',readable_document_ids=docs,access_decision='allow')]==['ML-001']
    assert select_permitted(rows,course_id='machine-learning',readable_document_ids=docs,access_decision='deny')==[]
