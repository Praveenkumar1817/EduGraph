"""Judges a student's own explanation of a concept against the passages of their material.

Each sentence of the explanation is compared with the most similar source sentences, using the
embedding and NLI models of `embedding_service`. The verdicts are deliberately cautious: the NLI
model is often sure of a contradiction between two sentences that merely differ in topic, so
anything short of clear evidence is UNSUPPORTED, which is not the same as wrong.

All feedback text is assembled from the student's sentence and exact source quotes. Nothing is
generated. Student text must not be logged here.
"""
import re
from dataclasses import dataclass, field
from typing import Dict, List, Optional, Sequence, Tuple

from app import config
from app.services.chunking import is_heading
from app.services.embedding_service import embedding_service

ENTAILED, CONTRADICTED, UNSUPPORTED = "ENTAILED", "CONTRADICTED", "UNSUPPORTED"

MIN_SENTENCES = 3
MAX_SENTENCES = 5
MAX_EXPLANATION_CHARS = 2000

_EVIDENCE_PER_CLAIM = 5
_MAX_KEY_POINTS = 6
_MIN_NAMING_FACTS = 2
_DUPLICATE_SIMILARITY = 0.9
_MAX_SENTENCE_PAIRS = 40

_NOT_ABBREVIATION = r"(?<!e\.g\.)(?<!i\.e\.)(?<!etc\.)(?<!vs\.)(?<!\b[A-Z]\.)"
# Students do not reliably start a sentence with a capital letter, sources do.
_CLAIM_BOUNDARY = re.compile(rf"(?<=[.!?]){_NOT_ABBREVIATION}\s+|\n+")
_FACT_BOUNDARY = re.compile(
    rf"(?<=[.!?]){_NOT_ABBREVIATION}\s+(?=[^a-z\s]|www\.|https?:)"
    r"|\n\s*\n|(?<=:)\n|\n(?=\s*(?:[-*•#]|\d+[.)]\s))"
)
_LIST_MARKER = re.compile(r"^(?:[-*•]|\d+[.)])\s+")
_WORD = re.compile(r"[a-z0-9]+(?:[-'][a-z0-9]+)*")
_PRONOUN_START = re.compile(r"^(?:it|its|they|their|this|that|these|those)\b", re.IGNORECASE)
_STOPWORDS = embedding_service._QUERY_STOPWORDS | {
    "it", "its", "they", "their", "these", "those", "be", "been", "has", "have", "had", "not", "no",
    "each", "every", "all", "any", "some", "one", "two", "if", "then", "so", "as", "at", "but", "also",
    "there", "because", "than", "may", "might", "must", "will", "into", "such", "only", "very",
}


@dataclass(frozen=True)
class Fact:
    """One sentence of a source passage.

    `quote` is an exact substring of the passage, `before` the last sentence ahead of it that names its subject.
    """
    quote: str
    sentence_index: int
    chunk: dict = field(compare=False)
    before: str = ""

    @property
    def text(self) -> str:
        return " ".join(self.quote.split())

    @property
    def names_subject(self) -> bool:
        return not _PRONOUN_START.match(self.text)

    @property
    def about(self) -> str:
        """The sentence with what it takes to understand it: "It is a program" continues an earlier sentence."""
        return self.text if self.names_subject else f"{self.before} {self.text}".strip()

    def naming(self, concept_name: str) -> Optional[str]:
        """The sentence with the concept in place of the pronoun, or None if it is about something else."""
        if self.names_subject:
            return self.text
        concept = {_stem(w) for w in _words(concept_name)}
        if not concept or not concept <= {_stem(w) for w in _words(self.before)}:
            return None
        return _PRONOUN_START.sub(lambda _: concept_name, self.text, count=1)

    def as_evidence(self) -> dict:
        return {
            "chunk_id": self.chunk["chunk_id"],
            "resource_id": self.chunk.get("resource_id"),
            "resource_title": self.chunk.get("resource_title"),
            "page_number": self.chunk.get("page_number"),
            "sentence_index": self.sentence_index,
            "quote": self.quote,
        }


@dataclass
class Judged:
    """NLI scores of one claim against one fact. The reverse ones read the claim as the premise."""
    fact: Fact
    similarity: float
    entailment: float
    contradiction: float
    reverse_entailment: float = 0.0
    reverse_contradiction: float = 0.0


@dataclass
class Verdict:
    claim: str
    classification: str
    confidence: Optional[float]
    explanation: str
    supporting: List[Judged] = field(default_factory=list)
    counter: List[Judged] = field(default_factory=list)


