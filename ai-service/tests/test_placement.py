"""Placement: job descriptions, mapping to concepts, choice of questions, follow-ups and evaluation, on the real local models."""
import json
import logging

import pytest
from fastapi.testclient import TestClient

from app.knowledge import coding, open_ended, topics
from app.knowledge.competencies import BY_ID, FUNDAMENTALS, for_mode
from app.main import app
from app.services import interview_service, interview_task_service, job_description_service, task_evaluation_service
from app.services.competency_mapping_service import map_competencies
from app.services.job_description_service import analyse, classify, read_statements, target_level
from app.services.task_evaluation_service import evaluate, stated_complexities

client = TestClient(app)
API = "/api/placement"

BACKEND_JD = """Acme builds payment software.

Requirements:
- 2+ years of experience with Java and Spring Boot
- Strong knowledge of data structures and algorithms
- Good understanding of relational databases
- Bachelor's degree in Computer Science

Nice to have:
- Docker

Responsibilities:
- Design and build REST APIs
- Debug production issues

No prior experience with Kubernetes is required. Exposure to Python would be a plus.
"""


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


def use(monkeypatch, *replies):
    ollama = Ollama(*replies)
    for module in (interview_service, interview_task_service, job_description_service, task_evaluation_service):
        monkeypatch.setattr(module, "ollama_client", ollama)
    return ollama


@pytest.fixture(autouse=True)
def offline(monkeypatch):
    use(monkeypatch)


class FakeSandbox:
    """Outcomes by kind of test, without running anything"""
    def __init__(self, status="EXECUTED", **outcomes):
        self.status, self.outcomes, self.ran = status, outcomes, []

    def is_available(self):
        return self.status != "NOT_EXECUTED"

    def run(self, language, code, tests):
        self.ran.append(tests)
        if self.status != "EXECUTED":
            return {"status": self.status, "message": "The code was not executed.", "tests": [], "passed": 0, "total": 0}
        kinds = ["LARGE" if t.large else "EDGE" if t.edge else "ORDINARY" for t in tests]
        rows = [{"name": t.name, "hidden": t.hidden, "kind": k, "outcome": self.outcomes.get(k, "PASSED"), "ms": 1} for t, k in zip(tests, kinds)]
        return {"status": "EXECUTED", "message": None, "tests": rows, "passed": sum(r["outcome"] == "PASSED" for r in rows), "total": len(rows)}


def sandboxed(monkeypatch, **more):
    fake = FakeSandbox(**more)
    monkeypatch.setattr(task_evaluation_service, "sandbox", fake)
    return fake


def by_id(analysis):
    return {c["id"]: c for c in analysis["competencies"]}


def task(mode, competency, difficulty="INTERMEDIATE", **more):
    result = interview_task_service.next_task(mode, competency, difficulty, **more)
    assert result["task"], result["limitation"]
    return result["task"]


def status(result):
    return {c["id"]: c["status"] for c in result["criteria"]}


# --- job descriptions ---------------------------------------------------------------------------

def test_a_job_description_becomes_requirements_with_their_source():
    result = analyse("Backend Engineer", BACKEND_JD)
    found = by_id(result)
    assert found["java"]["classification"] == "EXPLICIT_MANDATORY"
    assert found["dsa"]["classification"] == "EXPLICIT_MANDATORY"
    assert found["docker"]["classification"] == "EXPLICIT_PREFERRED"
    assert found["python"]["classification"] == "EXPLICIT_PREFERRED"
    assert found["rest-api"]["classification"] == "STRONGLY_IMPLIED"
    assert "kubernetes" not in found, "explicitly not required"
    lines = BACKEND_JD.splitlines()
    for r in result["requirements"]:
        if r["line"]:
            assert r["text"] in lines[r["line"] - 1], "every requirement quotes the line that it names"
        assert 0 < r["confidence"] <= 1
    assert result["experience"]["minYears"] == 2
    assert result["targetLevel"] == "INTERMEDIATE"


def test_degrees_and_years_are_not_competencies():
    kinds = {r["text"]: r["category"] for r in analyse("Backend Engineer", BACKEND_JD)["requirements"] if r["competencyId"] is None}
    assert kinds["Bachelor's degree in Computer Science"] == "QUALIFICATION"
    assert "Exposure to Python would be a plus." not in kinds


