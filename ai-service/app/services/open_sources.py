"""The public sources that a role is researched in: current job postings and an encyclopedia.

Only the official interfaces of a fixed set of hosts are used, never an address from a request, so nobody can point this
service at another server. Answers are kept for a day, which is also what the sources ask for. What is sent is the role
or the name of a skill, and nothing about the student.
"""
import html
import json
import logging
import re
import threading
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from typing import Callable, Dict, List, Optional, Sequence, Tuple, TypeVar
from urllib.parse import urlencode, urlsplit

from app import config

logger = logging.getLogger(__name__)
T = TypeVar("T")

JOBS, WIKIPEDIA = "https://himalayas.app/jobs/api/search", "https://en.wikipedia.org/w/api.php"
JOBS_NAME, JOBS_HOME = "Himalayas", "https://himalayas.app"
WIKIPEDIA_NAME, WIKIPEDIA_LICENCE = "Wikipedia", "CC BY-SA 4.0"
_HEADERS = {"User-Agent": "EduGraph/1.0 (educational project)", "Accept": "application/json"}
_MAX_BYTES = 8_000_000
_TITLES_PER_REQUEST = 50
_MAX_CACHED = 400
_LONGEST_WAIT = 8.0


class SourceUnavailable(Exception):
    """An open source could not be reached. The message is for the student."""


@dataclass(frozen=True)
class Posting:
    title: str
    company: str
    url: str
    text: str


@dataclass(frozen=True)
class Article:
    title: str
    description: str
    url: str


# --- access ---------------------------------------------------------------------------------------

_cache: Dict[str, Tuple[float, dict]] = {}
_guard = threading.Lock()
_turn = {WIKIPEDIA: threading.Lock(), JOBS: threading.Semaphore(2)}  # Wikipedia asks for one request after the other


def _get(url: str, params: dict, who: str) -> dict:
    address = f"{url}?{urlencode(params)}"
    with _guard:
        known = _cache.get(address)
    if known and time.monotonic() - known[0] < config.OPEN_SOURCES_TTL:
        return known[1]
    if not config.OPEN_SOURCES_ENABLED:
        raise SourceUnavailable("Looking up roles on the web is switched off")
    headers = dict(_HEADERS)
    if url == JOBS and config.HIMALAYAS_API_KEY:
        headers["Authorization"] = f"Bearer {config.HIMALAYAS_API_KEY}"
    try:
        with _turn[url]:
            body = _read(address, headers)
        if len(body) > _MAX_BYTES:
            raise ValueError("too large")
        answer = json.loads(body)
        if not isinstance(answer, dict):
            raise ValueError("not an object")
    except (OSError, ValueError) as exc:  # URLError and timeouts are OSErrors
        logger.warning("%s could not be read: %s", who, exc.code if isinstance(exc, urllib.error.HTTPError) else type(exc).__name__)
        if known:
            return known[1]  # yesterday's answer is better than none
        busy = isinstance(exc, urllib.error.HTTPError) and exc.code == 429
        raise SourceUnavailable(f"{who} {'is receiving too many requests' if busy else 'could not be reached'}. Please try again later") from exc
    with _guard:
        if len(_cache) >= _MAX_CACHED:
            _cache.pop(min(_cache, key=lambda k: _cache[k][0]))
        _cache[address] = (time.monotonic(), answer)
    return answer


def _read(address: str, headers: dict) -> bytes:
    """One request, repeated once if the source asks to wait for a moment."""
    for attempt in (1, 2):
        try:
            with urllib.request.urlopen(urllib.request.Request(address, headers=headers), timeout=config.OPEN_SOURCES_TIMEOUT) as reply:
                if urlsplit(reply.url).hostname != urlsplit(address).hostname:
                    raise ValueError("redirected to another host")
                return reply.read(_MAX_BYTES + 1)
        except urllib.error.HTTPError as exc:
            wait = exc.headers.get("Retry-After", "") if exc.headers else ""
            seconds = float(wait) if wait.isdigit() else 2.0
            if attempt == 2 or exc.code not in (429, 503) or seconds > _LONGEST_WAIT:
                raise
            time.sleep(seconds)
    raise AssertionError("unreachable")


def _together(calls: Sequence[Callable[[], T]]) -> List[T]:
    if len(calls) <= 1:
        return [c() for c in calls]
    with ThreadPoolExecutor(max_workers=4) as pool:
        return [f.result() for f in [pool.submit(c) for c in calls]]


# --- job postings ---------------------------------------------------------------------------------

