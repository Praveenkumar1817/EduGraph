import os
from dotenv import load_dotenv

load_dotenv()

EMBEDDING_MODEL = os.getenv(
    "EMBEDDING_MODEL",
    "BAAI/bge-small-en-v1.5"
)

EMBEDDING_DIMENSION = int(
    os.getenv("EMBEDDING_DIMENSION", "384")
)

# Set to false to never contact Ollama and always use the local fallbacks.
OLLAMA_ENABLED = os.getenv("OLLAMA_ENABLED", "true").strip().lower() in ("1", "true", "yes", "on")
OLLAMA_URL = os.getenv("OLLAMA_URL", "http://localhost:11434/api/generate")
OLLAMA_MODEL = os.getenv("OLLAMA_MODEL", "qwen2.5:3b")

HOST = os.getenv("HOST", "0.0.0.0")
PORT = int(os.getenv("PORT", "8000"))

# Feynman teach-back: how much evidence a verdict needs. Raising a value gives more UNSUPPORTED sentences.
FEYNMAN_ENTAILMENT_MIN = float(os.getenv("FEYNMAN_ENTAILMENT_MIN", "0.80"))
FEYNMAN_CONTRADICTION_MIN = float(os.getenv("FEYNMAN_CONTRADICTION_MIN", "0.90"))
# Cosine similarity below which a source sentence is not considered evidence at all, or not for a contradiction.
FEYNMAN_RELEVANCE_MIN = float(os.getenv("FEYNMAN_RELEVANCE_MIN", "0.65"))
FEYNMAN_CONTRADICTION_RELEVANCE_MIN = float(os.getenv("FEYNMAN_CONTRADICTION_RELEVANCE_MIN", "0.70"))
# How close a correct sentence has to be to a key point to cover it.
FEYNMAN_COVERAGE_SIMILARITY_MIN = float(os.getenv("FEYNMAN_COVERAGE_SIMILARITY_MIN", "0.75"))
# How much further from the concept than the closest one a source sentence may be and still be a key point.
FEYNMAN_KEY_POINT_MARGIN = float(os.getenv("FEYNMAN_KEY_POINT_MARGIN", "0.05"))