# --- text ------------------------------------------------------------------------------------

def _words(text: str) -> List[str]:
    return [w for w in _WORD.findall(text.lower()) if w not in _STOPWORDS and len(w) > 1]


def _stem(word: str) -> str:
    """Enough to match "pages" with "page" and "isolated" with "isolation"."""
    word = word.removesuffix("'s")
    return word.rstrip("s")[:6] if len(word) > 3 else word


def split_claims(concept_name: str, explanation: str) -> List[str]:
    """The distinct sentences of an explanation that say something beyond the name of the concept."""
    concept = {_stem(w) for w in _words(concept_name)}
    claims: Dict[str, str] = {}
    for raw in _CLAIM_BOUNDARY.split(explanation):
        claim = " ".join(_LIST_MARKER.sub("", raw.strip()).split())
        if len(_WORD.findall(claim.lower())) >= 3 and any(_stem(w) not in concept for w in _words(claim)):
            claims.setdefault(re.sub(r"\W+", " ", claim.lower()).strip(), claim)
    return list(claims.values())


def _is_statement(text: str) -> bool:
    """Keeps clean prose, and drops headings, questions, code, links, chrome and lowercase fragments."""
    if not 4 <= len(text.split()) <= 60 or text.endswith(("?", ":", ";")):
        return False
    if not text[0].isupper():
        return False
    if re.search(r"https?:|www\.|@\w", text):
        return False
    if re.search(
        r"\b(?:whiteboard|online compilers|print page|previous next|quick guide resources|target audience|"
        r"frequently asked|this tutorial|upcoming chapters)\b",
        text, re.IGNORECASE,
    ):
        return False
    return sum(ch.isalpha() or ch == " " for ch in text) / len(text) >= 0.8


def extract_facts(chunks: Sequence[dict], drop_headings: bool = False) -> List[Fact]:
    """The distinct statements of the passages, in order.

    A heading directly above a paragraph stays in front of its first sentence, unless `drop_headings` is set.
    """
    facts: Dict[str, Fact] = {}
    for chunk in chunks:
        before = ""
        for index, piece in enumerate(_FACT_BOUNDARY.split(chunk["content"])):
            piece = piece.strip()
            if piece.startswith("#"):  # a Markdown heading; the text may follow on the next line
                piece = piece.partition("\n")[2].strip()
            heading, _, rest = piece.partition("\n")
            # "It is ..." right below a heading needs the heading to be understood
            if drop_headings and rest[:1].isupper() and is_heading(heading) and not _PRONOUN_START.match(rest):
                piece = rest.strip()
            fact = Fact(_LIST_MARKER.sub("", piece), index, chunk, before)
            if fact.names_subject:
                before = fact.text
            if _is_statement(fact.text):
                facts.setdefault(fact.about.lower(), fact)  # "It is fast" can be said of different things
    # Passages can end in the middle of a sentence that another passage has in full
    texts = [f.text.lower() for f in facts.values()]
    return [f for f, text in zip(facts.values(), texts)
            if text.endswith((".", "!")) or not any(other != text and other.startswith(text) for other in texts)]


# --- judging ---------------------------------------------------------------------------------

def _same_subject(claim: str, previous: Optional[str], concept_name: str, fact: str) -> bool:
    """Whether a fact mentions what the claim is about: its first word that carries meaning.

    "It ..." is about the concept, or about whatever the sentence before was about.
    """
    mentioned = {_stem(w) for w in _words(fact)}
    if not _PRONOUN_START.match(claim):
        return any(_stem(w) in mentioned for w in _words(claim)[:1])
    concept = {_stem(w) for w in _words(concept_name)}
    if concept and concept <= mentioned:
        return True
    return previous is not None and not _PRONOUN_START.match(previous) \
        and any(_stem(w) in mentioned for w in _words(previous)[:1])


def _can_support(claim: str, previous: Optional[str], concept_name: str, fact: str) -> bool:
    """Whether a fact is about the same thing as the claim, so that it may count as evidence for it.

    The models also let sentences about something else imply a loose claim: "An operating system manages the
    computer" for "A process is software". Without this check, that would raise a student's mastery.
    """
    concept = {_stem(w) for w in _words(concept_name)}
    both_name_concept = bool(concept) and all(concept <= {_stem(w) for w in _words(t)} for t in (claim, fact))
    return both_name_concept or _same_subject(claim, previous, concept_name, fact)


