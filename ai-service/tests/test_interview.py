"""Interview prep: questions with and without Ollama, and the rubric on scripted and on the real models."""
import json
import logging
import time

import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.services import feynman_service, interview_service
from app.services.interview_service import rubric

QUESTIONS, ANSWERS = "/api/interview/generate-questions", "/api/interview/evaluate-answer"
client = TestClient(app)


def chunk(content, chunk_id="c1", page=3, title="OS Notes"):
    return {"chunkId": chunk_id, "resourceId": "r1", "resourceTitle": title, "pageNumber": page, "content": content}


DEFINITION = "A deadlock is a situation in which two or more processes wait for each other forever."
CONDITIONS = ("A deadlock occurs only if mutual exclusion, hold and wait, no preemption and circular wait hold at "
              "the same time.")
PREVENTION = "A deadlock can be prevented by breaking one of the four conditions."
STARVATION = "Unlike starvation, a deadlock never resolves by itself."
RECOVERY = "When a deadlock is detected, the operating system can terminate a process or preempt a resource."
DEADLOCK = [chunk(" ".join([DEFINITION, CONDITIONS, PREVENTION, STARVATION, "This tutorial explains the deadlock."])),
            chunk(RECOVERY, "c2", 7)]


class Ollama:
    """Stands in for the client: `replies` are given in order, and it is absent when there are none."""
    def __init__(self, *replies):
        self.replies, self.prompts = list(replies), []

    def is_available(self):
        return bool(self.replies)

    def generate(self, prompt, timeout):
        assert timeout <= 20
        self.prompts.append(prompt)
        return self.replies.pop(0) if self.replies else ""


@pytest.fixture(autouse=True)
def offline(monkeypatch):
    """No test may depend on whether Ollama happens to run here."""
    monkeypatch.setattr(interview_service, "ollama_client", Ollama())


def use(monkeypatch, *replies):
    ollama = Ollama(*replies)
    monkeypatch.setattr(interview_service, "ollama_client", ollama)
    return ollama


def ask(chunks=DEADLOCK, **more):
    response = client.post(QUESTIONS, json={
        "conceptName": "Deadlock", "domain": "OS", "roleTitle": "Backend Developer", "chunks": chunks, "count": 5} | more)
    assert response.status_code == 200, response.text
    return response.json()


def draft(prompt="What is a deadlock?", points=(DEFINITION, PREVENTION, STARVATION), cited=(1,), **more):
    return {"difficulty": "BASIC", "questionType": "CONCEPTUAL", "prompt": prompt,
            "expectedKeyPoints": list(points), "citedChunkIndices": list(cited)} | more


def assert_grounded(question, chunks=DEADLOCK):
    contents = {c["chunkId"]: c for c in chunks}
    assert question["citations"]
    for c in question["citations"]:
        source = contents[c["chunkId"]]
        assert c["quote"] in source["content"]
        assert (c["pageNumber"], c["resourceTitle"]) == (source["pageNumber"], source["resourceTitle"])


# --- questions without Ollama ----------------------------------------------------------------

def test_offline_questions_come_from_the_material_with_exact_citations():
    result = ask()
    assert result["generationMode"] == "DETERMINISTIC_FALLBACK"
    questions = result["questions"]
    assert [q["difficulty"] for q in questions] == ["BASIC", "BASIC", "INTERMEDIATE", "INTERMEDIATE", "PRACTICAL"]
    assert questions[0]["prompt"] == "Explain how Deadlock works and its core properties based on your notes."
    assert questions[-1]["questionType"] == "SCENARIO"
    assert len({q["prompt"] for q in questions}) == 5
    for q in questions:
        assert q["generationMode"] == "DETERMINISTIC_FALLBACK"
        assert 3 <= len(q["expectedKeyPoints"]) <= 5
        assert_grounded(q)
        assert not any("tutorial" in p for p in q["expectedKeyPoints"])
    assert DEFINITION in questions[0]["expectedKeyPoints"]
    assert set(questions[0]["expectedKeyPoints"]) != set(questions[1]["expectedKeyPoints"]), "asks for something else"
    assert ask() == result, "the same material gives the same questions"


