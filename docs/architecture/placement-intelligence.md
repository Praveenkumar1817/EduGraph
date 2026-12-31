# Placement Intelligence 2.0

How EduGraph prepares a student for one particular job. This document holds the assessment of what existed, the
decisions that follow from it, and the roadmap.

## 1. Assessment of the previous Placement Prep

What was good, and is reused unchanged: sentence-level grounding (`bge-small` + DeBERTa NLI) with exact quotes, the
rule that one answer moves BKT/FSRS once, misconception memory, prerequisite ordering, and the separation of slow AI
calls from transactions.

What was conceptually weak:

| Weakness | Where | Consequence |
|---|---|---|
| A role is a hand-written list of subject weights | `RoleProfileRegistry` | Every "Backend Developer" job is the same job |
| Readiness is `0.70 x mastery + 0.30 x recall` with a 60% floor | `InterviewReadinessService` | Knowing is taken for being able to; no notion of how much evidence there is |
| Questions go to the concept asked about least | `InterviewPrepService.nextConcept` | The answer just given has no influence on the next question |
| Every answer is graded as "which source sentences did you restate" | `interview_service.evaluate_answer` | Wrong tool for code, debugging, design, projects and behavioural answers |
| `CODING` questions ask for prose | `_CODING_TEMPLATE` | No statement about correctness is possible |
| A failed point is reported, never probed | - | An interview without follow-ups is a quiz |

Two defects were found on the way: the backend did not compile from a clean checkout (`getRoleCheatSheet`), and every
question generated without Ollama failed with HTTP 500. Both are fixed.

## 2. Decisions

**Two layers that are never merged.** *Knowledge* (BKT mastery, FSRS recall) stays where it is, in Neo4j. *Interview
competency* is a new layer, estimated from what a student did in interviews. Knowledge is shown next to it, and is only
a weak starting assumption for one dimension: conceptual understanding.

**Evidence is stored, estimates are not.** `competency_evidence` holds one row per observation. Ability, confidence and
readiness are computed from it by one policy (`EvidencePolicy`), so they cannot disagree with it and a better policy
applies to old evidence too. Role drills and teach-backs are read as evidence from their own tables, not copied.

**The interviewer is a state machine, the models are its senses.** `InterviewConductor` (pure Java) decides what
happens next. The AI service words questions and judges answers. A language model never decides on state, scores,
persistence or stopping.

**One shape for every task.** A task is a prompt and a rubric of criteria; each criterion has a dimension and a probe
that asks for it. An evaluation gives each criterion a status with the student's own words as evidence. Follow-ups come
from criteria that are still open, for every interview mode. How the status is found depends on the kind of task.

**Honest about sources.** A task says whether it is grounded in the student's `MATERIAL`, in reviewed reference notes of
EduGraph (`REFERENCE`), or in the student's own `PROJECT`. If there is no basis for a question, the interview says so
instead of asking something generic.

**No percentages of success.** Readiness is one of four states. The only number is the share of the job's requirements
that has been demonstrated, and it is labelled as that.

### Who owns what

| Data | Store |
|---|---|
| Concepts, prerequisites, passages, BKT/FSRS state | Neo4j (existing) |
| Misconceptions, goals, plans, workflows, role drills, teach-backs | PostgreSQL (existing) |
| Opportunities, JD analyses, projects, adaptive interviews, turns, evidence, preparation activities | PostgreSQL (new, `V4`) |
| Competency vocabulary, reference notes, coding problems with hidden tests | AI service (`app/knowledge`) |

An analysis refers to concepts by id; no part of the graph is copied to PostgreSQL, and no nodes are created for
keywords of a job description. Requirements without a concept are kept as a gap in coverage.

## 3. Components

```
JD text ──► job_description_service ──► requirements (quote, location, classification, confidence, method)
                                          │
graph concepts ──► competency_mapping_service ──► competencies ──► RequirementPrioritizer (rules with reasons)
                                                                         │
      BKT/FSRS, misconceptions ─┐                                        ▼
      interview evidence ───────┴──► CompetencyEstimator ──► ReadinessService ──► PreparationPlanner
                                          ▲                                         │
InterviewConductor ◄─► AdaptiveInterviewService ──► evidence, BKT, misconceptions   │
        ▲                    │                                                      │
        │                    ├─► interview_task_service   (primary questions, follow-ups)
        │                    ├─► task_evaluation_service  (a strategy per kind of task)
        └────────────────────┴─► code_sandbox             (Docker, no network) ◄────┘
```

### From an answer to the next question

`InterviewConductor.decide` looks at the thread (a primary question with its follow-ups) in this order:

1. The time or the question limit is reached: finish.
2. The answer contradicts the reference: ask for a counterexample, once per thread.
3. An essential criterion is open and was not probed yet: probe it.
4. The student could not add anything in two answers in a row: leave the topic.
5. The thread was strong: the same competency one level harder, or in another kind of task.
6. The competency has enough evidence, or there is no further question: next competency, then finish.

### How evidence counts

- The answers of one thread are one observation per dimension, because follow-ups lead towards the answer.
- A task solved again, or an answer given twice, is practice: it is stored, but is not independent evidence.
- A success at a hard level says more than one at an easy level; a failure at a hard level says less.
- Old evidence loses weight. Confidence depends on the amount of evidence, not on the result.
- Something demonstrated for one job counts for another only through that job's own requirements.

## 4. Code execution

Code of students runs only in a container: no network, read-only root, no capabilities, an unprivileged user, and limits
for memory, processes, CPU and time. Hidden tests stay in the AI service; the container receives inputs, never expected
outputs. Without Docker or the image, the answer says "not executed" and correctness stays unverified.

```bash
docker build -t edugraph-sandbox:1 ai-service/sandbox
```

## 5. Roadmap

1. Audit and design (this document)
2. JD intelligence: opportunities, extraction, classification, mapping, prioritisation
3. Competency model: dimensions, evidence, estimates, confidence
4. Adaptive interviews: conductor, follow-ups, difficulty, stopping
5. Task-specific evaluation, sandbox
6. Preparation planner
7. Readiness per opportunity
8. Workspace in the frontend, Student Hub
9. Tests, regression, live run
