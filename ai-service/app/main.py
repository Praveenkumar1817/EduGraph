from fastapi import FastAPI
from app.routes.embedding_routes import router as embedding_router
from app.config import settings
from app.services.embedding_service import embedding_service

app = FastAPI(title="EduGraph AI Embedding Service")

app.include_router(embedding_router, prefix="/api/embeddings")

@app.get("/health")
def health_check():
    if embedding_service.model:
        return {
            "status": "UP",
            "model": settings.embedding_model,
            "dimension": settings.embedding_dimension
        }
    return {"status": "DOWN"}