def test_offline_questions_follow_the_difficulty_count_and_earlier_questions():
    first = ask(difficulties=["PRACTICAL"], count=1)["questions"]
    second = ask(difficulties=["PRACTICAL"], count=1, excludePrompts=[first[0]["prompt"]])["questions"]
    assert [q["difficulty"] for q in first + second] == ["PRACTICAL"] * 2
    assert first[0]["prompt"] != second[0]["prompt"]


def test_a_practical_question_about_dsa_asks_for_an_algorithm():
    source = [chunk("A stack is a data structure that follows the last in, first out order. A stack is used to match "
                    "brackets. When a stack is empty, a pop operation fails.")]
    question = ask(source, conceptName="Stack", domain="DSA", difficulties=["PRACTICAL"], count=1)["questions"][0]
    assert question["questionType"] == "CODING" and "Stack" in question["prompt"]


def test_a_statement_with_a_pronoun_becomes_a_point_that_names_the_concept():
    source = [chunk("A mutex is a lock for one thread at a time. It is released by the thread that acquired it. "
                    "Threads wait for a mutex in a queue.")]
    question = ask(source, conceptName="Mutex", difficulties=["BASIC"], count=1)["questions"][0]
    assert "Mutex is released by the thread that acquired it." in question["expectedKeyPoints"]
    assert "It is released by the thread that acquired it." in [c["quote"] for c in question["citations"]]


def test_material_without_statements_is_a_clear_error():
    response = client.post(QUESTIONS, json={"conceptName": "Deadlock", "roleTitle": "SDE",
                                            "chunks": [chunk("Contents\n\nWhat is it?")]})
    assert response.status_code == 400 and "no statements" in response.json()["detail"]


@pytest.mark.parametrize("change", [
    {"chunks": []}, {"chunks": [chunk("  ")]}, {"chunks": [chunk("a"), chunk("b")]}, {"count": 0}, {"count": 10},
    {"difficulties": ["HARD"]}, {"difficulties": []}, {"conceptName": " "}])
def test_invalid_question_requests_are_rejected(change):
    body = {"conceptName": "Deadlock", "roleTitle": "SDE", "chunks": DEADLOCK} | change
    assert client.post(QUESTIONS, json=body).status_code == 422


# --- questions from Ollama -------------------------------------------------------------------

def test_ollama_questions_keep_only_points_that_the_material_states(monkeypatch):
    invented = "A deadlock was first described by Edsger Dijkstra in 1965."
    ollama = use(monkeypatch, "Here you are:\n```json\n" + json.dumps([draft(
        points=[DEFINITION + " [1]", PREVENTION, STARVATION, invented], cited=[1, 9])]) + "\n```")
    result = ask(count=2, difficulties=["BASIC"], targetCompany="Acme")
    first, second = result["questions"]
    assert result["generationMode"] == first["generationMode"] == "OLLAMA"
    assert first["prompt"] == "What is a deadlock?"
    assert first["expectedKeyPoints"] == [DEFINITION, PREVENTION, STARVATION], "no invention, no citation markers"
    assert_grounded(first)
    assert second["generationMode"] == "DETERMINISTIC_FALLBACK", "what Ollama did not deliver comes from the templates"
    assert "Backend Developer at Acme" in ollama.prompts[0] and RECOVERY in ollama.prompts[0]


@pytest.mark.parametrize("reply", [
    "", "I cannot do that.", "[{]", "[1, null]", json.dumps({"questions": "none"}),
    json.dumps([draft(difficulty="EASY")]), json.dumps([draft(questionType="ESSAY")]), json.dumps([draft(prompt="?")]),
    json.dumps([draft(points="a string")]), json.dumps([draft(cited=["1"])]),
    json.dumps([draft(cited=[7, 8])]),  # all of its passages are made up
    json.dumps([draft(points=[DEFINITION])]),  # not enough grounded points
    json.dumps([draft(points=["TCP is fast.", "UDP is slow.", "Paris is in France."])]),
    json.dumps([draft(prompt="What is the capital of France?")]),
], ids=range(14))
def test_an_unusable_reply_falls_back_to_the_templates(monkeypatch, reply):
    expected = ask()
    use(monkeypatch, reply or " ")
    assert ask() == expected


