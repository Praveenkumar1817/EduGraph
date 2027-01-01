"""Roles: what current postings have in common, skills outside the catalogue, and study pages. The web is a stand-in."""
import io
import json
import urllib.error
from email.message import Message
from urllib.parse import parse_qs, urlsplit

import pytest
from fastapi.testclient import TestClient

from app import config
from app.main import app
from app.services import interview_task_service, open_sources, role_service
from app.services.competency_mapping_service import map_competencies

client = TestClient(app)
API = "/api/placement"

SOC = """<h2>Requirements</h2><ul><li>Strong knowledge of computer networks</li><li>Experience with SIEM tools and Python</li>{extra}</ul>
<h2>Responsibilities</h2><ul><li>Work with Splunk and improve our vulnerability management</li></ul>
<h2>Benefits</h2><p>We offer parental leave to every colleague, and Power Yoga.</p>"""
ARTICLES = {
    "Security information and event management": "Field of computer security", "Splunk": "American technology company", "Splunk (software)": "Software to search and monitor machine data",
    "Vulnerability management": "Cycle of working with software vulnerabilities", "Parental leave": "Time taken off to care for a newborn",
    "Python (programming language)": "General-purpose programming language", "Python": "Genus of snakes", "Computer network": "Network that allows computers to share resources and communicate",
}
REDIRECTS = {"SIEM": "Security information and event management", "vulnerability management": "Vulnerability management", "parental leave": "Parental leave", "Computer Networks": "Computer network"}
TEXT = "SIEM is a field of computer security that combines events from many systems.\n\n== Usage ==\n" + "SIEM tools collect log data and raise an alert when a rule matches. " * 15 + "\n\n== History ==\nThe term was coined in 2005.\n\n=== Early years ===\nNobody used it.\n\n== Components ==\nA SIEM has a collector.\n\n== See also ==\nLog management"


class Web:
    """Answers like the job board and the encyclopedia do"""
    def __init__(self):
        self.jobs = {}
        self.asked = []
        self.failures = []

    def __call__(self, request, timeout):
        parts = urlsplit(request.full_url)
        query = {k: v[0] for k, v in parse_qs(parts.query).items()}
        self.asked.append((parts.hostname, query))
        if self.failures and parts.hostname == self.failures[0][0]:
            _, code, headers = self.failures.pop(0)
            message = Message()
            for k, v in headers.items():
                message[k] = v
            raise urllib.error.HTTPError(request.full_url, code, "no", message, io.BytesIO())
        if parts.hostname == "himalayas.app":
            answer = {"jobs": self.jobs.get(query["q"].lower(), []) if query["page"] == "1" else []}
        elif query["prop"] == "extracts":
            answer = {"query": {"pages": [{"title": query["titles"], "extract": TEXT}]}}
        else:
            names = query["titles"].split("|")
            pages = {REDIRECTS.get(n, n) for n in names}
            answer = {"query": {"redirects": [{"from": n, "to": REDIRECTS[n]} for n in names if n in REDIRECTS],
                                "pages": [{"title": t, "description": ARTICLES[t], "fullurl": "https://en.wikipedia.org/wiki/" + t.replace(" ", "_")} if t in ARTICLES
                                          else {"title": t, "missing": True} for t in pages]}}
        reply = io.BytesIO(json.dumps(answer).encode())
        reply.url = request.full_url
        return reply


def job(n, title="SOC Analyst", company=None, text=SOC, extra=""):
    return {"title": title, "companyName": company or f"Company {n}", "guid": f"https://himalayas.app/jobs/{n}", "description": text.replace("{extra}", extra)}


@pytest.fixture
def web(monkeypatch):
    fake = Web()
    fake.jobs["soc analyst"] = [job(n) for n in range(10)]
    other = "<h2>Requirements</h2><ul><li>Good at selling to customers</li></ul><p>We offer parental leave to every colleague.</p>"
    for q in role_service._OTHER_JOBS:
        fake.jobs[q] = [job(f"{q}-{n}", "Other", text=other) for n in range(5)]
    monkeypatch.setattr(open_sources.urllib.request, "urlopen", fake)
    monkeypatch.setattr(open_sources, "_cache", {})
    monkeypatch.setattr(open_sources.time, "sleep", lambda s: None)
    monkeypatch.setattr(config, "OPEN_SOURCES_ENABLED", True)
    return fake


def by_name(result):
    return {c["name"]: c for c in result["competencies"]}


# --- the profile of a role ------------------------------------------------------------------------

