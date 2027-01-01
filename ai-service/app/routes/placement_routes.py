"""Placement preparation: reads job descriptions, and asks and judges the tasks of an adaptive interview.

Stateless like the other services here: the backend holds the interview and sends what is needed with each request.
"""
import logging
from typing import Dict, List, Literal, Optional

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, Field, field_validator

from app.knowledge import topics
from app.knowledge.competencies import BY_ID, COMPETENCIES, as_dict
from app.routes.interview_routes import Citation, OpenMisconception, SourceChunk
from app.services import interview_task_service, job_description_service, open_sources, role_service, task_evaluation_service
from app.services.code_sandbox import LANGUAGES, MAX_CODE_CHARS, sandbox
from app.services.competency_mapping_service import map_competencies

logger = logging.getLogger(__name__)
router = APIRouter(prefix="/api/placement", tags=["Placement"])

Level = Literal["FOUNDATIONAL", "INTERMEDIATE", "ADVANCED", "EXPERT"]
Mode = Literal["FUNDAMENTALS", "DSA", "DEBUGGING", "SYSTEM_DESIGN", "PROJECT", "BEHAVIOURAL"]
Kind = Literal["CONCEPTUAL", "CODING", "DEBUGGING", "DESIGN", "PROJECT", "BEHAVIOURAL"]
Dimension = Literal["CONCEPTUAL_UNDERSTANDING", "TECHNICAL_EXPLANATION", "PRACTICAL_APPLICATION", "PROBLEM_SOLVING", "DEBUGGING", "COMPLEXITY_ANALYSIS", "TRADE_OFF_REASONING", "COMMUNICATION",
                    "TIME_CONSTRAINED_PERFORMANCE"]


class GraphConcept(BaseModel):
    id: str = Field(..., min_length=1, max_length=128)
    name: str = Field(..., min_length=1, max_length=200)
    domain: Optional[str] = Field(None, max_length=200)
    description: Optional[str] = Field(None, max_length=2000)


class AnalyseRequest(BaseModel):
    title: str = Field(..., min_length=2, max_length=200)
    description: str = Field(..., min_length=1, max_length=job_description_service.MAX_CHARS)
    concepts: List[GraphConcept] = Field(default_factory=list, max_length=2000)


class AnalyseRoleRequest(BaseModel):
    role: str = Field(..., min_length=2, max_length=200)
    concepts: List[GraphConcept] = Field(default_factory=list, max_length=2000)


class StudyPagesRequest(BaseModel):
    name: str = Field(..., min_length=1, max_length=200)
    concepts: List[str] = Field(default_factory=list, max_length=40)
    excludeUrls: List[str] = Field(default_factory=list, max_length=200)
    limit: int = Field(1, ge=1, le=3)


class StudyGuideRequest(BaseModel):
    competencyId: Optional[str] = Field(None, max_length=80)
    conceptName: Optional[str] = Field(None, max_length=200)
    domain: Optional[str] = Field(None, max_length=120)


class TaskConcept(GraphConcept):
    chunks: List[SourceChunk] = Field(default_factory=list, max_length=12)

    def plain(self) -> dict:
        return {"id": self.id, "name": self.name, "domain": self.domain, "chunks": [c.passage() for c in self.chunks]}


class Project(BaseModel):
    id: str = Field(..., min_length=1, max_length=64)
    name: str = Field(..., min_length=1, max_length=200)
    summary: Optional[str] = Field(None, max_length=8000)
    contribution: Optional[str] = Field(None, max_length=8000)
    technologies: List[str] = Field(default_factory=list, max_length=40)
    documentation: Optional[str] = Field(None, max_length=60_000)


class Unresolved(BaseModel):
    """A criterion that the student did not meet in an earlier interview"""
    taskKey: str = Field(..., max_length=200)
    criterionId: str = Field(..., max_length=64)


class NextTaskRequest(BaseModel):
    mode: Mode
    competencyId: str = Field(..., max_length=64)
    competencyName: Optional[str] = Field(None, max_length=200)
    difficulty: Level
    dimension: Optional[Dimension] = None
    concepts: List[TaskConcept] = Field(default_factory=list, max_length=8)
    excludeTasks: List[str] = Field(default_factory=list, max_length=500)
    excludePrompts: List[str] = Field(default_factory=list, max_length=300)
    unresolved: List[Unresolved] = Field(default_factory=list, max_length=20)
    project: Optional[Project] = None
    roleTitle: str = Field("Software Engineer", min_length=1, max_length=200)
    company: Optional[str] = Field(None, max_length=200)

    @field_validator("competencyId")
    @classmethod
    def _known(cls, value: str) -> str:
        if value not in BY_ID and not role_service.DISCOVERED_ID.fullmatch(value):
            raise ValueError("unknown competency")
        return value


