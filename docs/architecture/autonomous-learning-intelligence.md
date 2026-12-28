# EduGraph — Target Architecture: Autonomous Learning Intelligence System (Phase 1)

## 1. Closed-Loop Architecture

```text
OBSERVE ──► UNDERSTAND ──► DIAGNOSE ──► PLAN ──► EXECUTE ──► EVALUATE ──► ADAPT
   ▲                                                                        │
   └────────────────────── Persistent Learning Memory ◄─────────────────────┘
```

### Logical Module Structure (`com.project.knowledgegraph.intelligence`)

```text
Autonomous Learning Intelligence Engine
├── LearningContextManager        (Aggregates Neo4j graph/BKT/FSRS + Postgres goals/history/memory)
├── KnowledgeDiagnosisEngine      (Persists causal diagnoses, evidence provenance, uncertainty)
├── LearningStrategyEngine        (Expected-value action selector + explainability)
├── GoalAndPlanningEngine         (Feasible time-budgeted DAG plans + incremental replanning)
├── LearningInterventionEngine    (Explanation, Resource, Assessment, Revision, Alternative fallback)
├── ProgressEvaluationEngine      (Pre/post BKT+FSRS delta evaluation → SUCCESSFUL/PARTIAL/UNSUCCESSFUL)
├── WorkflowOrchestrationEngine   (Durable DB-backed multi-step workflows with retry & recovery)
└── LearningMemoryService         (Evidence-backed preferences, misconception patterns, decay)
```

---

## 2. Database Ownership

| Store | Owns |
|---|---|
| **Neo4j 5.26** | Knowledge Graph (`:Concept`, `:Resource`, `:Chunk`, `:PREREQUISITE_OF`, `:COVERS`, `:MENTIONS`), `:ConceptState` (BKT `pMastery`, FSRS `stability`/`difficulty`), `:SemesterCurriculum`, `:BehaviorEvent` |
| **PostgreSQL 16 (JPA)** | Transactional & Auditable State: `app_users`, `learning_goals`, `learning_plans`, `learning_plan_items`, `learning_workflows`, `workflow_step_executions`, `learning_sessions`, `learning_interventions`, `intervention_outcomes`, `knowledge_diagnoses`, `student_learning_memory`, `learning_decisions`, `assessment_attempts` |

---

## 3. Knowledge State Classification

Every concept in `LearningContextManager` is classified deterministically from BKT `pMastery`, FSRS `retrievability`, `lapses`, and `evidenceCount`:
- `MASTERED`: `pMastery >= 0.85 && retrievability >= 0.85`
- `DEVELOPING`: `0.50 <= pMastery < 0.85` (with evidence)
- `NEEDS_ATTENTION`: `pMastery >= 0.70 && retrievability < 0.85` (decaying) OR `0.35 <= pMastery < 0.50`
- `AT_RISK`: `pMastery < 0.35` with demonstrated failures (`lapses > 0` or `NEEDS_REVIEW` or failed assessment)
- `INSUFFICIENT_EVIDENCE`: No assessment/observation history beyond initial prior (`pInit = 0.20`, `observationCount == 0`) — never falsely labeled weak solely for unopened resources.

---

## 4. Workflow Lifecycle (`LearningWorkflow`)

1. `CREATED` → `DIAGNOSING` → `PLAN_GENERATED` → `AWAITING_APPROVAL`
2. Student approves → `ACTIVE` → executes `LearningSession` → `AWAITING_ASSESSMENT`
3. Assessment submitted → `EVALUATING` → updates BKT/FSRS + `InterventionOutcome`
4. `ADAPTING` → increments/replans `LearningPlan` → next session or `COMPLETED`
5. Supports `PAUSED`, `CANCELLED`, `FAILED`, idempotency keys, step retry counts, and restart recovery.

---

## 5. AI Engineering & Security Boundaries

- **Deterministic Core**: BKT, FSRS, DAG topological sorting, cycle detection, plan time-budgeting, workflow state transitions, and objective MCQ scoring are 100% deterministic Java.
- **Grounded AI (`ai-service`)**: Explanations, grounded Q&A, micro-quizzes, and NLI comprehension checks use `BAAI/bge-small-en-v1.5` + `DeBERTa-v3 NLI` + optional Ollama strictly grounded in Neo4j `:Chunk` citations.
- **User Isolation**: Every PostgreSQL entity is scoped by `userId` (resolved via `X-User-Id` header or authenticated user context, defaulting cleanly to `"default-user"` for backward compatibility).
