"""Splits a text into passages that can be read, tagged and cited on their own.

A passage starts at a heading or where the subject changes, holds whole sentences only, and never repeats
or loses text. Blocks (paragraphs, lists, tables, code) are expected to have a blank line between them.
"""
import re
from dataclasses import dataclass
from typing import Callable, List, Sequence

Embed = Callable[[List[str]], List[List[float]]]

# A dot after these or after a single letter does not end a sentence
_ABBREVIATION = re.compile(r"(?:\b(?:e\.g|i\.e|etc|vs|cf|fig|eq|no|dr|mr|mrs|ms|prof|st|approx|resp|al)|\b[A-Za-z])\.$", re.IGNORECASE)
_SENTENCE_BREAK = re.compile(r"(?<=[.!?])[\s]+(?=[\"'(\[]?[A-Z0-9•])|\n")
_NUMBERED = re.compile(r"^(?:(?:chapter|unit|module|section|lesson|topic|part)\s+)?(?:\d+(?:\.\d+)*[.):]?|[IVX]+\.|[A-Z]\.)\s+\S", re.IGNORECASE)
_LIST_ITEM = re.compile(r"^\s*(?:[•●▪◦‣■*+–-]|\(?\d+[.)]|\(?[a-z][.)])\s+")
_CODE = re.compile(r"[;{}=<>|\\]|//|\(\)|→|^\s*#include|::")
_HEADING_MAX_WORDS = 12
# Cosine of bge-small-en-v1.5 between the 60 words before and after a point. Measured on lecture notes and web
# articles: 97% of the points inside a section are above it, on average 0.76. Headings find most other changes.
SAME_SUBJECT = 0.60
# Below this many words a section always joins a neighbour, and below the second one even across a main heading
_SMALL = 25
_MIN_SECTION = 8


@dataclass
class _Block:
    text: str
    heading: bool = False

    @property
    def words(self) -> int:
        return len(self.text.split())


def split_text(text: str, embed: Embed, min_words: int = 60, max_words: int = 280, same_subject: float = SAME_SUBJECT) -> List[str]:
    if not text or not text.strip():
        return []
    sections = _sections(_blocks(text))
    passages: List[List[_Block]] = []
    for section in _join_small(sections, embed, min_words, max_words, same_subject):
        passages.extend(_divide(section, embed, min_words, max_words, same_subject))
    return [_text(p) for p in passages]


def is_heading(line: str) -> bool:
    """A short line of its own that is no sentence, list item or code."""
    line = line.strip()
    if line.startswith("#"):
        return bool(re.match(r"^#{1,6}\s+\S", line))
    words = line.split()
    if not words or len(words) > _HEADING_MAX_WORDS or not re.search(r"[A-Za-z]{2}", line):
        return False
    if _CODE.search(line) or line[-1] in ".,;!":
        return False
    if _NUMBERED.match(line):
        # "1. System Scanning: It examines" is an item of a list
        return ":" not in line[:-1]
    if _LIST_ITEM.match(line) or re.match(r"^(?:Q|A|Ans|Answer|Example|Note|Figure|Fig|Table)\b.*:", line):
        return False
    # "The conditions are:" introduces what follows and belongs to the text before
    if line.endswith(":") and len(words) > 4 and not _is_title(words):
        return False
    return line[0].isupper() or line[0].isdigit()


def _is_title(words: Sequence[str]) -> bool:
    """Whether All Words of Importance Start with a Capital."""
    important = [w for w in words if w[0].isalpha() and len(w) > 3]
    return bool(important) and all(w[0].isupper() for w in important)


def _blocks(text: str) -> List[_Block]:
    blocks: List[_Block] = []
    for raw in re.split(r"\n[ \t]*\n\s*", text.strip()):
        lines = raw.strip().split("\n")
        if len(lines) == 1:
            blocks.append(_Block(lines[0].strip(), is_heading(lines[0])))
            continue
        # A heading directly above its paragraph, without a blank line: only sure if it is numbered or marked
        first = lines[0].strip()
        if is_heading(first) and (first.startswith("#") or _NUMBERED.match(first)) and not _LIST_ITEM.match(lines[1]) and lines[1].strip()[:1].isupper():
            blocks.append(_Block(first, True))
            lines = lines[1:]
        blocks.append(_Block("\n".join(lines).strip()))
    # A heading heads something: a short line at the very end is text
    if blocks and blocks[-1].heading:
        blocks[-1].heading = False
    return [b for b in blocks if b.text]


def _sections(blocks: Sequence[_Block]) -> List[List[_Block]]:
    """Blocks from one heading to the next. Headings that follow each other stay together."""
    sections: List[List[_Block]] = []
    for block in blocks:
        if len(sections) > 1 and block.heading and len(sections[-1]) == 1 and _repeats_heading(sections[-1][0], sections[-2]):
            # The caption of a figure, such as "Atomicity" at the end of "1. Atomicity"
            sections[-2].extend(sections.pop())
            sections[-1][-1].heading = False
        if not sections or (block.heading and not sections[-1][-1].heading):
            sections.append([])
        sections[-1].append(block)
    return sections


def _repeats_heading(block: _Block, section: List[_Block]) -> bool:
    return block.heading and section[0].heading and block.text.lower() in section[0].text.lower()


