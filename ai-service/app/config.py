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
# A contradiction does not count if a source sentence that agrees with the claim is closer to it by more than this.
FEYNMAN_CONTRADICTION_MARGIN = float(os.getenv("FEYNMAN_CONTRADICTION_MARGIN", "0.04"))
# How close a correct sentence has to be to a key point to cover it.
FEYNMAN_COVERAGE_SIMILARITY_MIN = float(os.getenv("FEYNMAN_COVERAGE_SIMILARITY_MIN", "0.75"))
# How much further from the concept than the closest one a source sentence may be and still be a key point.
FEYNMAN_KEY_POINT_MARGIN = float(os.getenv("FEYNMAN_KEY_POINT_MARGIN", "0.05"))
# When two sources contradict each other: how sure the NLI model has to be in both directions, and how close the sentences
SOURCE_CONTRADICTION_MIN = float(os.getenv("SOURCE_CONTRADICTION_MIN", "0.97"))
SOURCE_CONTRADICTION_SIMILARITY_MIN = float(os.getenv("SOURCE_CONTRADICTION_SIMILARITY_MIN", "0.76"))

# Interview prep. How similar an answer has to be to an expected point to cover it when neither implies the other.
INTERVIEW_POINT_SIMILARITY_MIN = float(os.getenv("INTERVIEW_POINT_SIMILARITY_MIN", "0.88"))
# How long a running Ollama may take. An absent one never makes a request wait.
INTERVIEW_QUESTIONS_TIMEOUT = float(os.getenv("INTERVIEW_QUESTIONS_TIMEOUT", "20"))
INTERVIEW_COACHING_TIMEOUT = float(os.getenv("INTERVIEW_COACHING_TIMEOUT", "8"))

# Code written by students runs only in a container of this image (see sandbox/Dockerfile). Nothing is ever pulled or
# built on request; without Docker or the image, answers say that the code was not executed.
CODE_SANDBOX_ENABLED = os.getenv("CODE_SANDBOX_ENABLED", "true").strip().lower() in ("1", "true", "yes", "on")
CODE_SANDBOX_IMAGE = os.getenv("CODE_SANDBOX_IMAGE", "edugraph-sandbox:1")
CODE_SANDBOX_MEMORY_MB = int(os.getenv("CODE_SANDBOX_MEMORY_MB", "320"))
CODE_SANDBOX_PARALLEL = int(os.getenv("CODE_SANDBOX_PARALLEL", "2"))

# Placement: how close a sentence has to be to a job requirement's competency to count as a (weak) hint at it.
JD_SEMANTIC_MIN = float(os.getenv("JD_SEMANTIC_MIN", "0.70"))
# How close a competency and a concept of the graph have to be when their names do not match.
CONCEPT_MAPPING_MIN = float(os.getenv("CONCEPT_MAPPING_MIN", "0.80"))
# How close a sentence of an answer has to be to an example of a criterion to address it, or to touch on it.
RUBRIC_MET_MIN = float(os.getenv("RUBRIC_MET_MIN", "0.76"))
RUBRIC_PARTIAL_MIN = float(os.getenv("RUBRIC_PARTIAL_MIN", "0.70"))
# From RUBRIC_PARTIAL_MIN on, a sentence also meets a criterion if one of the two implies the other this clearly.
RUBRIC_IMPLIED_MIN = float(os.getenv("RUBRIC_IMPLIED_MIN", "0.90"))
PLACEMENT_LLM_TIMEOUT = float(os.getenv("PLACEMENT_LLM_TIMEOUT", "20"))

# Roles are researched in open sources: current job postings (himalayas.app) and Wikipedia. Both work without a key.
OPEN_SOURCES_ENABLED = os.getenv("OPEN_SOURCES_ENABLED", "true").strip().lower() in ("1", "true", "yes", "on")
OPEN_SOURCES_TIMEOUT = float(os.getenv("OPEN_SOURCES_TIMEOUT", "12"))
OPEN_SOURCES_TTL = float(os.getenv("OPEN_SOURCES_TTL", "86400"))
HIMALAYAS_API_KEY = os.getenv("HIMALAYAS_API_KEY", "").strip()
# From this margin on, a term is closer to what a job is about than to benefits, degrees, companies and places.
ROLE_SKILL_MARGIN_MIN = float(os.getenv("ROLE_SKILL_MARGIN_MIN", "0.04"))
STUDY_PAGE_MAX_WORDS = int(os.getenv("STUDY_PAGE_MAX_WORDS", "2500"))
