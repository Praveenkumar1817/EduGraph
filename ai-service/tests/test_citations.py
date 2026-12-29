"""Citation markers in generated answers: parsing, and verification with the real NLI model."""
import pytest

from app.services import embedding_service as embedding_module
from app.services.citations import remove_invalid_citations, split_claims
from app.services.embedding_service import embedding_service

DEADLOCK = (
    "A deadlock is a state in which each process waits for a resource held by another process. "
    "Deadlock requires mutual exclusion, hold and wait, no preemption, and circular wait. "
    "The banker's algorithm avoids deadlock by refusing requests that lead to an unsafe state."
)
PAGING = (
    "Paging divides physical memory into fixed-size frames and logical memory into pages of the same size. "
    "Paging eliminates external fragmentation but can cause internal fragmentation."
)
ATOMICITY = "A transaction is atomic when either all of its operations take effect or none of them do."
SOURCES = {1: DEADLOCK, 2: PAGING, 3: ATOMICITY}


@pytest.mark.parametrize("answer, claims", [
    ("A holds [1].", [("A holds.", [1])]),
    ("A holds [1, 2].", [("A holds.", [1, 2])]),
    ("A holds [1][2].", [("A holds.", [1, 2])]),
    ("A holds [1], [2].", [("A holds.", [1, 2])]),
    ("A holds [1 and 3].", [("A holds.", [1, 3])]),
    ("A holds [1-3].", [("A holds.", [1, 2, 3])]),
    ("A holds [Source 1].", [("A holds.", [1])]),
    ("A holds [source 1, Source 2].", [("A holds.", [1, 2])]),
    ("A holds[1].", [("A holds.", [1])]),
    ("A [1] and B [2] hold.", [("A and B hold.", [1, 2])]),
    ("A holds [1]. B holds. C holds [2].", [("A holds.", [1]), ("B holds.", []), ("C holds.", [2])]),
    ("A holds. [1] B holds. [2]", [("A holds.", [1]), ("B holds.", [2])]),
    ("[1] A holds. [2] B holds.", [("A holds.", [1]), ("B holds.", [2])]),
    ("- A holds [1]\n2. B holds [2]", [("A holds", [1]), ("B holds", [2])]),
    ("Some systems, e.g. MySQL and .NET, do [1].", [("Some systems, e.g. MySQL and .NET, do.", [1])]),
    ("[1]", []),
])
def test_claims_are_separated_from_their_citations(answer, claims):
    assert split_claims(answer, SOURCES) == claims


@pytest.mark.parametrize("answer, cleaned, dropped", [
    ("A holds [1]. B  holds [Source 2].", "A holds [1]. B  holds [Source 2].", []),
    ("A holds [9].", "A holds.", [9]),
    ("A holds [0].", "A holds.", [0]),
    ("A holds [1, 9].", "A holds [1].", [9]),
    ("A holds [1][9].", "A holds [1].", [9]),
    ("A holds [2-999999999].", "A holds [2, 3].", [4]),
    ("A holds [Source 7] and B holds [3].", "A holds and B holds [3].", [7]),
])
def test_citations_of_missing_sources_are_removed(answer, cleaned, dropped):
    assert remove_invalid_citations(answer, SOURCES) == (cleaned, dropped)


def test_brackets_quoted_from_the_sources_are_not_citations():
    sources = {1: "The first element of the array is arr[0]. A probability lies in [0, 1]."}
    answer = "The first element is arr[0] [1]. A probability lies in [0, 1] [1]."
    assert remove_invalid_citations(answer, sources) == (answer, [])
    assert split_claims(answer, sources) == [
        ("The first element is arr[0].", [1]), ("A probability lies in [0, 1].", [1])]