def test_an_absent_ollama_is_not_asked(monkeypatch):
    ollama = Ollama()
    monkeypatch.setattr(interview_service, "ollama_client", ollama)
    ask()
    answer(DEFINITION)
    assert ollama.prompts == []


# --- the rubric ------------------------------------------------------------------------------

@pytest.mark.parametrize("covered, total, supported, contradicted, score, band", [
    (4, 4, 4, 0, 100, "STRONG"),
    (3, 4, 2, 0, 86, "STRONG"),
    (2, 4, 1, 0, 73, "DEVELOPING"),
    (0, 4, 3, 0, 45, "NEEDS_IMPROVEMENT"),  # true, but not what was asked
    (4, 4, 3, 1, 64, "MISCONCEPTION"),  # 55 + 33.75 - 25
    (5, 5, 9, 1, 71, "DEVELOPING"),  # one slip in a long, good answer
    (0, 4, 0, 1, 0, "MISCONCEPTION"),
    (4, 4, 0, 9, 5, "MISCONCEPTION"),  # the penalty stops at 50
    (4, 4, 0, 0, 78, "DEVELOPING"),  # nothing could be checked: precision counts as half
    (1, 4, 0, 0, 25, "NEEDS_IMPROVEMENT"),
    (0, 0, 0, 0, 0, "NEEDS_IMPROVEMENT"),
])
def test_rubric(covered, total, supported, contradicted, score, band):
    result = rubric(covered, total, supported, contradicted)
    assert (result["rubricScore"], result["rubricBand"]) == (score, band)


def test_each_contradiction_costs_25_points_up_to_50():
    assert [rubric(1, 1, 1, n)["contradictionPenalty"] for n in range(4)] == [0, 0.25, 0.5, 0.5]


# --- answers ---------------------------------------------------------------------------------

POINTS = [DEFINITION, CONDITIONS, STARVATION, RECOVERY]


def answer(text, points=POINTS, chunks=DEADLOCK, concept="Deadlock", **more):
    response = client.post(ANSWERS, json={
        "conceptName": concept, "questionPrompt": f"What is {concept}?", "difficulty": "BASIC",
        "studentAnswer": text, "expectedKeyPoints": points, "chunks": chunks} | more)
    assert response.status_code == 200, response.text
    return response.json()


def verdicts(result):
    return [s["classification"] for s in result["sentences"]]


GOOD = ("A deadlock happens when processes wait on each other and none can continue. It needs four conditions at once: "
        "mutual exclusion, hold and wait, no preemption and circular wait. A deadlock does not go away by itself, unlike "
        "starvation. When the system finds a deadlock it can kill one of the processes.")


def test_a_good_answer_in_own_words_is_strong_and_without_false_contradictions():
    result = answer(GOOD)
    assert "CONTRADICTED" not in verdicts(result)
    assert (result["rubricBand"], result["pointsCovered"], result["pointsTotal"]) == ("STRONG", 4, 4)
    conditions = next(k for k in result["keyPoints"] if k["point"] == CONDITIONS)
    assert conditions["status"] == "COVERED"
    assert conditions["matchedSentence"].startswith("It needs four conditions"), "in the student's own words"
    assert (conditions["source"]["quote"], conditions["source"]["pageNumber"]) == (CONDITIONS, 3)
    assert result["sentences"][3]["supportingEvidence"][0]["quote"] == RECOVERY


def test_a_misconception_is_quoted_with_its_page_and_costs_points():
    result = answer("A deadlock resolves by itself after some time. " + GOOD.split(". It")[0] + ".")
    wrong = result["sentences"][0]
    assert wrong["classification"] == "CONTRADICTED"
    evidence = wrong["counterEvidence"][0]
    assert evidence["quote"] in DEADLOCK[0]["content"] and evidence["pageNumber"] == 3 and evidence["resourceTitle"] == "OS Notes"
    assert result["rubricBand"] == "MISCONCEPTION" and result["contradictionPenalty"] == 0.25
    assert evidence["quote"] in result["feedback"] and "OS Notes, p. 3" in result["feedback"]
    assert next(k for k in result["keyPoints"] if k["point"] == STARVATION)["status"] == "MISSING"


def test_buzzwords_score_nothing():
    result = answer("Deadlock circular wait mutual exclusion hold and wait no preemption resources. "
                    "Deadlock is very important in operating systems. Deadlock matters a lot.")
    assert (result["rubricBand"], result["pointsCovered"]) == ("NEEDS_IMPROVEMENT", 0)
    assert result["rubricScore"] < 25