def test_a_role_is_what_its_postings_have_in_common(web):
    web.jobs["soc analyst"][0] = job(0, extra="<li>Knowledge of Kubernetes is required</li>")
    result, extra = role_service.analyse("SOC Analyst")
    found = by_name(result)
    assert found["Computer Networks"]["classification"] == "EXPLICIT_MANDATORY"
    assert (found["Computer Networks"]["postings"], found["Computer Networks"]["requiredIn"]) == (10, 10)
    assert "Kubernetes" not in found, "one posting is no pattern"
    assert result["research"]["postings"] == 10 and result["research"]["limitation"] is None


def test_skills_outside_the_catalogue_are_discovered_and_benefits_are_not(web):
    result, extra = role_service.analyse("SOC Analyst")
    names = {c.name for c in extra.values()}
    assert {"SIEM", "Vulnerability management"} <= names
    assert not {n for n in names if "leave" in n.lower() or "yoga" in n.lower()}
    siem = by_name(result)["SIEM"]
    assert siem["id"] == "skill-siem" and siem["modes"] == ["FUNDAMENTALS"] and siem["dimensions"]


def test_every_requirement_is_quoted_from_a_posting_with_its_address(web):
    result, _ = role_service.analyse("SOC Analyst")
    texts = {j["guid"]: open_sources.plain_text(j["description"]) for j in web.jobs["soc analyst"]}
    assert result["requirements"]
    for r in result["requirements"]:
        assert r["text"] in texts[r["sourceUrl"]]
        assert r["sourceName"].startswith("Company ")
    ids = {r["id"] for r in result["requirements"]}
    assert all(set(c["requirementIds"]) <= ids for c in result["competencies"])


def test_postings_of_other_jobs_and_of_one_big_company_do_not_shape_a_role(web):
    web.jobs["soc analyst"] = [job(n) for n in range(6)] + [job(100 + n, company="Big") for n in range(9)] + [job(200 + n, "Pastry Chef") for n in range(9)]
    assert role_service.analyse("SOC Analyst")[0]["research"]["postings"] == 8


@pytest.mark.parametrize("role, title, fits", [
    ("Backend Developer", "Senior Back End Engineer", True), ("Data Analyst", "Analytics Engineer, Data", True), ("Data Analyst", "Board Certified Behavior Analyst", False),
    ("Senior Backend Developer (m/f/d)", "Backend Engineer", True), ("Developer", "Java Developer", True), ("AI Engineer", "Email Engineer", False)])
def test_titles_that_fit_a_role(web, role, title, fits):
    web.jobs[role.lower()] = [job(1, title)]
    assert bool(role_service.relevant_postings(role)) is fits


def test_a_role_without_postings_is_refused_and_not_invented(web):
    reply = client.post(f"{API}/analyse-role", json={"role": "Dragon Tamer"})
    assert reply.status_code == 400 and "No current posting fits" in reply.json()["detail"]


def test_the_level_follows_the_role(web):
    for role, level in (("SOC Analyst", "INTERMEDIATE"), ("Junior SOC Analyst", "INTERMEDIATE"), ("Senior SOC Analyst", "EXPERT")):
        web.jobs[role.lower()] = web.jobs["soc analyst"]
        assert role_service.analyse(role)[0]["targetLevel"] == level


def test_the_endpoint_connects_discovered_skills_with_the_graph(web):
    reply = client.post(f"{API}/analyse-role", json={"role": "SOC Analyst", "concepts": [{"id": "c9", "name": "siem"}, {"id": "c1", "name": "DNS"}]})
    assert reply.status_code == 200, reply.text
    found = by_name(reply.json())
    assert [c["conceptId"] for c in found["SIEM"]["concepts"]] == ["c9"] and not found["SIEM"]["concepts"][0]["uncertain"]
    assert found["Vulnerability management"]["missingConcepts"] == ["Vulnerability management"]


# --- the sources ----------------------------------------------------------------------------------

def test_answers_are_kept_and_nothing_but_the_role_is_sent(web):
    role_service.analyse("SOC Analyst")
    first = len(web.asked)
    role_service.analyse("SOC Analyst")
    assert len(web.asked) == first
    assert {h for h, _ in web.asked} == {"himalayas.app", "en.wikipedia.org"}
    assert {q["q"] for h, q in web.asked if h == "himalayas.app"} == {"SOC Analyst", *role_service._OTHER_JOBS}


def test_a_source_that_asks_to_wait_is_asked_once_more(web):
    web.failures = [("himalayas.app", 429, {"Retry-After": "1"})]
    assert role_service.analyse("SOC Analyst")[0]["research"]["postings"] == 10


