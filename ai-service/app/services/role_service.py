"""Researches a role: what current postings ask for, and where the skills behind it can be read up.

There is no list of roles. A role is searched for in current postings, each posting is read by the rules for job
descriptions, and what counts is in how many of them something is asked for. Skills that the catalogue does not know
are found by their use: terms that are common in these postings, rare in postings for other jobs, and the subject of an
encyclopedia article about something that one can learn.
"""
import re
from collections import Counter, defaultdict
from dataclasses import dataclass
from typing import Dict, List, Optional, Sequence, Set, Tuple

from app import config
from app.knowledge import competencies as catalog
from app.knowledge.competencies import Competency, alias_pattern
from app.services import job_description_service as jd
from app.services import open_sources
from app.services.embedding_service import embedding_service
from app.services.open_sources import Article, Posting

MIN_POSTINGS = 5
_MAX_POSTINGS = 40
_PER_COMPANY = 2
_PAGES = 2
# In how many of the postings a skill has to be asked for
EXPECTED, REQUIRED, COMMON, OCCASIONAL = 0.50, 0.30, 0.25, 0.15
_MAX_COMPETENCIES = 18
_MAX_DISCOVERED = 10
_QUOTES = 3
_MAX_LOOKUPS = 100
# A hint such as "problem solving" only counts for a skill that this share of the postings also names
_NAMED_MIN = 0.10
# A single word is a name if it is hardly ever written as a common one: "Figma", not "Security"
_COMMON_WORD = 0.2
# How much more common a term is than in postings for other jobs
_LIFT = 4
_OTHER_JOBS = ("manager", "sales", "designer", "nurse", "writer", "customer support", "finance")

DISCOVERED = "skill-"
DISCOVERED_ID = re.compile(r"skill-[a-z0-9-]{1,50}")

_EDGE = frozenset("""a about across all also an and any are as at be been being both but by can each etc every for from get good great has have how in including into is it its
 job like more most must new non of on one or other our out over own per role such than that the their them these they this those through to under up use used using via we what when where which while who
 why will with within without work working you your strong solid excellent deep proven experience experienced years year knowledge skills skill ability understanding team teams
 related relevant preferred required plus various multiple""".split())
_OCCUPATION = re.compile(r"\b(?:engineers?|analysts?|developers?|managers?|scientists?|architects?|administrators?|specialists?|consultants?|designers?|officers?|leads?|teams?|companies|company)$", re.IGNORECASE)
_NAME = re.compile(r"(?<=[a-z,(/;:] )[A-Z][\w+#.-]*|(?<=[(/])[A-Z][\w+#.-]+|\b(?:[A-Z][a-z]*){2,}\b|\b[A-Z][A-Z0-9]+\b")
# A description such as "International standards organization": there is nothing to explain about it in an interview. The same goes for a book
_BODY = re.compile(r"\b(?:organi[sz]ations?|associations?|agency|agencies|laboratory|institutes?|company|companies|corporation|certifications?|certificates?|credentials?|university|website|magazine|books?)$", re.IGNORECASE)
_HEAD_END = re.compile(r"[,;:(]|\b(?:of|for|in|that|to|by|on|from|which|with|based|founded|granted|issued|offered)\b", re.IGNORECASE)
_SENSES = ("software", "programming language", "computing")

_LEARNABLE = ("A technical method or practice that professionals apply", "A software tool, platform or framework", "A technical standard, protocol or interface",
              "A field of technical knowledge", "A programming language", "A concept of computing or engineering", "A security practice", "A method of data analysis")
_NOT_LEARNABLE = ("An academic degree or school subject", "A benefit for employees, such as leave or insurance", "A law about employment and discrimination", "A company or manufacturer",
                  "A city, country or region", "A person, film, sport or work of art", "A personal characteristic such as marital status or origin", "A physical material or everyday object",
                  "A job title or occupation", "A government agency or international organization", "General ability of the mind")


@dataclass(frozen=True)
class _Term:
    name: str
    postings: Tuple[int, ...]  # which of the postings
    article: Article


# --- the role -------------------------------------------------------------------------------------

def _words(text: str) -> List[str]:
    return re.findall(r"[a-z0-9+#]+", text.lower())


def _core(role: str) -> Set[str]:
    """What a role is about, without how experienced one has to be: "Senior Backend Developer (m/f/d)" """
    plain = re.sub(r"\(.*?\)", " ", jd.SENIOR.sub(" ", jd.FRESHER.sub(" ", role)))
    return {w for w in _words(plain) if w not in _EDGE and len(w) > 1}


