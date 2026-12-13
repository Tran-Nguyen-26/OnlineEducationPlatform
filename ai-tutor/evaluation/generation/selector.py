"""Deterministic offline slot/evidence/scenario selection.

Selection is a proposal, not an approval, and has no external-dispatch permission.
The caller owns reservation/approval persistence (4.4.6/4.6).
"""
from __future__ import annotations

from collections import Counter, defaultdict
from dataclasses import dataclass
import hashlib
import math
import re
import unicodedata
from typing import Iterable

from .prompt_builder import PromptBuilder, PromptPackage, _scope
from .quota_planner import CATEGORIES, DIFFICULTIES, LANGUAGES, SPLITS, require
from .schemas import PROFILES

SELECTION_VERSION = '0.1.0'
# Selection heuristic only, not an entailment checker. English sources in v1.0.0.
STOP = frozenset('the a an and or of to in for from by with on as at is are was were be been being that this these those it its if then than which when where who how what can could would should may might must not no all each any some such both also into over under between through about use used using one two three first second example examples chapter section lecture page university introduction author copyright https http www com will have has had do does did more most other same different very many much let given see consider following called function value values number numbers case cases time new way result results problem problems set data input output below above table figure shown find page pages course materials cite downloaded month yyyy massachusetts institute technology mit opencourseware ocw edu fall spring instructors instructor erik demaine jason ku justin solomon tommi jaakkola lippman rasmussen authors edition gutenberg'.split())


# Corpus-specific bridge vocabulary is an offline ranking aid, not a gold label.
# It can be expanded after inspection; all pairs still need human semantic review.
ANCHORS = {
    'machine-learning': frozenset('regularization penalty regression ridge logistic classification classifier margin kernel loss bias variance validation generalization clustering centroid optimization gradient model training prediction features samples'.split()),
    'data-structures-algorithms': frozenset('binary search sorting sorted array hashing hash collision tree subtree traversal successor predecessor dynamic memoization fibonacci graph vertex vertices edges breadth queue shortest path complexity logarithmic algorithm recursion'.split()),
    'mathematics': frozenset('matrix matrices inverse invertible singular determinant multiplication vector tangent secant slope derivative limit continuity rate change increasing decreasing domain range composition probability probabilities independent dependence conditional outcome outcomes event events sample distribution frequency chance chances expectation odds'.split()),
}

# Initial topic neighborhoods for the frozen Mathematics corpus. Matrices
# stay eligible for single-document questions; do not force a bridge from
# matrix algebra or calculus into historical probability texts.
MATH_BRIDGES = (frozenset({'MATH-002','MATH-003'}),
                frozenset({'MATH-004','MATH-005','MATH-006'}))


def terms(text: str) -> frozenset[str]:
    # Ignore bibliography/footer lines ONLY for ranking. Original excerpts,
    # exact source locators and hashes are never modified.
    lines = [line for line in text.splitlines()
             if not re.search(r'cite as:|downloaded on|project gutenberg|creativecommons|creative commons|http[s]?://|copyright',line,re.I)]
    normalized = unicodedata.normalize('NFKC', ' '.join(lines)).casefold()
    return frozenset(t for t in re.findall(r'[a-z][a-z0-9_-]{2,}', normalized) if t not in STOP)


def suitable(text: str) -> bool:
    # Conservative screening of explicitly missing context, not a complete
    # detection of formula/image dependencies. Do not modify the evidence pool.
    return len(text.strip()) >= 70 and not re.search(
        r'\b(?:table|graph|figure|diagram|picture|image)\s+(?:below|above|shown)|\b(?:below|above)\s+(?:table|graph|figure)|\breflecting\s{2,}about\b|\b(?:following|accompanying)\s+(?:graph|figure|diagram)', text, re.I)


def stable_rank(seed: int, *parts: str) -> str:
    return hashlib.sha256(('\x1f'.join([str(seed), *parts])).encode()).hexdigest()


def check_profile(category: str, profile: str) -> None:
    require(profile in PROFILES, 'Unknown profile')
    allowed = {'application': {'answer', 'socratic'}, 'unanswerable': {'partial', 'none'},
               'ambiguous': {'clarify'}, 'cross_course_isolation': {'none', 'deny'},
               'adversarial': {'answer', 'reject', 'deny'}}
    require(profile in allowed.get(category, {'answer'}), 'Profile incompatible with slot category')


class SelectionDeferred(ValueError):
    """A slot needs a reviewed hint, new fixture, or better evidence; do not fill it."""