def test_without_the_encyclopedia_the_profile_says_what_is_missing(web):
    web.failures = [("en.wikipedia.org", 429, {"Retry-After": "600"})] * 9
    result, extra = role_service.analyse("SOC Analyst")
    assert not extra and "Computer Networks" in by_name(result)
    assert "missing for now" in result["research"]["limitation"]


def test_without_the_job_board_the_reason_is_given(web):
    web.failures = [("himalayas.app", 500, {})] * 9
    reply = client.post(f"{API}/analyse-role", json={"role": "SOC Analyst"})
    assert reply.status_code == 503 and "job board" in reply.json()["detail"]


def test_looking_things_up_can_be_switched_off(web, monkeypatch):
    monkeypatch.setattr(config, "OPEN_SOURCES_ENABLED", False)
    assert client.post(f"{API}/analyse-role", json={"role": "SOC Analyst"}).status_code == 503
    assert not web.asked


def test_an_answer_from_another_host_is_not_used(web, monkeypatch):
    def elsewhere(request, timeout):
        reply = web(request, timeout)
        reply.url = "http://127.0.0.1/admin"
        return reply
    monkeypatch.setattr(open_sources.urllib.request, "urlopen", elsewhere)
    with pytest.raises(open_sources.SourceUnavailable):
        open_sources.postings("SOC Analyst")


def test_the_text_of_a_posting_keeps_headings_and_bullets_and_drops_scripts():
    text = open_sources.plain_text("<script>x()</script><h3>What <b>you</b> need</h3><ul><li><p>Java &amp; SQL</p></li><li>Go</li></ul>")
    assert text.splitlines() == ["## What you need", "- Java & SQL", "- Go"]


# --- study pages ----------------------------------------------------------------------------------

def test_a_study_page_is_about_the_skill_and_names_its_licence(web):
    page, = role_service.study_pages("SIEM", [])
    assert page["concept"] == "SIEM" and page["url"].endswith("Security_information_and_event_management") and page["licence"] == "CC BY-SA 4.0"
    assert "collect log data" in page["text"] and "A SIEM has a collector." in page["text"]
    assert not any(w in page["text"] for w in ("2005", "Nobody used it", "Log management", "=="))


def test_the_right_sense_of_a_name_is_chosen(web):
    assert role_service.resolve(["Python"])["Python"].title == "Python (programming language)"
    assert role_service.resolve(["Splunk"])["Splunk"].title == "Splunk (software)"
    assert role_service.resolve(["parental leave", "Nonsense"]) == {}


@pytest.mark.parametrize("description, body", [
    ("International standards organization", True), ("Measurement standards laboratory in the United States", True), ("Information security certification", True),
    ("American technology company", True), ("1994 software engineering book", True), ("Organization of data in a table", False), ("Practice of protecting information by a company", False), ("Field of computer security", False)])
def test_organizations_and_certificates_are_no_skills(description, body):
    assert role_service._is_body(description) is body


def test_known_pages_are_not_offered_again_and_long_ones_are_cut(web, monkeypatch):
    url = role_service.study_pages("SIEM", [])[0]["url"]
    assert role_service.study_pages("SIEM", [], [url]) == []
    monkeypatch.setattr(config, "STUDY_PAGE_MAX_WORDS", 15)
    assert len(open_sources.article_text("X").split()) <= 16


# --- interviews about discovered skills -----------------------------------------------------------

def test_a_discovered_skill_is_asked_about_from_its_study_page(web):
    page, = role_service.study_pages("SIEM", [])
    request = {"mode": "FUNDAMENTALS", "competencyId": "skill-siem", "competencyName": "SIEM", "difficulty": "FOUNDATIONAL",
               "concepts": [{"id": "c9", "name": "SIEM", "chunks": [{"chunkId": "k1", "content": page["text"], "resourceId": "r", "resourceTitle": page["title"], "pageNumber": 1}]}]}
    reply = client.post(f"{API}/tasks/next", json=request)
    assert reply.status_code == 200, reply.text
    task = reply.json()["task"]
    assert task["grounding"] == "MATERIAL" and task["competencyId"] == "skill-siem" and all(c["quote"] in page["text"] for c in task["citations"])


def test_without_material_a_discovered_skill_has_no_question_and_says_so():
    result = interview_task_service.next_task("FUNDAMENTALS", "skill-siem", "FOUNDATIONAL", name="SIEM")
    assert result["task"] is None and "about SIEM" in result["limitation"]


def test_unknown_competencies_are_still_refused():
    assert client.post(f"{API}/tasks/next", json={"mode": "FUNDAMENTALS", "competencyId": "nonsense", "difficulty": "FOUNDATIONAL"}).status_code == 422
    with pytest.raises(KeyError):
        map_competencies(["skill-unknown"], [])
