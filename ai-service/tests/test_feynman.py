"""Feynman teach-back: the rules on scripted model scores, and the whole endpoint on the real models."""
import logging
import time
from concurrent.futures import ThreadPoolExecutor

import pytest
from fastapi.testclient import TestClient

from app import config
from app.main import app
from app.services import feynman_service
from app.services.feynman_service import CONTRADICTED, ENTAILED, UNSUPPORTED

URL = "/api/nlp/feynman-evaluate"
client = TestClient(app)


def chunk(content, chunk_id="c1", **more):
    return {"chunk_id": chunk_id, "content": content, **more}


def post(explanation, chunks, concept="TCP"):
    return client.post(URL, json={
        "concept_name": concept, "student_explanation": explanation, "grounded_chunks": chunks})


# --- scripted models: what the rules do with given scores ------------------------------------

F1, F2, F3 = "TCP opens links slowly.", "TCP keeps every byte ordered.", "TCP closes links politely."
SOURCE = f"{F1} {F2} {F3}"
C1, C2, C3 = "TCP links open slowly today.", "TCP bytes stay in order.", "TCP links close with care."


@pytest.fixture
def models(monkeypatch):
    """All texts are equally similar (cosine 0.8) unless identical in `same`; NLI scores default to neutral."""
    class Models:
        same = {}  # text -> axis; texts on the same axis have cosine 1
        scores = {}  # (premise, hypothesis) -> (entailment, contradiction)

        def embed(self, texts):
            # A shared component of 0.8 and an axis of its own for every text
            axes = {}
            size = len(texts) + 1
            vectors = []
            for text in texts:
                axis = axes.setdefault(self.same.get(text, text), len(axes) + 1)
                vectors.append([0.8 ** 0.5] + [0.2 ** 0.5 if i == axis else 0.0 for i in range(1, size)])
            return vectors

        def nli(self, pairs, max_chars=512):
            assert max_chars is None, "evidence must not be cut"
            result = []
            for pair in pairs:
                e, c = self.scores.get(pair, (0.0, 0.0))
                result.append({"scores": {"ENTAILMENT": e, "CONTRADICTION": c, "NEUTRAL": 1 - e - c}})
            return result

    models = Models()
    models.same, models.scores = {}, {}
    monkeypatch.setattr(feynman_service.embedding_service, "generate_embeddings", models.embed)
    monkeypatch.setattr(feynman_service.embedding_service, "_batch_nli", models.nli)
    return models


def verdicts(result):
    return [s["classification"] for s in result["sentence_evaluations"]]


def evaluate(*claims, source=SOURCE):
    return feynman_service.evaluate("TCP", " ".join(claims), [chunk(source)])


def test_each_sentence_gets_its_own_verdict_and_only_the_fields_that_apply(models):
    models.scores = {(F1, C1): (0.95, 0.0), (F2, C2): (0.0, 0.97), (C2, F2): (0.0, 0.96)}
    result = evaluate(C1, C2, C3)
    right, wrong, unknown = result["sentence_evaluations"]

    assert (right["classification"], right["confidence"]) == (ENTAILED, 0.95)
    assert [e["quote"] for e in right["supporting_evidence"]] == [F1]
    assert right["counter_evidence"] is right["misconception"] is right["suggested_correction"] is None

    assert (wrong["classification"], wrong["confidence"]) == (CONTRADICTED, 0.96)
    assert wrong["counter_evidence"][0] | {"quote": F2, "chunk_id": "c1", "sentence_index": 1} == wrong["counter_evidence"][0]
    assert C2 in wrong["misconception"] and F2 in wrong["suggested_correction"]
    assert wrong["supporting_evidence"] is None

    assert result["overall_feedback"] == (
        "1 of 3 sentences about TCP are supported by your material. 1 conflicts with it: correct that first. "
        "1 could not be checked, which does not count against you. You covered 33% of the key points; 2 are still missing.")

    assert unknown["classification"] == UNSUPPORTED
    assert "may still be correct" in unknown["explanation"]
    assert unknown["supporting_evidence"] is unknown["counter_evidence"] is unknown["misconception"] is None


