"""The HTTP API with the real local models, with and without Ollama."""
import json
import socket
import time

import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.routes import recommendation_routes
from app.services import embedding_service as embedding_module
from app.services import feynman_service
from app.services.false_statements import contradiction_of
from app.services.ollama_client import OllamaClient

NOTES = (
    "A deadlock is a state in which each process waits for a resource held by another process. "
    "Deadlock requires mutual exclusion, hold and wait, no preemption, and circular wait. "
    "The banker's algorithm avoids deadlock by refusing requests that lead to an unsafe state."
)
CHUNK = {"chunkId": "c1", "resourceId": "r1", "resourceTitle": "OS Notes", "pageNumber": 3, "content": NOTES}
QUIZ = {"conceptId": "deadlock", "conceptName": "Deadlock", "domain": "Operating Systems", "chunks": [CHUNK]}
QUESTION = {"query": "What is a deadlock?", "passages": [{**CHUNK, "score": 0.9}]}


@pytest.fixture(scope="module")
def api():
    client = TestClient(app)
    # Loads the NLI model, which is lazy, so that it is not part of any measurement below.
    client.post("/api/embeddings/nli", json={"text_a": "It rains.", "text_b": "It is wet."}).raise_for_status()
    return client


def use(monkeypatch, client):
    monkeypatch.setattr(recommendation_routes, "ollama_client", client)
    monkeypatch.setattr(embedding_module, "ollama_client", client)


@pytest.fixture
def no_ollama(monkeypatch):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    client = OllamaClient(f"http://localhost:{port}/api/generate", "m")
    client.is_available()  # app.main does this at startup
    use(monkeypatch, client)


class ScriptedOllama:
    def __init__(self, reply):
        self.reply = reply

    def generate(self, prompt, timeout):
        return self.reply


def test_health(api):
    body = api.get("/health").json()
    assert (body["status"], body["dimension"]) == ("UP", 384)


def test_embeddings(api):
    one = api.post("/api/embeddings/generate", json={"text": "binary tree"}).json()
    many = api.post("/api/embeddings/generate-batch", json={"texts": ["binary tree", "hash table"]}).json()
    assert len(one["embedding"]) == 384
    assert [len(e) for e in many["embeddings"]] == [384, 384]
    assert many["embeddings"][0] == pytest.approx(one["embedding"], abs=1e-3)


@pytest.mark.parametrize("path, body", [
    ("/api/embeddings/generate", {"text": "   "}),
    ("/api/embeddings/generate-batch", {"texts": ["ok", " "]}),
    ("/api/recommendations/micro-quiz", {**QUIZ, "chunks": []}),
])
def test_empty_input_is_rejected(api, path, body):
    assert api.post(path, json=body).status_code == 400


@pytest.mark.parametrize("premise, hypothesis, label", [
    ("A man is sleeping on the sofa.", "A man is asleep.", "ENTAILMENT"),
    ("A man is sleeping on the sofa.", "The man is awake and running.", "CONTRADICTION"),
])
def test_nli(api, premise, hypothesis, label):
    assert api.post("/api/embeddings/nli", json={"text_a": premise, "text_b": hypothesis}).json()["label"] == label


def test_semantic_chunking_keeps_all_the_text(api):
    text = "\n\n".join(f"Paragraph {i} about operating systems. {NOTES}" for i in range(6))
    chunks = api.post("/api/embeddings/chunk", json={"text": text, "max_words": 80}).json()["chunks"]
    assert len(chunks) > 1
    assert "\n\n".join(chunks) == text


def test_rerank_returns_the_requested_number(api):
    candidates = [{"id": str(i), "name": n} for i, n in enumerate(["SQL Joins", "SQL Views", "Paging"])]
    body = api.post("/api/recommendations/rerank", json={"candidates": candidates, "top_k": 2}).json()
    assert len({r["id"] for r in body["recommendations"]}) == 2


