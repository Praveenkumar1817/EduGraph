import logging
from typing import List, Optional

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, Field

from app.config import EMBEDDING_DIMENSION, EMBEDDING_MODEL
from app.services.chunking import SAME_SUBJECT
from app.services import feynman_service
from app.services.embedding_service import embedding_service

logger = logging.getLogger(__name__)

router = APIRouter(
    prefix="/api/embeddings",
    tags=["Embeddings"]
)


class EmbeddingRequest(BaseModel):
    text: str = Field(..., min_length=1)


class BatchEmbeddingRequest(BaseModel):
    texts: List[str] = Field(..., min_length=1)


class EmbeddingResponse(BaseModel):
    embedding: List[float]
    dimension: int
    model: str


class BatchEmbeddingResponse(BaseModel):
    embeddings: List[List[float]]
    dimension: int
    model: str


class ConceptData(BaseModel):
    name: str
    embedding: List[float]


class AnalysisResponse(BaseModel):
    chunk_embedding: List[float]
    extracted_concepts: List[ConceptData]


class NliRequest(BaseModel):
    text_a: str = Field(..., min_length=1)
    text_b: str = Field(..., min_length=1)


class NliResponse(BaseModel):
    label: str
    confidence: float
    scores: dict


class SemanticChunkRequest(BaseModel):
    text: str = Field(..., min_length=1)
    min_words: int = 60
    max_words: int = 280
    similarity_threshold: float = SAME_SUBJECT


class SemanticChunkResponse(BaseModel):
    chunks: List[str]


class PassageInput(BaseModel):
    chunkId: str | None = None
    resourceId: str | None = None
    resourceTitle: str = "Resource"
    pageNumber: int = 1
    content: str
    score: float = 0.0


class AnswerQueryRequest(BaseModel):
    query: str = Field(..., min_length=1)
    passages: List[PassageInput] = []


class CitationOutput(BaseModel):
    index: int
    chunkId: str | None = None
    resourceId: str | None = None
    resourceTitle: str
    pageNumber: int


class AnswerQueryResponse(BaseModel):
    answer: str
    keyPoints: List[str] = []
    grounded: bool
    nliVerified: bool = False
    nliScore: float = 0.0
    confidence: float
    mode: str
    citations: List[CitationOutput]


@router.post(
    "/generate",
    response_model=EmbeddingResponse
)
def generate_embedding(request: EmbeddingRequest):

    if not request.text.strip():
        raise HTTPException(
            status_code=400,
            detail="Text must not be empty"
        )

    try:
        embedding = embedding_service.generate_embedding(
            request.text
        )

        return EmbeddingResponse(
            embedding=embedding,
            dimension=EMBEDDING_DIMENSION,
            model=EMBEDDING_MODEL
        )

    except ValueError as exc:
        raise HTTPException(
            status_code=400,
            detail=str(exc)
        )

    except RuntimeError as exc:
        logger.error("Embedding generation failed: %s", exc)

        raise HTTPException(
            status_code=500,
            detail="Failed to generate embedding"
        )


@router.post(
    "/generate-batch",
    response_model=BatchEmbeddingResponse
)
def generate_batch_embeddings(
    request: BatchEmbeddingRequest
):

    if not request.texts:
        raise HTTPException(
            status_code=400,
            detail="Texts list must not be empty"
        )

    for index, text in enumerate(request.texts):
        if not text or not text.strip():
            raise HTTPException(
                status_code=400,
                detail=f"Text at index {index} must not be empty"
            )

    try:
        embeddings = embedding_service.generate_embeddings(
            request.texts
        )

        return BatchEmbeddingResponse(
            embeddings=embeddings,
            dimension=EMBEDDING_DIMENSION,
            model=EMBEDDING_MODEL
        )

    except ValueError as exc:
        raise HTTPException(
            status_code=400,
            detail=str(exc)
        )

    except RuntimeError as exc:
        logger.error(
            "Batch embedding generation failed: %s",
            exc
        )

        raise HTTPException(
            status_code=500,
            detail="Failed to generate batch embeddings"
        )


@router.post(
    "/analyze",
    response_model=AnalysisResponse
)
def analyze(request: EmbeddingRequest):

    if not request.text.strip():
        raise HTTPException(
            status_code=400,
            detail="Text must not be empty"
        )

    try:
        chunk_emb = embedding_service.generate_embedding(request.text)
        keywords = embedding_service.extract_keywords(request.text, top_n=2)

        concepts = [
            ConceptData(
                name=kw,
                embedding=embedding_service.generate_embedding(kw)
            )
            for kw in keywords
        ]

        return AnalysisResponse(
            chunk_embedding=chunk_emb,
            extracted_concepts=concepts
        )

    except ValueError as exc:
        raise HTTPException(
            status_code=400,
            detail=str(exc)
        )

    except RuntimeError as exc:
        logger.error("Text analysis failed: %s", exc)
        raise HTTPException(
            status_code=500,
            detail="Failed to analyze text"
        )


@router.post(
    "/nli",
    response_model=NliResponse
)
def classify_nli(request: NliRequest):
    try:
        return embedding_service.classify_nli(request.text_a, request.text_b)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    except Exception as exc:
        logger.error("NLI classification failed: %s", exc)
        raise HTTPException(status_code=500, detail="Failed to classify NLI")


class ContradictionRequest(BaseModel):
    text_a: str = Field(..., max_length=20000)
    text_b: str = Field(..., max_length=20000)


class ContradictionResponse(BaseModel):
    label: str
    confidence: float = 0.0
    sentence_a: Optional[str] = None
    sentence_b: Optional[str] = None


@router.post("/contradiction", response_model=ContradictionResponse)
def find_contradiction(request: ContradictionRequest):
    """Whether two passages hold sentences that cannot both be true, and which ones."""
    try:
        found = feynman_service.find_contradiction(request.text_a, request.text_b)
    except Exception as exc:
        logger.error("Comparing two passages failed: %s", type(exc).__name__)
        raise HTTPException(status_code=500, detail="Failed to compare the passages")
    return {"label": "CONTRADICTION", **found} if found else {"label": "NEUTRAL"}


@router.post(
    "/chunk",
    response_model=SemanticChunkResponse
)
def semantic_chunk(request: SemanticChunkRequest):
    if not request.text.strip():
        raise HTTPException(status_code=400, detail="Text must not be empty")
    try:
        chunks = embedding_service.semantic_chunk(
            request.text,
            min_words=request.min_words,
            max_words=request.max_words,
            similarity_threshold=request.similarity_threshold
        )
        return SemanticChunkResponse(chunks=chunks)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    except Exception as exc:
        logger.error("Semantic chunking failed: %s", exc)
        raise HTTPException(status_code=500, detail="Failed to chunk text")


@router.post(
    "/answer",
    response_model=AnswerQueryResponse
)
def answer_query(request: AnswerQueryRequest):
    try:
        return embedding_service.answer_query(
            request.query,
            [p.model_dump() for p in request.passages]
        )
    except Exception as exc:
        logger.error("Grounded answer synthesis failed: %s", exc)
        raise HTTPException(status_code=500, detail="Failed to synthesize grounded answer")