def _nli(pairs: List[tuple]) -> List[dict]:
    return [r["scores"] for r in embedding_service._batch_nli(pairs, max_chars=None)]


def _judge_all(concept_name: str, claims: List[str], facts: List[Fact], claim_vectors, fact_vectors) -> List[List[Judged]]:
    """Scores every claim against its most similar facts."""
    candidates = []
    for n, vector in enumerate(claim_vectors):
        previous = claims[n - 1] if n else None
        # The models see "It is a program ..." without knowing what "it" is, and would match it with anything.
        ranked = sorted(
            ((embedding_service._cosine(vector, fv), i) for i, fv in enumerate(fact_vectors)
             if facts[i].names_subject or _same_subject(claims[n], previous, concept_name, facts[i].about)), reverse=True)
        candidates += [(n, i, s) for s, i in ranked[:_EVIDENCE_PER_CLAIM] if s >= config.FEYNMAN_RELEVANCE_MIN]

    judged: List[List[Judged]] = [[] for _ in claims]
    undecided = []
    for (n, i, similarity), scores in zip(
            candidates, _nli([(facts[i].about, claims[n]) for n, i, _ in candidates])):
        entry = Judged(facts[i], similarity, scores["ENTAILMENT"], scores["CONTRADICTION"])
        judged[n].append(entry)
        if entry.entailment < config.FEYNMAN_ENTAILMENT_MIN:
            undecided.append((n, entry))

    # Left as it is, "It is a protocol" would follow from any sentence, whatever that is about.
    named = [e.fact.naming(concept_name) for _, e in undecided]
    for (_, entry), name, scores in zip(
            undecided, named, _nli([(claims[n], name or e.fact.text) for (n, e), name in zip(undecided, named)])):
        entry.reverse_entailment = scores["ENTAILMENT"] if name else 0.0
        entry.reverse_contradiction = scores["CONTRADICTION"]
    return judged


def _classify(claim: str, previous: Optional[str], concept_name: str, judged: List[Judged]) -> Verdict:
    if not judged:
        return Verdict(claim, UNSUPPORTED, None,
                       "Your material has no passage about this, so it cannot be checked. It may still be correct.")

    def about_claim(j: Judged) -> bool:
        return _same_subject(claim, previous, concept_name, j.fact.about)

    entailing = [j for j in judged if j.entailment >= config.FEYNMAN_ENTAILMENT_MIN]
    saying_it = {j.fact.text for j in entailing}
    supporting = [j for j in entailing if _can_support(claim, previous, concept_name, j.fact.about)
                  # "It ..." was read together with an earlier sentence; quote that one if it says this by itself.
                  and (j.fact.names_subject or j.fact.before not in saying_it)]
    # The model also sees contradictions between statements that are both true: "wait for each other forever" and
    # "occurs only if four conditions hold". What the claim really is about is the sentence closest to it.
    compatible = max((j.similarity for j in judged
                      if max(j.contradiction, j.reverse_contradiction) < 0.5 and about_claim(j)), default=0.0)
    # A real contradiction holds in both directions; two sentences about different things rarely do.
    counter = [j for j in judged
               if j.similarity >= config.FEYNMAN_CONTRADICTION_RELEVANCE_MIN
               and j.similarity >= compatible - config.FEYNMAN_CONTRADICTION_MARGIN
               and min(j.contradiction, j.reverse_contradiction) >= config.FEYNMAN_CONTRADICTION_MIN
               and about_claim(j)]
    supporting.sort(key=lambda j: j.entailment * j.similarity, reverse=True)
    counter.sort(key=lambda j: j.contradiction * j.similarity, reverse=True)

    if supporting and not counter:
        return Verdict(claim, ENTAILED, supporting[0].entailment, "Your material supports this.", supporting[:2])
    if counter and not supporting:
        return Verdict(claim, CONTRADICTED, min(counter[0].contradiction, counter[0].reverse_contradiction),
                       "Your material states something that cannot be true at the same time.", counter=counter[:2])

    # How sure the model is that the closest passage neither supports nor contradicts the claim.
    confidence = 1.0 - max(max(j.entailment, j.contradiction) for j in judged)
    if supporting and counter:
        return Verdict(claim, UNSUPPORTED, confidence,
                       "Your material disagrees with itself here: one passage supports this and another contradicts "
                       "it. Compare the two before relying on either.", supporting[:1], counter[:1])
    if entailing and _PRONOUN_START.match(claim):
        # The source may say this about something else: "It is connectionless" of UDP, not TCP.
        return Verdict(claim, UNSUPPORTED, confidence,
                       f"Your material says this, but not clearly about {concept_name}. "
                       "Name what you are describing instead of using a pronoun.", entailing[:1])
    partial = [j for j in judged if j.reverse_entailment >= config.FEYNMAN_ENTAILMENT_MIN
               and _can_support(claim, previous, concept_name, j.fact.about)]
    if partial:
        return Verdict(claim, UNSUPPORTED, confidence,
                       "Your material supports part of this, but not all of it. The rest cannot be checked and may "
                       "still be correct.", partial[:1])
    return Verdict(claim, UNSUPPORTED, confidence,
                   "Your material does not say enough to check this. It may still be correct.")