@pytest.mark.parametrize("clause, section, expected", [
    ("Java is a must", "OTHER", "EXPLICIT_MANDATORY"),
    ("experience with Java", "REQUIRED", "EXPLICIT_MANDATORY"),
    ("Kafka is a plus", "REQUIRED", "EXPLICIT_PREFERRED"),
    ("Docker", "PREFERRED", "EXPLICIT_PREFERRED"),
    ("Build REST APIs", "RESPONSIBILITIES", "STRONGLY_IMPLIED"),
    ("We run on AWS", "COMPANY", "WEAKLY_INFERRED"),
])
def test_how_binding_a_statement_is(clause, section, expected):
    assert classify(clause, section)[0] == expected


def test_two_parts_of_a_sentence_can_differ():
    found = by_id(analyse("Engineer", "Requirements:\n- Strong knowledge of Java is required; Docker is a plus for this position in our team"))
    assert (found["java"]["classification"], found["docker"]["classification"]) == ("EXPLICIT_MANDATORY", "EXPLICIT_PREFERRED")


def test_the_same_word_in_another_word_is_not_found():
    found = by_id(analyse("Web Developer", "Requirements:\n- Experience with JavaScript is required for all of our products"))
    assert "javascript" in found and "java" not in found


@pytest.mark.parametrize("text", ["Java", "We sell flowers. Our shop is open every day, and the coffee is free for all guests."])
def test_text_that_is_no_job_description_is_refused(text):
    with pytest.raises(ValueError):
        analyse("Something", text)


def test_the_level_follows_from_title_or_years():
    assert target_level("Software Engineering Intern", {"minYears": 9})[0] == "INTERMEDIATE"
    assert target_level("Senior Engineer", None)[0] == "EXPERT"
    assert target_level("Engineer", {"minYears": 4})[0] == "ADVANCED"


def test_statements_know_their_section():
    sections = {s.text: s.section for s in read_statements(BACKEND_JD)}
    assert sections["Docker"] == "PREFERRED"
    assert sections["Design and build REST APIs"] == "RESPONSIBILITIES"


JD_ODD = "Requirements:\n- Strong knowledge of Java is required\n- You have tamed wild spreadsheets of doom before breakfast"


def test_a_model_can_only_add_weak_hints_with_real_quotes(monkeypatch):
    use(monkeypatch, json.dumps([
        {"quote": "You have tamed wild spreadsheets of doom before breakfast", "competency": "data-engineering"},
        {"quote": "Must know Rust", "competency": "backend"},
        {"quote": "You have tamed wild spreadsheets of doom before breakfast", "competency": "invented-id"}, "noise", {"quote": 5}]))
    result = analyse("Engineer", JD_ODD)
    found = by_id(result)
    assert found["data-engineering"]["classification"] == "WEAKLY_INFERRED"
    assert "backend" not in found and "invented-id" not in found
    assert result["extractor"] == "RULES_AND_LLM"


@pytest.mark.parametrize("reply", ["", "Sorry, I cannot do that", "[{", '{"quote": 1}', "[1, 2]", "[]"])
def test_a_useless_reply_changes_nothing(monkeypatch, reply):
    expected = analyse("Engineer", JD_ODD)
    use(monkeypatch, reply or " ")
    assert analyse("Engineer", JD_ODD) == expected


# --- concepts -----------------------------------------------------------------------------------

def concepts(*names):
    return [{"id": f"c-{n}", "name": n, "domain": "X"} for n in names]


def test_concepts_are_matched_by_name_and_gaps_are_reported():
    result = map_competencies(["dbms", "docker"], concepts("SQL", "Normalization", "Deadlock"))
    names = {c["conceptName"]: c for c in result["dbms"]["concepts"]}
    assert {"SQL", "Normalization"} <= set(names) and "Deadlock" not in names
    assert names["SQL"]["method"] == "NAME" and not names["SQL"]["uncertain"]
    assert result["docker"]["concepts"] == [] and result["docker"]["missingConcepts"]


def test_a_match_by_meaning_is_marked_as_uncertain():
    found = map_competencies(["caching"], concepts("Memory Cache", "Deadlock Avoidance", "Normalization"))["caching"]["concepts"]
    assert [(c["conceptName"], c["method"], c["uncertain"]) for c in found] == [("Memory Cache", "SEMANTIC", True)]


