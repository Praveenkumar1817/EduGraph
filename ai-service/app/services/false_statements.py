"""Turns a sentence of the notes into one that the notes contradict, for quiz questions.

Putting another name into a true sentence does not make it false: "Quick Sort is a divide and conquer algorithm" is as
true of Merge Sort. Only the opposite of what the notes say is certain to contradict them, so that is all this does. It
returns None whenever the opposite is not certain, for example for "may", "some" or a condition.
"""
import re
from typing import Optional

# "Some pages are shared" and "Some pages are not shared" can both be true, and so can sentences about a possibility.
_NOT_CERTAIN = re.compile(
    r"\b(?:some|sometimes|often|usually|typically|generally|mostly|many|most|few|may|might|could|should|would|"
    r"unless|if|except|almost|but|also|therefore|no|none|nothing|nor|neither|never|only|not|n't|without)\b|n't\b|\?",
    re.IGNORECASE,
)
# The first verb of a sentence that opens like this belongs to a clause, not to what the sentence claims
_NO_PLAIN_SUBJECT = re.compile(
    r"^(?:if|when|whenever|while|although|though|because|since|after|before|as|once|until|unlike|like|for|to|in|on|at|"
    r"by|with|from|under|during|both|all|every|each|any|there|here|what|which|who|how|why|where|another|one)\b",
    re.IGNORECASE,
)
_CLAUSE = re.compile(r"[,;:()\"]|\b(?:that|which|who|whose|where|when|while|because|and|but)\b", re.IGNORECASE)
_VERBS = {
    "chooses": "choose", "compares": "compare", "decides": "decide", "finds": "find", "happens": "happen",
    "opens": "open", "organizes": "organize", "tells": "tell",
    "allocates": "allocate", "allows": "allow", "assigns": "assign", "avoids": "avoid", "checks": "check",
    "combines": "combine", "connects": "connect", "consists": "consist", "contains": "contain", "controls": "control",
    "converts": "convert", "creates": "create", "defines": "define", "delivers": "deliver", "depends": "depend",
    "describes": "describe", "divides": "divide", "enables": "enable", "encrypts": "encrypt", "ensures": "ensure",
    "establishes": "establish", "gives": "give", "guarantees": "guarantee", "handles": "handle", "has": "have",
    "helps": "help", "hides": "hide", "holds": "hold", "improves": "improve", "includes": "include", "keeps": "keep",
    "lets": "let", "maintains": "maintain", "makes": "make", "manages": "manage", "maps": "map", "means": "mean",
    "moves": "move", "needs": "need", "occurs": "occur", "performs": "perform", "prevents": "prevent",
    "protects": "protect", "provides": "provide", "reads": "read", "reduces": "reduce", "refers": "refer",
    "removes": "remove", "replaces": "replace", "represents": "represent", "requires": "require",
    "resolves": "resolve", "returns": "return", "runs": "run", "selects": "select", "sends": "send",
    "shares": "share", "sorts": "sort", "speeds": "speed", "splits": "split", "stores": "store", "supports": "support",
    "takes": "take", "transfers": "transfer", "translates": "translate", "uses": "use", "works": "work",
    "writes": "write",
}
_MAIN_VERB = re.compile(rf"\b(?:(?P<be>is|are|was|were|can|must|will)|(?P<verb>{'|'.join(_VERBS)}))\b")
# "IP gives each device an address and moves packets": with only the first half negated, this is hard to read
_SECOND_CLAIM = re.compile(
    rf",(?: and)? the\b|\b(?:and|so|because)\b(?:\s+[\w-]+){{0,2}}?\s+(?:is|are|was|were|can|must|will|proves|trades|{'|'.join(_VERBS)})\b")
_MAX_SUBJECT_WORDS = 7


def contradiction_of(statement: str) -> Optional[str]:
    """The statement with its main verb negated, or None if that might be true as well."""
    statement = statement.strip()
    if _NOT_CERTAIN.search(statement) or _NO_PLAIN_SUBJECT.match(statement):
        return None
    for match in _MAIN_VERB.finditer(statement):
        subject = statement[:match.start()]
        if not subject.strip():
            return None
        if _CLAUSE.search(subject) or len(subject.split()) > _MAX_SUBJECT_WORDS:
            return None
        rest = statement[match.end():]
        if _SECOND_CLAIM.search(rest):
            return None
        if match["be"]:
            negated = "cannot" if match["be"] == "can" else f"{match['be']} not"
        else:
            # "The process uses are ...": a noun, or a verb whose subject is not clear
            if re.match(r"\s*(?:is|are|was|were|can|must|will|of)\b", rest):
                continue
            negated = f"does not {_VERBS[match['verb']]}"
        return f"{subject}{negated}{rest}"
    return None