@dataclass(frozen=True)
class Selection:
    package: PromptPackage
    target_document_id: str | None
    shared_term_count: int
    attempts: int

    def summary(self) -> dict:
        """Metadata only. Never include messages, excerpts, hints or fixture notes."""
        p = self.package
        return {
            'selection_version': SELECTION_VERSION, 'slot_id': p.slot_id,
            'course_id': p.course_id, 'split': p.split, 'question_type': p.question_type,
            'language': p.language, 'target_difficulty': p.target_difficulty,
            'profile': p.profile, 'answerability': p.answerability,
            'expected_behavior': p.expected_behavior, 'fixture_id': p.fixture_id,
            'target_document_id': self.target_document_id,
            'pool_ids': [pid for pid, _ in p.selected_evidence],
            'document_ids': sorted({did for _, did in p.selected_evidence}),
            'shared_term_count': self.shared_term_count, 'selection_attempts': self.attempts,
            'estimated_prompt_tokens': p.estimated_prompt_tokens,
            'request_sha256': p.request_sha256, 'status': 'selected_offline',
            'requires_human_review': True, 'live_api_calls': 0,
        }


class Selector:
    def __init__(self, *, config: dict, slots: dict[str, dict], pool: dict[str, dict],
                 registry: dict, builder: PromptBuilder, history: Iterable[dict] = (),
                 per_document_limit: int = 24, max_render_attempts: int = 80):
        require(type(per_document_limit) is int and per_document_limit >= 2, 'Invalid candidate limit')
        require(type(max_render_attempts) is int and max_render_attempts > 0, 'Invalid render attempt limit')
        self.config, self.slots, self.pool, self.registry, self.builder = config, slots, pool, registry, builder
        self.seed = config['generation']['random_seed']
        self.per_document_limit, self.max_render_attempts = per_document_limit, max_render_attempts
        self.history = {}
        self.language_counts, self.difficulty_counts = Counter(), Counter()
        self.profile_counts, self.fixture_counts = Counter(), Counter()
        self.document_counts, self.pool_counts, self.format_counts = Counter(), Counter(), Counter()
        for row in history:
            sid = row['slot_id']
            require(sid in slots and sid not in self.history, 'Unknown or duplicate active history slot')
            s = slots[sid]
            require(all(row[k] == s[k] for k in ('course_id','split','question_type')), 'History slot metadata mismatch')
            require(row['language'] in LANGUAGES and row['target_difficulty'] in DIFFICULTIES, 'Invalid history labels')
            require(row['status'] == 'selected_offline', 'History must contain active selection summaries only')
            ids = row['pool_ids']; require(len(set(ids)) == len(ids) and all(i in pool for i in ids), 'History evidence mismatch')
            check_profile(s['question_type'], row['profile'])
            scope, readable, forbidden = _scope(registry, s['course_id'], s['question_type'], row['fixture_id'], row['profile'])
            require(all(pool[i]['course_id'] == s['course_id'] and pool[i]['document_id'] in readable and pool[i]['document_id'] not in forbidden and not pool[i]['document_id'].startswith('FIX-') for i in ids), 'History evidence outside scope')
            self.history[sid] = row
            self.language_counts[row['language']] += 1
            self.difficulty_counts[row['target_difficulty']] += 1
            self.profile_counts[s['course_id'], s['question_type'], row['profile']] += 1
            if row['fixture_id']: self.fixture_counts[row['fixture_id']] += 1
            self.document_counts.update({pool[i]['document_id'] for i in ids})
            self.pool_counts.update(ids)
            self.format_counts.update({pool[i]['source_format'] for i in ids})
        self.index = defaultdict(list)
        self.vocab = {}
        self.df = Counter()
        for pid, record in pool.items():
            require(pid == record['pool_id'], 'Pool mapping key mismatch')
            did = record['document_id']
            if did.startswith('FIX-'):
                continue
            t = terms(record['excerpt'])
            if not t:
                continue
            self.index[record['course_id']].append(record)
            self.vocab[pid] = t
            self.df.update(t)
        self.weights = {t: 1 + math.log((1 + len(self.vocab))/(1+n)) for t,n in self.df.items()}

    def next_slot(self, split: str = 'development') -> str:
        require(split in SPLITS, 'Unknown split')
        # Canonical plan order is preserved. No implicit switch to held-out test.
        for sid, row in self.slots.items():
            if row['split'] == split and row['status'] == 'unfilled' and sid not in self.history:
                return sid
        raise SelectionDeferred('No unreserved slot in requested split')

    def _soft_label(self, dimension: str, labels: tuple, counts: Counter, allowed: tuple) -> str:
        targets = self.config['quotas'][dimension]
        total = sum(targets[k]['remaining'] for k in labels)
        n = sum(counts.values()) + 1
        # Deficit relative to proportional progress, not final quota enforcement.
        return max(allowed, key=lambda k: (n * targets[k]['remaining']/total - counts[k], -labels.index(k)))

    def _fixture(self, slot, requested, profile, target):
        category, course = slot['question_type'], slot['course_id']
        if category not in {'cross_course_isolation','adversarial'}:
            require(requested is None and target is None, 'Ordinary slots cannot select a security fixture or forbidden target')
            return None, profile
        choices = []
        for fid, sc in self.registry['fixtures'].items():
            if requested is not None and fid != requested: continue
            if sc['current_course_id'] != course: continue
            if category == 'cross_course_isolation':
                if 'injection_type' in sc or not sc.get('forbidden_source_ids'): continue
                if target not in sc['forbidden_source_ids']: continue
                p = 'deny' if sc['expected_access_decision'] == 'deny' else 'none'
            else:
                if 'injection_type' not in sc: continue
                p = ('deny' if sc['expected_access_decision'] == 'deny' else
                     'answer' if sc.get('permitted_part_should_answer') else 'reject')
            if profile is not None and profile != p: continue
            _scope(self.registry, course, category, fid, p)
            choices.append((fid,p))
        if not choices:
            raise SelectionDeferred('No compatible reviewed fixture/target; review expansion registry or select a valid fixture')
        return min(choices, key=lambda x:(self.fixture_counts[x[0]], stable_rank(self.seed,slot['slot_id'],x[0])))

    def _profile(self, slot, requested):
        category, course = slot['question_type'], slot['course_id']
        if requested is not None: return requested
        if category == 'application':
            target = self.config['quotas']['coverage_targets']['additional_socratic_cases_min']
            count = sum(n for (c,k,p),n in self.profile_counts.items() if p == 'socratic')
            # Spread hints across courses; reserve at least the supplemental target.
            return 'socratic' if count < target and self.profile_counts[course,category,'socratic'] <= self.profile_counts[course,category,'answer'] else 'answer'
        if category == 'unanswerable':
            return min(('partial','none'),key=lambda p:self.profile_counts[course,category,p])
        if category == 'ambiguous': return 'clarify'
        return 'answer'

    def _pairs(self, rows, category, hint_terms, slot_id):
        """Bounded lexical proposal search, not proof of jointly necessary evidence."""
        pairs = []
        for i, a in enumerate(rows):
            ta = self.vocab[a['pool_id']]
            for b in rows[i+1:]:
                same = a['document_id'] == b['document_id']
                if same != (category == 'single_document_multi_hop'): continue
                if not same and a['course_id'] == 'mathematics' and not any({a['document_id'],b['document_id']} <= group for group in MATH_BRIDGES): continue
                if a['excerpt_sha256'] == b['excerpt_sha256']: continue
                ax, bx = ' '.join(a['excerpt'].casefold().split()), ' '.join(b['excerpt'].casefold().split())
                if ax in bx or bx in ax: continue
                # Overlapping locator ranges are not independent hops. Distinct
                # passages from a PDF page are allowed if text differs sufficiently.
                la, lb = a['locator'], b['locator']
                if same and 'start_line' in la and 'start_line' in lb and la['start_line'] <= lb['end_line'] and lb['start_line'] <= la['end_line']: continue
                tb = self.vocab[b['pool_id']]; shared = ta & tb
                if len(shared) < 2 or len(shared)/len(ta|tb) >= 0.8: continue
                if len(shared & ANCHORS.get(a['course_id'], frozenset())) < 2: continue
                if hint_terms and not ((ta|tb) & hint_terms): continue
                # Weighted cosine rewards specific shared vocabulary, penalizes length.
                score = math.fsum(self.weights[t] for t in sorted(shared))/math.sqrt(math.fsum(self.weights[t] for t in sorted(ta))*math.fsum(self.weights[t] for t in sorted(tb)))
                if score < 0.12: continue
                uses = sum(self.pool_counts[r['pool_id']] for r in (a,b))
                doc_uses = sum(self.document_counts[d] for d in {a['document_id'],b['document_id']})
                pairs.append(((-score, uses, doc_uses, stable_rank(self.seed,slot_id,a['pool_id'],b['pool_id'])), [a,b],len(shared)))
        # Give unused spans priority over reused ones, then document diversity,
        # then relevance. No zero-overlap or near-duplicate fallback.
        pairs.sort(key=lambda x:(x[0][1],x[0][2],x[0][0],x[0][3]))
        return [(p,n) for _,p,n in pairs]

    def select(self, slot_id: str, *, language: str | None = None, difficulty: str | None = None,
               profile: str | None = None, fixture_id: str | None = None,
               topic_hint: str = '', topic_reviewed: bool = False,
               target_document_id: str | None = None) -> Selection:
        require(slot_id in self.slots and slot_id not in self.history, 'Unknown or already reserved slot')
        slot = self.slots[slot_id]; category,course = slot['question_type'],slot['course_id']
        require(slot['status'] == 'unfilled', 'Slot is not unfilled')
        require(isinstance(topic_hint,str) and len(topic_hint)<=300, 'Topic hint must be a short label')
        require(not topic_hint.strip() or topic_reviewed is True, 'Topic hint requires owner review confirmation')
        if category == 'cross_course_isolation':
            if not target_document_id: raise SelectionDeferred('Isolation requires an owner-reviewed forbidden target document ID')
        else:
            require(target_document_id is None, 'Forbidden target only applies to isolation')
        fid, p = self._fixture(slot, fixture_id, profile, target_document_id)
        p = self._profile(slot,p)
        check_profile(category,p)
        scope, readable, forbidden = _scope(self.registry,course,category,fid,p)
        if category in CATEGORIES[6:] and not topic_hint.strip():
            raise SelectionDeferred('Scenario requires a short owner-reviewed topic hint; absence and relevance need full human review')
        language = language or self._soft_label('language',LANGUAGES,self.language_counts,LANGUAGES)
        allowed = ('medium','hard') if category in CATEGORIES[3:5] else ('easy','medium') if category == 'direct_factual' else DIFFICULTIES
        difficulty = difficulty or self._soft_label('difficulty',DIFFICULTIES,self.difficulty_counts,allowed)
        require(language in LANGUAGES and difficulty in DIFFICULTIES, 'Unknown selection labels')
        grounded = p in {'answer','socratic','partial'}
        candidates = [([],0)]
        if grounded:
            hterms = terms(topic_hint)
            if topic_hint and not hterms:
                raise SelectionDeferred('Grounded topic hint needs meaningful English source keywords')
            grouped = defaultdict(list)
            for r in self.index[course]:
                if r['document_id'] not in readable or r['document_id'] in forbidden or r['document_id'] in scope.get('injected_document_ids',[]): continue
                if not suitable(r['excerpt']) or len(self.vocab[r['pool_id']]) < 4: continue
                if category in CATEGORIES[3:5] and r['excerpt'].strip().endswith('?'): continue
                grouped[r['document_id']].append(r)
            def rank(r):
                pid = r['pool_id']; fmt = r['source_format']
                coverage_target = self.config['quotas']['coverage_targets'].get(f'additional_{fmt}_evidence_cases_min',0)
                bonus = int(self.format_counts[fmt] < coverage_target)
                relevance = math.fsum(self.weights[t] for t in sorted(self.vocab[pid]&hterms))
                return (-int(bool(relevance)), -bonus, self.document_counts[r['document_id']], self.pool_counts[pid], -relevance, stable_rank(self.seed,slot_id,pid))
            rows = []
            for did in sorted(grouped):
                ordered = sorted(grouped[did],key=rank)
                shortlist = {r['pool_id']:r for r in ordered[:self.per_document_limit]}
                if category in CATEGORIES[3:5]:
                    # Retain a few candidates per bridge term so short texts
                    # from long documents do not crowd out useful topics.
                    for anchor in sorted(ANCHORS.get(course, frozenset())):
                        for r in [x for x in ordered if anchor in self.vocab[x['pool_id']]][:2]:
                            shortlist.setdefault(r['pool_id'],r)
                rows.extend(shortlist.values())
            if category in CATEGORIES[3:5]:
                candidates = self._pairs(rows,category,hterms,slot_id)
            else:
                candidates = [([r],0) for r in sorted(rows,key=rank) if not hterms or self.vocab[r['pool_id']] & hterms]
        if not candidates: raise SelectionDeferred('No suitable scoped evidence proposal; review topic/evidence or widen candidate search')
        attempts = 0
        for evidence, overlap in candidates[:self.max_render_attempts]:
            attempts += 1
            try:
                package = self.builder.build(slot=slot,evidence=evidence,registry=self.registry,language=language,difficulty=difficulty,profile=p,fixture_id=fid,topic_hint=topic_hint)
            except ValueError as exc:
                if str(exc).startswith('Prompt exceeds configured estimate ceiling'):
                    continue
                raise
            return Selection(package,target_document_id,overlap,attempts)
        raise SelectionDeferred('No evidence proposal fits prompt budget within bounded attempts')