def test_unrelated_concepts_are_not_mapped():
    result = map_competencies(["machine-learning", "debugging", "caching"], concepts("Deadlock Avoidance", "Deadlock Prevention", "Normalization", "Synchronization"))
    assert all(r["concepts"] == [] for r in result.values())


def test_nothing_personal_is_looked_for_in_the_graph():
    assert map_competencies(["collaboration"], concepts("Process"))["collaboration"] == {"concepts": [], "missingConcepts": []}


# --- questions ----------------------------------------------------------------------------------

DEADLOCK = {"id": "c1", "name": "Deadlock", "domain": "OS", "chunks": [{"chunk_id": "k1", "resource_id": "r1", "resource_title": "OS Notes", "page_number": 3, "content": (
    "A deadlock is a situation in which two or more processes wait for each other forever. "
    "A deadlock occurs only if mutual exclusion, hold and wait, no preemption and circular wait hold at the same time. "
    "A deadlock can be prevented by breaking one of the four conditions. Unlike starvation, a deadlock never resolves by itself.")}]}


def test_the_material_of_the_student_comes_first_and_is_cited():
    t = task("FUNDAMENTALS", "os", concepts=[DEADLOCK])
    assert t["grounding"] == "MATERIAL" and t["conceptId"] == "c1"
    assert all(c["quote"] in DEADLOCK["chunks"][0]["content"] for c in t["citations"])
    probes = [c["probe"] for c in t["criteria"]]
    assert len(set(probes)) == len(probes), "each point is asked for in its own way"


def test_without_material_the_reference_is_used_and_labelled():
    t = task("FUNDAMENTALS", "java")
    assert t["grounding"] == "REFERENCE" and not t["citations"]


def test_there_is_a_limitation_instead_of_a_generic_question():
    asked = [f"topic/{t.id}/{half}" for t in topics.for_competency("java") for half in ("core", "deep")]
    result = interview_task_service.next_task("FUNDAMENTALS", "java", "INTERMEDIATE", exclude_tasks=asked)
    assert result["task"] is None and "material" in result["limitation"]


@pytest.mark.parametrize("mode, competency", [("FUNDAMENTALS", "dbms"), ("DSA", "dsa"), ("DEBUGGING", "debugging"), ("SYSTEM_DESIGN", "system-design"), ("BEHAVIOURAL", "collaboration")])
def test_no_task_comes_twice(mode, competency):
    asked = []
    while (found := interview_task_service.next_task(mode, competency, "INTERMEDIATE", exclude_tasks=asked)["task"]) and len(asked) < 50:
        assert found["taskKey"] not in asked
        asked.append(found["taskKey"])
    assert 1 <= len(asked) < 50


def test_harder_tasks_for_a_higher_difficulty():
    levels = [task("DSA", "dsa", level)["difficulty"] for level in ("FOUNDATIONAL", "INTERMEDIATE", "ADVANCED")]
    assert levels == ["FOUNDATIONAL", "INTERMEDIATE", "ADVANCED"]


def test_the_first_question_has_the_closest_difficulty():
    mixed = next(c for c in for_mode(FUNDAMENTALS) if len({t.foundational for t in topics.for_competency(c.id)}) == 2)
    for level in ("FOUNDATIONAL", "INTERMEDIATE", "ADVANCED"):
        assert task(FUNDAMENTALS, mixed.id, level)["difficulty"] == level


def test_a_weakness_is_revisited_with_another_question():
    first = task("FUNDAMENTALS", "java")
    missed = {"taskKey": first["taskKey"], "criterionId": first["criteria"][1]["id"]}
    result = interview_task_service.next_task("FUNDAMENTALS", "java", "INTERMEDIATE", exclude_tasks=[first["taskKey"]], exclude_prompts=[first["prompt"]], unresolved=[missed])
    assert result["revisits"]
    assert missed["criterionId"] in [c["id"] for c in result["task"]["criteria"]]
    assert result["task"]["prompt"] != first["prompt"]
    probe = first["criteria"][1]["probe"]
    again = interview_task_service.next_task("FUNDAMENTALS", "java", "INTERMEDIATE", exclude_tasks=[first["taskKey"]], exclude_prompts=[first["prompt"], probe], unresolved=[missed])
    assert again["revisits"] and again["task"]["prompt"] not in (first["prompt"], probe)
    assert missed["criterionId"] in [c["id"] for c in again["task"]["criteria"]]