@pytest.mark.parametrize("entailment, expected", [(0.80, ENTAILED), (0.79, UNSUPPORTED)])
def test_entailment_threshold(models, entailment, expected):
    models.scores = {(F1, C1): (entailment, 0.0)}
    assert verdicts(evaluate(C1, C2, C3))[0] == expected


@pytest.mark.parametrize("forward, backward, expected", [
    (0.90, 0.90, CONTRADICTED), (0.89, 0.99, UNSUPPORTED), (0.99, 0.89, UNSUPPORTED)])
def test_contradiction_must_be_strong_in_both_directions(models, forward, backward, expected):
    models.scores = {(F1, C1): (0.0, forward), (C1, F1): (0.0, backward)}
    assert verdicts(evaluate(C1, C2, C3))[0] == expected


def test_thresholds_are_configurable(models, monkeypatch):
    models.scores = {(F1, C1): (0.6, 0.0)}
    monkeypatch.setattr(config, "FEYNMAN_ENTAILMENT_MIN", 0.5)
    assert verdicts(evaluate(C1, C2, C3))[0] == ENTAILED
    monkeypatch.setattr(config, "FEYNMAN_RELEVANCE_MIN", 0.9)  # nothing is similar enough to be evidence
    first = evaluate(C1, C2, C3)["sentence_evaluations"][0]
    assert (first["classification"], first["confidence"]) == (UNSUPPORTED, None)


def test_contradiction_about_another_subject_is_not_a_misconception(models):
    claim = "UDP links open slowly today."
    models.scores = {(F1, claim): (0.0, 1.0), (claim, F1): (0.0, 1.0)}
    assert verdicts(evaluate(claim, C2, C3))[0] == UNSUPPORTED


def test_conflicting_sources_are_reported_and_not_held_against_the_student(models):
    models.scores = {(F1, C1): (0.95, 0.0), (F2, C1): (0.0, 0.99), (C1, F2): (0.0, 0.99)}
    result = evaluate(C1, C2, C3)
    first = result["sentence_evaluations"][0]
    assert first["classification"] == UNSUPPORTED
    assert [first["supporting_evidence"][0]["quote"], first["counter_evidence"][0]["quote"]] == [F1, F2]
    assert first["misconception"] is None and result["misconception_summary"] is None


def test_a_contradiction_counts_only_if_no_closer_statement_agrees(models):
    models.scores = {(F2, C1): (0.0, 0.99), (C1, F2): (0.0, 0.99)}
    assert verdicts(evaluate(C1, C2, C3))[0] == CONTRADICTED
    models.same = {F1: "a", C1: "a"}  # the sentence is about F1, which does not contradict it
    assert verdicts(evaluate(C1, C2, C3))[0] == UNSUPPORTED


def test_partly_supported_sentence_is_unsupported_with_the_part_that_is(models):
    models.scores = {(C1, F1): (0.9, 0.0)}  # the sentence says what the source says, and more
    first = evaluate(C1, C2, C3)["sentence_evaluations"][0]
    assert first["classification"] == UNSUPPORTED
    assert "part of this" in first["explanation"] and first["supporting_evidence"][0]["quote"] == F1


def test_coverage_counts_each_key_point_once(models):
    models.scores = {(F1, c): (0.95, 0.0) for c in (C1, C2, C3)}  # three ways to say the same
    result = evaluate(C1, C2, C3)
    assert verdicts(result) == [ENTAILED] * 3
    assert result["coverage_score"] == 33
    assert [p["quote"] for p in result["covered_key_points"]] == [F1]
    assert [p["quote"] for p in result["missing_key_points"]] == [F2, F3]

    models.scores |= {(F2, C2): (0.99, 0.0), (F1, C2): (0.0, 0.0), (F3, C3): (0.99, 0.0), (F1, C3): (0.0, 0.0)}
    assert evaluate(C1, C2, C3)["coverage_score"] == 100


