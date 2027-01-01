import json
import logging
import math
import re
from typing import List, Optional, Sequence, Tuple

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, ConfigDict, Field

from app.services import feynman_service
from app.services.embedding_service import embedding_service
from app.services.false_statements import contradiction_of
from app.services.ollama_client import ollama_client
from app.services.text_cleaner import clean_passage, extract_ranked_sentences, is_code_like

logger = logging.getLogger(__name__)

router = APIRouter(
    prefix="/api/recommendations",
    tags=["Recommendations"]
)


class CandidateItem(BaseModel):
    # Reranking only changes the order: whatever else the backend sends about a candidate goes back with it
    model_config = ConfigDict(extra="allow")

    id: str
    name: str
    domain: str = "General"
    channel: str = "ZPD_FRONTIER"
    stage2Score: float = 0.5
    retrievabilityPct: int = 100
    masteryPct: int = 20
    estimatedMinutes: int = 10
    downstreamUnlockCount: int = 0
    conflictAlert: Optional[str] = None
    reasons: List[str] = []


class RerankRequest(BaseModel):
    candidates: List[CandidateItem] = []
    lambda_val: float = Field(default=0.75, ge=0.0, le=1.0)
    top_k: int = Field(default=12, ge=1, le=40)


class RerankResponse(BaseModel):
    recommendations: List[dict]


class ChunkInput(BaseModel):
    chunkId: Optional[str] = None
    resourceId: Optional[str] = None
    resourceTitle: str = "Uploaded Notes"
    pageNumber: int = 1
    content: str


class MicroQuizRequest(BaseModel):
    conceptId: str
    conceptName: str
    domain: str = "General"
    chunks: List[ChunkInput] = []


class MicroQuizQuestion(BaseModel):
    question: str
    options: List[str]
    correctIndex: int
    explanation: str
    resourceId: Optional[str] = None
    resourceTitle: str = "Uploaded Notes"
    pageNumber: int = 1


class MicroQuizResponse(BaseModel):
    conceptId: str
    conceptName: str
    questions: List[MicroQuizQuestion]


class VerifyExplanationRequest(BaseModel):
    conceptId: str
    conceptName: str
    explanation: str = Field(..., min_length=3)
    chunks: List[ChunkInput] = []


class VerifyExplanationResponse(BaseModel):
    conceptId: str
    conceptName: str
    comprehensionScore: float
    semanticCoveragePct: int = 0
    nliAccuracyPct: int = 0
    verdict: str
    coveredPoints: List[str]
    missingPoints: List[str]
    misconceptions: List[str]
    # Sentences that the notes neither support nor contradict. They may be right.
    unverifiedPoints: List[str] = []


class StudyDeckItemInput(BaseModel):
    conceptId: str
    conceptName: str
    domain: str = "General"
    description: str = ""
    content: str = ""
    resourceId: Optional[str] = None
    resourceTitle: str = "Uploaded Notes"
    pageNumber: int = 1
    masteryPct: int = 20
    retrievabilityPct: int = 100


class StudyDeckRequest(BaseModel):
    items: List[StudyDeckItemInput] = []


class StudyDeckResponse(BaseModel):
    flashcards: List[dict]
    quiz: List[dict]


def _cosine(a: List[float], b: List[float]) -> float:
    dot = sum(x * y for x, y in zip(a, b))
    na = math.sqrt(sum(x * x for x in a))
    nb = math.sqrt(sum(y * y for y in b))
    if na == 0.0 or nb == 0.0:
        return 0.0
    return dot / (na * nb)