PROJECT = {"id": "p1", "name": "ShopLite", "summary": "ShopLite stores its orders in PostgreSQL. It is an online shop for books.", "contribution": "I implemented the payment service with a queue.",
           "technologies": ["PostgreSQL", "RabbitMQ"], "documentation": None}


def test_project_questions_name_only_what_the_student_described():
    asked = []
    while found := interview_task_service.next_task("PROJECT", "project-depth", "INTERMEDIATE", exclude_tasks=asked, project=PROJECT)["task"]:
        assert "{" not in found["prompt"] and "ShopLite" in found["prompt"] or any(t in found["prompt"] for t in PROJECT["technologies"]) or "payment" in found["prompt"]
        assert "MongoDB" not in found["prompt"]
        asked.append(found["taskKey"])
    assert len(asked) >= 5


def test_no_project_no_project_question():
    result = interview_task_service.next_task("PROJECT", "project-depth", "INTERMEDIATE")
    assert result["task"] is None and "Describe it" in result["limitation"]


def test_hidden_tests_and_anchors_stay_here():
    t = task("DSA", "dsa")
    problem = coding.PROBLEM_BY_ID[t["taskKey"].split("/")[1]]
    sent = json.dumps(t)
    assert all(json.dumps(x.stdin)[1:-1] not in sent for x in problem.tests if x.hidden and len(x.stdin) > 8)
    assert all(a not in sent for a in problem.approach.anchors)
    design = json.dumps(task("SYSTEM_DESIGN", "system-design"))
    assert not any(a in design for s in open_ended.SCENARIOS for c in s.criteria for a in c.anchors)


# --- follow-ups ---------------------------------------------------------------------------------

def test_a_follow_up_asks_for_the_open_criterion_without_giving_it_away():
    t = task("FUNDAMENTALS", "java")
    open_ = t["criteria"][1]
    f = interview_task_service.follow_up(t, "PROBE", open_["id"], None, "It uses hashing.", [t["prompt"]])
    assert f["prompt"] == open_["probe"] and open_["text"] not in f["prompt"]
    assert f["purpose"]


def test_a_contradiction_is_answered_with_the_students_own_words():
    t = task("FUNDAMENTALS", "java")
    f = interview_task_service.follow_up(t, "COUNTEREXAMPLE", None, "Keys never collide.", "Keys never collide.", [])
    assert "Keys never collide." in f["prompt"] and f["type"] == "COUNTEREXAMPLE"
    assert not any(c["text"] in f["prompt"] for c in t["criteria"])


def test_the_wording_of_a_model_is_used_only_if_it_reveals_nothing(monkeypatch):
    t = task("FUNDAMENTALS", "java")
    c = next(c for c in t["criteria"] if c["id"] == "collision")
    ask = lambda reply, asked=(): (use(monkeypatch, reply), interview_task_service.follow_up(t, "PROBE", "collision", None, "It uses hashing.", list(asked)))[1]
    fine = "You mentioned hashing. What could go wrong if a great many objects are inserted?"
    assert ask(fine) == ask(fine) | {"prompt": fine, "wordedBy": "OLLAMA"}
    assert ask("Did you know that two different keys can end up in the same bucket, called a collision?")["prompt"] == c["probe"]
    assert ask("Good answer.")["prompt"] == c["probe"]
    assert ask(fine, [fine])["prompt"] == c["probe"]


def test_an_unknown_criterion_is_refused():
    with pytest.raises(ValueError):
        interview_task_service.follow_up(task("FUNDAMENTALS", "java"), "PROBE", "invented", None, "", [])


# --- facts --------------------------------------------------------------------------------------

def test_a_complete_answer():
    r = evaluate(task("FUNDAMENTALS", "java"), "A HashMap computes the hash code of the key and uses it to select a bucket in an array. If two keys fall into the same bucket there is a "
                 "collision, and entries are chained. Then equals is used to find the right key.")
    assert r["verdict"] == "CORRECT_COMPLETE" and set(status(r).values()) == {"MET"}
    assert all(c["sentence"] for c in r["criteria"]), "every status names the sentence that it rests on"


def test_a_right_but_incomplete_answer_is_not_wrong():
    r = evaluate(task("FUNDAMENTALS", "java"), "The hash code of the key decides which bucket of the array the entry goes into.")
    assert r["verdict"] == "CORRECT_INCOMPLETE" and status(r)["equals"] == "NOT_SHOWN"