# --- coverage --------------------------------------------------------------------------------

def _subject_score(concept_name: str, sentence: str) -> float:
    """Bonus when a sentence clearly defines or focuses on concept_name rather than mentioning it incidentally."""
    lower = sentence.lower()
    c_lower = concept_name.lower().strip()
    if not c_lower:
        return 0.0
    score = 0.0
    if re.match(rf"^(?:(?:a|an|the|in)\s+)?{re.escape(c_lower)}s?\b", lower):
        score += 0.20
    elif c_lower in lower[:48]:
        score += 0.12
    # Penalize sentences that open by defining a *different* term (e.g. "Spooling is...")
    m = re.match(r"^(?:(?:A|An|The)\s+)?([A-Za-z][A-Za-z0-9\s-]{2,28}?)\s+(?:is|are|refers to|means)\b", sentence)
    if m and c_lower not in m.group(1).lower():
        score -= 0.18
    return score


def _key_points(concept_name: str, facts: List[Fact], fact_vectors, concept_vector,
                limit: int = _MAX_KEY_POINTS) -> List[int]:
    """The statements closest to the concept, without repetitions of each other.

    Passages usually touch on neighbouring topics too, so the statements that name the concept come first. Only
    when there are few of those do others count that are almost as close to it.
    """
    concept = {_stem(w) for w in _words(concept_name)}
    relevance = [embedding_service._cosine(concept_vector, v) + _subject_score(concept_name, f.text)
                 for f, v in zip(facts, fact_vectors)]
    usable = {i for i, f in enumerate(facts) if f.names_subject} or set(range(len(facts)))
    required = max(relevance[i] for i in usable) - config.FEYNMAN_KEY_POINT_MARGIN
    ranked = sorted(range(len(facts)), key=lambda i: (-relevance[i], i))
    naming = {i for i in ranked if concept and concept <= {_stem(w) for w in _words(facts[i].about)}}
    about = [i for i in ranked if i in naming or (
        len(naming) < _MIN_NAMING_FACTS and i in usable and relevance[i] >= required)]

    chosen: List[int] = []
    for i in about:
        if len(chosen) < limit and all(
                embedding_service._cosine(fact_vectors[i], fact_vectors[c]) < _DUPLICATE_SIMILARITY for c in chosen):
            chosen.append(i)
    return sorted(chosen)


def _covered_facts(concept_name: str, verdicts: List[Verdict], judged: List[List[Judged]]) -> set:
    """The facts that the explanation restates: close in meaning, and one of the two implies the other.

    A fact that implies a sentence can say far more than the sentence does, so a sentence covers only the closest
    of those. Sharing vocabulary is not enough, nor is a truism such as "TCP is a protocol".
    """
    concept = {_stem(w) for w in _words(concept_name)}
    covered = set()
    for v, entries in zip(verdicts, judged):
        if v.classification == CONTRADICTED or len({_stem(w) for w in _words(v.claim)} - concept) < 2:
            continue
        close = [j for j in entries if j.similarity >= config.FEYNMAN_COVERAGE_SIMILARITY_MIN]
        covered |= {j.fact for j in close if j.reverse_entailment >= config.FEYNMAN_ENTAILMENT_MIN}
        if v.classification == ENTAILED:
            restated = [j for j in close if j.entailment >= config.FEYNMAN_ENTAILMENT_MIN]
            covered |= {j.fact for j in restated[:1]}  # entries are in order of similarity
    return covered


# --- earlier misconceptions ------------------------------------------------------------------

