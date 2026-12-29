import json
import logging
import math
import re
import threading
from typing import Dict, List, Optional, Tuple

from keybert import KeyBERT
from sentence_transformers import SentenceTransformer, CrossEncoder

from app.config import EMBEDDING_MODEL, EMBEDDING_DIMENSION
from app.services.citations import remove_invalid_citations, split_claims, split_sentences
from app.services.ollama_client import ollama_client

logger = logging.getLogger(__name__)


class EmbeddingService:
    """
    Service responsible for loading the Sentence Transformer model
    once, generating embeddings, and extracting concepts via KeyBERT.
    """

    def __init__(self):
        self.model = None
        self.kw_model = None
        self.nli_model = None
        self._nli_lock = threading.Lock()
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

    def _extract_with_ollama(self, text: str, top_n: int) -> List[str]:
        """Try local Ollama if running; return empty list if unavailable."""
        try:
            prompt = (
                f"Extract up to {top_n} canonical Computer Science or technical concepts taught in this text. "
                "Return ONLY a JSON array of short concept names (e.g. [\"SQL\", \"JOIN\"]). "
                "Ignore table/column names, sample person/city names, and numbers.\n\n"
                f"Text:\n{text[:1500]}"
            )
            raw = ollama_client.generate(prompt, timeout=4)
            match = re.search(r"\[.*?\]", raw, re.DOTALL)
            if match:
                items = json.loads(match.group(0))
                return [str(x).strip().title() for x in items if str(x).strip()][:top_n]
        except Exception:
            pass
        return []

    def extract_keywords(self, text: str, top_n: int = 2) -> List[str]:
        """Extract distinct concepts via local Ollama if available, falling back to filtered KeyBERT."""
        if not text or not text.strip():
            return []

        ollama_concepts = self._extract_with_ollama(text, top_n)
        if ollama_concepts:
            return ollama_concepts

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

    def _ensure_nli_model(self):
        # Requests run in threads. Two of them loading a model at once leave one without weights, for good.
        with self._nli_lock:
            if self.nli_model is None:
                logger.info("Lazy-loading local NLI model: cross-encoder/nli-deberta-v3-xsmall")
                self.nli_model = CrossEncoder("cross-encoder/nli-deberta-v3-xsmall")

    def _batch_nli(self, pairs: List[tuple], max_chars: Optional[int] = 512) -> List[dict]:
        """Run NLI classification on a batch of (premise, hypothesis) pairs, each cut to max_chars."""
        if not pairs:
            return []
        self._ensure_nli_model()
        trimmed = [(a[:max_chars], b[:max_chars]) for a, b in pairs]
        raw_batch = self.nli_model.predict(trimmed)
        labels = ["CONTRADICTION", "ENTAILMENT", "NEUTRAL"]
        results = []
        for raw_scores in raw_batch:
            exps = [math.exp(float(s)) for s in raw_scores]
            total = sum(exps) or 1.0
            probs = [e / total for e in exps]
            best_idx = max(range(len(probs)), key=lambda i: probs[i])
            results.append({
                "label": labels[best_idx],
                "confidence": round(probs[best_idx], 4),
                "scores": {
                    "CONTRADICTION": round(probs[0], 4),
                    "ENTAILMENT": round(probs[1], 4),
                    "NEUTRAL": round(probs[2], 4),
                }
            })
        return results

    def classify_nli(self, text_a: str, text_b: str) -> dict:
        """Classify pair of claims as CONTRADICTION, ENTAILMENT, or NEUTRAL using local CrossEncoder."""
        if not text_a or not text_a.strip() or not text_b or not text_b.strip():
            raise ValueError("Both text_a and text_b must be non-empty")
        return self._batch_nli([(text_a, text_b)])[0]

    def _split_into_structural_units(self, text: str, max_words: int) -> List[str]:
        """Split text by paragraphs first, then sentence boundaries for oversized blocks."""
        paragraphs = [p.strip() for p in re.split(r"\n\s*\n+", text.strip()) if p.strip()]
        units: List[str] = []
        for para in paragraphs:
            words = para.split()
            if len(words) <= max_words:
                units.append(para)
                continue
            sentences = [s.strip() for s in re.split(r"(?<=[.!?])\s+", para) if s.strip()]
            buf: List[str] = []
            buf_words = 0
            for sent in sentences:
                sw = len(sent.split())
                if sw > max_words:
                    if buf:
                        units.append(" ".join(buf))
                        buf, buf_words = [], 0
                    raw = sent.split()
                    for i in range(0, len(raw), max_words):
                        units.append(" ".join(raw[i:i + max_words]))
                elif buf_words + sw > max_words and buf:
                    units.append(" ".join(buf))
                    buf, buf_words = [sent], sw
                else:
                    buf.append(sent)
                    buf_words += sw
            if buf:
                units.append(" ".join(buf))
        return units

    @staticmethod
    def _cosine(a: List[float], b: List[float]) -> float:
        dot = sum(x * y for x, y in zip(a, b))
        na = math.sqrt(sum(x * x for x in a))
        nb = math.sqrt(sum(y * y for y in b))
        if na == 0.0 or nb == 0.0:
            return 0.0
        return dot / (na * nb)

    def semantic_chunk(
        self,
        text: str,
        min_words: int = 60,
        max_words: int = 280,
        similarity_threshold: float = 0.45
    ) -> List[str]:
        """Hybrid structure + semantic chunking that breaks on topic shifts."""
        if not text or not text.strip():
            return []

        units = self._split_into_structural_units(text, max_words)
        if len(units) <= 1:
            return units

        embeddings = self.generate_embeddings(units)
        chunks: List[str] = []
        cur_units: List[str] = [units[0]]
        cur_words = len(units[0].split())
        prev_emb = embeddings[0]

        for unit, emb in zip(units[1:], embeddings[1:]):
            uw = len(unit.split())
            sim = self._cosine(prev_emb, emb)
            if (cur_words + uw <= max_words) and (cur_words < min_words or sim >= similarity_threshold):
                cur_units.append(unit)
                cur_words += uw
            else:
                chunks.append("\n\n".join(cur_units))
                cur_units = [unit]
                cur_words = uw
            prev_emb = emb

        if cur_units:
            chunks.append("\n\n".join(cur_units))
        return chunks

    _QUERY_STOPWORDS = {
        "what", "is", "are", "was", "were", "the", "a", "an", "in", "on", "of", "to",
        "for", "and", "or", "how", "why", "when", "where", "which", "who", "whom",
        "does", "do", "did", "can", "could", "would", "should", "explain", "define",
        "describe", "between", "difference", "about", "with", "from", "by", "this", "that"
    }

    def _query_tokens(self, text: str) -> List[str]:
        tokens = re.findall(r"[a-z0-9]+", text.lower())
        return [t for t in tokens if t not in self._QUERY_STOPWORDS and (len(t) > 1 or t.isdigit())]

    # How much of each passage Ollama is shown, and so how much its answer is verified against.
    _SOURCE_CHARS = 900

    def _verify_answer(self, answer: str, sources: Dict[int, str]) -> Tuple[bool, float]:
        """Check every sentence against the sources it cites, or against all of them if it cites none.

        A sentence is judged by the source text that supports it best. The answer passes only if all
        its sentences do, and its score is that of the weakest one.
        """
        claims = split_claims(answer, sources)
        if not claims or not sources:
            return False, 0.0

        best = [{"ENTAILMENT": 0.0, "CONTRADICTION": 0.0}] * len(claims)

        def passes(scores: dict) -> bool:
            return scores["CONTRADICTION"] < 0.35 and scores["ENTAILMENT"] >= 0.30

        # The model often misses a fact, even a verbatim one, among the other sentences of a passage.
        # So try the sentences of a source first, and the whole of it, which is slower, for claims
        # that no single sentence supports.
        for premises_of in (split_sentences, lambda source: [source]):
            premises = {i: premises_of(source) for i, source in sources.items()}
            pairs = [
                (n, premise, claim)
                for n, (claim, cited) in enumerate(claims) if not passes(best[n])
                for i in (cited or sources)
                for premise in premises[i]
            ]
            results = self._batch_nli([(premise, claim) for _, premise, claim in pairs], max_chars=None)
            for (n, _, _), result in zip(pairs, results):
                best[n] = max(best[n], result["scores"], key=lambda s: s["ENTAILMENT"])

        return all(map(passes, best)), round(min(s["ENTAILMENT"] for s in best), 3)

    def _synthesize_with_ollama(self, query: str, numbered_passages: List[dict]) -> str:
        """Ask local Ollama for a strictly grounded cited answer; return empty string if unavailable."""
        try:
            context_blocks = "\n\n".join(
                f"[{p['index']}] ({p['resourceTitle']}, Page {p['pageNumber']}):\n{p['content'][:self._SOURCE_CHARS]}"
                for p in numbered_passages
            )
            prompt = (
                "You are a strict academic study assistant. Answer the question using ONLY the numbered "
                "source passages below. Do NOT use outside knowledge. Cite supporting passages inline like [1] or [2]. "
                "If the passages do not contain enough information to answer, reply exactly: "
                "\"Not covered in your uploaded materials.\"\n\n"
                f"Question: {query}\n\n"
                f"Sources:\n{context_blocks}\n\n"
                "Grounded Answer (2-5 concise sentences):"
            )
            return ollama_client.generate(prompt, timeout=8)
        except Exception:
            pass
        return ""

    def answer_query(self, query: str, passages: List[dict]) -> dict:
        """Synthesize a strictly grounded, cited answer from retrieved passages or abstain if unsupported."""
        if not query or not query.strip() or not passages:
            return {
                "answer": "No relevant information was found in your uploaded materials.",
                "grounded": False,
                "confidence": 0.0,
                "mode": "none",
                "citations": []
            }

        q_tokens = set(self._query_tokens(query))
        q_emb = self.generate_embedding(query)

        # Extract candidate sentences with their source passage index
        candidates = []
        for idx, p in enumerate(passages[:6], start=1):
            content = (p.get("content") or "").strip()
            if not content:
                continue
            sents = [s.strip() for s in re.split(r"(?<=[.!?])\s+|\n+", content) if len(s.strip().split()) >= 5]
            if not sents:
                sents = [content[:350]]
            for s in sents[:12]:
                candidates.append({
                    "index": idx,
                    "chunkId": p.get("chunkId"),
                    "resourceId": p.get("resourceId"),
                    "resourceTitle": p.get("resourceTitle", "Resource"),
                    "pageNumber": p.get("pageNumber", 1),
                    "sentence": s[:420],
                    "passageScore": float(p.get("score") or 0.0),
                })

        if not candidates:
            return {
                "answer": "No relevant information was found in your uploaded materials.",
                "grounded": False,
                "confidence": 0.0,
                "mode": "none",
                "citations": []
            }

        sent_embs = self.generate_embeddings([c["sentence"] for c in candidates])
        for c, emb in zip(candidates, sent_embs):
            sem = self._cosine(q_emb, emb)
            s_tokens = set(self._query_tokens(c["sentence"]))
            lex = (len(q_tokens & s_tokens) / len(q_tokens)) if q_tokens else 0.0
            c["semScore"] = sem
            c["lexScore"] = lex
            c["combinedScore"] = 0.65 * sem + 0.25 * lex + 0.10 * min(1.0, c["passageScore"])

        candidates.sort(key=lambda x: x["combinedScore"], reverse=True)
        best = candidates[0]

        # Strict grounding gate: abstain rather than hallucinate or return unrelated text
        if best["semScore"] < 0.36 and best["lexScore"] < 0.25:
            return {
                "answer": "Your uploaded materials do not contain a clear, grounded answer to this question.",
                "grounded": False,
                "confidence": round(max(0.0, best["combinedScore"]), 3),
                "mode": "abstained",
                "citations": []
            }

        # Select top 3 non-redundant sentences for extractive grounding & citation tracking
        selected = []
        seen_norm = set()
        for c in candidates:
            if c["combinedScore"] < max(0.32, best["combinedScore"] * 0.72):
                continue
            norm = re.sub(r"\W+", "", c["sentence"].lower())[:80]
            if norm in seen_norm:
                continue
            seen_norm.add(norm)
            selected.append(c)
            if len(selected) >= 3:
                break

        used_indices = []
        citations = []
        for s in selected:
            if s["index"] not in used_indices:
                used_indices.append(s["index"])
                citations.append({
                    "index": s["index"],
                    "chunkId": s["chunkId"],
                    "resourceId": s["resourceId"],
                    "resourceTitle": s["resourceTitle"],
                    "pageNumber": s["pageNumber"],
                })

        numbered_for_llm = [
            {
                "index": i,
                "resourceTitle": p.get("resourceTitle", "Resource"),
                "pageNumber": p.get("pageNumber", 1),
                "content": p.get("content", "")
            }
            for i, p in enumerate(passages[:5], start=1)
        ]
        llm_answer = self._synthesize_with_ollama(query, numbered_for_llm)

        # Extractive grounded answer (100% verbatim from sources, zero hallucination)
        key_points = [f"{s['sentence']} [{s['index']}]" for s in selected]
        direct_answer = key_points[0] if key_points else ""

        nli_verified = False
        nli_score = 0.0
        final_mode = "extractive-grounded"

        if llm_answer:
            if "not covered in your uploaded materials" in llm_answer.lower():
                return {
                    "answer": "Your uploaded materials do not contain a clear, grounded answer to this question.",
                    "keyPoints": [],
                    "grounded": False,
                    "nliVerified": False,
                    "nliScore": 0.0,
                    "confidence": round(best["combinedScore"], 3),
                    "mode": "ollama-abstained",
                    "citations": []
                }
            # Verify the Ollama answer against the passages it was given, to prevent hallucinations
            sources = {
                p["index"]: p["content"][:self._SOURCE_CHARS]
                for p in numbered_for_llm if (p["content"] or "").strip()
            }
            llm_answer, invalid = remove_invalid_citations(llm_answer, sources)
            if invalid:
                logger.warning("Removed citations of sources that do not exist: %s", invalid)
            try:
                verified, score = self._verify_answer(llm_answer, sources)
                if verified:
                    direct_answer = llm_answer
                    nli_verified = True
                    nli_score = score
                    final_mode = "ollama-nli-verified"
            except Exception:
                direct_answer = llm_answer
                final_mode = "ollama-rag"
        else:
            # Verify top extractive sentence against its source passage via NLI
            try:
                top_src = next((p.get("content", "") for p in passages if p.get("chunkId") == selected[0]["chunkId"]), "")
                if top_src:
                    nli_res = self._batch_nli([(top_src, selected[0]["sentence"])])[0]
                    nli_score = round(nli_res["scores"]["ENTAILMENT"], 3)
                    nli_verified = nli_res["scores"]["CONTRADICTION"] < 0.30
            except Exception:
                pass

        if final_mode != "extractive-grounded":
            # Every source the answer cites must be listed, not only those of the key points
            for i in sorted({i for _, cited in split_claims(direct_answer, sources) for i in cited}):
                if i not in used_indices:
                    p = passages[i - 1]
                    citations.append({
                        "index": i,
                        "chunkId": p.get("chunkId"),
                        "resourceId": p.get("resourceId"),
                        "resourceTitle": p.get("resourceTitle", "Resource"),
                        "pageNumber": p.get("pageNumber", 1),
                    })

        return {
            "answer": direct_answer,
            "keyPoints": key_points,
            "grounded": True,
            "nliVerified": nli_verified,
            "nliScore": nli_score,
            "confidence": round(min(0.99, best["combinedScore"] * 1.15), 3),
            "mode": final_mode,
            "citations": citations
        }


embedding_service = EmbeddingService()
