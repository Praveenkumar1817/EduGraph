"""Shared text cleaning and high-signal sentence selection helpers for study materials."""
import re
from typing import List, Sequence, Tuple

_NAV_PREFIX = re.compile(
    r"^.*?\b(?:Quick Guide\s+Resources\s+Discussion|Home\s+Whiteboard\s+Practice\s+Code[^.!?\n]*?Discussion)\s+",
    re.IGNORECASE | re.DOTALL,
)
_NAV_TAIL = re.compile(
    r"\s*(?:Print Page\s+Previous\s+Next\s+Advertisements?|Previous\s+Next\s+Advertisements?|Advertisement)\s*$",
    re.IGNORECASE,
)
_META_BOILERPLATE = re.compile(
    r"\b(?:this (?:simple and easy )?tutorial|upcoming chapters|target audience|frequently asked questions|we are making an assumption|"
    r"recommended to go through our|download|click here|subscribe|copyright|all rights reserved|whiteboard|online compilers)\b",
    re.IGNORECASE,
)
_CODE_FRAGMENT = re.compile(
    r"(\{|\}|;|=>|===|!==|->|\b(?:SELECT|INSERT|UPDATE|CREATE TABLE|FROM\s+\w+\s+WHERE)\b|"
    r"\b(?:for|while|if)\s*\(|\b(?:public|private|static|void|const|let|var|def|class)\s+\w+|\bnew\s+\w+[<(])",
    re.IGNORECASE,
)
_DEFINITION_CUES = re.compile(
    r"\b(?:is (?:a|an|the)|are (?:used|designed|processes)|refers? to|means|occurs? when|"
    r"prevents?|avoids?|enables?|allows?|manages?|provides?|consists? of|works by|controls?)\b",
    re.IGNORECASE,
)
_NOT_ABBR = r"(?<!e\.g\.)(?<!i\.e\.)(?<!etc\.)(?<!vs\.)(?<!Dr\.)(?<!Mr\.)(?<!Ms\.)"
_SENTENCE_SPLIT = re.compile(rf"(?<=[.!?]){_NOT_ABBR}\s+(?=[\"'(\[]?[A-Z0-9])|\n+")


def clean_passage(text: str) -> str:
    """Removes scraped tutorial navigation headers/footers, URLs, handles, and PDF split artifacts."""
    if not text:
        return ""
    cleaned = _NAV_PREFIX.sub("", text)
    cleaned = _NAV_TAIL.sub("", cleaned)
    cleaned = re.sub(r"https?://\S+|www\.\S+|@\w+", " ", cleaned)
    cleaned = re.sub(r"\bPa\s+ern\b", "Pattern", cleaned)
    cleaned = re.sub(r"\blet\s+s\b", "let's", cleaned, flags=re.I)
    cleaned = re.sub(r"\s+", " ", cleaned).strip()
    return cleaned


def is_code_like(s: str) -> bool:
    if _CODE_FRAGMENT.search(s):
        return True
    symbols = sum(1 for ch in s if ch in "{}[]();=<>*+-/")
    return len(s) > 0 and (symbols / len(s)) > 0.08


def is_clean_statement(s: str) -> bool:
    """True when `s` is a complete, capitalized, non-boilerplate sentence suitable for study or quizzing."""
    s = s.strip()
    if not 35 <= len(s) <= 260:
        return False
    words = s.split()
    if len(words) < 6:
        return False
    # Reject lowercase leading fragments from mid-sentence chunk boundaries
    if not (s[0].isupper() or (s[0] in "\"'(" and len(s) > 1 and s[1].isupper())):
        return False
    if not s.endswith((".", "!")):
        return False
    if is_code_like(s) or _META_BOILERPLATE.search(s):
        return False
    if re.match(r"^(?:Problem\s+\d+|Leetcode[-:\s]|Examples?\s+include\b|Following\s+are\b|To\s+brief,\s*Following)", s, re.I):
        return False
    # Drop residual unpunctuated menu runs
    caps = sum(1 for w in words if w[:1].isupper())
    if len(words) > 16 and caps / len(words) > 0.65 and not re.search(r"\b(?:is|are|was|were|has|have|can|will|when|which)\b", s, re.I):
        return False
    return True


def _concept_tokens(concept_name: str) -> List[str]:
    return [t for t in re.findall(r"[a-z0-9]+", (concept_name or "").lower()) if len(t) > 2]


def extract_ranked_sentences(text: str, concept_name: str = "") -> List[str]:
    """Extracts complete declarative sentences from `text`, prioritizing clear definitions of `concept_name`."""
    cleaned = clean_passage(text)
    if not cleaned:
        return []
    raw_sents = [s.strip() for s in _SENTENCE_SPLIT.split(cleaned) if s.strip()]
    good = [s for s in raw_sents if is_clean_statement(s)]
    if not good:
        # Second chance if cleaned starts mid-sentence before the first period
        first_period = re.search(r"\.\s+(?=[A-Z])", cleaned)
        if first_period:
            tail = cleaned[first_period.end():]
            good = [s for s in (x.strip() for x in _SENTENCE_SPLIT.split(tail)) if is_clean_statement(s)]
    if not good or not concept_name:
        return good

    c_tokens = _concept_tokens(concept_name)
    c_lower = concept_name.lower()

    def score(sent: str) -> Tuple[int, int, int, int]:
        lower = sent.lower()
        exact_name = 1 if c_lower and c_lower in lower else 0
        # Prefer sentences that open with / define the concept rather than mentioning it incidentally at the end
        starts_with_concept = 1 if c_lower and (lower.startswith(c_lower) or re.match(rf"^(?:a|an|the|in)\s+{re.escape(c_lower)}\b", lower)) else 0
        tok_hits = sum(1 for t in c_tokens if re.search(rf"\b{re.escape(t)}", lower))
        has_def_cue = 1 if _DEFINITION_CUES.search(sent) else 0
        return (exact_name, starts_with_concept, tok_hits, has_def_cue)

    return sorted(good, key=score, reverse=True)