@pytest.mark.parametrize("marker", ["[1]", "[1, 2]", "[1][2]", "[Source 1]"])
def test_markers_do_not_change_the_verdict(marker):
    plain = "The banker's algorithm avoids deadlock."
    marked = f"The banker's algorithm avoids deadlock {marker}."
    # The bug: read as part of the claim, a marker hides the entailment.
    raw = embedding_service._batch_nli([(DEADLOCK, plain), (DEADLOCK, marked)])
    assert raw[0]["scores"]["ENTAILMENT"] > 0.9 and raw[1]["scores"]["ENTAILMENT"] < 0.3

    verified, score = embedding_service._verify_answer(marked, SOURCES)
    assert verified and score > 0.9
    assert score == pytest.approx(embedding_service._verify_answer(plain, SOURCES)[1], abs=0.01)


@pytest.mark.parametrize("answer, verified", [
    (DEADLOCK.replace(".", " [1]."), True),  # Verbatim: missed when judged only against the whole passage
    ("The banker's algorithm avoids deadlock [1]. Paging eliminates external fragmentation [2].", True),
    ("Paging eliminates external fragmentation.", True),  # Uncited: any source may support it
    ("Paging eliminates external fragmentation [1].", False),  # True, but not in the cited source
    ("Paging eliminates external fragmentation [1, 2].", True),
    ("In a deadlock, no process ever waits for any resource [1].", False),
    ("The banker's algorithm avoids deadlock [1]. It was invented by Dijkstra in 1965 [1].", False),
    ("[1]", False),
])
def test_every_sentence_must_be_supported_by_its_source(answer, verified):
    assert embedding_service._verify_answer(answer, SOURCES)[0] is verified


def test_evidence_late_in_a_passage_is_found():
    late = "Operating systems manage processes and memory. " * 14 + DEADLOCK[-90:]
    assert len(late) > 600
    assert embedding_service._verify_answer("The banker's algorithm avoids deadlock [1].", {1: late})[0]


def ask(monkeypatch, reply, query="How are deadlock and fragmentation avoided?"):
    class ScriptedOllama:
        def generate(self, prompt, timeout):
            return reply

    monkeypatch.setattr(embedding_module, "ollama_client", ScriptedOllama())
    return embedding_service.answer_query(query, [
        {"chunkId": f"c{i}", "resourceId": f"r{i}", "resourceTitle": f"Notes {i}", "pageNumber": i, "content": text}
        for i, text in SOURCES.items()
    ])


def test_verified_answer_keeps_its_markers_and_lists_their_sources(monkeypatch):
    reply = "The banker's algorithm avoids deadlock [1]. A transaction is atomic when all or none of it takes effect [3]."
    body = ask(monkeypatch, reply)
    assert (body["mode"], body["nliVerified"], body["answer"]) == ("ollama-nli-verified", True, reply)
    assert body["nliScore"] > 0.3
    assert {1, 3} <= {c["index"] for c in body["citations"]}
    assert all(c["chunkId"] == f"c{c['index']}" for c in body["citations"])


def test_supported_answer_loses_its_out_of_range_marker(monkeypatch):
    body = ask(monkeypatch, "The banker's algorithm avoids deadlock [9].")
    assert (body["mode"], body["answer"]) == ("ollama-nli-verified", "The banker's algorithm avoids deadlock.")


def test_unsupported_answer_with_an_out_of_range_marker_is_rejected(monkeypatch):
    body = ask(monkeypatch, "The banker's algorithm was invented by Dijkstra in 1965 [9].")
    assert body["mode"] == "extractive-grounded"
    assert "Dijkstra" not in body["answer"] and "[9]" not in body["answer"]


def test_out_of_range_marker_is_removed_even_when_nli_is_unavailable(monkeypatch):
    def fail(*args, **kwargs):
        raise RuntimeError("no model")

    monkeypatch.setattr(embedding_service, "_batch_nli", fail)
    body = ask(monkeypatch, "The banker's algorithm avoids deadlock [1, 9].")
    assert (body["mode"], body["nliVerified"]) == ("ollama-rag", False)
    assert body["answer"] == "The banker's algorithm avoids deadlock [1]."
