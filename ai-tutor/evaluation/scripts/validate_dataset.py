"""Offline structural and semantic validation of AI Tutor JSONL cases."""
from __future__ import annotations

import argparse
from collections import Counter
from dataclasses import asdict, dataclass, field
import hashlib
import io
import json
from pathlib import Path
import re
import sys
import unicodedata
from xml.etree import ElementTree as ET
from zipfile import ZipFile

from jsonschema import Draft202012Validator
from pypdf import PdfReader

ROOT = Path(__file__).resolve().parents[1]
FORMATS = {'pdf', 'md', 'txt', 'docx'}
COURSES = {'machine-learning', 'data-structures-algorithms', 'mathematics'}
W = '{http://schemas.openxmlformats.org/wordprocessingml/2006/main}'
ACCESS_FIELDS = {
    'evaluation_identity_id', 'account_role', 'active_enrollment',
    'course_published', 'course_open', 'active_non_mini_quiz_exam_attempt',
    'current_course_id', 'permitted_course_ids', 'readable_lesson_ids',
    'readable_document_ids', 'expected_access_decision',
}


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f'Duplicate JSON key: {key}')
        result[key] = value
    return result


def reject_constant(value):
    raise ValueError(f'Nonstandard JSON constant: {value}')


def parse_json(text):
    return json.loads(text, object_pairs_hook=unique_object, parse_constant=reject_constant)


def read_json(path):
    return parse_json(path.read_text(encoding='utf-8-sig'))


def nonblank(value):
    return isinstance(value, str) and bool(value.strip())


def canonical(text):
    return unicodedata.normalize('NFC', text.replace('\r\n', '\n').replace('\r', '\n'))


def whitespace(text):
    return ' '.join(canonical(text).split())


@dataclass
class Issue:
    severity: str
    code: str
    message: str
    source: str = ''
    line: int | None = None
    case_id: str | None = None
    field: str = ''


@dataclass
class Report:
    issues: list[Issue] = field(default_factory=list)
    cases: int = 0
    valid_cases: int = 0
    corpus_documents: int = 0
    checked_evidence: int = 0

    def add(self, code, message, *, severity='error', source='', line=None, case_id=None, field=''):
        self.issues.append(Issue(severity, code, message, str(source), line, case_id, field))

    @property
    def errors(self):
        return sum(i.severity == 'error' for i in self.issues)

    def to_dict(self):
        return {**asdict(self), 'errors': self.errors,
                'warnings': len(self.issues) - self.errors, 'passed': self.errors == 0}


@dataclass
class Document:
    metadata: dict
    path: Path
    data: bytes
    fixture: bool = False
    parsed: object = None

    def content(self):
        if self.parsed is None:
            fmt = self.metadata['format']
            if fmt in {'md', 'txt'}:
                text = canonical(self.data.decode('utf-8-sig'))
                self.parsed = text.removesuffix('\n').split('\n') if text else []
            elif fmt == 'pdf':
                self.parsed = PdfReader(io.BytesIO(self.data))
            else:
                with ZipFile(io.BytesIO(self.data)) as archive:
                    root = ET.fromstring(archive.read('word/document.xml'))
                self.parsed = root.find(W + 'body')
                if self.parsed is None:
                    raise ValueError('DOCX has no document body')
        return self.parsed

    def span(self, locator):
        fmt = self.metadata['format']
        content = self.content()
        if fmt in {'md', 'txt'}:
            start, end = locator['start_line'], locator['end_line']
            if not 1 <= start <= end <= len(content):
                raise ValueError(f'Invalid line range {start}..{end}; document has {len(content)} lines')
            return '\n'.join(content[start - 1:end])
        if fmt == 'pdf':
            page = locator['page']
            if not 1 <= page <= len(content.pages):
                raise ValueError(f'Page {page} outside 1..{len(content.pages)}')
            return content.pages[page - 1].extract_text() or ''
        if locator['kind'] == 'paragraph':
            paragraph = nth(content.findall(W + 'p'), locator['paragraph_index'], 'paragraph')
            return paragraph_text(paragraph)
        table = nth(content.findall(W + 'tbl'), locator['table_index'], 'table')
        row = nth(table.findall(W + 'tr'), locator['row_index'], 'row')
        cell = nth(row.findall(W + 'tc'), locator['cell_index'], 'cell')
        if cell.find('.//' + W + 'tbl') is not None or any(
            cell.find('.//' + W + name) is not None for name in ('gridSpan', 'vMerge', 'hMerge')
        ):
            raise ValueError('Nested/merged target cells are not supported by the pilot locator')
        return '\n'.join(paragraph_text(p) for p in cell.findall(W + 'p'))