def test_rerank_keeps_what_it_does_not_use(api):
    candidate = {"id": "1", "name": "Paging", "matchPercent": 73, "difficulty": None, "resourceCount": 2}
    body = api.post("/api/recommendations/rerank", json={"candidates": [candidate]}).json()
    assert candidate.items() <= body["recommendations"][0].items()


def test_wrong_explanation_scores_below_a_right_one(api):
    def score(text):
        body = {**QUIZ, "explanation": text}
        return api.post("/api/recommendations/verify-explanation", json=body).json()["comprehensionScore"]

    right = score("Each process waits for a resource that another process holds, so there is a circular wait.")
    assert right > score("Photosynthesis converts sunlight into chemical energy inside green plant leaves.")


def test_quiz_without_ollama_is_immediate_and_built_from_the_notes(api, no_ollama):
    start = time.perf_counter()
    response = api.post("/api/recommendations/micro-quiz", json=QUIZ)
    seconds = time.perf_counter() - start
    questions = response.json()["questions"]
    assert len(questions) == 3
    for q in questions:
        assert q["options"][q["correctIndex"]].removesuffix("...") in NOTES
    assert seconds < 0.1


def test_answer_without_ollama_is_extractive_and_cited(api, no_ollama):
    body = api.post("/api/embeddings/answer", json=QUESTION).json()
    assert (body["mode"], body["grounded"]) == ("extractive-grounded", True)
    assert "deadlock" in body["answer"].lower()
    assert body["citations"][0]["resourceId"] == "r1"


def test_concepts_without_ollama_come_from_keybert(api, no_ollama):
    concepts = api.post("/api/embeddings/analyze", json={"text": NOTES}).json()["extracted_concepts"]
    assert "Deadlock" in [c["name"] for c in concepts]


def test_quiz_uses_ollama_when_it_answers(api, monkeypatch):
    questions = [{"question": f"Q{i}?", "options": list("abcd"), "correctIndex": i, "explanation": "e", "sourceIndex": 1}
                 for i in range(3)]
    use(monkeypatch, ScriptedOllama("Here you go: " + json.dumps(questions)))
    body = api.post("/api/recommendations/micro-quiz", json=QUIZ).json()
    assert [q["question"] for q in body["questions"]] == ["Q0?", "Q1?", "Q2?"]
    assert body["questions"][0]["resourceId"] == "r1"


def test_malformed_ollama_quiz_falls_back_to_the_notes(api, monkeypatch):
    use(monkeypatch, ScriptedOllama('[{"question": "only one"}]'))
    body = api.post("/api/recommendations/micro-quiz", json=QUIZ).json()
    assert len(body["questions"]) == 3


def test_concepts_use_ollama_when_it_answers(api, monkeypatch):
    use(monkeypatch, ScriptedOllama('["circular wait", "preemption"]'))
    concepts = api.post("/api/embeddings/analyze", json={"text": NOTES}).json()["extracted_concepts"]
    assert [c["name"] for c in concepts] == ["Circular Wait", "Preemption"]


def test_answer_uses_ollama_only_when_the_notes_support_it(api, monkeypatch):
    use(monkeypatch, ScriptedOllama("The banker's algorithm avoids deadlock."))
    assert api.post("/api/embeddings/answer", json=QUESTION).json()["mode"] == "ollama-nli-verified"

    use(monkeypatch, ScriptedOllama("In a deadlock, no process ever waits for any resource."))
    body = api.post("/api/embeddings/answer", json=QUESTION).json()
    assert body["mode"] == "extractive-grounded"
    assert "no process ever waits" not in body["answer"]