class TaskCriterion(BaseModel):
    id: str = Field(..., max_length=64)
    dimension: Dimension
    text: str = Field(..., max_length=2000)
    probe: str = Field(..., max_length=2000)
    core: bool


class Task(BaseModel):
    taskKey: str = Field(..., max_length=200)
    mode: Mode
    kind: Kind
    competencyId: str
    conceptId: Optional[str] = None
    conceptName: Optional[str] = None
    difficulty: Level
    title: str
    prompt: str = Field(..., max_length=6000)
    grounding: Literal["MATERIAL", "REFERENCE", "PROJECT"]
    criteria: List[TaskCriterion] = Field(..., min_length=1, max_length=20)
    minutes: int
    code: Optional[str] = Field(None, max_length=MAX_CODE_CHARS)
    codeLanguage: Optional[str] = None
    log: Optional[str] = None
    coding: Optional[dict] = None
    citations: List[Citation] = Field(default_factory=list)
    extension: Optional[str] = None


class NextTaskResponse(BaseModel):
    task: Optional[Task]
    limitation: Optional[str]
    revisits: bool


class FollowUpRequest(BaseModel):
    task: Task
    action: Literal["PROBE", "CLARIFY", "COUNTEREXAMPLE"]
    criterionId: Optional[str] = Field(None, max_length=64)
    sentence: Optional[str] = Field(None, max_length=2000)
    answer: str = Field("", max_length=task_evaluation_service.MAX_ANSWER_CHARS)
    askedPrompts: List[str] = Field(default_factory=list, max_length=50)


class FollowUpResponse(BaseModel):
    prompt: str
    type: str
    purpose: str
    wordedBy: Literal["RULES", "OLLAMA"]


class EvaluateRequest(BaseModel):
    task: Task
    answer: str = Field("", max_length=task_evaluation_service.MAX_ANSWER_CHARS)
    code: Optional[str] = Field(None, max_length=MAX_CODE_CHARS)
    language: Optional[Literal["python", "java", "cpp"]] = None
    focus: Optional[str] = Field(None, max_length=64)
    chunks: List[SourceChunk] = Field(default_factory=list, max_length=12)
    openMisconceptions: List[OpenMisconception] = Field(default_factory=list, max_length=10)
    project: Optional[Project] = None


class CriterionStatus(BaseModel):
    id: str
    status: Literal["MET", "PARTIAL", "NOT_SHOWN", "CONTRADICTED", "UNVERIFIED"]
    sentence: Optional[str]
    note: Optional[str]
    basis: Literal["MEANING", "ENTAILMENT", "EXECUTION", "COMPARISON", "LLM"]
    confidence: Optional[float]


class Contradiction(BaseModel):
    sentence: str
    source: Citation
    explanation: str
    repeatsMisconceptionId: Optional[str] = None


class EvaluateResponse(BaseModel):
    verdict: Literal["CORRECT_COMPLETE", "CORRECT_INCOMPLETE", "PARTIALLY_CORRECT", "CONTRADICTED", "UNSUPPORTED", "UNCLEAR"]
    declined: bool
    criteria: List[CriterionStatus]
    contradictions: List[Contradiction]
    differences: List[Contradiction]
    sentences: List[Dict]
    execution: Optional[Dict]
    judge: Literal["RULES", "RULES_AND_LLM"]
    feedback: str


class RunRequest(BaseModel):
    taskKey: str = Field(..., max_length=200)
    code: str = Field(..., min_length=1, max_length=MAX_CODE_CHARS)
    language: Literal["python", "java", "cpp"]


def _answer(what: str, action):
    try:
        return action()
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    except open_sources.SourceUnavailable as exc:
        raise HTTPException(status_code=503, detail=str(exc))
    except Exception as exc:
        # The message could quote the student or the job description, so log only what kind of failure it was
        logger.error("%s failed: %s", what, type(exc).__name__)
        raise HTTPException(status_code=500, detail=f"{what} failed")


@router.get("/catalog")
def read_catalog():
    """The competencies that job descriptions are read for, and whether programs can be executed."""
    return {"competencies": [as_dict(c) for c in COMPETENCIES], "sandboxAvailable": sandbox.is_available(), "languages": list(LANGUAGES)}


@router.post("/analyse-jd")
def analyse(request: AnalyseRequest):
    """The requirements of a job description and the competencies behind them, connected with the given concepts."""
    def action():
        result = job_description_service.analyse(request.title, request.description)
        mapped = map_competencies([c["id"] for c in result["competencies"]], [c.model_dump() for c in request.concepts])
        for c in result["competencies"]:
            c.update(mapped[c["id"]])
        return result
    return _answer("The analysis of the job description", action)