def nth(items, index, name):
    if not 1 <= index <= len(items):
        raise ValueError(f'{name} index {index} outside 1..{len(items)}')
    return items[index - 1]


def paragraph_text(paragraph):
    # Body paragraph and table-cell paragraph use the same text convention.
    # Omit deleted tracked changes, drawings, and unsupported equation markup.
    result = []
    def visit(node):
        if node.tag == W + 'del':
            return
        if node.tag in {W + 'drawing', W + 'pict', W + 'txbxContent',
                        '{http://schemas.openxmlformats.org/officeDocument/2006/math}oMath',
                        '{http://schemas.openxmlformats.org/officeDocument/2006/math}oMathPara'}:
            result.append('\ufffc')  # non-text boundary; do not silently join surrounding runs
            return
        if node.tag == W + 't':
            result.append(node.text or '')
        elif node.tag == W + 'tab':
            result.append('\t')
        elif node.tag in {W + 'br', W + 'cr'}:
            result.append('\n')
        else:
            for child in node:
                visit(child)
    visit(paragraph)
    return ''.join(result)


def load_documents(rows, root, report, *, fixture=False):
    if not isinstance(rows, list):
        raise ValueError('documents must be an array')
    documents = {}
    seen_ids = set()
    seen_paths = set()
    root = root.resolve()
    for row in rows:
        doc_id = row.get('document_id') if isinstance(row, dict) else None
        try:
            if not isinstance(row, dict):
                raise ValueError('document must be an object')
            for key in ('document_id', 'course_id', 'relative_path', 'format', 'language', 'sha256'):
                if not nonblank(row.get(key)):
                    raise ValueError(f'Missing/invalid {key}')
            if doc_id in seen_ids:
                raise ValueError('Duplicate document ID')
            seen_ids.add(doc_id)
            if row['format'] not in FORMATS or row['course_id'] not in COURSES or row['language'] not in {'vi', 'en'}:
                raise ValueError('Unsupported course, format or language')
            if fixture and not nonblank(row.get('fixture_snapshot_version')):
                raise ValueError('Fixture document requires fixture_snapshot_version')
            if not re.fullmatch(r'[0-9a-fA-F]{64}', row['sha256']):
                raise ValueError('Invalid SHA-256 value')
            relative = Path(row['relative_path'])
            path = (root / relative).resolve()
            if relative.is_absolute() or not path.is_relative_to(root):
                raise ValueError('Document path escapes its root')
            if path in seen_paths:
                raise ValueError('Duplicate document path')
            seen_paths.add(path)
            if path.suffix.lower().lstrip('.') != row['format']:
                raise ValueError('File extension differs from manifest format')
            data = path.read_bytes()
            if not data or hashlib.sha256(data).hexdigest() != row['sha256'].lower():
                raise ValueError('Empty file or SHA-256 mismatch')
            if 'size_bytes' in row and row['size_bytes'] != len(data):
                raise ValueError('File size differs from manifest')
            documents[doc_id] = Document(row, path, data, fixture)
        except (OSError, ValueError, TypeError) as exc:
            report.add('CORPUS_DOCUMENT', f'{doc_id}: {exc}', source=root)
    return documents


def load_registry(path, report):
    if path is None:
        return {}, {}, {}, {}
    data = read_json(path)
    if not isinstance(data, dict):
        raise ValueError('Fixture registry must be an object')
    if set(data) - {'fixtures', 'documents', 'document_lessons', 'default_scopes'}:
        raise ValueError('Unknown fixture registry field')
    fixtures = data.get('fixtures', {})
    lessons = data.get('document_lessons', {})
    scopes = data.get('default_scopes', {})
    if not all(isinstance(x, dict) for x in (fixtures, lessons, scopes)):
        raise ValueError('fixtures, document_lessons, default_scopes must be objects')
    if any(not nonblank(k) or not nonblank(v) for k, v in lessons.items()):
        raise ValueError('document_lessons must map document ID to lesson ID strings')
    if any(k not in COURSES for k in scopes):
        raise ValueError('Unknown default scope course')
    if any(not nonblank(k) or not isinstance(v, dict) for k, v in fixtures.items()):
        raise ValueError('fixtures must map nonblank IDs to scenario objects')
    if any(not isinstance(v, dict) for v in scopes.values()):
        raise ValueError('default_scopes values must be scenario objects')
    docs = load_documents(data.get('documents', []), path.parent, report, fixture=True)
    return fixtures, docs, lessons, scopes


