"""Connects competencies with the concepts that a knowledge graph already has. It never proposes new concepts."""
import re
from typing import Dict, List, Optional, Sequence

from app import config
from app.knowledge.competencies import BY_ID, Competency
from app.services.embedding_service import embedding_service

NAME, SEMANTIC = "NAME", "SEMANTIC"
_MAX_SEMANTIC = 4
_ACRONYMS = {"os": "operating systems", "dbms": "databases", "oop": "object oriented programming", "dsa": "data structures and algorithms",
             "cn": "computer networks", "ml": "machine learning", "bst": "binary search tree"}


def _key(name: str) -> str:
    text = " ".join(re.findall(r"[a-z0-9+#]+", name.lower()))
    return " ".join(w[:-1] if len(w) > 3 and w.endswith("s") and not w.endswith("ss") else w for w in _ACRONYMS.get(text, text).split())


_vectors: Dict[str, List[float]] = {}  # names of concepts hardly change between requests
_MAX_CACHED = 5000


def _embed(texts: Sequence[str]) -> List[List[float]]:
    new = [t for t in dict.fromkeys(texts) if t not in _vectors]
    found = {t: _vectors[t] for t in texts if t in _vectors}
    found.update(zip(new, embedding_service.generate_embeddings(new) if new else ()))
    if len(_vectors) + len(new) > _MAX_CACHED:
        _vectors.clear()
    _vectors.update(found)
    return [found[t] for t in texts]


def map_competencies(ids: Sequence[str], concepts: Sequence[dict], extra: Optional[Dict[str, Competency]] = None) -> Dict[str, dict]:
    """For each competency its concepts, with how each was found, and what the graph has nothing about.

    Only names are compared: with their domain or description, unrelated concepts come closer than related ones.
    ``extra`` holds competencies that are not in the catalogue. A match by name is certain. One by meaning alone is marked as uncertain, and only looked for when names match nothing.
    """
    by_key: Dict[str, List[dict]] = {}
    for c in concepts:
        by_key.setdefault(_key(c["name"]), []).append(c)
    result = {}
    for competency_id in ids:
        competency = (extra or {}).get(competency_id) or BY_ID[competency_id]
        wanted = {_key(n): n for n in (competency.name, *competency.concepts, *(a.lstrip("=") for a in competency.aliases))}
        mapped = [{"conceptId": c["id"], "conceptName": c["name"], "domain": c.get("domain"), "method": NAME, "confidence": 1.0, "uncertain": False}
                  for key in wanted for c in by_key.get(key, [])]
        missing = [n for n in competency.concepts if _key(n) not in by_key]
        personal = set(competency.modes) <= {"BEHAVIOURAL", "PROJECT"}  # nothing that a knowledge graph would hold
        if not mapped and concepts and not personal:
            query = _embed([f"{competency.name}: {competency.description}"])[0]
            ranked = sorted(((embedding_service._cosine(query, v), c) for c, v in zip(
                concepts, _embed([c["name"] for c in concepts]))), key=lambda r: -r[0])
            mapped = [{"conceptId": c["id"], "conceptName": c["name"], "domain": c.get("domain"), "method": SEMANTIC, "confidence": round(s, 2), "uncertain": True}
                      for s, c in ranked[:_MAX_SEMANTIC] if s >= config.CONCEPT_MAPPING_MIN]
        unique = list({m["conceptId"]: m for m in mapped}.values())
        result[competency_id] = {"concepts": unique, "missingConcepts": [] if personal else missing if unique else list({_key(n): n for n in (competency.name, *missing)}.values())}
    return result