def test_similar_wording_alone_covers_nothing(models):
    models.same = {F1: "a", C1: "a", F2: "b", C2: "b", F3: "c", C3: "c"}  # as similar as can be, but neutral
    result = evaluate(C1, C2, C3)
    assert (result["coverage_score"], len(result["missing_key_points"])) == (0, 3)


def test_model_failure_is_a_clean_error_that_does_not_leak_the_explanation(models, monkeypatch, caplog):
    def fail(pairs, max_chars=None):
        raise RuntimeError(f"cannot score {pairs}")

    monkeypatch.setattr(feynman_service.embedding_service, "_batch_nli", fail)
    with caplog.at_level(logging.DEBUG):
        response = post(f"{C1} {C2} {C3}", [chunk(SOURCE)])
    assert (response.status_code, response.json()) == (500, {"detail": "Failed to evaluate the explanation"})
    assert "Feynman evaluation failed: RuntimeError" in caplog.text
    assert C1 not in caplog.text


# --- text ------------------------------------------------------------------------------------

@pytest.mark.parametrize("text, expected", [
    ("TCP is reliable. it uses acks.  Yes!", ["TCP is reliable.", "it uses acks."]),
    ("TCP is reliable, e.g. it resends data.\n- It orders data", ["TCP is reliable, e.g. it resends data.", "It orders data"]),
    ("TCP is reliable. tcp is  reliable!", ["TCP is reliable."]),
    ("TCP is TCP.", []),
    ("", []),
])
def test_explanations_are_split_into_distinct_meaningful_sentences(text, expected):
    assert feynman_service.split_claims("TCP", text) == expected


def test_facts_are_exact_quotes_without_the_noise_of_extracted_pages():
    content = (
        "# Relational model\nThe relational model was proposed by E. F. Codd\nand is based on set theory. "
        "www.example.com notes by @someone on this page. What is a relation, and why does it matter? "
        "SELECT a.id, b.id FROM a JOIN b ON a.id = b.id WHERE a.x > 5;\n\n"
        "Keys:\n- A primary key identifies each tuple.\n- A primary key identifies each tuple.\n")
    facts = feynman_service.extract_facts([chunk(content)])
    assert [f.text for f in facts] == [
        "The relational model was proposed by E. F. Codd and is based on set theory.",
        "A primary key identifies each tuple."]
    assert all(f.quote in content for f in facts)


def test_a_sentence_that_a_passage_cuts_off_counts_once_if_another_has_it_in_full():
    full = "Deadlocks can happen when processes hold resources, creating a circular dependency that prevents any progress."
    cut = full[:full.index(" any")]
    facts = feynman_service.extract_facts([chunk("Deadlock is a state. " + cut), chunk(full, "c2")])
    assert [f.text for f in facts if f.text.startswith("Deadlocks")] == [full]
    assert [f.text for f in feynman_service.extract_facts([chunk(cut)])] == [cut]  # better than nothing


# --- requests --------------------------------------------------------------------------------

THREE = "TCP is reliable data transport. It uses acknowledgements always. It orders the data."


@pytest.mark.parametrize("explanation, message", [
    ("", "found 0"),
    ("   \n ", "found 0"),
    ("TCP is reliable data transport.", "found 1"),
    ("TCP is reliable data transport. TCP is reliable data transport! TCP is TCP.", "found 1"),
    (THREE + " It opens links. It closes links. It resends data.", "found 6"),
])
def test_explanations_need_three_to_five_sentences(explanation, message):
    response = post(explanation, [chunk(SOURCE)])
    assert response.status_code == 400 and message in response.json()["detail"]