def test_study_deck_and_micro_quiz_strip_chrome_and_avoid_canned_distractors(api, no_ollama):
    noisy = (
        "Home Whiteboard Practice Code Selected Reading Quick Guide Resources Discussion "
        + NOTES
        + " Print Page Previous Next Advertisements"
    )
    noisy_chunk = {**CHUNK, "content": noisy}
    quiz_body = api.post("/api/recommendations/micro-quiz", json={**QUIZ, "chunks": [noisy_chunk]}).json()
    deck_body = api.post("/api/recommendations/study-deck", json={**QUIZ, "chunks": [noisy_chunk], "cardCount": 4, "quizCount": 3}).json()

    for q in quiz_body["questions"] + deck_body["quiz"]:
        joined = " ".join([q["question"], *q["options"], q["explanation"]]).lower()
        assert "home whiteboard" not in joined
        assert "quick guide resources discussion" not in joined
        assert "print page previous next advertisements" not in joined
        assert "is deprecated and never appears" not in joined

    for card in deck_body["flashcards"]:
        text = f"{card['front']} {card['back']}".lower()
        assert "home whiteboard" not in text
        assert "print page previous next advertisements" not in text


# --- quiz statements that are wrong, and explanations that are right -------------------------------

def sorting_item(name, content):
    return {"conceptId": name.lower().replace(" ", "-"), "conceptName": name, "domain": "Algorithms",
            "content": content, "resourceTitle": "Sorting", "pageNumber": 2}


SORTS = [
    sorting_item("Quick Sort", "Quick Sort is a divide and conquer algorithm that sorts an array around a pivot element."),
    sorting_item("Merge Sort", "Merge Sort is a divide and conquer algorithm that sorts an array by merging sorted halves."),
]


def test_a_true_false_question_never_calls_a_true_statement_false(api, no_ollama):
    # Positions 5 and 11 of a deck are the ones that ask for "False"
    items = [dict(SORTS[i % 2], conceptId=f"c{i}") for i in range(12)]
    quiz = api.post("/api/recommendations/study-deck", json={"items": items}).json()["quiz"]
    false = [q for q in quiz if q["questionType"] == "TRUE_FALSE" and q["answer"].startswith("False")]
    assert len(false) == 2
    for q in false:
        claim = q["prompt"].split('"')[1]
        source = next(s["content"] for s in SORTS if s["conceptName"] == q["conceptName"])
        assert claim.startswith(f"{q['conceptName']} is not a divide and conquer algorithm")
        nli = api.post("/api/embeddings/nli", json={"text_a": source, "text_b": claim}).json()
        assert nli["label"] == "CONTRADICTION"


def test_wrong_options_do_not_put_another_name_into_a_true_sentence(api, no_ollama):
    for name, other in (("Merge Sort", "Quick Sort"), ("Quick Sort", "Merge Sort")):
        chunk = {**CHUNK, "content": " ".join(s["content"] for s in SORTS)}
        questions = api.post("/api/recommendations/micro-quiz", json={
            "conceptId": "x", "conceptName": name, "domain": "Algorithms", "chunks": [chunk]}).json()["questions"]
        assert len(questions) == 3
        for q in questions:
            assert other not in q["question"]  # its sentence shares only the word "Sort"
            wrong = [o for i, o in enumerate(q["options"]) if i != q["correctIndex"]]
            assert len(set(wrong)) == 3
            assert not any(o.startswith(f"{name} is a divide and conquer") for o in wrong)


@pytest.mark.parametrize("statement, opposite", [
    ("TCP opens a connection with a three-way handshake.", "TCP does not open a connection with a three-way handshake."),
    ("A thread can share memory with other threads.", "A thread cannot share memory with other threads."),
    ("Some pages are shared between processes.", None),      # so some are not
    ("UDP may lose packets on the way.", None),
    ("If the lock is taken, the thread waits.", None),       # the verb belongs to the condition
    ("UDP does not guarantee that packets arrive.", None),
])
def test_only_a_certain_opposite_is_used(statement, opposite):
    assert contradiction_of(statement) == opposite


ACID = (
    "A transaction is a group of database operations that succeeds or fails as one unit. "
    "Atomicity is the ACID property that all operations of a transaction are applied, or none of them is. "
    "Consistency is the ACID property that a transaction takes the database from one valid state to another. "
    "Isolation is the ACID property that transactions do not see the unfinished changes of each other. "
    "Durability is the ACID property that the changes of a committed transaction survive a crash or a power failure."
)


