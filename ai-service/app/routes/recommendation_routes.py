import json
import logging
import math
import re
import urllib.request
from typing import List, Optional

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, Field

from app.config import OLLAMA_URL, OLLAMA_MODEL
from app.services.embedding_service import embedding_service

logger = logging.getLogger(__name__)

router = APIRouter(
    prefix="/api/recommendations",
    tags=["Recommendations"]
)


class CandidateItem(BaseModel):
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
        payload = json.dumps({"model": OLLAMA_MODEL, "prompt": prompt, "stream": False}).encode("utf-8")
        req = urllib.request.Request(OLLAMA_URL, data=payload, headers={"Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=10) as resp:
            data = json.loads(resp.read().decode("utf-8"))
            raw = data.get("response", "")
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
