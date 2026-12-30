"""The HTTP API with the real local models, with and without Ollama."""
import json
import socket
import time

import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.routes import recommendation_routes
from app.services import embedding_service as embedding_module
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