def test_a_follow_up_that_is_answered_with_another_right_point_is_recognised():
    result = evaluate(task(FUNDAMENTALS, "java"), "Within the bucket it compares the keys with equals.", focus="bucket")
    assert result["verdict"] == "CORRECT_INCOMPLETE"
    assert "right" in result["feedback"]


def test_a_contradiction_is_found_with_its_source():
    r = evaluate(task("FUNDAMENTALS", "java"), "Two different keys can never end up in the same bucket.")
    assert r["verdict"] == "CONTRADICTED" and status(r)["collision"] == "CONTRADICTED"
    assert r["contradictions"][0]["source"]["resourceTitle"] == "EduGraph reference notes"


def test_what_the_reference_does_not_cover_is_unsupported_and_not_wrong():
    r = evaluate(task("FUNDAMENTALS", "java"), "My grandmother keeps recipes for apple pie in a wooden drawer.")
    assert r["verdict"] == "UNSUPPORTED" and not r["contradictions"]
    assert "may still be correct" in r["feedback"]


@pytest.mark.parametrize("answer", ["I don't know", "no idea", "Sorry, I can't answer that.", "Pass"])
def test_declining_is_recognised(answer):
    r = evaluate(task("FUNDAMENTALS", "java"), answer)
    assert r["declined"] and r["verdict"] == "UNCLEAR" and set(status(r).values()) == {"NOT_SHOWN"}


def test_repeating_the_question_shows_nothing():
    t = task("FUNDAMENTALS", "java")
    assert set(status(evaluate(t, t["prompt"])).values()) == {"NOT_SHOWN"}


def test_the_material_is_the_reference_for_a_question_about_it():
    t = task("FUNDAMENTALS", "os", concepts=[DEADLOCK])
    answer = ("A deadlock is a situation in which processes wait for each other forever. A deadlock occurs when mutual exclusion, hold and wait, no preemption and circular wait hold together. "
              "A deadlock always resolves by itself.")
    r = evaluate(t, answer, chunks=DEADLOCK["chunks"])
    assert "MET" in status(r).values()
    assert [c["source"]["chunkId"] for c in r["contradictions"]] == ["k1"]
    with pytest.raises(ValueError):
        evaluate(t, answer)


# --- programs -----------------------------------------------------------------------------------

@pytest.mark.parametrize("text, time, space", [
    ("It runs in O(n log n) time and O(1) space.", ["nlogn"], ["1"]),
    ("Time: O(n^2), memory: O(n)", ["n^2"], ["n"]),
    ("O(n*n)", ["n^2"], []),
    ("The time complexity is O( log(n) ).", ["logn"], []),
    ("It takes linear time with constant space.", ["n"], ["1"]),
    ("O((V+E) log V) time", ["(v+e)logv"], []),
    ("I use a loop.", [], []),
])
def test_complexities_are_read(text, time, space):
    assert tuple([t for t, _ in found] for found in stated_complexities(text)) == (time, space)


PAIR = {"exclude_tasks": [f"code/{p.id}" for p in coding.PROBLEMS if p.id != "pair-sum"]}
GOOD_TEXT = "I store each number in a dictionary and look up target minus the current number. That is O(n) time and O(n) space."


def test_a_program_is_judged_by_running_it(monkeypatch):
    fake = sandboxed(monkeypatch)
    r = evaluate(task("DSA", "dsa", **PAIR), GOOD_TEXT, "print(1)", "python")
    assert r["verdict"] == "CORRECT_COMPLETE" and set(status(r).values()) == {"MET"}
    assert any(t.hidden for t in fake.ran[0])


def test_a_slow_program_is_correct_but_not_efficient(monkeypatch):
    sandboxed(monkeypatch, LARGE="TIME_LIMIT")
    s = status(evaluate(task("DSA", "dsa", **PAIR), "I compare all pairs in O(n^2) time.", "print(1)", "python"))
    assert (s["correctness"], s["edge-cases"], s["efficiency"], s["time"]) == ("MET", "MET", "NOT_SHOWN", "PARTIAL")


def test_a_wrong_program_says_nothing_about_speed(monkeypatch):
    sandboxed(monkeypatch, ORDINARY="WRONG_OUTPUT", EDGE="WRONG_OUTPUT")
    s = status(evaluate(task("DSA", "dsa", **PAIR), GOOD_TEXT, "print(1)", "python"))
    assert (s["correctness"], s["efficiency"]) == ("NOT_SHOWN", "UNVERIFIED")