@router.post("/analyse-role")
def analyse_role(request: AnalyseRoleRequest):
    """What current postings for a role ask for, in the same form as an analysed job description."""
    def action():
        result, extra = role_service.analyse(request.role)
        mapped = map_competencies([c["id"] for c in result["competencies"]], [c.model_dump() for c in request.concepts], extra)
        for c in result["competencies"]:
            c.update(mapped[c["id"]])
        return result
    return _answer("The research of the role", action)


@router.post("/study-pages")
def study_pages(request: StudyPagesRequest):
    """Texts from an open encyclopedia to read up on a skill, with their address and licence."""
    return _answer("The search for study material", lambda: {"pages": role_service.study_pages(request.name, request.concepts, request.excludeUrls, request.limit)})


def _serialize_topic(topic: topics.Topic) -> dict:
    return {
        "id": topic.id,
        "name": topic.name,
        "competencies": list(topic.competencies),
        "concepts": list(topic.concepts),
        "overviewQuestion": topic.question,
        "deeperQuestion": topic.deeper,
        "corePoints": [{"id": p.id, "dimension": p.dimension, "fact": p.fact, "probe": p.probe} for p in topic.core],
        "deepPoints": [{"id": p.id, "dimension": p.dimension, "fact": p.fact, "probe": p.probe} for p in topic.deep],
    }


@router.post("/study-guide")
def study_guide(request: StudyGuideRequest):
    """Returns curated core & deep engineering points and self-check questions matching a concept or competency."""
    matched: List[topics.Topic] = []
    cid = (request.competencyId or "").strip().lower()
    if cid:
        matched.extend(topics.for_competency(cid))

    cname = (request.conceptName or "").strip().lower()
    if cname:
        cname_words = [w for w in cname.replace("-", " ").replace("_", " ").split() if len(w) >= 3]
        for t in topics.TOPICS:
            if t in matched:
                continue
            concept_match = any(c.lower() == cname or c.lower() in cname or cname in c.lower() for c in t.concepts)
            name_match = cname in t.name.lower() or any(w in t.name.lower() for w in cname_words if len(w) >= 5)
            fact_match = any(cname in p.fact.lower() for p in (*t.core, *t.deep))
            if concept_match or name_match or fact_match:
                matched.append(t)

    if not matched and request.domain:
        dom = request.domain.strip().lower()
        dom_map = {"os": "os", "operating systems": "os", "dbms": "dbms", "databases": "dbms",
                   "sql": "sql", "cn": "networking", "dsa": "dsa", "oop": "java", "java": "java"}
        comp_key = dom_map.get(dom, dom)
        matched.extend(topics.for_competency(comp_key)[:2])

    return {"found": len(matched) > 0, "topics": [_serialize_topic(t) for t in matched[:3]]}


@router.post("/tasks/next", response_model=NextTaskResponse)
def next_task(request: NextTaskRequest):
    return _answer("The choice of a question", lambda: interview_task_service.next_task(
        request.mode, request.competencyId, request.difficulty, [c.plain() for c in request.concepts], request.excludeTasks, request.excludePrompts,
        [u.model_dump() for u in request.unresolved], request.dimension, request.project.model_dump() if request.project else None, request.roleTitle, request.company,
        request.competencyName))


@router.post("/tasks/follow-up", response_model=FollowUpResponse)
def follow_up(request: FollowUpRequest):
    if request.action == "COUNTEREXAMPLE" and not request.sentence:
        raise HTTPException(status_code=400, detail="A counterexample needs the statement that it is about")
    return _answer("The follow-up question", lambda: interview_task_service.follow_up(
        request.task.model_dump(), request.action, request.criterionId, request.sentence, request.answer, request.askedPrompts))


@router.post("/evaluate", response_model=EvaluateResponse)
def evaluate(request: EvaluateRequest):
    return _answer("The evaluation of the answer", lambda: task_evaluation_service.evaluate(
        request.task.model_dump(), request.answer, request.code, request.language, [c.passage() for c in request.chunks],
        [{"id": m.id, "claim": m.claim, "source_quote": m.sourceQuote} for m in request.openMisconceptions],
        request.project.model_dump() if request.project else None, request.focus))


@router.post("/run")
def run(request: RunRequest):
    """Runs a program on the visible examples of its task."""
    return _answer("The execution", lambda: task_evaluation_service.try_out(request.taskKey, request.code, request.language))
