"""Inline citation markers ([1], [1, 2], [Source 1]) in generated answers.

The NLI model reads a marker as part of the claim: "Paging avoids fragmentation [1]." scores
near 0 where the same sentence without "[1]" scores near 1. So markers are removed from what the
model judges, and used to choose the source it is judged against.

`sources` maps each citation number to the text of its passage.
"""
import re
from typing import Dict, List, Tuple

_REF = r"(?:(?:sources?|passages?)\s*)?\d+"
_MARKER = rf"\[\s*{_REF}(?:\s*(?:,\s*and\b|and\b|[,;&\-–])\s*{_REF})*\s*\]"
# Adjacent markers, such as "[1][2]" or "[1], [2]", count as one.
_CITATION = rf"{_MARKER}(?:[ \t]*(?:,|&|and\b)?[ \t]*{_MARKER})*"

_LEADING_CITATION = re.compile(rf"\s*{_CITATION}", re.IGNORECASE)
_CITATION_AFTER_STOP = re.compile(rf"([.!?][\"')]?)[ \t]*({_CITATION})", re.IGNORECASE)
_BULLET = re.compile(r"^\s*(?:[-*•]|\d+[.)])\s+")
_SENTENCE_END = re.compile(r"(?<=[.!?])(?<!e\.g\.)(?<!i\.e\.)\s+(?=[^a-z\s])")
# Notes on programming contain brackets that are not citations: arr[0], grid[1][2], [0, 1].
_SOURCE_BRACKETS = re.compile(r"\w+(?:\[\d+\])+|\[0\s*,\s*\d+\]")


def _pattern(sources: Dict[int, str]) -> re.Pattern:
    """Match citations as the group `cite`, and brackets quoted from the sources without it."""
    quoted = {b for text in sources.values() for b in _SOURCE_BRACKETS.findall(text)}
    alternatives = [rf"[ \t]*(?<!\w){re.escape(b)}" for b in sorted(quoted, key=len, reverse=True)]
    return re.compile("|".join([*alternatives, rf"[ \t]*(?P<cite>{_CITATION})"]), re.IGNORECASE)


def _numbers(citation: str, highest: int) -> List[int]:
    """The distinct numbers in a citation. "[1-3]" is 1, 2, 3."""
    numbers: List[int] = []
    for first, last in re.findall(r"(\d+)(?:\s*[-–]\s*\D*(\d+))?", citation):
        # One number past the highest is enough to show that a range is invalid.
        span = range(int(first), min(int(last), highest + 1) + 1) if last else ()
        numbers.extend(span or [int(first)])
    return list(dict.fromkeys(numbers))


def remove_invalid_citations(answer: str, sources: Dict[int, str]) -> Tuple[str, List[int]]:
    """Drop citation numbers that no source has. Returns the answer and the numbers dropped."""
    highest = max(sources, default=0)
    dropped: List[int] = []

    def fix(match: re.Match) -> str:
        if match["cite"] is None:
            return match[0]
        numbers = _numbers(match["cite"], highest)
        valid = [n for n in numbers if n in sources]
        if len(valid) == len(numbers):
            return match[0]
        dropped.extend(n for n in numbers if n not in sources)
        if not valid:
            return ""
        gap = match[0][:-len(match["cite"])]
        return f"{gap}[{', '.join(map(str, valid))}]"

    return _pattern(sources).sub(fix, answer).strip(), dropped


def split_sentences(text: str) -> List[str]:
    return [s.strip() for line in text.splitlines() for s in _SENTENCE_END.split(line) if s.strip()]


def split_claims(answer: str, sources: Dict[int, str]) -> List[Tuple[str, List[int]]]:
    """Split an answer into sentences without markers, each with the source numbers it cites."""
    pattern = _pattern(sources)
    highest = max(sources, default=0)
    claims = []
    for line in answer.splitlines():
        line = _BULLET.sub("", line)
        if not _LEADING_CITATION.match(line):
            # "Claim. [1] Next claim." cites 1 for the first claim, so keep the marker with it.
            line = _CITATION_AFTER_STOP.sub(r" \2\1", line)
        for sentence in _SENTENCE_END.split(line):
            cited: List[int] = []

            def take(match: re.Match) -> str:
                if match["cite"] is None:
                    return match[0]
                cited.extend(n for n in _numbers(match["cite"], highest) if n in sources)
                return ""

            text = " ".join(pattern.sub(take, sentence).split())
            if re.search(r"\w", text):
                claims.append((text, list(dict.fromkeys(cited))))
    return claims
