# EduGraph — Implementation Roadmap (Phase 1)

## Milestones

- **Phase 0 (Done)**: Repository Audit → `docs/architecture/current-system-audit.md`
- **Phase 1 (Done)**: Target Architecture & Roadmap → `docs/architecture/autonomous-learning-intelligence.md`
- **Phase 2 — Domain & Persistence**:
  - Create PostgreSQL JPA entities & Spring Data repositories in `com.project.knowledgegraph.intelligence.domain` & `.repository`
  - Add SQL DDL reference migration `backend/src/main/resources/db/migration/V1__autonomous_learning_intelligence.sql`
  - Add `UserContextResolver` for clean multi-user isolation (`X-User-Id` + `AppUser` seeding)
- **Phase 3 — Intelligence Core**:
  - `LearningContextManager`: Persistent unified snapshot across Neo4j + PostgreSQL + `KnowledgeStateClassification`
  - `KnowledgeDiagnosisPersistenceService`: Persists causal gap diagnoses & evidence provenance
  - `LearningStrategyEngine`: Expected-value action selector across 10 learning actions with full human-readable explainability
  - `GoalAndPlanningEngine`: Goal-driven DAG planner + incremental replanning
  - `ProgressEvaluationEngine`: Pre/post intervention evaluation (`SUCCESSFUL`, `PARTIALLY_SUCCESSFUL`, `UNSUCCESSFUL`, `INCONCLUSIVE`)
  - `LearningMemoryService`: Evidence-backed, confidence-weighted, decaying learning memory
- **Phase 4 — Durable Workflow Orchestration**:
  - `LearningWorkflowEngine`: Persistent multi-step workflow state machine with step history, retry policies, approval checkpoints, pause/cancel, and restart recovery
- **Phase 5 — Autonomous AI Interventions**:
  - `LearningInterventionEngine`: Grounded targeted explanation (via `LearningService.hybridSearch`), adaptive assessment, targeted revision, chunk-level resource selection, and alternative-strategy fallback on repeated failure
- **Phase 6 — Frontend Experience**:
  - New **Intelligence Hub (`/intelligence`)** page with Goals, Plans + Approval/Replanning, Active Learning Session, Causal Diagnosis, Intervention History, Learning Memory, and Explainability ("Why is EduGraph recommending this?")
- **Phase 7 & 8 — Testing, Hardening & Documentation**:
  - Unit tests for Strategy Engine, Goal Planner & Replanning, Evaluation Engine, Workflow Transitions, and Memory Decay
  - End-to-end scenario test covering the 7-day DBMS exam workflow (with H2/JPA + mocked/unit graph or full integration)
  - Update `README.md` & documentation
