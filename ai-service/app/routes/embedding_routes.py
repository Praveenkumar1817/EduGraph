from fastapi import APIRouter, HTTPException
from pydantic import BaseModel
from app.services.embedding_service import embedding_service
from app.config import settings
import logging

router = APIRouter()
logger = logging.getLogger(__name__)

class SingleEmbeddingRequest(BaseModel):
    text: str

class SingleEmbeddingResponse(BaseModel):
    embedding: list[float]
    dimension: int
    model: str

class BatchEmbeddingRequest(BaseModel):
    texts: list[str]

class BatchEmbeddingResponse(BaseModel):
    embeddings: list[list[float]]
    dimension: int
    model: str

@router.post("/generate", response_model=SingleEmbeddingResponse)
def generate(request: SingleEmbeddingRequest):
    if not request.text.strip():
        raise HTTPException(status_code=400, detail="Text cannot be empty.")
    try:
        emb = embedding_service.generate_embedding(request.text)
        return SingleEmbeddingResponse(
            embedding=emb,
            dimension=settings.embedding_dimension,
            model=settings.embedding_model
        )
    except Exception as e:
        logger.error(f"Error generating embedding: {e}")
        raise HTTPException(status_code=500, detail="Internal Server Error")

@router.post("/generate-batch", response_model=BatchEmbeddingResponse)
def generate_batch(request: BatchEmbeddingRequest):
    if not request.texts or not all(t.strip() for t in request.texts):
        raise HTTPException(status_code=400, detail="Texts list cannot be empty or contain empty strings.")
    try:
        embs = embedding_service.generate_batch_embeddings(request.texts)
        return BatchEmbeddingResponse(
            embeddings=embs,
            dimension=settings.embedding_dimension,
            model=settings.embedding_model
        )
    except Exception as e:
        logger.error(f"Error generating batch embeddings: {e}")
        raise HTTPException(status_code=500, detail="Internal Server Error")

class ConceptData(BaseModel):
    name: str
    embedding: list[float]

class AnalysisResponse(BaseModel):
    chunk_embedding: list[float]
    extracted_concepts: list[ConceptData]

@router.post("/analyze", response_model=AnalysisResponse)
def analyze(request: SingleEmbeddingRequest):
    if not request.text.strip():
        raise HTTPException(status_code=400, detail="Text cannot be empty.")
    try:
        # Generate embedding for the chunk itself
        chunk_emb = embedding_service.generate_embedding(request.text)
        
        # Extract keywords using KeyBERT
        keywords = embedding_service.extract_keywords(request.text, top_n=3)
        
        concepts = []
        for kw in keywords:
            kw_emb = embedding_service.generate_embedding(kw)
            concepts.append(ConceptData(name=kw, embedding=kw_emb))
            
        return AnalysisResponse(
            chunk_embedding=chunk_emb,
            extracted_concepts=concepts
        )
    except Exception as e:
        logger.error(f"Error in analysis: {e}")
        raise HTTPException(status_code=500, detail=str(e))