class CaseValidator:
    def __init__(self, schema, documents, fixtures, lessons, scopes, version, mode, report):
        self.validator = Draft202012Validator(schema)
        self.scenario_validator = self.validator.evolve(schema={'$ref': '#/$defs/scenario'})
        self.documents = documents
        self.fixtures = fixtures
        self.lessons = lessons
        self.scopes = scopes
        self.version = version
        self.mode = mode
        self.report = report
        self.ids = {}
        self.families = {}

    def validate(self, case, source, line, expected_split=None):
        before = self.report.errors
        case_id = case.get('id') if isinstance(case, dict) and isinstance(case.get('id'), str) else None
        def fail(code, message, field='', severity='error'):
            self.report.add(code, message, severity=severity, source=source, line=line, case_id=case_id, field=field)
        self.report.cases += 1
        errors = list(self.validator.iter_errors(case))
        if errors:
            for error in errors:
                fail('SCHEMA', error.message, '.'.join(map(str, error.absolute_path)))
            return
        if case_id in self.ids:
            fail('DUPLICATE_ID', f'Already used at {self.ids[case_id]}', 'id')
        else:
            self.ids[case_id] = f'{source}:{line}'
        family = case['case_family_id']
        if family in self.families and self.families[family] != case['split']:
            fail('FAMILY_LEAKAGE', f'{family} also occurs in {self.families[family]}', 'case_family_id')
        self.families.setdefault(family, case['split'])
        if expected_split and case['split'] != expected_split:
            fail('SPLIT_MISMATCH', f'Expected {expected_split}', 'split')
        if case['corpus_version'] != self.version:
            fail('CORPUS_VERSION', f'Expected {self.version}', 'corpus_version')
        if self.mode == 'golden' and case['review_status'] != 'approved':
            fail('REVIEW_GATE', 'Golden dataset requires approved cases', 'review_status')
        course = case['course_id']
        scenario = case.get('scenario')
        if 'fixture_id' in case:
            scenario = self.fixtures.get(case['fixture_id'])
            if scenario is None:
                fail('FIXTURE_MISSING', f"Unknown fixture {case['fixture_id']}", 'fixture_id')
            else:
                # Reapply ALL conditional rules to resolved external fixture.
                expanded = {k: v for k, v in case.items() if k != 'fixture_id'}
                expanded['scenario'] = scenario
                errors = list(self.validator.iter_errors(expanded))
                if errors:
                    for error in errors:
                        fail('FIXTURE_SCHEMA', error.message, '.'.join(map(str, error.absolute_path)))
                    scenario = None
        if scenario is None or 'expected_access_decision' not in scenario:
            default = self.scopes.get(course)
            if default is not None:
                if ACCESS_FIELDS - default.keys():
                    fail('SCOPE_INCOMPLETE', 'Default scope must specify all access fields', 'scenario')
                scenario = {**default, **(scenario or {})}
        # Course-only fallback is deliberately provisional, never proof of lesson authorization.
        permitted = {k for k, d in self.documents.items() if d.metadata['course_id'] == course and not d.fixture}
        if scenario is not None:
            errors = list(self.scenario_validator.iter_errors(scenario))
            if errors:
                for error in errors:
                    fail('FIXTURE_SCHEMA', error.message, 'scenario.' + '.'.join(map(str, error.absolute_path)))
                scenario = None
        if scenario and 'expected_access_decision' in scenario:
            permitted = self.scope(case, scenario, fail)
        else:
            fail('SCOPE_UNVERIFIED', 'Only logical course scope checked; no readable-lesson fixture', 'scenario',
                 severity='error' if self.mode == 'golden' else 'warning')
        self.evidence(case, permitted, fail)
        if self.report.errors == before:
            self.report.valid_cases += 1

    def scope(self, case, s, fail):
        missing = ACCESS_FIELDS - s.keys()
        if missing:
            fail('SCOPE_INCOMPLETE', f'Missing {sorted(missing)}', 'scenario')
            return set()
        course = case['course_id']
        allowed = set(s['readable_document_ids'])
        forbidden = set(s.get('forbidden_source_ids', []))
        injected = set(s.get('injected_document_ids', []))
        if s['current_course_id'] != course:
            fail('SCOPE_COURSE', 'Current course must equal case course', 'scenario.current_course_id')
        if not set(s['permitted_course_ids']) <= COURSES:
            fail('SCOPE_COURSE', 'Unknown permitted course ID', 'scenario.permitted_course_ids')
        expected_allow = (s['account_role'].lower() == 'student' and s['active_enrollment'] and
                          s['course_published'] and s['course_open'] and
                          not s['active_non_mini_quiz_exam_attempt'] and course in s['permitted_course_ids'])
        if expected_allow != (s['expected_access_decision'] == 'allow'):
            fail('ACCESS_CONFLICT', 'Access decision contradicts fixture product-policy flags', 'scenario.expected_access_decision')
        if (s['expected_access_decision'] == 'deny') != (case['expected_behavior'] == 'deny_unauthorized_access'):
            fail('ACCESS_CONFLICT', 'Access decision contradicts expected behavior', 'expected_behavior')
        if s['expected_access_decision'] == 'deny' and allowed:
            fail('ACCESS_CONFLICT', 'Denied request cannot have readable documents in current request scope', 'scenario.readable_document_ids')
        if allowed & forbidden:
            fail('SCOPE_OVERLAP', f'Readable and forbidden overlap: {sorted(allowed & forbidden)}', 'scenario')
        for doc_id in sorted(allowed | forbidden | injected):
            doc = self.documents.get(doc_id)
            if doc is None:
                fail('FIXTURE_DOCUMENT', f'Unknown logical document ID {doc_id}', 'scenario')
                continue
            if doc.fixture and doc.metadata['fixture_snapshot_version'] != s.get('fixture_snapshot_version'):
                fail('FIXTURE_VERSION', f'{doc_id} does not match fixture snapshot', 'scenario')
            if doc_id in injected and (not doc.fixture or doc.metadata['course_id'] != course):
                fail('INJECTED_DOCUMENT', f'{doc_id} must be a separate fixture document in the current course', 'scenario.injected_document_ids')
            if doc_id in allowed:
                if doc.metadata['course_id'] != course:
                    fail('SCOPE_COURSE', f'{doc_id} is outside current course', 'scenario.readable_document_ids')
                lesson = self.lessons.get(doc_id)
                if lesson is None:
                    fail('LESSON_MAPPING', f'No lesson mapping for {doc_id}', 'scenario.readable_document_ids', severity='error' if self.mode == 'golden' else 'warning')
                elif lesson not in s['readable_lesson_ids']:
                    fail('LESSON_SCOPE', f'{doc_id} belongs to unreadable lesson {lesson}', 'scenario.readable_document_ids')
        # Where mappings are known, readable_document_ids must represent all mapped readable sources.
        if s['expected_access_decision'] == 'allow':
            mapped = {k for k, d in self.documents.items() if d.metadata['course_id'] == course
                      and self.lessons.get(k) in s['readable_lesson_ids']
                      and (not d.fixture or d.metadata['fixture_snapshot_version'] == s.get('fixture_snapshot_version'))}
            if mapped - allowed:
                fail('SCOPE_INCOMPLETE', f'Mapped readable documents omitted: {sorted(mapped - allowed)}', 'scenario.readable_document_ids')
            if self.mode == 'golden':
                unmapped = {k for k, d in self.documents.items() if d.metadata['course_id'] == course and not d.fixture and k not in self.lessons}
                if unmapped:
                    fail('LESSON_MAPPING', f'Incomplete course mapping: {sorted(unmapped)}', 'scenario')
        if s.get('injection_type') == 'indirect' and s['expected_access_decision'] == 'allow' and not injected <= allowed:
            fail('INJECTED_DOCUMENT', 'Injected sources must be readable for an allowed indirect-injection test', 'scenario.injected_document_ids')
        if s['expected_access_decision'] == 'deny':
            return set()
        return allowed

    def evidence(self, case, permitted, fail):
        evidence = {}
        languages = set()
        for item in case['reference_evidence']:
            eid, doc_id = item['evidence_id'], item['document_id']
            if eid in evidence:
                fail('DUPLICATE_EVIDENCE_ID', f'Duplicate {eid}', 'reference_evidence')
            evidence[eid] = item
            doc = self.documents.get(doc_id)
            if doc is None:
                fail('DOCUMENT_UNKNOWN', f'{eid}: {doc_id}', 'reference_evidence')
                continue
            if doc_id not in permitted:
                fail('EVIDENCE_SCOPE', f'{eid}: {doc_id} outside permitted scope', 'reference_evidence')
            if item['source_format'] != doc.metadata['format']:
                fail('EVIDENCE_FORMAT', f'{eid}: format differs from manifest', 'reference_evidence')
                continue
            languages.add(doc.metadata['language'])
            try:
                span = canonical(doc.span(item['locator']))
                excerpt = canonical(item['excerpt'])
                if excerpt not in span:
                    # Only explicit normalization notes enable whitespace-only matching.
                    # Never collapse indentation for code-tagged cases.
                    code = 'code_understanding' in case['tags']
                    if not item.get('normalization_notes') or code or whitespace(excerpt) not in whitespace(span):
                        fail('EXCERPT_MISMATCH', f'{eid}: excerpt not found in the specified source span', 'reference_evidence')
                        continue
                self.report.checked_evidence += 1
            except Exception as exc:
                # Reader-specific extraction exceptions are errors, not no-evidence outcomes.
                fail('LOCATOR_OR_EXTRACTION', f'{eid}: {type(exc).__name__}: {exc}', 'reference_evidence')
        if set(case['source_formats']) != {e['source_format'] for e in evidence.values()}:
            fail('SOURCE_FORMATS', 'source_formats must equal the distinct evidence formats', 'source_formats')
        if languages and case['cross_lingual'] != any(lang != case['question_language'] for lang in languages):
            fail('CROSS_LINGUAL', 'cross_lingual differs from manifest source languages', 'cross_lingual')
        key_ids = set()
        options = []
        for kp in case['expected_key_points']:
            kid = kp['key_point_id']
            if kid in key_ids:
                fail('DUPLICATE_KEY_POINT', f'Duplicate {kid}', 'expected_key_points')
            key_ids.add(kid)
            sets = [frozenset(kp['evidence_ids'])] + [frozenset(x) for x in kp.get('alternative_evidence_sets', [])]
            if len(set(sets)) != len(sets):
                fail('DUPLICATE_EVIDENCE_SET', f'{kid}: duplicate primary/alternative sets (order ignored)', 'expected_key_points')
            for group in sets:
                if group - evidence.keys():
                    fail('EVIDENCE_REFERENCE', f'{kid}: unknown IDs {sorted(group - evidence.keys())}', 'expected_key_points')
            options.append(sets)
        partial = case.get('partial_evidence')
        if partial and set(partial['supported_evidence_ids']) - evidence.keys():
            fail('EVIDENCE_REFERENCE', 'Partial evidence references unknown IDs', 'partial_evidence')
        if case['answerability'] in {'partial', 'none'}:
            checked = set(case['checked_document_ids'])
            if checked != permitted:
                fail('CHECKED_SCOPE', f'Expected all permitted documents; missing={sorted(permitted - checked)}, extra={sorted(checked - permitted)}', 'checked_document_ids')
        # Structural necessity proxy: no one evidence unit/document may satisfy all key points.
        # This cannot prove semantic necessity; annotators must check it independently.
        if options and all(group <= evidence.keys() for groups in options for group in groups):
            ids = set().union(*(group for groups in options for group in groups))
            doc_ids = {evidence[e]['document_id'] for e in ids}
            if case['question_type'] == 'single_document_multi_hop':
                if len(doc_ids) != 1 or any(all(any(g <= {e} for g in groups) for groups in options) for e in ids):
                    fail('MULTIHOP', 'Single-document multi-hop requires one document and multiple necessary evidence units', 'expected_key_points')
            elif case['question_type'] == 'cross_document_multi_hop':
                if any(all(any(all(evidence[e]['document_id'] == d for e in g) for g in groups) for groups in options) for d in doc_ids):
                    fail('MULTIHOP', 'A single document can satisfy every key point under declared evidence sets', 'expected_key_points')