@router.post("/rerank", response_model=RerankResponse)
def rerank_candidates(request: RerankRequest):
    """Stage 3: MMR diversity reranker (lambda=0.75) with balanced multi-channel mix."""
    candidates = request.candidates
    if not candidates:
        return RerankResponse(recommendations=[])

    texts = [f"{c.name} ({c.domain})" for c in candidates]
    try:
        embeddings = embedding_service.generate_embeddings(texts)
    except Exception as exc:
        logger.warning("Embedding fallback in MMR reranker: %s", exc)
        embeddings = [[0.0] * 384 for _ in candidates]

    lam = request.lambda_val
    top_k = min(request.top_k, len(candidates))

    selected_indices: List[int] = []
    remaining = list(range(len(candidates)))
    channel_counts: dict = {}

    while len(selected_indices) < top_k and remaining:
        best_idx = remaining[0]
        best_mmr = -1e9

        for idx in remaining:
            rel = candidates[idx].stage2Score
            if not selected_indices:
                redundancy = 0.0
            else:
                redundancy = max(_cosine(embeddings[idx], embeddings[s]) for s in selected_indices)

            # Encourage balanced representation across ZPD, FSRS, Remediation, and PPR
            ch = candidates[idx].channel
            ch_count = channel_counts.get(ch, 0)
            balance_bonus = 0.06 if ch_count == 0 else (0.02 if ch_count == 1 else -0.02 * (ch_count - 1))

            mmr_score = lam * rel - (1.0 - lam) * redundancy + balance_bonus
            if mmr_score > best_mmr:
                best_mmr = mmr_score
                best_idx = idx

        selected_indices.append(best_idx)
        remaining.remove(best_idx)
        ch = candidates[best_idx].channel
        channel_counts[ch] = channel_counts.get(ch, 0) + 1

    output = []
    for idx in selected_indices:
        item = candidates[idx].model_dump()
        item["mmrSelected"] = True
        output.append(item)

    return RerankResponse(recommendations=output)


def _generate_quiz_with_ollama(concept_name: str, chunks: List[ChunkInput]) -> List[MicroQuizQuestion]:
    if not chunks:
        return []
    context = "\n\n".join(
        f"[{i+1}] ({c.resourceTitle}, p.{c.pageNumber}): {c.content[:550]}"
        for i, c in enumerate(chunks[:4])
    )
    prompt = (
        f"Generate exactly 3 multiple-choice questions to test understanding of '{concept_name}' "
        "using ONLY the source passages below. Return ONLY a JSON array of 3 objects, each with keys: "
        '"question", "options" (array of 4 strings), "correctIndex" (0-3), "explanation", "sourceIndex" (1-based).\n\n'
        f"Sources:\n{context}"
    )
    try:
        raw = ollama_client.generate(prompt, timeout=10)
        match = re.search(r"\[.*\]", raw, re.DOTALL)
        if match:
            arr = json.loads(match.group(0))
            questions: List[MicroQuizQuestion] = []
            for q in arr[:3]:
                opts = q.get("options") or []
                if len(opts) != 4:
                    continue
                s_idx = max(0, min(len(chunks) - 1, int(q.get("sourceIndex", 1)) - 1))
                src = chunks[s_idx]
                questions.append(MicroQuizQuestion(
                    question=str(q["question"]),
                    options=[str(o) for o in opts],
                    correctIndex=max(0, min(3, int(q.get("correctIndex", 0)))),
                    explanation=str(q.get("explanation", f"Grounded in {src.resourceTitle}")),
                    resourceId=src.resourceId,
                    resourceTitle=src.resourceTitle,
                    pageNumber=src.pageNumber
                ))
            if len(questions) == 3:
                return questions
    except Exception:
        pass
    return []


_DOMAIN_DISTRACTORS = {
    "OS": ["Context Switching", "Paging", "Semaphore", "Thrashing", "Virtual Memory", "Spooling", "Interrupt", "Mutex"],
    "DBMS": ["Normalization", "Transaction", "Indexing", "B+ Tree", "Serialization", "Two-Phase Locking", "Subquery", "Foreign Key"],
    "DSA": ["Recursion", "Memoization", "Dynamic Programming", "Binary Search", "Backtracking", "Graph Traversal", "Heap", "Greedy"],
    "CN": ["Congestion Control", "Routing", "Handshake", "Subnetting", "Packet Switching", "Flow Control", "DNS", "ARP"],
    "OOP": ["Polymorphism", "Encapsulation", "Inheritance", "Abstraction", "Interface", "Composition", "Overriding"],
}


def _shorten(statement: str, limit: int = 150) -> str:
    return statement[:limit] + ("..." if len(statement) > limit else "")


def _false_claim(facts: Sequence[str], limit: int = 150) -> Optional[str]:
    """The opposite of the first of these sentences that has a certain one."""
    for fact in facts:
        claim = contradiction_of(clean_passage(fact))
        if claim:
            return _shorten(claim, limit)
    return None