@pytest.mark.parametrize("body", [
    {"grounded_chunks": []},
    {"grounded_chunks": [chunk(SOURCE, chunk_id=" ")]},
    {"grounded_chunks": [chunk("  ")]},
    {"grounded_chunks": [chunk(SOURCE), chunk(SOURCE)]},
    {"grounded_chunks": None},
    {"concept_name": ""},
    {"student_explanation": None},
    {"student_explanation": "TCP is long. " * 200},
])
def test_invalid_payloads_are_rejected(body):
    valid = {"concept_name": "TCP", "student_explanation": THREE, "grounded_chunks": [chunk(SOURCE)]}
    assert client.post(URL, json=valid | body).status_code == 422


def test_passages_without_statements_are_rejected():
    response = post(THREE, [chunk("SELECT 1; www.example.com")])
    assert response.status_code == 400 and "no statements" in response.json()["detail"]


def test_parallel_first_requests_load_the_nli_model_once(monkeypatch):
    loaded = []

    def load(name):
        time.sleep(0.05)
        loaded.append(name)
        return object()

    service = feynman_service.embedding_service
    monkeypatch.setattr(service, "nli_model", None)
    monkeypatch.setattr("app.services.embedding_service.CrossEncoder", load)
    with ThreadPoolExecutor(8) as threads:
        list(threads.map(lambda _: service._ensure_nli_model(), range(8)))
    assert len(loaded) == 1


# --- the real models -------------------------------------------------------------------------

NOTES = [
    chunk("TCP is a connection-oriented protocol that provides reliable, ordered delivery. "
          "TCP uses a three-way handshake to open a connection. UDP is connectionless and does not guarantee delivery.",
          "tcp-1", resource_id="r1", resource_title="Networks", page_number=4),
    chunk("TCP retransmits segments that were not acknowledged. "
          "Flow control uses a sliding window so that a sender does not overwhelm the receiver.",
          "tcp-2", resource_id="r1", resource_title="Networks", page_number=5),
]


def test_real_models_tell_right_wrong_and_unverifiable_apart():
    response = post("TCP opens a connection with a three-way handshake. TCP is a connectionless protocol. "
                    "TCP was standardised in 1981.", NOTES)
    assert response.status_code == 200, response.text
    body = response.json()
    right, wrong, unknown = body["sentence_evaluations"]
    assert [right["classification"], wrong["classification"], unknown["classification"]] == [
        ENTAILED, CONTRADICTED, UNSUPPORTED]
    assert "three-way handshake" in right["supporting_evidence"][0]["quote"]
    assert wrong["counter_evidence"][0]["chunk_id"] == "tcp-1"
    assert "TCP is a connectionless protocol." in body["misconception_summary"]
    assert 0 < body["coverage_score"] < 100

    contents = {c["chunk_id"]: c["content"] for c in NOTES}
    cited = [e for s in body["sentence_evaluations"]
             for e in (s["supporting_evidence"] or []) + (s["counter_evidence"] or [])]
    for evidence in cited + body["covered_key_points"] + body["missing_key_points"]:
        assert evidence["quote"] in contents[evidence["chunk_id"]]
        assert evidence["resource_title"] == "Networks"


def test_real_models_do_not_mistake_a_neighbouring_topic_for_evidence():
    # The source says this of UDP, not of TCP; and a sentence about segmentation is not wrong because of paging.
    body = post("It is connectionless. It gives no guarantee of delivery. It is quite old by now.",
                [chunk("UDP is connectionless and does not guarantee delivery.")]).json()
    assert ENTAILED not in verdicts(body)
    body = post("Segmentation divides memory into variable-size segments. Segmentation came before paging. "
                "Segmentation is visible to programmers.",
                [chunk("Paging divides physical memory into fixed-size frames.")], concept="Paging").json()
    assert verdicts(body) == [UNSUPPORTED] * 3