def relevant_postings(role: str) -> List[Posting]:
    """Current postings with a title that fits the role, not too many of the same company."""
    core = _core(role) or set(_words(role))
    subject = {w for w in core if not _OCCUPATION.fullmatch(w)} or core  # "backend" says more than "developer"
    companies: Counter = Counter()
    chosen = []
    for p in open_sources.postings(" ".join(w for w in role.split() if w)[:100], _PAGES):
        title = " ".join(_words(p.title))
        # Titles write the same word in more than one way: "back end", "analytics"
        if any(w[:max(4, len(w) - 3)] in title.replace(" ", "") if len(w) > 4 else w in title.split() for w in subject) and companies[p.company.lower()] < _PER_COMPANY:
            companies[p.company.lower()] += 1
            chosen.append(p)
    return chosen[:_MAX_POSTINGS]


def _phrases(text: str) -> Set[str]:
    """Runs of one to three words that could be the name of something."""
    found = set()
    for part in re.split(r"[,;:()/•|\"“”]|\s[-–—]\s|[.!?](?:\s|$)|\b(?:and|or)\b", text):
        words = [w.strip(".'-&") for w in re.findall(r"[A-Za-z][\w+#.&'-]*", part)]
        for n in (1, 2, 3):
            for i in range(len(words) - n + 1):
                run = words[i:i + n]
                if run[0].lower() not in _EDGE and run[-1].lower() not in _EDGE and all(len(w) > 1 for w in run) and (n > 1 or len(run[0]) > 2):
                    found.add(" ".join(run))
    return found


def _vocabulary(postings: Sequence[Posting]) -> Tuple[Dict[str, Set[int]], Dict[str, Counter]]:
    """In which postings each phrase is asked for, and how it is written. Degrees and texts about the company do not count."""
    where: Dict[str, Set[int]] = defaultdict(set)
    written: Dict[str, Counter] = defaultdict(Counter)
    for n, p in enumerate(postings):
        for s in jd.read_statements(p.text):
            if s.section == jd.COMPANY or jd._DEGREE.search(s.text):
                continue
            names = {w.strip(".-").lower() for w in _NAME.findall(s.text)}
            for phrase in _phrases(s.text):
                key = phrase.lower()
                if " " in key or key in names:
                    where[key].add(n)
                    written[key][phrase] += 1
                elif phrase == key:  # how often a word is an ordinary one tells whether it is a name elsewhere
                    written[key][phrase] += 1
    return where, written


def _margins(articles: Dict[str, Article]) -> Dict[str, float]:
    """How much closer each article is to something one can learn than to a benefit, a degree, a company or a place."""
    if not articles:
        return {}
    names = list(articles)
    vectors = embedding_service.generate_embeddings([*_LEARNABLE, *_NOT_LEARNABLE, *(f"{n}: {articles[n].description}" for n in names)])
    good, bad = vectors[:len(_LEARNABLE)], vectors[len(_LEARNABLE):len(_LEARNABLE) + len(_NOT_LEARNABLE)]
    return {n: max(embedding_service._cosine(v, g) for g in good) - max(embedding_service._cosine(v, b) for b in bad)
            for n, v in zip(names, vectors[len(good) + len(bad):])}


def _is_body(description: str) -> bool:
    """Whether an article is about an organization or a certificate and not about a skill."""
    head = _HEAD_END.split(description, maxsplit=1)[0].strip()
    return bool(_BODY.search(head)) and not description.lower().startswith("organization of ")  # the act, as in "Organization of data"


def resolve(names: Sequence[str]) -> Dict[str, Article]:
    """The articles about the subjects that these names have in a job, not about the film or the metal of the same name."""
    names = list(dict.fromkeys(names))
    variants = {n: [n, *(f"{n} ({s})" for s in _SENSES)] if " " not in n else [n] for n in names}
    found = open_sources.articles([v for vs in variants.values() for v in vs])
    described = {v: a for v, a in found.items() if a.description and not _is_body(a.description)}
    margins = _margins(described)
    result = {}
    for name in names:
        best = max(variants[name], key=lambda v: margins.get(v, -1.0))
        if margins.get(best, -1.0) >= config.ROLE_SKILL_MARGIN_MIN:
            result[name] = described[best]
    return result