def plain_text(markup: str) -> str:
    """The text of a posting with its headings and bullet points, which say what is required."""
    text = re.sub(r"<(script|style)\b.*?</\1\s*>", " ", markup, flags=re.IGNORECASE | re.DOTALL)
    text = re.sub(r"<h[1-6][^>]*>(.*?)</h[1-6]\s*>", lambda m: "\n## " + " ".join(re.sub(r"<[^>]+>", "", m.group(1)).split()) + "\n", text, flags=re.IGNORECASE | re.DOTALL)
    text = re.sub(r"<li[^>]*>", "\n- ", text, flags=re.IGNORECASE)
    text = re.sub(r"<br\s*/?>|</?(?:p|div|ul|ol|li|tr|table|section)\b[^>]*>", "\n", text, flags=re.IGNORECASE)
    text = re.sub(r"[ \t\xa0]+", " ", html.unescape(re.sub(r"<[^>]+>", "", text)))
    return re.sub(r"\n- *\n+", "\n- ", re.sub(r"\n\s*\n+", "\n", text)).strip()


def postings(query: str, pages: int = 1) -> List[Posting]:
    """Current postings that a search finds, best match first."""
    found: Dict[str, Posting] = {}
    for answer in _together([lambda p=p: _get(JOBS, {"q": query, "page": p}, "The job board") for p in range(1, pages + 1)]):
        for job in answer.get("jobs") or []:
            title, company, url, text = (job.get(k) for k in ("title", "companyName", "guid", "description"))
            if all(isinstance(v, str) and v.strip() for v in (title, company, url, text)) and urlsplit(url).hostname == urlsplit(JOBS).hostname:
                found.setdefault(url, Posting(" ".join(title.split())[:200], " ".join(company.split())[:200], url, plain_text(text)))
    return list(found.values())


def postings_for_all(queries: Sequence[str]) -> List[Posting]:
    return list({p.url: p for some in _together([lambda q=q: postings(q) for q in queries]) for p in some}.values())


# --- encyclopedia ---------------------------------------------------------------------------------

def articles(names: Sequence[str]) -> Dict[str, Article]:
    """The articles that have these names, also by a redirect. Names without one and ambiguous names are left out."""
    names = [n for n in dict.fromkeys(names) if n and not re.search(r"[|#<>\[\]{}]", n)]
    batches = [names[i:i + _TITLES_PER_REQUEST] for i in range(0, len(names), _TITLES_PER_REQUEST)]
    found: Dict[str, Article] = {}
    answers = _together([lambda b=b: _get(WIKIPEDIA, {"action": "query", "format": "json", "formatversion": 2, "redirects": 1, "prop": "description|pageprops|info",
                                                       "inprop": "url", "titles": "|".join(b)}, "Wikipedia") for b in batches])
    for batch, answer in zip(batches, answers):
        query = answer.get("query") or {}
        moved = {m["from"]: m["to"] for kind in ("normalized", "redirects") for m in query.get(kind) or []}
        pages = {p["title"]: p for p in query.get("pages") or [] if not p.get("missing") and not p.get("invalid") and "disambiguation" not in (p.get("pageprops") or {})}
        for name in batch:
            title = name
            for _ in range(3):
                title = moved.get(title, title)
            page = pages.get(title)
            if page and page.get("fullurl"):
                found[name] = Article(title, page.get("description") or "", page["fullurl"])
    return found


# Parts of an article that say nothing about the subject itself
_ASIDE = re.compile(r"^(?:see also|references|notes?|citations?|footnotes|further reading|external links|bibliography|sources|history|etymology|origins?|reception|criticism|"
                    r"in popular culture|awards|versions?|release history|version history|adoption|market.*|vendors.*|list of .*|notable .*)$", re.IGNORECASE)


def article_text(title: str) -> Optional[str]:
    """The text of an article without its history and its lists of literature, cut at a whole paragraph."""
    query = _get(WIKIPEDIA, {"action": "query", "format": "json", "formatversion": 2, "prop": "extracts", "explaintext": 1, "exsectionformat": "wiki", "titles": title}, "Wikipedia").get("query") or {}
    raw = next((p.get("extract") for p in query.get("pages") or [] if p.get("extract")), None)
    if not raw:
        return None
    kept, words, skipped = [], 0, 0
    for line in raw.splitlines():
        heading = re.fullmatch(r"(={2,6})\s*(.+?)\s*\1", line.strip())
        if heading:
            depth = len(heading.group(1))
            if skipped and depth > skipped:
                continue
            skipped = depth if _ASIDE.match(heading.group(2)) else 0
            if not skipped:
                kept.append(f"\n{heading.group(2)}\n")
        elif line.strip() and not skipped and "\\displaystyle" not in line:
            words += len(line.split())
            if words > config.STUDY_PAGE_MAX_WORDS and kept:
                break
            kept.append(line.strip())
    while kept and kept[-1].startswith("\n"):  # a heading without its text
        kept.pop()
    return re.sub(r"\n{3,}", "\n\n", "\n".join(kept)).strip() or None