def test_code_that_was_not_executed_is_unverified_and_not_wrong(monkeypatch):
    sandboxed(monkeypatch, status="NOT_EXECUTED")
    r = evaluate(task("DSA", "dsa", **PAIR), GOOD_TEXT, "print(1)", "python")
    s = status(r)
    assert {s["correctness"], s["edge-cases"], s["efficiency"]} == {"UNVERIFIED"} and s["time"] == "MET"
    assert "not executed" in r["feedback"] and r["verdict"] != "CORRECT_COMPLETE"


def test_a_wrong_complexity_for_a_fast_program_is_a_contradiction(monkeypatch):
    sandboxed(monkeypatch)
    assert status(evaluate(task("DSA", "dsa", **PAIR), "It needs O(n^2) time.", "print(1)", "python"))["time"] == "CONTRADICTED"


def test_trying_out_shows_only_the_examples(monkeypatch):
    fake = sandboxed(monkeypatch)
    task_evaluation_service.try_out("code/pair-sum", "print(1)", "python")
    assert not any(t.hidden for t in fake.ran[0])


# --- debugging, design, projects, behaviour -----------------------------------------------------

HANG = {"exclude_tasks": [f"debug/{c.id}" for c in coding.CASES if c.id != "binary-search-hang"]}


def test_the_cause_matters_in_debugging():
    r = evaluate(task("DEBUGGING", "debugging", **HANG), "low is set to mid, so when low and high are next to each other mid equals low again and the loop never ends. It has to be low = mid + 1.")
    assert r["verdict"] == "CORRECT_COMPLETE"
    r = evaluate(task("DEBUGGING", "debugging", **HANG), "I would restart the server every night.")
    assert status(r)["root-cause"] == "NOT_SHOWN"


def test_a_corrected_program_shows_the_fix_but_not_the_cause(monkeypatch):
    sandboxed(monkeypatch)
    t = task("DEBUGGING", "debugging", **HANG)
    s = status(evaluate(t, "Fixed it now.", t["code"].replace("low = mid\n", "low = mid + 1\n"), "python"))
    assert (s["fix"], s["root-cause"]) == ("MET", "NOT_SHOWN")
    fake = sandboxed(monkeypatch)
    evaluate(t, "Here is the code.", t["code"], "python")
    assert not fake.ran, "the unchanged program is no fix"


def test_a_design_is_judged_by_what_it_addresses():
    t = task("SYSTEM_DESIGN", "system-design", exclude_tasks=[f"design/{s.id}" for s in open_ended.SCENARIOS if s.id != "url-shortener"])
    s = status(evaluate(t, "First I would ask how many users there are and how many links they create per day. I store the code and the long URL in a key value table. "
                           "Popular links are served from a Redis cache. If the main database fails, a replica takes over."))
    assert {s[i] for i in ("requirements", "data", "scaling", "reliability")} == {"MET"}
    assert s["security"] == "NOT_SHOWN"


def test_a_story_needs_more_than_the_team():
    t = task("BEHAVIOURAL", "collaboration")
    good = status(evaluate(t, "During my internship last summer the nightly import broke before a demo. I wrote a script that reproduced the crash and showed it to my colleague. "
                              "In the end we shipped two days late but without the bug. Since then I always ask for a review before merging."))
    assert list(good.values()).count("MET") >= 3 and "NOT_SHOWN" not in good.values()
    vague = status(evaluate(t, "The team is great. Everybody works hard."))
    assert "MET" not in vague.values()


def test_a_statement_against_the_own_documentation_is_pointed_out():
    t = task("PROJECT", "project-depth", project=PROJECT)
    r = evaluate(t, "ShopLite does not store its orders in PostgreSQL.", project=PROJECT)
    assert len(r["differences"]) == 1 and not r["contradictions"]
    assert r["verdict"] != "CONTRADICTED", "nobody knows which of the two is right"


def test_a_model_can_only_point_at_real_sentences(monkeypatch):
    t = task("SYSTEM_DESIGN", "system-design")
    answer = "Purple elephants guard the entrance of the castle at night. They never sleep and they never forget the faces of visitors."
    use(monkeypatch, json.dumps([{"id": "security", "quote": "Purple elephants guard the entrance of the castle at night."}, {"id": "reliability", "quote": "There are replicas of everything."},
                                 {"id": "invented", "quote": "They never sleep and they never forget the faces of visitors."}]))
    r = evaluate(t, answer)
    assert (status(r)["security"], status(r)["reliability"]) == ("PARTIAL", "NOT_SHOWN")
    assert r["judge"] == "RULES_AND_LLM" and "invented" not in status(r)
    use(monkeypatch, "I think this is excellent, 10/10")
    assert evaluate(t, answer)["judge"] == "RULES"


