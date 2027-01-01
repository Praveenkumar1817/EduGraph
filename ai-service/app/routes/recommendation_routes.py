import json
import logging
import math
import re
from typing import List, Optional

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, ConfigDict, Field

from app.services.embedding_service import embedding_service
from app.services.ollama_client import ollama_client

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


def _generate_extractive_quiz(concept_name: str, domain: str, chunks: List[ChunkInput]) -> List[MicroQuizQuestion]:
    """Deterministic, 100% source-grounded fallback MCQ generator when Ollama is offline."""
    fact_pool = []
    for ch in chunks:
        sents = [s.strip() for s in re.split(r"(?<=[.!?])\s+|\n+", ch.content) if 35 <= len(s.strip()) <= 260]
        for s in sents:
            fact_pool.append((s, ch))
            if len(fact_pool) >= 12:
                break

    questions: List[MicroQuizQuestion] = []
    for i in range(3):
        if i < len(fact_pool):
            fact, src = fact_pool[i]
            short_fact = fact[:150] + ("..." if len(fact) > 150 else "")
            distractors = [
                f"It is an unrelated hardware interrupt mechanism outside {domain}.",
                f"It strictly prohibits any form of indexing or state persistence in {domain}.",
                f"It replaces all prerequisite foundations with random unverified heuristics."
            ]
            # Rotate correctIndex deterministically so answer isn't always option A
            correct_idx = i % 4
            options = distractors[:]
            options.insert(correct_idx, short_fact)
            questions.append(MicroQuizQuestion(
                question=f"Based on your notes ({src.resourceTitle}, p.{src.pageNumber}), which statement accurately describes {concept_name}?",
                options=options,
                correctIndex=correct_idx,
                explanation=f"Verbatim from {src.resourceTitle} (Page {src.pageNumber}): \"{short_fact}\"",
                resourceId=src.resourceId,
                resourceTitle=src.resourceTitle,
                pageNumber=src.pageNumber
            ))
        else:
            src = chunks[0] if chunks else ChunkInput(content=concept_name)
            correct_idx = i % 4
            options = [
                f"It is deprecated and never appears in {domain} curricula.",
                f"It is an optional UI styling rule unrelated to {concept_name}.",
                f"It cannot be connected to any prerequisite concepts."
            ]
            options.insert(correct_idx, f"{concept_name} is a core {domain} concept covered in {src.resourceTitle}.")
            questions.append(MicroQuizQuestion(
                question=f"How does {concept_name} fit into your {domain} study material?",
                options=options,
                correctIndex=correct_idx,
                explanation=f"Covered in {src.resourceTitle} (Page {src.pageNumber}).",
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


@router.post("/verify-explanation", response_model=VerifyExplanationResponse)
def verify_explanation(request: VerifyExplanationRequest):
    """Verify student's free-text explanation against ground-truth chunks using semantic + DeBERTa-v3 NLI."""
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

    # Extract up to 6 key ground-truth sentences from linked chunks
    key_facts = []
    for ch in request.chunks[:4]:
        sents = [s.strip() for s in re.split(r"(?<=[.!?])\s+|\n+", ch.content) if 30 <= len(s.strip()) <= 260]
        for s in sents:
            key_facts.append((s, ch))
            if len(key_facts) >= 6:
                break
        if len(key_facts) >= 6:
            break

    if not key_facts:
        key_facts = [(request.chunks[0].content[:220], request.chunks[0])]

    exp_emb = embedding_service.generate_embedding(request.explanation)
    fact_texts = [f[0] for f in key_facts]
    fact_embs = embedding_service.generate_embeddings(fact_texts)

    covered: List[str] = []
    missing: List[str] = []
    misconceptions: List[str] = []

    nli_results = []
    try:
        pairs = [(f_text, request.explanation) for f_text in fact_texts]
        nli_results = embedding_service._batch_nli(pairs)
    except Exception as exc:
        logger.warning("NLI unavailable in verify_explanation, using semantic fallback: %s", exc)

    entail_sum = 0.0
    for idx, (f_text, ch) in enumerate(key_facts):
        sim = _cosine(exp_emb, fact_embs[idx])
        cite = f"({ch.resourceTitle}, p.{ch.pageNumber})"
        if idx < len(nli_results):
            scores = nli_results[idx]["scores"]
            contra = scores.get("CONTRADICTION", 0.0)
            entail = scores.get("ENTAILMENT", 0.0)
            entail_sum += entail
            if contra >= 0.45:
                misconceptions.append(f"Contradicts {cite}: \"{f_text[:140]}\"")
            elif entail >= 0.35 or sim >= 0.58:
                covered.append(f"{f_text[:140]} {cite}")
            else:
                missing.append(f"{f_text[:140]} {cite}")
        else:
            if sim >= 0.56:
                covered.append(f"{f_text[:140]} {cite}")
            else:
                missing.append(f"{f_text[:140]} {cite}")

    total = max(1, len(key_facts))
    max_sim = max((_cosine(exp_emb, fe) for fe in fact_embs), default=0.0)
    semantic_cov_pct = int(round(max(len(covered) / total, max_sim * 0.85) * 100))
    nli_acc_pct = int(round((entail_sum / total) * 100)) if nli_results else semantic_cov_pct

    raw_score = (len(covered) / total) - (0.35 * len(misconceptions) / total)
    if max_sim >= 0.62 and not misconceptions:
        raw_score = max(raw_score, 0.70)

    comp_score = round(max(0.05, min(0.98, raw_score)), 3)
    verdict = "STRONG" if comp_score >= 0.75 and not misconceptions else (
        "MISCONCEPTION_DETECTED" if misconceptions else (
            "PARTIAL" if comp_score >= 0.40 else "MISSING_KEY_CONCEPTS"
        )
    )

    return VerifyExplanationResponse(
        conceptId=request.conceptId,
        conceptName=request.conceptName,
        comprehensionScore=comp_score,
        semanticCoveragePct=min(100, max(0, semantic_cov_pct)),
        nliAccuracyPct=min(100, max(0, nli_acc_pct)),
        verdict=verdict,
        coveredPoints=covered[:4],
        missingPoints=missing[:4],
        misconceptions=misconceptions[:3]
    )


def _is_code_fragment(s: str) -> bool:
    if re.search(r"(\{|\}|;|=>|===|!==|->|\b(?:SELECT|INSERT|UPDATE|CREATE TABLE|FROM\s+\w+\s+WHERE)\b)", s, re.I):
        return True
    if re.search(r"\b(?:for|while|if)\s*\(|\b(?:public|private|static|void|const|let|var|def|class)\s+\w+|\bnew\s+\w+[<(]", s):
        return True
    symbols = sum(1 for ch in s if ch in "{}[]();=<>*+-/")
    return len(s) > 0 and (symbols / len(s)) > 0.08


def _clean_pdf_prose(text: str) -> str:
    cleaned = re.sub(r"https?://\S+|www\.\S+|@\w+", " ", text or "")
    cleaned = re.sub(r"\bPa\s+ern\b", "Pattern", cleaned)
    cleaned = re.sub(r"\blet\s+s\b", "let's", cleaned, flags=re.I)
    return re.sub(r"\s+", " ", cleaned).strip()


def _extract_clean_sentences(text: str) -> List[str]:
    if not text:
        return []
    cleaned = _clean_pdf_prose(text)
    sents = [s.strip() for s in re.split(r"(?<=[.!?])\s+", cleaned) if 30 <= len(s.strip()) <= 220]
    prose = [
        s for s in sents
        if not _is_code_fragment(s) and not re.match(r"^(?:Problem\s+\d+|Leetcode[-:\s])", s, re.I)
    ]
    if prose:
        return prose
    non_code = [s for s in sents if not _is_code_fragment(s)]
    return non_code


def _subject_label(domain: str, resource_title: str) -> str:
    if domain and domain.strip() not in ("Suggested", "General", ""):
        return domain.strip()
    return resource_title.strip() if resource_title and resource_title.strip() else "your study material"


@router.post("/study-deck", response_model=StudyDeckResponse)
def build_study_deck(request: StudyDeckRequest):
    """Build FSRS-ordered flashcards and multi-format concept-grounded quiz questions."""
    flashcards = []
    quiz = []
    all_names = list(dict.fromkeys(it.conceptName for it in request.items if it.conceptName))

    for idx, item in enumerate(request.items):
        sents = _extract_clean_sentences(item.content)
        subject = _subject_label(item.domain, item.resourceTitle)
        if sents:
            best_fact = sents[0]
        elif len(item.description.strip()) >= 20:
            best_fact = item.description.strip()
        else:
            raw_clean = _clean_pdf_prose(item.content)
            best_fact = (
                f"{item.conceptName} is a {subject} concept covered in {item.resourceTitle} (p. {item.pageNumber})."
                if _is_code_fragment(raw_clean) or len(raw_clean) < 25
                else raw_clean[:180].strip()
            )
        back_text = item.description.strip() if len(item.description.strip()) >= 25 else best_fact

        flashcards.append({
            "id": item.conceptId,
            "front": item.conceptName,
            "domain": subject,
            "back": back_text,
            "keyFact": best_fact,
            "masteryPct": item.masteryPct,
            "retrievabilityPct": item.retrievabilityPct,
            "resourceId": item.resourceId,
            "resourceTitle": item.resourceTitle,
            "pageNumber": item.pageNumber,
        })

        # Multi-format quiz generation (rotates across 3 distinct cognitive formats)
        fmt = idx % 3
        if fmt == 1:
            # Format 2: Cloze / Fill-in-the-Key-Term inside a clean single prose sentence
            words = re.findall(r"\b[A-Za-z]{5,}\b", best_fact)
            cname_lower = item.conceptName.lower()
            c_words = set(re.findall(r"[a-z]+", cname_lower))
            candidates = [
                w for w in words
                if w.lower() not in c_words
                and w.lower() not in cname_lower
                and w.lower() not in {"which", "where", "there", "these", "those", "about", "using", "between", "covered", "concept", "material", "leetcode", "problem"}
                and len(re.findall(r"\b" + re.escape(w) + r"\b", best_fact, re.I)) == 1
            ]
            if candidates and not _is_code_fragment(best_fact):
                target_term = candidates[len(candidates) // 2]
                cloze_sent = re.sub(r"\b" + re.escape(target_term) + r"\b", "_____", best_fact, count=1)
                distractor_terms: List[str] = []
                for n in all_names:
                    clean_n = n.strip()
                    if clean_n.lower() != target_term.lower() and clean_n.lower() != cname_lower and " " not in clean_n and clean_n not in distractor_terms:
                        distractor_terms.append(clean_n.lower() if target_term.islower() else clean_n)
                    if len(distractor_terms) >= 3:
                        break
                fallback_terms = ["complexity", "traversal", "recursion", "partition", "iteration", "memory"]
                for ft in fallback_terms:
                    if len(distractor_terms) >= 3:
                        break
                    cand_ft = ft.capitalize() if target_term[0].isupper() else ft
                    if cand_ft.lower() != target_term.lower() and cand_ft not in distractor_terms:
                        distractor_terms.append(cand_ft)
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
            # Format 1: Mechanism / Statement Verification MCQ
            true_stmt = best_fact[:150] + ("..." if len(best_fact) > 150 else "")
            options = [
                true_stmt,
                f"{item.conceptName} only applies to physical hardware interrupts and cannot be used in {subject}.",
                f"{item.conceptName} removes the need for any prerequisite data structures or algorithmic steps.",
                f"{item.conceptName} is deprecated and never appears in {subject} problems.",
            ]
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
            # Format 3: True / False Spot-the-Error
            make_false = (idx % 2 == 1)
            if make_false:
                claim = f"{item.conceptName} runs only as a hardware interrupt and is unrelated to {subject} workflows."
                ans = "False — Contradicts notes"
                expl = f"False. From {item.resourceTitle} (p.{item.pageNumber}): \"{best_fact[:140]}\""
            else:
                claim = best_fact[:160]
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