def _wrong_statements(concept_name: str, domain: str, seed_idx: int, own_facts: Sequence[str] = (),
                      foreign_facts: Sequence[Tuple[str, str]] = ()) -> List[str]:
    """Three statements that are wrong as a description of the concept.

    They are the opposite of what the notes say about it, and, as (name, sentence), what they say about other concepts
    under the names of those. A sentence about something else is never given the name of this concept: the notes do not
    say that it is wrong then. "Quick Sort is a divide and conquer algorithm" holds for Merge Sort too.
    """
    pool = list(dict.fromkeys(c for c in (_false_claim([f]) for f in own_facts) if c))[:2]
    name = concept_name.lower()
    for other, fact in foreign_facts:
        s = clean_passage(fact)
        if len(pool) < 3 and 30 <= len(s) and name not in s.lower() and name not in other.lower() \
                and re.match(rf"(?:(?:an?|the)\s+)?{re.escape(other)}\b", s, re.I) and _shorten(s) not in pool:
            pool.append(_shorten(s))

    sub = domain.strip() if domain and domain.strip() not in ("General", "Suggested", "") else "systems"
    # Too absolute to be true of any concept
    fallbacks = [
        f"{concept_name} eliminates all state tracking and releases resources immediately without synchronization.",
        f"{concept_name} works only as long as no other program runs on any computer of the network.",
        f"{concept_name} automatically resolves conflicts by restarting the entire {sub} subsystem unconditionally.",
        f"{concept_name} requires manual user confirmation on every operation and never runs in automated pipelines.",
        f"{concept_name} stores all intermediate structures in unindexed sequential logs with no lookup keys.",
    ]
    start = seed_idx % len(fallbacks)
    return (pool + fallbacks[start:] + fallbacks[:start])[:3]


def _is_about_namesake(sentence: str, concept_name: str) -> bool:
    """Whether the words shared with the concept belong to another name: "Quick Sort" for Merge Sort."""
    words = set(re.findall(r"[a-z0-9]+", concept_name.lower()))
    return any(
        m.group(2).lower() in words and m.group(1).lower() not in words | {"a", "an", "the", "this", "each", "every", "in"}
        for m in re.finditer(r"\b([A-Z][\w-]*)\s+(?=(\w+))", sentence))