# --- HTTP ---------------------------------------------------------------------------------------

def test_the_whole_way_over_http():
    analysis = client.post(f"{API}/analyse-jd", json={"title": "Backend Engineer", "description": BACKEND_JD, "concepts": [{"id": "x", "name": "SQL"}]})
    assert analysis.status_code == 200
    assert by_id(analysis.json())["dbms"]["concepts"][0]["conceptId"] == "x"
    t = client.post(f"{API}/tasks/next", json={"mode": "FUNDAMENTALS", "competencyId": "java", "difficulty": "INTERMEDIATE"}).json()["task"]
    r = client.post(f"{API}/evaluate", json={"task": t, "answer": "The hash code of the key decides which bucket of the array the entry goes into."})
    assert r.status_code == 200 and r.json()["verdict"] == "CORRECT_INCOMPLETE"
    f = client.post(f"{API}/tasks/follow-up", json={"task": t, "action": "PROBE", "criterionId": "equals", "answer": "x"})
    assert f.status_code == 200 and f.json()["prompt"].endswith("?")
    assert client.get(f"{API}/catalog").json()["competencies"]


@pytest.mark.parametrize("path, body, code", [
    ("analyse-jd", {"title": "Engineer", "description": "x" * 40_000}, 422),
    ("analyse-jd", {"title": "Engineer", "description": "Too short"}, 400),
    ("tasks/next", {"mode": "FUNDAMENTALS", "competencyId": "invented", "difficulty": "INTERMEDIATE"}, 422),
    ("tasks/next", {"mode": "KARAOKE", "competencyId": "java", "difficulty": "INTERMEDIATE"}, 422),
    ("run", {"taskKey": "code/pair-sum", "code": "x" * 20_001, "language": "python"}, 422),
    ("run", {"taskKey": "code/invented", "code": "x", "language": "python"}, 400),
    ("run", {"taskKey": "code/pair-sum", "code": "x", "language": "bash"}, 422),
])
def test_bad_requests_are_refused(path, body, code):
    assert client.post(f"{API}/{path}", json=body).status_code == code


def test_answers_are_never_logged(caplog, monkeypatch):
    t = client.post(f"{API}/tasks/next", json={"mode": "FUNDAMENTALS", "competencyId": "java", "difficulty": "INTERMEDIATE"}).json()["task"]
    monkeypatch.setattr(task_evaluation_service, "_facts", lambda *a: (_ for _ in ()).throw(RuntimeError("SECRET-WORD failed")))
    with caplog.at_level(logging.DEBUG):
        r = client.post(f"{API}/evaluate", json={"task": t, "answer": "SECRET-WORD is what I say here."})
    assert r.status_code == 500 and "SECRET" not in r.text and "SECRET" not in caplog.text


def test_every_competency_for_fundamentals_has_reference_questions():
    assert all(topics.for_competency(c.id) for c in for_mode(FUNDAMENTALS))
    assert set(BY_ID) >= {i for t in topics.TOPICS for i in t.competencies}


def test_rest_status_answer_across_multiple_sentences_is_met():
    t = task("FUNDAMENTALS", "rest-api")
    answer = (
        "Endpoints use resource nouns like /orders with HTTP methods GET and POST. "
        "2xx status codes like 200 or 201 report success. "
        "4xx status codes such as 400 or 404 report client mistakes, while 5xx codes report server failures."
    )
    s = status(evaluate(t, answer))
    assert s["resources"] == "MET"
    assert s["status"] == "MET"


def test_study_guide_returns_curated_core_and_deep_points():
    res = client.post(f"{API}/study-guide", json={"competencyId": "rest-api", "conceptName": "REST API Design"})
    assert res.status_code == 200
    body = res.json()
    assert body["found"] is True
    assert len(body["topics"]) >= 1
    first = body["topics"][0]
    assert first["overviewQuestion"]
    assert len(first["corePoints"]) >= 2
    assert all(p["fact"] and p["probe"] for p in first["corePoints"])