def _compare_with_known(verdicts: List[Verdict], known: Sequence[dict]) -> Tuple[Dict[int, str], List[str]]:
    """Which contradicted sentences repeat a known misconception in other words, and which ones are now corrected.

    A misconception is corrected when the source sentence it conflicted with supports a sentence that cannot be true
    together with the old claim. Getting another part of that source sentence right is not enough.
    """
    pairs = []
    for n, v in enumerate(verdicts):
        quotes = {j.fact.text for j in v.supporting}
        for k in known:
            if v.classification == CONTRADICTED \
                    or (v.classification == ENTAILED and " ".join(k["source_quote"].split()) in quotes):
                pairs.append((n, k))
    if not pairs:
        return {}, []

    scores = _nli([(verdicts[n].claim, k["claim"]) for n, k in pairs]
                  + [(k["claim"], verdicts[n].claim) for n, k in pairs])
    repeated: Dict[int, str] = {}
    corrected: List[str] = []
    for (n, k), forward, backward in zip(pairs, scores, scores[len(pairs):]):
        if verdicts[n].classification == CONTRADICTED:
            if min(forward["ENTAILMENT"], backward["ENTAILMENT"]) >= config.FEYNMAN_ENTAILMENT_MIN:
                repeated.setdefault(n, k["id"])
        elif min(forward["CONTRADICTION"], backward["CONTRADICTION"]) >= config.FEYNMAN_CONTRADICTION_MIN:
            corrected.append(k["id"])
    return repeated, [i for i in dict.fromkeys(corrected) if i not in repeated.values()]


# --- response --------------------------------------------------------------------------------

def _source(fact: Fact) -> str:
    title, page = fact.chunk.get("resource_title"), fact.chunk.get("page_number")
    return (title or "your material") + (f", p. {page}" if page else "")


def _sentence_evaluation(v: Verdict, repeats: Optional[str]) -> dict:
    wrong = v.classification == CONTRADICTED
    fact = v.counter[0].fact if wrong else None
    return {
        "original_sentence": v.claim,
        "classification": v.classification,
        "confidence": None if v.confidence is None else round(max(0.0, min(1.0, v.confidence)), 3),
        "explanation": v.explanation,
        "supporting_evidence": [j.fact.as_evidence() for j in v.supporting] or None,
        "counter_evidence": [j.fact.as_evidence() for j in v.counter] or None,
        "misconception": f'You wrote "{v.claim}", which conflicts with {_source(fact)}.' if wrong else None,
        "suggested_correction": f'Restate this so that it agrees with the source: "{fact.text}"' if wrong else None,
        "repeats_misconception_id": repeats,
    }


def _feedback(concept_name: str, verdicts: List[Verdict], score: int, missing: int) -> str:
    count = {c: sum(v.classification == c for v in verdicts) for c in (ENTAILED, CONTRADICTED, UNSUPPORTED)}
    parts = [f"{count[ENTAILED]} of {len(verdicts)} sentences about {concept_name} are supported by your material."]
    if count[CONTRADICTED]:
        parts.append(f"{count[CONTRADICTED]} conflict{'s' * (count[CONTRADICTED] == 1)} with it: correct that first.")
    if count[UNSUPPORTED]:
        parts.append(f"{count[UNSUPPORTED]} could not be checked, which does not count against you.")
    parts.append(f"You covered {score}% of the key points" + (f"; {missing} {'is' if missing == 1 else 'are'} still missing." if missing else "."))
    return " ".join(parts)


@dataclass
class Assessment:
    verdicts: List[Verdict]
    points: List[Fact]
    covered_facts: set


def assess(concept_name: str, claims: List[str], facts: List[Fact]) -> Assessment:
    """Judges the sentences of an explanation one by one, and finds the key points that they restate."""
    vectors = embedding_service.generate_embeddings([concept_name, *claims, *(f.text for f in facts)])
    concept_vector, claim_vectors, fact_vectors = vectors[0], vectors[1:len(claims) + 1], vectors[len(claims) + 1:]

    judged = _judge_all(concept_name, claims, facts, claim_vectors, fact_vectors)
    verdicts = [_classify(claim, claims[n - 1] if n else None, concept_name, judged[n])
                for n, claim in enumerate(claims)]
    points = [facts[i] for i in _key_points(concept_name, facts, fact_vectors, concept_vector)]
    return Assessment(verdicts, points, _covered_facts(concept_name, verdicts, judged))