def _join_small(sections: List[List[_Block]], embed: Embed, min_words: int, max_words: int, same_subject: float) -> List[List[_Block]]:
    """Joins sections that are too small to stand alone with a neighbour, the closer one in meaning."""
    sections = [list(s) for s in sections]
    if len(sections) < 2:
        return sections
    vectors = embed([_text(s) for s in sections])
    while len(sections) > 1:
        sizes = [_words(s) for s in sections]
        pairs = []
        for i in range(len(sections) - 1):
            small = min(sizes[i], sizes[i + 1])
            if small >= min_words or sizes[i] + sizes[i + 1] > max_words:
                continue
            closeness = _cosine(vectors[i], vectors[i + 1])
            # A main heading starts a new subject, whatever the size of the section before it
            if _starts_chapter(sections[i + 1]) and sizes[i] >= _MIN_SECTION:
                continue
            if small < _SMALL or closeness >= same_subject:
                pairs.append((small >= _SMALL, -closeness, i))
        if not pairs:
            return sections
        i = min(pairs)[2]
        sections[i:i + 2] = [sections[i] + sections[i + 1]]
        vectors[i:i + 2] = embed([_text(sections[i])])
    return sections


def _starts_chapter(section: List[_Block]) -> bool:
    first = section[0]
    # "A. Readers-Writers" is a part of the numbered section before it
    return first.heading and bool(_NUMBERED.match(first.text)) and not re.match(r"[A-Za-z][.)]\s", first.text)


def _divide(section: List[_Block], embed: Embed, min_words: int, max_words: int, same_subject: float) -> List[List[_Block]]:
    """Cuts a section that is too long, or about two things, where the text before and after is least alike."""
    total = _words(section)
    if total <= max_words and total < 2 * min_words:
        return [section]
    units = [u for block in section for u in _units(block, max_words, total > max_words)]
    if len(units) < 2:
        return [units]
    cuts = [i for i in range(1, len(units)) if not units[i - 1].heading and not _introduces(units[i - 1])]
    sizes = [u.words for u in units]
    # Between paragraphs rather than inside one, and into parts that can stand alone, as far as the text allows
    between = [i for i in cuts if not units[i].inside]
    choices = [(between, min_words)]
    if total > max_words:
        choices += [(between, _SMALL), (cuts, min_words), (cuts, _SMALL), (cuts, 1)]
    cuts = next((good for group, least in choices if (good := [i for i in group if min(sum(sizes[:i]), sum(sizes[i:])) >= least])), [])
    if not cuts:
        return [units]

    windows = [(_text(_last(units[:i], min_words)), _text(_first(units[i:], min_words))) for i in cuts]
    vectors = embed([w for pair in windows for w in pair])
    alike = [_cosine(vectors[2 * n], vectors[2 * n + 1]) for n in range(len(cuts))]
    if total <= max_words and min(alike) >= same_subject:
        return [units]
    best = alike.index(min(alike))
    left, right = units[:cuts[best]], units[cuts[best]:]
    return _divide(left, embed, min_words, max_words, same_subject) + _divide(right, embed, min_words, max_words, same_subject)


@dataclass
class _Unit(_Block):
    # Continues the block of the unit before it, with this between them
    inside: str = ""


def _units(block: _Block, max_words: int, by_sentence: bool) -> List[_Unit]:
    inside = getattr(block, "inside", "")
    if block.heading or not by_sentence:
        return [_Unit(block.text, block.heading, inside)]
    units: List[_Unit] = []
    for sentence, gap in split_sentences(block.text):
        words = sentence.split(" ")
        # Only text without any sentence, such as a table on one line, is cut by length
        if len(sentence.split()) > max_words:
            for i in range(0, len(words), max_words):
                units.append(_Unit(" ".join(words[i:i + max_words]), False, inside if i == 0 else " "))
        else:
            units.append(_Unit(sentence, False, inside))
        inside = gap
    return units


def split_sentences(text: str) -> List[tuple]:
    """The sentences and lines of a text, each with the white space that follows it."""
    parts, start = [], 0
    for match in _SENTENCE_BREAK.finditer(text):
        before = text[start:match.start()]
        if match.group().startswith("\n"):
            following = text[match.end():].lstrip()
            # A line that was only wrapped at the margin goes on
            if not before.rstrip().endswith((".", "!", "?", ":", ";")) and following[:1].islower():
                continue
        elif _ABBREVIATION.search(before) or re.fullmatch(r"\s*\(?\w{1,3}[.)]", before):
            continue
        if before.strip():
            parts.append((before, match.group()))
            start = match.end()
    if text[start:].strip():
        parts.append((text[start:], ""))
    return parts


def _introduces(unit: _Block) -> bool:
    return unit.text.rstrip().endswith((":", "−", "–"))


def _first(units: Sequence[_Unit], words: int) -> List[_Unit]:
    taken: List[_Unit] = []
    for unit in units:
        taken.append(unit)
        if _words(taken) >= words:
            break
    return taken


def _last(units: Sequence[_Unit], words: int) -> List[_Unit]:
    return list(reversed(_first(list(reversed(units)), words)))


def _words(blocks: Sequence[_Block]) -> int:
    return sum(b.words for b in blocks)


def _text(blocks: Sequence[_Block]) -> str:
    text = blocks[0].text
    for block in blocks[1:]:
        text += (getattr(block, "inside", "") or "\n\n") + block.text
    return text


def _cosine(a: Sequence[float], b: Sequence[float]) -> float:
    dot = sum(x * y for x, y in zip(a, b))
    norm = (sum(x * x for x in a) * sum(y * y for y in b)) ** 0.5
    return dot / norm if norm else 0.0
