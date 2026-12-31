import logging

from fastapi import FastAPI
from fastapi.responses import JSONResponse

from app.config import (
    EMBEDDING_MODEL,
    EMBEDDING_DIMENSION
)

from app.routes.embedding_routes import router
from app.routes.interview_routes import router as interview_router
from app.routes.nlp_routes import router as nlp_router
from app.routes.placement_routes import router as placement_router
from app.routes.recommendation_routes import router as recommendation_router
from app.services.embedding_service import embedding_service
from app.services.ollama_client import ollama_client


logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s - %(levelname)s - %(name)s - %(message)s"
)

logger = logging.getLogger(__name__)

# Learn whether Ollama is there now, so that the first request does not wait for the check.
ollama_client.is_available()


app = FastAPI(
    title="EduGraph AI Embedding Service",
    description=(
        "Local AI service for generating text embeddings "
        "and extracting concepts using Sentence Transformers and KeyBERT."
    ),
    version="1.0.0"
)


app.include_router(router)
app.include_router(recommendation_router)
app.include_router(nlp_router)
app.include_router(interview_router)
app.include_router(placement_router)


@app.get("/health")
def health():

    if not embedding_service.is_loaded():
        return JSONResponse(
            status_code=503,
            content={
                "status": "DOWN",
                "model": EMBEDDING_MODEL,
                "dimension": EMBEDDING_DIMENSION
            }
        )

    return {
        "status": "UP",
        "model": EMBEDDING_MODEL,
        "dimension": EMBEDDING_DIMENSION
    }


@app.exception_handler(Exception)
async def global_exception_handler(request, exc):

    logger.exception(
        "Unexpected server error: %s",
        exc
    )

    return JSONResponse(
        status_code=500,
        content={
            "detail": "Internal server error"
        }
    )