def evaluate(concept_name: str, explanation: str, chunks: Sequence[dict],
             open_misconceptions: Sequence[dict] = ()) -> dict:
    """Raises ValueError if the explanation or the passages cannot be evaluated.

    `open_misconceptions` are contradicted claims of earlier explanations: `id`, `claim` and `source_quote`.
    """
    claims = split_claims(concept_name, explanation)
    if not MIN_SENTENCES <= len(claims) <= MAX_SENTENCES:
        raise ValueError(
            f"Explain the concept in {MIN_SENTENCES} to {MAX_SENTENCES} different, complete sentences "
            f"(found {len(claims)})")
    facts = extract_facts(chunks)
    if not facts:
        raise ValueError("The material linked to this concept contains no statements to check an explanation against")

    assessment = assess(concept_name, claims, facts)
    verdicts, points = assessment.verdicts, assessment.points
    is_covered = [p in assessment.covered_facts for p in points]
    score = round(100 * sum(is_covered) / len(points))
    wrong = [v for v in verdicts if v.classification == CONTRADICTED]
    repeated, corrected = _compare_with_known(verdicts, open_misconceptions)
    return {
        "concept_name": concept_name,
        "coverage_score": score,
        "sentence_evaluations": [_sentence_evaluation(v, repeated.get(n)) for n, v in enumerate(verdicts)],
        "misconception_summary": " ".join(
            f'"{v.claim}" conflicts with "{v.counter[0].fact.text}" ({_source(v.counter[0].fact)}).'
            for v in wrong) or None,
        "covered_key_points": [p.as_evidence() for p, c in zip(points, is_covered) if c],
        "missing_key_points": [p.as_evidence() for p, c in zip(points, is_covered) if not c],
        "overall_feedback": _feedback(concept_name, verdicts, score, is_covered.count(False)),
        "corrected_misconception_ids": corrected,
    }


# --- two sources ------------------------------------------------------------------------------

def _names_subject_of(sentence: str, other: str) -> bool:
    """Whether the other sentence mentions what this one is about. HTTPS is not the plural of HTTP."""
    if not _same_subject(sentence, None, "", other):
        return False
    subject = next((w for w in re.findall(r"[\w'-]+", sentence) if _words(w)), "")
    return not (len(subject) > 1 and subject.isupper()) or re.search(rf"\b{re.escape(subject)}\b", other) is not None


def find_contradiction(text_a: str, text_b: str) -> Optional[dict]:
    """The clearest pair of sentences of two passages that cannot both be true, or None.

    Passages about one subject are similar whether they agree or not, and compared as a whole they nearly always look
    neutral to the NLI model. Only single sentences show a contradiction. The limits are stricter than for the loose
    wording of a student: two correct sources must not be accused of contradicting each other.
    """
    facts_a, facts_b = ([f for f in extract_facts([{"content": t}], drop_headings=True) if f.names_subject] for t in (text_a, text_b))
    if not facts_a or not facts_b:
        return None
    vectors = embedding_service.generate_embeddings([f.text for f in facts_a + facts_b])
    close = sorted(
        ((similarity, a.text, b.text)
         for a, va in zip(facts_a, vectors) for b, vb in zip(facts_b, vectors[len(facts_a):])
         if (similarity := embedding_service._cosine(va, vb)) >= config.SOURCE_CONTRADICTION_SIMILARITY_MIN
         and (_names_subject_of(a.text, b.text) or _names_subject_of(b.text, a.text))),
        reverse=True)[:_MAX_SENTENCE_PAIRS]
    scores = _nli([(a, b) for _, a, b in close] + [(b, a) for _, a, b in close])
    compared = list(zip(close, scores, scores[len(close):]))
    # A sentence that the other source confirms just as closely is only understood differently somewhere else in it
    confirmed: Dict[str, float] = {}
    for (similarity, a, b), ab, ba in reversed(compared):
        if max(ab["ENTAILMENT"], ba["ENTAILMENT"]) >= config.FEYNMAN_ENTAILMENT_MIN:
            confirmed[a] = confirmed[b] = similarity
    found = [(min(ab["CONTRADICTION"], ba["CONTRADICTION"]), similarity, a, b)
             for (similarity, a, b), ab, ba in compared
             if max(confirmed.get(a, 0.0), confirmed.get(b, 0.0)) < similarity - config.FEYNMAN_CONTRADICTION_MARGIN]
    found = [f for f in found if f[0] >= config.SOURCE_CONTRADICTION_MIN]
    if not found:
        return None
    confidence, _, a, b = max(found, key=lambda f: f[0] * f[1])
    return {"sentence_a": a, "sentence_b": b, "confidence": round(confidence, 3)}