def _pick_cloze_term(sentence: str, concept_name: str) -> Optional[str]:
    words = re.findall(r"\b[A-Za-z]{5,}\b", sentence)
    cname_lower = concept_name.lower()
    c_words = set(re.findall(r"[a-z]+", cname_lower))
    skip = {"which", "where", "there", "these", "those", "about", "using", "between", "covered", "concept", "material",
            "leetcode", "problem", "simple", "other", "state", "their", "while", "cannot", "always", "never", "first"}
    candidates = [
        w for w in words
        if w.lower() not in c_words
        and w.lower() not in cname_lower
        and w.lower() not in skip
        and len(re.findall(r"\b" + re.escape(w) + r"\b", sentence, re.I)) == 1
    ]
    return candidates[len(candidates) // 2] if candidates else None


def _cloze_distractors(target_term: str, concept_name: str, domain: str, term_pool: Sequence[str], seed_idx: int) -> List[str]:
    is_upper = target_term[:1].isupper()
    cname_lower = concept_name.lower()
    out: List[str] = []
    dom_terms = _DOMAIN_DISTRACTORS.get(domain.upper(), [])
    for cand in [*term_pool, *dom_terms, "allocation", "synchronization", "latency", "isolation", "throughput", "indexing", "deadlock", "recursion"]:
        clean_t = cand.strip()
        if not clean_t or clean_t.lower() == target_term.lower() or clean_t.lower() == cname_lower:
            continue
        if " " in clean_t and len(clean_t) > 18:
            continue
        fmt = clean_t if any(ch.isupper() for ch in clean_t[1:]) else (clean_t.capitalize() if is_upper else clean_t.lower())
        if fmt not in out:
            out.append(fmt)
        if len(out) >= 3:
            break
    return out[:3]


def _generate_extractive_quiz(concept_name: str, domain: str, chunks: List[ChunkInput]) -> List[MicroQuizQuestion]:
    """Deterministic, 100% source-grounded MCQ generator when Ollama is offline."""
    ranked_facts: List[Tuple[str, ChunkInput]] = []
    loosely_related: List[Tuple[str, ChunkInput]] = []
    seen_norm = set()

    for ch in chunks:
        for s in extract_ranked_sentences(ch.content, concept_name):
            norm = re.sub(r"\W+", "", s.lower())[:80]
            if norm in seen_norm:
                continue
            seen_norm.add(norm)
            if concept_name.lower() in s.lower():
                ranked_facts.append((s, ch))
            elif any(t in s.lower() for t in re.findall(r"[a-z0-9]{3,}", concept_name.lower())) \
                    and not _is_about_namesake(s, concept_name):
                loosely_related.append((s, ch))
    ranked_facts += loosely_related

    if not ranked_facts:
        for ch in chunks:
            for s in extract_ranked_sentences(ch.content, concept_name):
                norm = re.sub(r"\W+", "", s.lower())[:80]
                if norm not in seen_norm or not ranked_facts:
                    seen_norm.add(norm)
                    ranked_facts.append((s, ch))

    if not ranked_facts and chunks:
        for ch in chunks:
            cleaned = clean_passage(ch.content)
            for raw_s in re.split(r"(?<=[.!?])\s+|\n+", cleaned):
                st = raw_s.strip()
                if len(st) >= 30:
                    ranked_facts.append((st, ch))
            if not ranked_facts and cleaned:
                ranked_facts.append((cleaned[:180], ch))

    stems = [
        f"Based on your notes ({{title}}, p.{{page}}), which statement accurately defines or describes {concept_name}?",
        f"In {domain if domain and domain != 'General' else 'your notes'}, how does {concept_name} work according to {{title}} (p.{{page}})?",
        f"Which takeaway from {{title}} (p.{{page}}) applies directly to {concept_name}?",
    ]

    questions: List[MicroQuizQuestion] = []
    for i in range(3):
        fact, src = ranked_facts[i % len(ranked_facts)]
        short_fact = fact[:150] + ("..." if len(fact) > 150 else "")
        # Question 2 (index 1) attempts a term-cloze question when a distinct term exists and is verbatim in source
        if i == 1 and not is_code_like(fact):
            target_term = _pick_cloze_term(fact, concept_name)
            if target_term and target_term in src.content:
                cloze_sent = re.sub(r"\b" + re.escape(target_term) + r"\b", "_____", fact, count=1)
                distractors = _cloze_distractors(target_term, concept_name, domain, [], i)
                correct_idx = (i + 1) % 4
                options = distractors[:]
                options.insert(correct_idx, target_term)
                questions.append(MicroQuizQuestion(
                    question=f"Complete this key mechanism of {concept_name} ({src.resourceTitle}, p.{src.pageNumber}):\n\"{cloze_sent}\"",
                    options=options,
                    correctIndex=correct_idx,
                    explanation=f"From {src.resourceTitle} (Page {src.pageNumber}): \"{fact}\"",
                    resourceId=src.resourceId,
                    resourceTitle=src.resourceTitle,
                    pageNumber=src.pageNumber
                ))
                continue

        # Other facts first: the opposite of the right answer right next to it would give it away
        own_facts = [f for f, _ in ranked_facts if f != fact]
        distractors = _wrong_statements(concept_name, domain, i, own_facts[i:] + own_facts[:i] + [fact])
        correct_idx = i % 4
        options = distractors[:]
        options.insert(correct_idx, short_fact)
        prompt = stems[i % len(stems)].format(title=src.resourceTitle, page=src.pageNumber)
        questions.append(MicroQuizQuestion(
            question=prompt,
            options=options,
            correctIndex=correct_idx,
            explanation=f"Grounded in {src.resourceTitle} (Page {src.pageNumber}): \"{short_fact}\"",
            resourceId=src.resourceId,
            resourceTitle=src.resourceTitle,
            pageNumber=src.pageNumber
        ))
    return questions


@router.post("/micro-quiz", response_model=MicroQuizResponse)
def generate_micro_quiz(request: MicroQuizRequest):
    if not request.chunks:
        raise HTTPException(status_code=400, detail="No source chunks linked to this concept yet.")
    questions = _generate_quiz_with_ollama(request.conceptName, request.chunks)
    if not questions:
        questions = _generate_extractive_quiz(request.conceptName, request.domain, request.chunks)
    return MicroQuizResponse(
        conceptId=request.conceptId,
        conceptName=request.conceptName,
        questions=questions
    )


_MAX_CLAIMS = 6


def _credit(verdict) -> float:
    """What a sentence of an explanation is worth. One that the notes cannot confirm may well be right."""
    if verdict.classification == feynman_service.ENTAILED:
        return 0.8
    if verdict.classification == feynman_service.CONTRADICTED:
        return 0.0
    if verdict.confidence is None:  # the notes have nothing about it
        return 0.1
    return 0.6 if verdict.supporting else 0.5


@router.post("/verify-explanation", response_model=VerifyExplanationResponse)
def verify_explanation(request: VerifyExplanationRequest):
    """Compares a short explanation with the notes, sentence by sentence, with the judge of the teach-back.

    The explanation as a whole must not be compared with single sentences of the notes: a right answer that covers
    atomicity and durability "contradicts" a sentence about atomicity alone, as far as the NLI model is concerned.
    """
    if not request.chunks:
        raise HTTPException(status_code=400, detail="No source chunks linked to this concept.")

    # Anti-tautology / trivial-input guard (e.g., "Deadlock is deadlock")
    concept_words = set(re.findall(r"[a-z0-9]+", request.conceptName.lower()))
    exp_words = [w for w in re.findall(r"[a-z0-9]+", request.explanation.lower()) if w not in concept_words and len(w) > 2]
    if len(exp_words) < 4:
        return VerifyExplanationResponse(
            conceptId=request.conceptId,
            conceptName=request.conceptName,
            comprehensionScore=0.10,
            semanticCoveragePct=0,
            nliAccuracyPct=0,
            verdict="INSUFFICIENT_DETAIL",
            coveredPoints=[],
            missingPoints=[f"Explain {request.conceptName} using specific mechanisms, properties, or examples—avoid repeating just the concept name."],
            misconceptions=[]
        )

    chunks = [{"chunk_id": ch.chunkId, "resource_id": ch.resourceId, "resource_title": ch.resourceTitle,
               "page_number": ch.pageNumber, "content": ch.content} for ch in request.chunks]
    # A description such as "program in execution" is no sentence, but all there is to compare with
    facts = feynman_service.extract_facts(chunks, drop_headings=True) or [feynman_service.Fact(chunks[0]["content"][:220].strip(), 0, chunks[0])]
    claims = (feynman_service.split_claims(request.conceptName, request.explanation) or [request.explanation.strip()])[:_MAX_CLAIMS]
    assessment = feynman_service.assess(request.conceptName, claims, facts)
    verdicts = assessment.verdicts

    def cited(fact) -> str:
        return f"{fact.text[:140]} ({fact.chunk['resource_title']}, p.{fact.chunk['page_number']})"

    wrong = [v for v in verdicts if v.classification == feynman_service.CONTRADICTED]
    open_ = [v for v in verdicts if v.classification == feynman_service.UNSUPPORTED]
    covered = [p for p in assessment.points if p in assessment.covered_facts]
    missing = [p for p in assessment.points if p not in assessment.covered_facts]

    # Nobody fits every key point into three sentences, so each one that is covered counts on top
    score = sum(_credit(v) for v in verdicts) / len(verdicts) + 0.1 * len(covered)
    if wrong:
        score = min(score, 0.45)
    score = round(max(0.05, min(0.98, score)), 3)
    verdict = "MISCONCEPTION_DETECTED" if wrong else (
        "STRONG" if score >= 0.75 else "PARTIAL" if score >= 0.40 else "MISSING_KEY_CONCEPTS")
    supported = sum(1.0 if v.classification == feynman_service.ENTAILED else 0.5 * (v.confidence is not None)
                    for v in verdicts if v not in wrong)

    return VerifyExplanationResponse(
        conceptId=request.conceptId,
        conceptName=request.conceptName,
        comprehensionScore=score,
        semanticCoveragePct=round(100 * len(covered) / max(1, len(assessment.points))),
        nliAccuracyPct=round(100 * supported / len(verdicts)),
        verdict=verdict,
        coveredPoints=[cited(p) for p in covered[:4]],
        missingPoints=[cited(p) for p in missing[:4]],
        misconceptions=[f'You wrote "{v.claim[:140]}", but: {cited(v.counter[0].fact)}' for v in wrong[:3]],
        unverifiedPoints=[v.claim[:200] for v in open_[:3]],
    )


def _is_code_fragment(s: str) -> bool:
    return is_code_like(s)


def _clean_pdf_prose(text: str) -> str:
    return clean_passage(text)


def _extract_clean_sentences(text: str, concept_name: str = "") -> List[str]:
    return extract_ranked_sentences(text, concept_name)


def _subject_label(domain: str, resource_title: str) -> str:
    if domain and domain.strip() not in ("Suggested", "General", ""):
        return domain.strip()
    return resource_title.strip() if resource_title and resource_title.strip() else "your study material"


def _flashcard_prompt(concept_name: str, fact: str) -> str:
    low = fact.lower()
    if any(w in low for w in ("prevent", "avoid", "eliminat", "break")):
        return f"How does {concept_name} prevent or resolve problems in your notes?"
    if any(w in low for w in ("cause", "occur", "happen", "when")):
        return f"When does {concept_name} occur and what happens?"
    if any(w in low for w in ("require", "condition", "consist", "type", "step")):
        return f"What are the key conditions or components of {concept_name}?"
    return f"What is {concept_name}, and why does it matter?"


@router.post("/study-deck", response_model=StudyDeckResponse)
def build_study_deck(request: StudyDeckRequest):
    """Build FSRS-ordered flashcards and multi-format concept-grounded quiz questions."""
    flashcards = []
    quiz = []
    all_names = list(dict.fromkeys(it.conceptName for it in request.items if it.conceptName))

    # First pass: resolve a crisp, complete best_fact for every item so items can cross-distract cleanly
    prepared = []
    for item in request.items:
        sents = _extract_clean_sentences(item.content, item.conceptName)
        subject = _subject_label(item.domain, item.resourceTitle)
        desc = item.description.strip()
        if sents:
            best_fact = sents[0]
        elif len(desc) >= 25 and desc[:1].isupper():
            best_fact = desc
        else:
            best_fact = f"{item.conceptName} is covered in {item.resourceTitle} (p. {item.pageNumber})."
        extra_fact = sents[1] if len(sents) > 1 and sents[1] != best_fact else ""
        if len(desc) >= 25 and (not sents or item.conceptName.lower() not in best_fact.lower()):
            back_text = f"{desc} {best_fact}".strip() if best_fact and desc != best_fact else desc
        elif extra_fact:
            back_text = f"{best_fact} {extra_fact}".strip()
        else:
            back_text = best_fact
        prepared.append((item, subject, best_fact, back_text))

    for idx, (item, subject, best_fact, back_text) in enumerate(prepared):
        foreign_facts = [(it.conceptName, bf) for j, (it, _, bf, _) in enumerate(prepared) if j != idx]
        other_names = [n for n in all_names if n.lower() != item.conceptName.lower()]

        flashcards.append({
            "id": item.conceptId,
            "conceptName": item.conceptName,
            "front": _flashcard_prompt(item.conceptName, best_fact),
            "domain": subject,
            "back": back_text,
            "keyFact": best_fact,
            "masteryPct": item.masteryPct,
            "retrievabilityPct": item.retrievabilityPct,
            "resourceId": item.resourceId,
            "resourceTitle": item.resourceTitle,
            "pageNumber": item.pageNumber,
        })

        # Multi-format quiz generation using real concepts & real contrasting facts from the deck
        fmt = idx % 3
        if fmt == 1:
            target_term = _pick_cloze_term(best_fact, item.conceptName)
            if target_term and not _is_code_fragment(best_fact):
                cloze_sent = re.sub(r"\b" + re.escape(target_term) + r"\b", "_____", best_fact, count=1)
                distractor_terms = _cloze_distractors(target_term, item.conceptName, subject, other_names, idx)
                opts = distractor_terms[:3] + [target_term]
                rot = (idx + 1) % 4
                opts = opts[rot:] + opts[:rot]
                quiz.append({
                    "id": f"q-{item.conceptId}",
                    "conceptId": item.conceptId,
                    "conceptName": item.conceptName,
                    "questionType": "CLOZE_RECALL",
                    "prompt": f"Complete this key principle of {item.conceptName}:\n\"{cloze_sent}\"",
                    "options": opts,
                    "answer": target_term,
                    "explanation": f"The missing term is \"{target_term}\" ({item.resourceTitle}, p.{item.pageNumber}).",
                    "resourceId": item.resourceId,
                    "resourceTitle": item.resourceTitle,
                    "pageNumber": item.pageNumber,
                })
                continue
            fmt = 0

        if fmt == 0:
            # If the fact names the concept cleanly and we have >= 3 other concept names, use Term Identification!
            masked = re.sub(r"\b" + re.escape(item.conceptName) + r"s?\b", "_____", best_fact, flags=re.I)
            if masked != best_fact and len(other_names) >= 3:
                pool_names = other_names[(idx % len(other_names)):] + other_names[:(idx % len(other_names))]
                opts = pool_names[:3] + [item.conceptName]
                rot = idx % 4
                rotated = opts[rot:] + opts[:rot]
                quiz.append({
                    "id": f"q-{item.conceptId}",
                    "conceptId": item.conceptId,
                    "conceptName": item.conceptName,
                    "questionType": "CONCEPT_IDENTIFICATION",
                    "prompt": f"Which {subject} concept matches this explanation from {item.resourceTitle} (p.{item.pageNumber})?\n\"{masked[:190]}\"",
                    "options": rotated,
                    "answer": item.conceptName,
                    "explanation": f"Grounded in {item.resourceTitle} (Page {item.pageNumber}): \"{best_fact[:170]}\"",
                    "resourceId": item.resourceId,
                    "resourceTitle": item.resourceTitle,
                    "pageNumber": item.pageNumber,
                })
                continue

            true_stmt = best_fact[:150] + ("..." if len(best_fact) > 150 else "")
            own_facts = [s for s in _extract_clean_sentences(item.content, item.conceptName)
                         if item.conceptName.lower() in s.lower() and s != best_fact]
            distractors = _wrong_statements(item.conceptName, subject, idx, own_facts, foreign_facts)
            options = [true_stmt, *distractors]
            rot = idx % 4
            rotated = options[rot:] + options[:rot]
            quiz.append({
                "id": f"q-{item.conceptId}",
                "conceptId": item.conceptId,
                "conceptName": item.conceptName,
                "questionType": "CONCEPT_VERIFICATION",
                "prompt": f"Which statement accurately describes {item.conceptName} based on your {subject} notes?",
                "options": rotated,
                "answer": true_stmt,
                "explanation": f"Grounded in {item.resourceTitle} (Page {item.pageNumber}): \"{true_stmt}\"",
                "resourceId": item.resourceId,
                "resourceTitle": item.resourceTitle,
                "pageNumber": item.pageNumber,
            })
        else:
            # Without a statement that is certain to be false, a true one is asked
            fake_claim = _false_claim([best_fact], 165) if idx % 2 == 1 else None
            if fake_claim:
                ans = "False — Contradicts notes"
                expl = f"False. From {item.resourceTitle} (p.{item.pageNumber}): \"{best_fact[:150]}\""
                claim = fake_claim
            else:
                claim = best_fact[:165]
                ans = "True — Supported by notes"
                expl = f"True. Verified in {item.resourceTitle} (Page {item.pageNumber})."
            quiz.append({
                "id": f"q-{item.conceptId}",
                "conceptId": item.conceptId,
                "conceptName": item.conceptName,
                "questionType": "TRUE_FALSE",
                "prompt": f"True or False ({item.conceptName}):\n\"{claim}\"",
                "options": ["True — Supported by notes", "False — Contradicts notes"],
                "answer": ans,
                "explanation": expl,
                "resourceId": item.resourceId,
                "resourceTitle": item.resourceTitle,
                "pageNumber": item.pageNumber,
            })

    return StudyDeckResponse(flashcards=flashcards, quiz=quiz)
