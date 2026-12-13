"""Deterministic offline duplicate/leakage screening; never proves semantic uniqueness."""
from __future__ import annotations

from collections import Counter
from dataclasses import dataclass, asdict
from hashlib import sha256
from itertools import combinations
import math
import re
import unicodedata
from typing import Mapping, Sequence

VERSION = '0.1.0'
# Provisional lexical screening values, NOT calibrated semantic thresholds.
TOKEN_THRESHOLD = .80
CHAR_THRESHOLD = .82


def normalize_question(text: str) -> str:
    return ' '.join(unicodedata.normalize('NFC', text).casefold().split())


def question_hash(text: str) -> str:
    return sha256(normalize_question(text).encode('utf-8')).hexdigest()


def tokens(text: str) -> Counter:
    return Counter(re.findall(r'[^\W_]+', normalize_question(text), re.UNICODE))


def trigrams(text: str) -> Counter:
    s = ' ' + normalize_question(text) + ' '
    return Counter(s[i:i+3] for i in range(max(0, len(s)-2)))


def cosine(a: Mapping, b: Mapping) -> float:
    aa = sum(x*x for x in a.values()); bb = sum(x*x for x in b.values())
    if not aa or not bb:
        return 0.0
    return min(1.0, max(0.0, sum(x*b.get(k,0) for k,x in a.items()) / math.sqrt(aa*bb)))


def vector_cosine(a: Sequence[float], b: Sequence[float]) -> float:
    return min(1., max(-1., math.fsum(x*y for x,y in zip(a,b,strict=True)) /
                       (math.hypot(*a)*math.hypot(*b))))


def _evidence(case):
    return {(e['document_id'], normalize_question(e['excerpt'])) for e in case.get('reference_evidence', [])}


@dataclass(frozen=True)
class Neighbor:
    left_id: str
    right_id: str
    left_split: str
    right_split: str
    token_similarity: float
    char_similarity: float
    semantic_similarity: float | None
    evidence_overlap: bool
    reasons: tuple[str, ...]
    severity: str

    def to_dict(self):
        return asdict(self)


class EmbeddingIndex:
    """Optional locally produced vectors, bound to normalized question hashes.

    Requires complete inventory; scores are advisory unless a reviewed threshold
    is configured. Does not download a model or send data anywhere.
    """
    def __init__(self, payload: dict, cases: Sequence[dict]):
        if not isinstance(payload,dict) or payload.get('version') != '0.1.0' or not isinstance(payload.get('model'),str) or not payload['model'].strip():
            raise ValueError('Invalid embedding index metadata')
        rows = payload.get('rows')
        if not isinstance(rows,list): raise ValueError('Invalid embedding rows')
        expected = {c['id']:question_hash(c['question']) for c in cases}
        self.model = payload['model']; self.vectors = {}; dim = None
        for r in rows:
            if not isinstance(r,dict): raise ValueError('Invalid embedding row')
            cid=r.get('case_id'); v=r.get('vector')
            if not isinstance(cid,str) or cid not in expected or cid in self.vectors or r.get('question_sha256') != expected[cid]:
                raise ValueError('Unknown, duplicate or stale embedding row')
            if not isinstance(v,list) or not v or any(type(x) not in (int,float) or not math.isfinite(x) for x in v):
                raise ValueError('Invalid embedding vector')
            if dim is None: dim=len(v)
            if dim!=len(v) or not math.isfinite(math.hypot(*v)) or math.hypot(*v)==0:
                raise ValueError('Invalid embedding dimension or norm')
            self.vectors[cid]=tuple(v)
        if self.vectors.keys()!=expected.keys(): raise ValueError('Incomplete embedding inventory')


def scan_pairs(cases: Sequence[dict], candidate_ids: set[str], *, embeddings: EmbeddingIndex | None=None,
               semantic_threshold: float | None=None) -> tuple[list[Neighbor], dict]:
    """Compare all candidate-containing pairs, including cross-course/split.

    Exact normalized text and declared family leakage are hard errors. Similarity
    or evidence overlap is only a human-review flag. No automatic family merging.
    """
    if semantic_threshold is not None and (type(semantic_threshold) not in (int,float) or not math.isfinite(semantic_threshold) or not 0 <= semantic_threshold <= 1):
        raise ValueError('Invalid semantic similarity threshold')
    if semantic_threshold is not None and embeddings is None:
        raise ValueError('Configured semantic threshold requires local embeddings')
    ordered=sorted(cases,key=lambda c:c['id'])
    if len({c['id'] for c in ordered})!=len(ordered): raise ValueError('Duplicate inventory IDs')
    features={c['id']:(normalize_question(c['question']),tokens(c['question']),trigrams(c['question']),_evidence(c)) for c in ordered}
    matches=[]; top={}; comparisons=0
    for a,b in combinations(ordered,2):
        aid,bid=a['id'],b['id']
        if aid not in candidate_ids and bid not in candidate_ids: continue
        comparisons+=1
        na,ta,ca,ea=features[aid]; nb,tb,cb,eb=features[bid]
        ts=cosine(ta,tb); cs=cosine(ca,cb); overlap=bool(ea & eb)
        sem=vector_cosine(embeddings.vectors[aid],embeddings.vectors[bid]) if embeddings else None
        reasons=[]; hard=False
        if na==nb:
            reasons.append('EXACT_QUESTION'); hard=True
        if a['case_family_id']==b['case_family_id']:
            if a['split']!=b['split']:
                reasons.append('FAMILY_LEAKAGE'); hard=True
            else: reasons.append('DECLARED_FAMILY_REVIEW')
        if ts>=TOKEN_THRESHOLD or cs>=CHAR_THRESHOLD: reasons.append('LEXICAL_NEAR_DUPLICATE')
        if overlap: reasons.append('SHARED_EXACT_SOURCE_SPAN')
        if sem is not None and semantic_threshold is not None and sem>=semantic_threshold:
            reasons.append('SEMANTIC_NEAR_DUPLICATE')
        n=Neighbor(aid,bid,a['split'],b['split'],round(ts,6),round(cs,6),None if sem is None else round(sem,6),overlap,tuple(reasons),'error' if hard else 'review')
        if reasons: matches.append(n)
        # Keep best semantic (if supplied) or lexical neighbor even when no threshold fires.
        score=sem if sem is not None else max(ts,cs)
        for cid,other in ((aid,bid),(bid,aid)):
            if cid not in candidate_ids: continue
            if cid not in top or score>top[cid][0] or (score==top[cid][0] and other<top[cid][1]):
                top[cid]=(score,other)
    return matches, {'comparisons':comparisons,'embedding_model':embeddings.model if embeddings else None,
                     'semantic_threshold':semantic_threshold,'semantic_status':('threshold_applied' if semantic_threshold is not None else 'advisory_only') if embeddings else 'not_measured',
                     'lexical_thresholds':{'token_cosine':TOKEN_THRESHOLD,'char_trigram_cosine':CHAR_THRESHOLD},
                     'top_neighbors':{k:{'case_id':v[1],'score':round(v[0],6),'metric':'embedding_cosine' if embeddings else 'max_lexical_cosine'} for k,v in sorted(top.items())}}