def test_real_models_resolve_a_pronoun_in_the_source_before_using_it():
    text = "A process is a program that is being executed. A process is a kind of software. Processes are fun to study."
    system = chunk("An operating system manages the computer. It is a software program that acts between user and hardware.")
    body = post(text, [system], concept="Process").json()
    assert ENTAILED not in verdicts(body)  # "It" is the operating system

    process = chunk("A process is what the scheduler works with. It is a program that is being executed.")
    body = post(text, [process], concept="Process").json()
    first = body["sentence_evaluations"][0]
    assert first["classification"] == ENTAILED
    assert first["supporting_evidence"][0]["quote"] == "It is a program that is being executed."


def test_real_models_quote_the_sentence_that_says_it_and_not_the_one_after_it():
    source = chunk("TCP opens a connection first. It resends segments that were not acknowledged.")
    body = post("TCP opens a connection. TCP retransmits segments without an acknowledgement. TCP is easy.", [source]).json()
    quotes = [[e["quote"] for e in s["supporting_evidence"] or []] for s in body["sentence_evaluations"]]
    assert quotes == [["TCP opens a connection first."], ["It resends segments that were not acknowledged."], []]


def test_material_whose_only_statements_start_with_a_pronoun_can_be_evaluated():
    text = "A process is a program in execution. A process has its own memory. A process is run by the scheduler."
    body = post(text, [chunk("Overview.\n\nIt is a program in execution.")], concept="Process").json()
    assert body["coverage_score"] == 0
    assert len(body["missing_key_points"]) == 1


def test_real_models_keep_the_same_sentence_about_two_things_apart():
    udp = chunk("UDP sends datagrams without a connection. It is a transport layer protocol.", "udp")
    tcp = chunk("TCP opens a connection before sending. It is a transport layer protocol.", "tcp")
    body = post("TCP is a transport layer protocol. TCP opens a connection first. TCP is easy to learn.", [udp, tcp]).json()
    evidence = body["sentence_evaluations"][0]["supporting_evidence"]
    assert [(e["chunk_id"], e["quote"]) for e in evidence] == [("tcp", "It is a transport layer protocol.")]


def test_real_models_give_no_coverage_for_vague_sentences():
    source = [chunk("TCP opens a connection before sending. It is a transport layer protocol. It resends lost segments.")]
    vague = post("TCP is easy to learn. TCP is taught in every course. TCP is a popular topic.", source).json()
    assert vague["coverage_score"] == 0
    exact = post("TCP is a transport layer protocol that runs over IP. TCP is taught in every course. TCP is popular.", source).json()
    assert [e["quote"] for e in exact["covered_key_points"]] == ["It is a transport layer protocol."]


def test_real_models_give_no_coverage_for_repeated_keywords():
    body = post("TCP is a protocol. TCP has a connection and delivery and window. TCP is used in networks.", NOTES).json()
    assert body["coverage_score"] == 0


def test_real_models_recognise_a_repeated_and_a_corrected_misconception():
    wrong = {"id": "m1", "claim": "TCP is a connectionless protocol.",
             "source_quote": NOTES[0]["content"].partition(" TCP uses")[0]}
    rest = " TCP opens a connection with a three-way handshake. TCP was standardised in 1981."

    def answer(first):
        response = client.post(URL, json={"concept_name": "TCP", "student_explanation": first + rest,
                                          "grounded_chunks": NOTES, "open_misconceptions": [wrong]})
        assert response.status_code == 200, response.text
        return response.json()

    again = answer("The TCP protocol is connectionless.")
    assert again["sentence_evaluations"][0]["repeats_misconception_id"] == "m1"
    assert again["corrected_misconception_ids"] == []

    assert answer("TCP is a connection-oriented protocol.")["corrected_misconception_ids"] == ["m1"]
    # The same source sentence supports this, but it says nothing about the misconception.
    other = answer("TCP provides reliable delivery.")
    assert other["sentence_evaluations"][0]["classification"] == ENTAILED
    assert other["corrected_misconception_ids"] == []
