import logging
from typing import List, Literal, Optional

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, Field, field_validator

from app.services import interview_service

logger = logging.getLogger(__name__)

router = APIRouter(
    prefix="/api/interview",
    tags=["Interview"]
)

Difficulty = Literal["BASIC", "INTERMEDIATE", "PRACTICAL"]
QuestionType = Literal["CONCEPTUAL", "SCENARIO", "CODING"]
GenerationMode = Literal["OLLAMA", "DETERMINISTIC_FALLBACK"]


def _not_blank(value: str) -> str:
    if not value.strip():
        raise ValueError("must not be blank")
    return value


class SourceChunk(BaseModel):
    chunkId: str = Field(..., min_length=1, max_length=128)
    content: str = Field(..., min_length=1, max_length=20_000)
    resourceId: Optional[str] = None
    resourceTitle: Optional[str] = None
    pageNumber: Optional[int] = None

    _content_not_blank = field_validator("chunkId", "content")(_not_blank)

    def passage(self) -> dict:
        """In the form that feynman_service reads."""
        return {"chunk_id": self.chunkId, "content": self.content, "resource_id": self.resourceId,
                "resource_title": self.resourceTitle, "page_number": self.pageNumber}


def _unique_ids(chunks: List[SourceChunk]) -> List[SourceChunk]:
    if len({c.chunkId for c in chunks}) != len(chunks):
        raise ValueError("chunkId must be unique")
    return chunks


class Citation(BaseModel):
    """An exact quote from a source chunk."""
    chunkId: str
    resourceId: Optional[str] = None
    resourceTitle: Optional[str] = None
    pageNumber: Optional[int] = None
    sentenceIndex: int
    quote: str


class QuestionsRequest(BaseModel):
    conceptName: str = Field(..., min_length=1, max_length=200)
    domain: str = Field("General", max_length=120)
    roleTitle: str = Field(..., min_length=1, max_length=120)
    targetCompany: Optional[str] = Field(None, max_length=120)
    chunks: List[SourceChunk] = Field(..., min_length=1, max_length=12)
    difficulties: List[Difficulty] = Field(default_factory=lambda: list(interview_service.DIFFICULTIES), min_length=1)
    count: int = Field(5, ge=1, le=9)
    # Questions that were asked before and should not come again
    excludePrompts: List[str] = Field(default_factory=list, max_length=100)

    _name_not_blank = field_validator("conceptName", "roleTitle")(_not_blank)
    _chunks_unique = field_validator("chunks")(_unique_ids)


class Question(BaseModel):
    difficulty: Difficulty
    questionType: QuestionType
    prompt: str
    expectedKeyPoints: List[str]
    citations: List[Citation]
    generationMode: GenerationMode


class QuestionsResponse(BaseModel):
    conceptName: str
    generationMode: GenerationMode
    questions: List[Question]


class OpenMisconception(BaseModel):
    """A claim of an earlier answer that contradicted the material."""
    id: str = Field(..., min_length=1, max_length=64)
    claim: str = Field(..., min_length=1, max_length=interview_service.MAX_ANSWER_CHARS)
    sourceQuote: str = Field(..., min_length=1)


class AnswerRequest(BaseModel):
    conceptName: str = Field(..., min_length=1, max_length=200)
    questionPrompt: str = Field(..., min_length=1, max_length=2000)
    difficulty: Difficulty = "BASIC"
    studentAnswer: str = Field(..., max_length=interview_service.MAX_ANSWER_CHARS)
    expectedKeyPoints: List[str] = Field(..., min_length=1, max_length=8)
    chunks: List[SourceChunk] = Field(..., min_length=1, max_length=12)
    openMisconceptions: List[OpenMisconception] = Field(default_factory=list, max_length=10)

    _texts_not_blank = field_validator("conceptName", "studentAnswer")(_not_blank)
    _chunks_unique = field_validator("chunks")(_unique_ids)


class SentenceVerdict(BaseModel):
    sentence: str
    classification: Literal["SUPPORTED", "CONTRADICTED", "NOT_VERIFIABLE"]
    confidence: Optional[float] = Field(None, ge=0.0, le=1.0)
    explanation: str
    supportingEvidence: List[Citation]
    counterEvidence: List[Citation]
    misconception: Optional[str] = None
    suggestedCorrection: Optional[str] = None
    repeatsMisconceptionId: Optional[str] = None


class KeyPoint(BaseModel):
    point: str
    status: Literal["COVERED", "MISSING"]
    matchedSentence: Optional[str] = None
    source: Optional[Citation] = None


class AnswerResponse(BaseModel):
    rubricScore: int = Field(..., ge=0, le=100)
    rubricBand: Literal["STRONG", "DEVELOPING", "NEEDS_IMPROVEMENT", "MISCONCEPTION"]
    keyPointCoverage: float
    factualPrecision: float
    contradictionPenalty: float
    supportRatio: float
    supportedCount: int
    contradictedCount: int
    notVerifiableCount: int
    pointsCovered: int
    pointsTotal: int
    sentences: List[SentenceVerdict]
    keyPoints: List[KeyPoint]
    feedback: str
    coaching: Optional[str] = None


@router.post("/generate-questions", response_model=QuestionsResponse)
def generate_questions(request: QuestionsRequest):
    """Interview questions that the given passages answer, phrased by Ollama if it runs."""
    try:
        return interview_service.generate_questions(
            request.conceptName.strip(), request.domain, request.roleTitle, request.targetCompany,
            [c.passage() for c in request.chunks], request.difficulties, request.count, request.excludePrompts)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    except Exception as exc:
        logger.error("Question generation failed: %s", type(exc).__name__)
        raise HTTPException(status_code=500, detail="Failed to generate questions")


@router.post("/evaluate-answer", response_model=AnswerResponse)
def evaluate_answer(request: AnswerRequest):
    """Grade a written answer against the expected points and the passages of the student's own material."""
    try:
        return interview_service.evaluate_answer(
            request.conceptName.strip(), request.questionPrompt, request.studentAnswer, request.expectedKeyPoints,
            [c.passage() for c in request.chunks],
            [{"id": m.id, "claim": m.claim, "source_quote": m.sourceQuote} for m in request.openMisconceptions])
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    except Exception as exc:
        # The message could quote the student, so log only what kind of failure it was
        logger.error("Answer evaluation failed: %s", type(exc).__name__)
        raise HTTPException(status_code=500, detail="Failed to evaluate the answer")