@pytest.mark.parametrize("text", ["I don't know.", "dunno", "Deadlock"])
def test_an_answer_that_says_nothing_scores_zero(text):
    result = answer(text)
    assert (result["rubricScore"], result["rubricBand"], result["contradictedCount"]) == (0, "NEEDS_IMPROVEMENT", 0)


def test_what_the_material_says_about_something_else_is_no_evidence():
    chunks = [chunk("TCP is a connection-oriented protocol. TCP retransmits lost segments. "
                    "UDP is connectionless and does not retransmit lost datagrams.", title="Networks")]
    points = ["TCP is a connection-oriented protocol.", "TCP retransmits lost segments."]
    result = answer("SCTP is a connection-oriented protocol. SCTP retransmits lost segments.", points, chunks, "TCP")
    assert set(verdicts(result)) == {"NOT_VERIFIABLE"}
    assert (result["supportedCount"], result["pointsCovered"]) == (0, 0)
    right = answer("TCP sends lost segments again. UDP does not send lost datagrams again.", points, chunks, "TCP")
    assert "CONTRADICTED" not in verdicts(right), "what holds for UDP does not refute TCP"
    assert right["pointsCovered"] == 1


def test_a_repeated_misconception_is_recognised():
    known = {"id": "m1", "claim": "A deadlock goes away by itself after a while.", "sourceQuote": STARVATION}
    result = answer("A deadlock resolves by itself after some time.", openMisconceptions=[known])
    assert result["sentences"][0]["repeatsMisconceptionId"] == "m1"


def test_ollama_may_add_advice_but_not_change_the_result(monkeypatch):
    expected = answer(GOOD)
    assert expected["coaching"] is None
    use(monkeypatch, "You explained the conditions well. Add an example next time. This third sentence is dropped.")
    assert answer(GOOD) == expected | {"coaching": "You explained the conditions well. Add an example next time."}


@pytest.mark.parametrize("reply", ["", "Good.", "I would score this 95/100 because it is great.", "This is 40% right, sadly."])
def test_unusable_advice_is_dropped(monkeypatch, reply):
    use(monkeypatch, reply or " ")
    assert answer(DEFINITION)["coaching"] is None


@pytest.mark.parametrize("change", [
    {"studentAnswer": ""}, {"studentAnswer": " \n "}, {"studentAnswer": "a" * 4001}, {"expectedKeyPoints": []},
    {"chunks": []}, {"difficulty": "HARD"}])
def test_invalid_answers_are_rejected(change):
    body = {"conceptName": "Deadlock", "questionPrompt": "?", "studentAnswer": "text", "expectedKeyPoints": POINTS,
            "chunks": DEADLOCK} | change
    assert client.post(ANSWERS, json=body).status_code == 422


def test_too_many_sentences_are_a_clear_error():
    text = " ".join(f"Deadlock number {n} blocks process {n}." for n in range(31))
    response = client.post(ANSWERS, json={"conceptName": "Deadlock", "questionPrompt": "?", "studentAnswer": text,
                                          "expectedKeyPoints": POINTS, "chunks": DEADLOCK})
    assert response.status_code == 400 and "at most 30 sentences" in response.json()["detail"]


def test_a_failure_does_not_leak_the_answer(monkeypatch, caplog):
    def fail(pairs, max_chars=None):
        raise RuntimeError(f"cannot score {pairs}")

    monkeypatch.setattr(feynman_service.embedding_service, "_batch_nli", fail)
    with caplog.at_level(logging.DEBUG):
        response = client.post(ANSWERS, json={"conceptName": "Deadlock", "questionPrompt": "?", "studentAnswer": GOOD,
                                              "expectedKeyPoints": POINTS, "chunks": DEADLOCK})
    assert (response.status_code, response.json()) == (500, {"detail": "Failed to evaluate the answer"})
    assert "RuntimeError" in caplog.text and "none can continue" not in caplog.text


def test_offline_answers_are_fast_enough():
    ask()  # the models are loaded
    started = time.perf_counter()
    answer(GOOD)
    assert time.perf_counter() - started < 20