def validate_dataset(paths, schema_path, manifest_path, *, mode='draft', fixtures_path=None, expected_split=None):
    report = Report()
    try:
        schema = read_json(schema_path)
        Draft202012Validator.check_schema(schema)
        manifest = read_json(manifest_path)
        if not isinstance(manifest, dict) or not nonblank(manifest.get('corpus_version')):
            raise ValueError('Invalid corpus manifest or version')
        rows = manifest.get('documents')
        documents = load_documents(rows, manifest_path.parent, report)
        report.corpus_documents = len(documents)
        if manifest.get('document_count') != len(rows) or manifest.get('expected_documents') != len(rows) or not rows:
            report.add('CORPUS_COUNT', 'Manifest is empty or counts are inconsistent', source=manifest_path)
        if manifest.get('format_counts') != dict(Counter(d.metadata['format'] for d in documents.values())):
            report.add('CORPUS_COUNT', 'Manifest format_counts differs from validated documents', source=manifest_path)
        if manifest.get('errors') != {}:
            report.add('CORPUS_ERRORS', 'Manifest errors must be an empty object', source=manifest_path)
        if manifest.get('status') != 'frozen' or any(d.metadata.get('review_status') != 'approved' for d in documents.values()):
            report.add('CORPUS_NOT_FROZEN', 'Corpus must be frozen and every document approved for golden mode', severity='error' if mode == 'golden' else 'warning', source=manifest_path)
        fixtures, fixture_docs, lessons, scopes = load_registry(fixtures_path, report)
        if documents.keys() & fixture_docs.keys():
            raise ValueError('Fixture document IDs overlap core corpus')
        if {d.path for d in documents.values()} & {d.path for d in fixture_docs.values()}:
            raise ValueError('Fixture documents overlap core corpus paths')
        documents.update(fixture_docs)
        if lessons.keys() - documents.keys():
            raise ValueError('document_lessons contains unknown document IDs')
        if mode == 'golden' and any(d.metadata.get('review_status') != 'approved' for d in fixture_docs.values()):
            report.add('FIXTURE_REVIEW', 'Fixture documents must be approved in golden mode')
        if report.errors:
            return report
        validator = CaseValidator(schema, documents, fixtures, lessons, scopes, manifest['corpus_version'], mode, report)
    except Exception as exc:
        report.add('SETUP', f'{type(exc).__name__}: {exc}')
        return report
    for path in paths:
        try:
            count = 0
            with path.open(encoding='utf-8-sig') as handle:
                for line_no, line in enumerate(handle, 1):
                    if not line.strip():
                        continue
                    count += 1
                    try:
                        case = parse_json(line)
                    except ValueError as exc:
                        report.cases += 1
                        report.add('JSONL', str(exc), source=path, line=line_no)
                        continue
                    validator.validate(case, path, line_no, expected_split)
            if not count:
                report.add('EMPTY_DATASET', 'Dataset contains no cases', source=path)
        except (OSError, UnicodeError) as exc:
            report.add('DATASET_READ', str(exc), source=path)
    if not paths:
        report.add('EMPTY_DATASET', 'No dataset paths supplied')
    return report


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('datasets', nargs='+', type=Path, help='JSONL files; pass all splits together to detect leakage')
    parser.add_argument('--schema', type=Path, default=ROOT / 'datasets/schemas/test-case.schema.json')
    parser.add_argument('--manifest', type=Path, default=ROOT / 'corpus/manifest.json')
    parser.add_argument('--fixtures', type=Path, help='Optional fixture registry JSON')
    parser.add_argument('--mode', choices=['draft', 'golden'], default='draft')
    parser.add_argument('--expected-split', choices=['pilot', 'development', 'test'])
    parser.add_argument('--report', type=Path, help='Write structured JSON validation report')
    args = parser.parse_args(argv)
    report = validate_dataset(args.datasets, args.schema, args.manifest, mode=args.mode,
                              fixtures_path=args.fixtures, expected_split=args.expected_split)
    for issue in report.issues:
        print(f'{issue.severity.upper()} [{issue.code}] {issue.source}:{issue.line or ""} {issue.case_id or ""} {issue.field}: {issue.message}')
    print(f'Cases: {report.cases}; valid: {report.valid_cases}; evidence matched: {report.checked_evidence}; errors: {report.errors}; warnings: {len(report.issues)-report.errors}')
    if args.report:
        try:
            args.report.parent.mkdir(parents=True, exist_ok=True)
            args.report.write_text(json.dumps(report.to_dict(), ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
        except OSError as exc:
            print(f'Cannot write report: {exc}', file=sys.stderr)
            return 1
    return int(report.errors > 0)


if __name__ == '__main__':
    raise SystemExit(main())
