import logging
from typing import List

from keybert import KeyBERT
from sentence_transformers import SentenceTransformer

from app.config import EMBEDDING_MODEL, EMBEDDING_DIMENSION

logger = logging.getLogger(__name__)


class EmbeddingService:
    """
    Service responsible for loading the Sentence Transformer model
    once, generating embeddings, and extracting concepts via KeyBERT.
    """

    def __init__(self):
        self.model = None
        self.kw_model = None
        self.load_model()

    def load_model(self):
        """Load the embedding model and KeyBERT once when the service starts."""
        try:
            logger.info("Loading embedding model: %s", EMBEDDING_MODEL)

            self.model = SentenceTransformer(EMBEDDING_MODEL)
            self.kw_model = KeyBERT(model=self.model)

            logger.info(
                "Embedding model & KeyBERT loaded successfully. Dimension: %d",
                EMBEDDING_DIMENSION
            )

        except Exception as exc:
            logger.exception("Failed to load embedding model")
            raise RuntimeError(
                "Failed to load embedding model"
            ) from exc

    def is_loaded(self) -> bool:
        """Check whether the model is loaded."""
        return self.model is not None

    def generate_embedding(self, text: str) -> List[float]:
        """Generate an embedding for a single text."""

        if not text or not text.strip():
            raise ValueError("Text must not be empty")

        if not self.is_loaded():
            raise RuntimeError("Embedding model is not loaded")

        try:
            embedding = self.model.encode(
                text,
                convert_to_numpy=True,
                normalize_embeddings=False
            )

            embedding_list = embedding.tolist()

            if len(embedding_list) != EMBEDDING_DIMENSION:
                raise RuntimeError(
                    f"Unexpected embedding dimension: "
                    f"{len(embedding_list)}"
                )

            return embedding_list

        except ValueError:
            raise

        except Exception as exc:
            logger.exception("Error generating embedding")
            raise RuntimeError(
                "Failed to generate embedding"
            ) from exc

    def generate_embeddings(
        self,
        texts: List[str]
    ) -> List[List[float]]:
        """Generate embeddings for multiple texts using batch encoding."""

        if not texts:
            raise ValueError("Texts list must not be empty")

        for index, text in enumerate(texts):
            if not text or not text.strip():
                raise ValueError(
                    f"Text at index {index} must not be empty"
                )

        if not self.is_loaded():
            raise RuntimeError("Embedding model is not loaded")

        try:
            embeddings = self.model.encode(
                texts,
                convert_to_numpy=True,
                normalize_embeddings=False,
                batch_size=32
            )

            embedding_list = embeddings.tolist()

            if len(embedding_list) != len(texts):
                raise RuntimeError(
                    "Number of embeddings does not match "
                    "number of input texts"
                )

            for index, embedding in enumerate(embedding_list):
                if len(embedding) != EMBEDDING_DIMENSION:
                    raise RuntimeError(
                        f"Unexpected embedding dimension at index "
                        f"{index}: {len(embedding)}"
                    )

            return embedding_list

        except ValueError:
            raise

        except Exception as exc:
            logger.exception("Error generating batch embeddings")
            raise RuntimeError(
                "Failed to generate batch embeddings"
            ) from exc

    _ACRONYMS = {"sql", "api", "os", "ip", "tcp", "udp", "dns", "http", "https", "css", "html", "xml", "json", "ml", "ai", "db", "cpu", "ram", "io"}
    _GENERIC_STOPWORDS = {
        "example", "examples", "table", "tables", "query", "queries", "output",
        "input", "value", "values", "statement", "statements", "using", "based",
        "data", "result", "results", "column", "columns", "row", "rows",
        "characteristics", "processed", "process", "method", "methods", "type", "types",
        "number", "numbers", "name", "names", "list", "following", "given", "write"
    }

    def _is_valid_concept_candidate(self, kw: str) -> bool:
        """Filter out identifiers (snake_case), numbers, and generic filler words."""
        lower = kw.lower().strip()
        if not lower or "_" in lower or any(ch.isdigit() for ch in lower):
            return False
        if not lower.isalpha():
            return False
        if len(lower) < 3 and lower not in self._ACRONYMS:
            return False
        if lower in self._GENERIC_STOPWORDS:
            return False
        return True

    def extract_keywords(self, text: str, top_n: int = 2) -> List[str]:
        """Extract distinct, filtered single-word concept candidates using KeyBERT with MMR."""
        if not text or not text.strip():
            return []

        if not self.is_loaded() or self.kw_model is None:
            raise RuntimeError("Embedding model is not loaded")

        raw_keywords = self.kw_model.extract_keywords(
            text,
            keyphrase_ngram_range=(1, 1),
            stop_words="english",
            use_mmr=True,
            diversity=0.7,
            top_n=10
        )

        filtered: List[str] = []
        for kw, _score in raw_keywords:
            if self._is_valid_concept_candidate(kw):
                formatted = kw.upper() if kw.lower() in self._ACRONYMS else kw.title()
                if formatted not in filtered:
                    filtered.append(formatted)
                if len(filtered) >= top_n:
                    break
        return filtered


embedding_service = EmbeddingService()