def explain(api, text):
    return api.post("/api/recommendations/verify-explanation", json={
        "conceptId": "acid", "conceptName": "ACID Properties", "explanation": text, "chunks": [{**CHUNK, "content": ACID}]}).json()


def test_a_right_explanation_of_several_parts_is_no_misconception(api):
    body = explain(api, "ACID means atomicity, consistency, isolation and durability. Atomicity means all operations of a "
                        "transaction are applied or none of them. Durability means committed changes survive a crash.")
    assert (body["verdict"], body["misconceptions"]) == ("STRONG", [])
    assert len(body["coveredPoints"]) >= 2


def test_a_wrong_sentence_is_named_together_with_the_source(api):
    body = explain(api, "Atomicity means all operations are applied or none. "
                        "Durability means that committed changes are lost when the power fails.")
    assert body["verdict"] == "MISCONCEPTION_DETECTED"
    assert body["comprehensionScore"] < 0.5
    [misconception] = body["misconceptions"]
    assert "committed changes are lost" in misconception and "survive a crash" in misconception


def test_what_the_notes_do_not_tell_is_reported_as_unverified(api):
    body = explain(api, "The term ACID was coined by Theo Haerder and Andreas Reuter in 1983.")
    assert body["misconceptions"] == [] and body["verdict"] != "STRONG"
    assert len(body["unverifiedPoints"]) == 1


# --- two sources that disagree ---------------------------------------------------------------------

UDP_NOTES = ("UDP is a connectionless protocol of the transport layer. It sends packets without a handshake. "
             "UDP does not guarantee that packets arrive, and it does not put them in order.")


@pytest.mark.parametrize("a, b, words", [
    (UDP_NOTES, "UDP is a connection-oriented protocol of the transport layer. It is used by many games.",
     ("connectionless", "connection-oriented")),
    (ACID, "Transactions matter. Durability means that the changes of a committed transaction are lost after a crash.",
     ("survive a crash", "lost after a crash")),
    # A heading above the text, and "may be applied even if others fail" next to it, which the model takes for durability
    ("ACID Properties\n" + ACID, "ACID Properties\nAtomicity means that some operations of a transaction may be applied even if the "
     "others fail.\nDurability means that the changes of a committed transaction are lost after a crash or a power failure.",
     ("survive a crash", "lost after a crash")),
])
def test_two_sources_that_disagree_are_found_with_their_sentences(api, a, b, words):
    body = api.post("/api/embeddings/contradiction", json={"text_a": a, "text_b": b}).json()
    assert body["label"] == "CONTRADICTION" and body["confidence"] >= 0.97
    assert words[0] in body["sentence_a"] and words[1] in body["sentence_b"]


@pytest.mark.parametrize("a, b", [
    (UDP_NOTES, "The User Datagram Protocol (UDP) is a communication protocol used to send messages to other hosts. "
                       "UDP is suitable for purposes where error checking is not necessary."),
    (UDP_NOTES, "TCP is a reliable, connection-oriented protocol of the transport layer. TCP puts the bytes in order."),
    ("DNS translates a name such as example.com into an IP address.",
     "A DNS name server is a server that stores the DNS records for a domain."),
    ("HTTP is the protocol of the web.", "HTTPS creates a secure channel over an insecure network."),
    (UDP_NOTES, "see page 3"),
])
def test_two_sources_that_only_differ_are_no_conflict(api, a, b):
    body = api.post("/api/embeddings/contradiction", json={"text_a": a, "text_b": b}).json()
    assert body == {"label": "NEUTRAL", "confidence": 0.0, "sentence_a": None, "sentence_b": None}


def test_a_heading_can_be_left_out_of_the_sentence_below_it():
    facts = feynman_service.extract_facts([{"content": "Old handout\n\nUDP\nUDP is a connectionless protocol.\n\nThread\nIt is a part of a process."}], drop_headings=True)
    assert [f.text for f in facts] == ["UDP is a connectionless protocol.", "Thread It is a part of a process."]
