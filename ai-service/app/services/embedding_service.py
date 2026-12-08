from sentence_transformers import SentenceTransformer
from keybert import KeyBERT
from app.config import settings
import logging

logger = logging.getLogger(__name__)

class EmbeddingService:
    def __init__(self):
        self.model_name = settings.embedding_model
        self.dimension = settings.embedding_dimension
        logger.info(f"Loading embedding model: {self.model_name}...")
        try:
            self.model = SentenceTransformer(self.model_name)
            self.kw_model = KeyBERT(model=self.model)
            logger.info("Model & KeyBERT loaded successfully.")
        except Exception as e:
            logger.error(f"Failed to load model: {e}")
            raise RuntimeError(f"Could not load embedding model: {e}")

    def generate_embedding(self, text: str) -> list[float]:
        if not text or not text.strip():
            raise ValueError("Text cannot be empty.")
        embedding = self.model.encode(text)
        return embedding.tolist()

    def generate_batch_embeddings(self, texts: list[str]) -> list[list[float]]:
        if not texts or not all(isinstance(t, str) and t.strip() for t in texts):
            raise ValueError("Texts list cannot be empty and must not contain empty strings.")
        embeddings = self.model.encode(texts)
        return embeddings.tolist()
        
    def extract_keywords(self, text: str, top_n: int = 2) -> list[str]:
        if not text or not text.strip():
            return []
        
        # Strictly use (1,1) so we only get single noun-like words (e.g. "Rootkit", "Snort")
        # Use MMR to ensure the two single words are distinctly different concepts.
        keywords = self.kw_model.extract_keywords(
            text, 
            keyphrase_ngram_range=(1, 1), 
            stop_words='english', 
            use_mmr=True, 
            diversity=0.7, 
            top_n=top_n
        )
        return [kw[0].title() for kw in keywords]

embedding_service = EmbeddingService()
