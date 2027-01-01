# Placement Intelligence 2.0

How EduGraph prepares a student for a role or for one particular job. This document holds the assessment of what existed, the
decisions that follow from it, how it was built, and its limits.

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
      interview evidence ───────┴──► CompetencyEstimator ──► ReadinessPolicy ───► PreparationPlanner
                                          ▲                                         │
InterviewConductor ◄─► AdaptiveInterviewService ──► evidence, BKT, misconceptions   │
        ▲                    │                                                      │
        │                    ├─► interview_task_service   (primary questions, follow-ups)
        │                    ├─► task_evaluation_service  (a strategy per kind of task)
        └────────────────────┴─► code_sandbox             (Docker, no network) ◄────┘
```

### From a role to a profile

A student types a role. There is no list of roles and no hand-picked page; everything is looked up at that moment.

1. **Postings.** `open_sources.postings` asks the public API of Himalayas. Titles have to fit the role, and a company
   counts at most twice. With fewer than five postings the role is refused, and nothing is invented.
2. **What they share.** The rules for job descriptions read each posting. What counts is in how many of them a skill is
   asked for: half, or 30% as a requirement, makes it required; 25% implied; 15% a hint; below that it is left out.
3. **Skills that the catalogue does not know.** `role_service` takes terms that are common here and rare in postings for
   other jobs, looks them up on Wikipedia, and keeps those whose article is closer to something one can learn than to a
   benefit, a degree or a place. Organizations, certificates and books are left out. Their ids start with `skill-`.
4. **The same form as an analysed job.** So priorities, readiness, plan and interviews need no second path. Every
   requirement keeps its sentence, the posting and the address.
5. **Study texts.** `StudyMaterialService` looks in the background for up to eight skills without material.
   `ArticleImporter` stores an article as a resource with its source and licence, through the same chunking, embeddings
   and tagging as an upload. New concepts get the status `CANDIDATE` and wait for the faculty review. Then the role is
   analysed again, and questions are made from the new passages.

A job with a description skips steps 1 to 3, and its student can start step 5. The AI service only calls these two fixed hosts, one
request at a time for Wikipedia, and keeps answers for a day. An address that a user gives is read by
`PublicPageFetcher`, which refuses private networks. Only names of roles and skills leave the system.

### From an answer to the next question

`InterviewConductor.decide` applies these rules in order. A *thread* is a primary question with its follow-ups, and
`ThreadOutcome` is what the whole thread showed.

1. The time or the question limit is reached: finish.
2. The student added nothing in two answers in a row, or the thread has three follow-ups: leave the question.
3. A statement contradicts the reference: ask for a counterexample, once per thread.
4. An essential criterion was touched on but unclear: ask to clarify it. Each criterion is probed once.
5. An essential criterion is missing: probe it.
6. The first answer was complete: one question that goes deeper.
7. Next task. A strong thread leads to the same subject one level harder, once. Otherwise the subject asked about least
   comes next, the most important first. After a weak thread, the subject returns one level easier.
8. Every subject was asked about three times (six if there is only one), or there is no further task: finish.

### How evidence counts

- The answers of one thread are one observation per dimension, because follow-ups lead towards the answer.
- A task solved again, or an answer given twice, is practice: it is stored, but is not independent evidence.
- A success at a hard level says more than one at an easy level; a failure at a hard level says less.
- Old evidence loses weight. Confidence depends on the amount of evidence, not on the result.
- Something demonstrated for one job counts for another only through that job's own requirements.
- BKT and FSRS are updated once per thread, by the first answer alone, through `CognitiveStateService`.

### Readiness

| State | One competency | The job |
|---|---|---|
| `INSUFFICIENT_EVIDENCE` | Weight of the evidence below 1.5 | Fewer than half of the requirements were assessed |
| `DEVELOPING` | Ability below 0.65, or not shown at the level of the job | Anything in between |
| `DEMONSTRATED` | Ability from 0.65, shown at that level | At least 80% of the requirements, and all critical ones |
| `CONSISTENTLY_DEMONSTRATED` | Ability from 0.75, evidence from 3.5, on two days or more | Every requirement, consistently |

The numbers are judgement calls, not values fitted to interview results. `EvidencePolicy` and `ReadinessPolicy` are the
only places that hold them.

### The plan

`PreparationPlanner` (pure Java) turns what is missing into activities. Each one names the competency, the reason, the
evidence behind it and what it will show. The type follows from the gap: a contradiction leads to a misconception to
correct, fading recall to a revision, missing debugging evidence to a debugging task. The first step of every competency
of a tier comes before the second step of any. `StudyPlanScheduler`, which already plans study goals, spreads them over
the days until the interview.

`PreparationPlanService` renews the plan after each interview. Activities that stay relevant keep their identity, and
each change is written to a log that the student can read.

### Parallel requests

Everything that counts evidence takes the student's advisory lock through `StudentLock`, which then clears the
persistence context, so that decisions use what the previous request has written. Calls to the AI service happen outside
transactions. Unique constraints are the second line of defence.

### Access

All endpoints are under `/api/placement`. The student comes from the token or, in demo mode, from `X-User-Id`. An
opportunity, interview, activity or project of another student is answered with 403. Reading a job page from a URL is
limited to public addresses, in size and in time.

## 4. Code execution

Code of students runs only in a container: no network, read-only root, no capabilities, an unprivileged user, and limits
for memory, processes, CPU and time. Hidden tests stay in the AI service; the container receives inputs, never expected
outputs. Every reference solution is run against its own hidden tests in the test suite. Without Docker or the image, the answer says "not executed" and correctness stays unverified.

```bash
docker build -t edugraph-sandbox:1 ai-service/sandbox
```

## 5. Tests

| Suite | What it covers |
|---|---|
| `placement/**` in the backend | Conductor, evidence, readiness, planner, services, ownership; no services needed |
| `PlacementE2EIT` | The journey from job description to adapted plan, real program execution, parallel requests, deletion |
| `test_roles.py` | Profiles of roles, discovered skills, study texts, failures of the sources; the web is a stand-in |
| `test_placement.py`, `test_code_sandbox.py` | Extraction, mapping, tasks, evaluation with the real models; isolation of the sandbox |
| `frontend/tests/placement.test.ts` | Labels and helpers of the workspace |

## 6. Known limits

- The reference notes and the coding and debugging problems are a reviewed but finite set. When there is no new task for
  a competency, the interview says so and moves on.
- The rubric compares meaning sentence by sentence. A right answer in unusual words can be missed; the student then gets
  a follow-up, and the criterion counts as not shown, not as wrong.
- The score of a design, project or behavioural answer says which expected elements were found, not how good they are.
- With Ollama, questions are worded better and requirements are found in more free-form descriptions. These paths are
  covered by tests with a stand-in for the model only.
- Solutions can be written in Python, Java or C++. The debugging programs are in the languages of the reviewed set.
- Deleting an opportunity also deletes its interviews and the evidence from them.
- **Roles depend on two sources.** Himalayas lists mostly remote jobs, many in the US and Europe, so a local market can
  differ. Roles that are rarely advertised there are refused; a pasted description still works.
- Wikipedia explains a subject, but is no course. Some articles are general, and some skills have none. The questions
  are made from the text; they are not questions that a company has asked.
- A discovered skill is asked about in rounds on fundamentals only; there are no coding problems for it.
- How far a search is, is kept in memory. After a restart an unfinished search has to be started again; texts that were
  added stay.