def _discover(role: str, postings: Sequence[Posting]) -> List[_Term]:
    where, written = _vocabulary(postings)
    others = open_sources.postings_for_all(_OTHER_JOBS)
    elsewhere, _ = _vocabulary(others)
    total, core = len(postings), _core(role)
    candidates = []
    for key, at in where.items():
        share = len(at) / total
        if len(at) < 3 or share < OCCASIONAL or share < _LIFT * (len(elsewhere.get(key, ())) + 0.5) / max(1, len(others)):
            continue
        name = written[key].most_common(1)[0][0]
        if " " not in key and written[key][key] > _COMMON_WORD * sum(written[key].values()):
            continue
        if set(_words(key)) <= core or _OCCUPATION.search(name) or any(p.search(name) for c in catalog.COMPETENCIES for p in c.patterns):
            continue
        candidates.append((len(at), name, key))
    candidates.sort(key=lambda c: (-c[0], -len(c[1]), c[1]))
    names = {name: key for _, name, key in candidates[:_MAX_LOOKUPS]}
    known = {c.name.lower() for c in catalog.COMPETENCIES} | {a.lstrip("=").lower() for c in catalog.COMPETENCIES for a in c.aliases}
    by_title: Dict[str, Tuple[str, Set[int], Article]] = {}
    found = resolve(list(names))
    for name, article in found.items():
        at = where[names[name]]
        if any(o != name and re.search(rf"(?<!\w){re.escape(name)}(?!\w)", o, re.IGNORECASE) and len(where[names[o]] & at) > 0.6 * len(at) for o in found):
            continue  # "Power" is only a part of "Power BI"
        if article.title.lower() in known or set(_words(article.title)) <= core:
            continue
        first = by_title.get(article.title)  # "SIEM" and "security information and event management" are one skill
        by_title[article.title] = (first[0] if first else name, (first[1] if first else set()) | at, article)
    terms = [_Term(name, tuple(sorted(at)), article) for name, at, article in by_title.values()]
    terms.sort(key=lambda t: (-len(t.postings), t.name))
    return terms[:_MAX_DISCOVERED]


# --- the profile ----------------------------------------------------------------------------------

def _class(asked: float, required: float) -> Optional[Tuple[str, float]]:
    if asked >= EXPECTED or required >= REQUIRED:
        return jd.MANDATORY, round(max(asked, required), 2)
    if asked >= COMMON:
        return jd.STRONG, round(max(0.5, asked), 2)
    return (jd.WEAK, round(asked, 2)) if asked >= OCCASIONAL else None


def _slug(name: str) -> str:
    return DISCOVERED + (re.sub(r"[^a-z0-9]+", "-", name.lower().replace("+", " plus ").replace("#", " sharp ")).strip("-") or "x")[:50].strip("-")


def discovered(name: str, description: str = "", more: Sequence[str] = ()) -> Competency:
    """A skill that postings ask for and the catalogue does not know. It can be explained and applied in an interview."""
    aliases = tuple(dict.fromkeys(n for n in (name, *more) if n))
    name = name if name != name.lower() else name[:1].upper() + name[1:]
    return Competency(_slug(name), name, "ROLE", description or f"{name}, as current postings ask for it", aliases,
                      (catalog.CONCEPT, catalog.EXPLAIN, catalog.APPLY), concepts=(name,), patterns=tuple(alias_pattern(a) for a in aliases))


