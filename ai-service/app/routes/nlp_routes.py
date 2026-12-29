import logging
from typing import List, Literal, Optional

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, Field, field_validator

from app.services import feynman_service

logger = logging.getLogger(__name__)

router = APIRouter(
    prefix="/api/nlp",
    tags=["NLP"]
)


class GroundedChunk(BaseModel):
    chunk_id: str = Field(..., min_length=1, max_length=128)
    content: str = Field(..., min_length=1, max_length=20_000)
    resource_id: Optional[str] = None
    resource_title: Optional[str] = None
    page_number: Optional[int] = None

    @field_validator("chunk_id", "content")
    @classmethod
    def not_blank(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("must not be blank")
        return value


class OpenMisconception(BaseModel):
    """A claim of an earlier explanation that contradicted the material."""
    id: str = Field(..., min_length=1, max_length=64)
    claim: str = Field(..., min_length=1, max_length=feynman_service.MAX_EXPLANATION_CHARS)
    source_quote: str = Field(..., min_length=1)


class FeynmanRequest(BaseModel):
    concept_name: str = Field(..., min_length=1, max_length=200)
    student_explanation: str = Field(..., max_length=feynman_service.MAX_EXPLANATION_CHARS)
    grounded_chunks: List[GroundedChunk] = Field(..., min_length=1, max_length=12)
    open_misconceptions: List[OpenMisconception] = Field(default_factory=list, max_length=10)

    @field_validator("grounded_chunks")
    @classmethod
    def unique_ids(cls, chunks: List[GroundedChunk]) -> List[GroundedChunk]:
        if len({c.chunk_id for c in chunks}) != len(chunks):
            raise ValueError("chunk_id must be unique")
        return chunks


class Evidence(BaseModel):
    """An exact quote from a grounded chunk."""
    chunk_id: str
    resource_id: Optional[str] = None
    resource_title: Optional[str] = None
    page_number: Optional[int] = None
    sentence_index: int
    quote: str


class SentenceEvaluation(BaseModel):
    original_sentence: str
    classification: Literal["ENTAILED", "CONTRADICTED", "UNSUPPORTED"]
    confidence: Optional[float] = Field(None, ge=0.0, le=1.0)
    explanation: str
    supporting_evidence: Optional[List[Evidence]] = None
    counter_evidence: Optional[List[Evidence]] = None
    misconception: Optional[str] = None
    suggested_correction: Optional[str] = None
    repeats_misconception_id: Optional[str] = None


class FeynmanResponse(BaseModel):
    concept_name: str
    coverage_score: int = Field(..., ge=0, le=100)
    sentence_evaluations: List[SentenceEvaluation]
    misconception_summary: Optional[str] = None
    covered_key_points: List[Evidence]
    missing_key_points: List[Evidence]
    overall_feedback: str
    corrected_misconception_ids: List[str] = []


@router.post("/feynman-evaluate", response_model=FeynmanResponse)
def evaluate_explanation(request: FeynmanRequest):
    """Compare each sentence of a student's explanation with the passages of their own material."""
    try:
        return feynman_service.evaluate(
            request.concept_name.strip(),
            request.student_explanation,
            [c.model_dump() for c in request.grounded_chunks],
            [m.model_dump() for m in request.open_misconceptions]
        )
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    except Exception as exc:
        # The message could quote the student, so log only what kind of failure it was
        logger.error("Feynman evaluation failed: %s", type(exc).__name__)
        raise HTTPException(status_code=500, detail="Failed to evaluate the explanation")