def analyse(role: str) -> Tuple[dict, Dict[str, Competency]]:
    """The requirements of a role in the form of an analysed job description, and the skills that the catalogue does not have.

    Raises ValueError if there are too few postings to say anything, and SourceUnavailable if they cannot be read.
    """
    role = " ".join(role.split())
    postings = relevant_postings(role)
    if len(postings) < MIN_POSTINGS:
        raise ValueError((f"Only {len(postings)} current posting{'s' if len(postings) > 1 else ''} fit \"{role}\", which is too few to say what the role needs. " if postings
                          else f"No current posting fits \"{role}\". ") +
                         "Try a more common name for it, or paste a job description")
    total = len(postings)

    # The rules read every posting by itself; a hint that is weak in one posting is no statement about the role
    asked: Dict[str, Dict[int, jd.Finding]] = defaultdict(dict)
    required: Dict[str, Set[int]] = defaultdict(set)
    competencies = dict(catalog.BY_ID)
    for n, p in enumerate(postings):
        findings, _ = jd.find(jd.read_statements(p.text), "")
        for f in sorted(findings, key=lambda f: (jd.CLASSES.index(f.classification), -f.confidence)):
            if f.classification != jd.WEAK:
                asked[f.competency.id].setdefault(n, f)
                if f.classification == jd.MANDATORY:
                    required[f.competency.id].add(n)
    extra: Dict[str, Competency] = {}
    limitation = None
    try:
        terms = _discover(role, postings)
    except open_sources.SourceUnavailable as exc:  # the profile is still useful without them
        terms, limitation = [], f"Special tools and methods of this role are missing for now. {exc}."
    for term in terms:
        c = discovered(term.name, term.article.description, [term.article.title])
        if c.id in extra:
            continue
        extra[c.id] = competencies[c.id] = c
        for n in term.postings:
            for s in jd.read_statements(postings[n].text):
                if s.section != jd.COMPANY and c.patterns[0].search(s.text):
                    classification, confidence = jd.classify(s.text, s.section)
                    asked[c.id][n] = jd.Finding(c, s, classification, confidence, "POSTINGS", term.name, classification in (jd.MANDATORY, jd.PREFERRED))
                    if classification == jd.MANDATORY:
                        required[c.id].add(n)
                    break

    core_titles = [c.id for c in catalog.COMPETENCIES if any(p.search(role) for p in c.patterns)]
    rows = []
    for cid, at in asked.items():
        if cid not in core_titles and sum(f.method != "IMPLIED" for f in at.values()) < _NAMED_MIN * total:
            continue
        kind = _class(len(at) / total, len(required[cid]) / total)
        if not kind and cid in core_titles:
            kind = jd.STRONG, 0.6
        if kind:
            rows.append((cid, at, *kind))
    rows.sort(key=lambda r: (jd.CLASSES.index(r[2]), -len(r[1]), r[0]))
    rows = rows[:_MAX_COMPETENCIES]
    if not any(r[2] != jd.WEAK for r in rows):
        raise ValueError(f"The {total} current postings for \"{role}\" have too little in common to say what the role needs. Try a more specific name for it")

    requirements, result = [], []
    for cid, at, classification, confidence in rows:
        ids = []
        ranked = sorted(at.items(), key=lambda i: (jd.CLASSES.index(i[1].classification), not 6 <= len(i[1].statement.text.split()) <= 40, i[0]))
        for n, f in ranked[:_QUOTES]:
            requirements.append({**jd._requirement(len(requirements) + 1, f.statement, competencyId=cid, classification=f.classification, confidence=f.confidence, method=f.method,
                                                   evidence=f.evidence, explicit=f.explicit, category="COMPETENCY"),
                                 "text": f.statement.text[:600], "sourceName": f"{postings[n].company}, {postings[n].title}", "sourceUrl": postings[n].url})
            ids.append(requirements[-1]["id"])
        c = competencies[cid]
        result.append({**catalog.as_dict(c), "classification": classification, "confidence": confidence, "requirementIds": ids, "mentions": len(at), "inTitle": cid in core_titles,
                       "specific": False, "namedAs": list(dict.fromkeys(f.evidence for f in at.values() if f.method != "IMPLIED"))[:8], "standing": False,
                       "postings": len(at), "requiredIn": len(required[cid])})
    chosen = {c["id"] for c in result}
    result += [{**catalog.as_dict(catalog.BY_ID[cid]), "classification": jd.WEAK, "confidence": 0.3, "requirementIds": [], "mentions": 0, "inTitle": False, "specific": False,
                "namedAs": [], "standing": True} for cid in catalog.STANDING if cid not in chosen]

    if jd.FRESHER.search(role) or jd.SENIOR.search(role):
        level, reason = jd.target_level(role, None)
    else:
        level, reason = catalog.INTERMEDIATE, "The role names no seniority, so this is the level in between."
    return ({"requirements": requirements, "competencies": result, "experience": None, "targetLevel": level, "targetLevelReason": reason, "extractor": "POSTINGS",
             "statementCount": total,
             "research": {"role": role, "source": open_sources.JOBS_NAME, "sourceUrl": open_sources.JOBS_HOME, "postings": total, "limitation": limitation,
                          "examples": [{"title": p.title, "company": p.company, "url": p.url} for p in postings[:10]]}},
            {cid: c for cid, c in extra.items() if cid in chosen})


# --- study pages ----------------------------------------------------------------------------------

def study_pages(name: str, concepts: Sequence[str], exclude: Sequence[str] = (), limit: int = 1) -> List[dict]:
    """Texts to read up on a skill, each about one of its concepts. An empty list if there is no article that clearly is about it."""
    # What a competency is called can be a list: "Databases and SQL", "JavaScript / TypeScript"
    wanted = list(dict.fromkeys([name, *(p for p in re.split(r"\s*/\s*|\s+and\s+", name) if p != name), *concepts]))[:12]
    pages, taken = [], {u.split("#")[0] for u in exclude}
    resolved = resolve(wanted)
    for concept in wanted:
        article = resolved.get(concept)
        if not article or article.url in taken:
            continue
        text = open_sources.article_text(article.title)
        if not text or len(text.split()) < 150:
            continue
        taken.add(article.url)
        pages.append({"concept": concept, "title": article.title, "url": article.url, "description": article.description, "source": open_sources.WIKIPEDIA_NAME,
                      "licence": open_sources.WIKIPEDIA_LICENCE, "text": text})
        if len(pages) >= limit:
            break
    return pages
