# EduGraph — Current System Audit (Phase 0)

## 1. Current Architecture Overview

EduGraph is a three-tier local-first educational knowledge platform:

1. **Frontend (`frontend/`)**: React + TypeScript + Vite (`5173`), using `@xyflow/react` for graph visualization, `lucide-react`, and `axios` proxied to `/api`.
2. **Backend (`backend/`)**: Java 17 + Spring Boot 3.3.4 (`8081`), configured with both:
   - **Neo4j 5.26** (`bolt://localhost:7687`, `spring-boot-starter-data-neo4j`)
   - **PostgreSQL 16** (`jdbc:postgresql://localhost:5433/knowledge_graph`, `spring-boot-starter-data-jpa`, `hibernate.ddl-auto: update`)
3. **AI Microservice (`ai-service/`)**: Python FastAPI (`8000`) hosting:
   - `BAAI/bge-small-en-v1.5` (384-d embeddings + KeyBERT)
   - `cross-encoder/nli-deberta-v3-xsmall` (NLI entailment/contradiction verification)
   - Optional local Ollama integration (`OLLAMA_URL`, `qwen2.5:3b`)

---

## 2. Existing Capabilities & Reusable Services

| Package | Key Classes | Current Responsibility |
|---|---|---|
| `resource` | `ResourceController`, `ResourceService`, `PdfProcessingService`, `UploadJobService`, `AiServiceClient` | Ingestion of PDF, PPTX, DOCX, TXT, MD, and Web URLs; semantic chunking; embedding & concept extraction; Neo4j persistence |
| `concept` | `ConceptController`, `ConceptService`, `ConceptSeedRunner`, `ConceptRepository` | `:Concept` CRUD, 50-concept seed graph, `PREREQUISITE_OF` / `RELATED_TO` / `PART_OF` / `SIMILAR_TO` |
| `chunk` / `section` | `ChunkController`, `SectionController` | Chunk and section storage in Neo4j |
| `analysis` | `KnowledgeAnalysisController`, `KnowledgeAnalysisService` | Consistency index, cross-source NLI conflict detection, candidate curation, duplicate merging, Multi-Criteria Directed Prerequisite Inference with DFS Cycle Guard |
| `learning` | `LearningController`, `LearningService`, `CognitiveStateService`, `GraphMetricsService`, `RecommendationEngineService`, `GapDiagnosisService`, `WhatIfSimulatorService`, `DiagnosticAssessmentService` | Hybrid GraphRAG search with NLI verification, BKT+FSRS dual-state updates, 3-stage recommender (ZPD/FSRS/Remediation/PPR + MMR), Adaptive Learning Path v2, Gap Diagnosis, What-If Simulator, Adaptive DAG Pre-Test, Explain-It-Back NLI check |
| `curriculum` | `CurriculumController`, `CurriculumIntelligenceService` | Semester syllabus parsing into Subjects, Topics, CO1–CO5, Assessments, and chained prerequisites |
| `governance` | `ExamGovernanceController`, `ExamGovernanceService` | Isolated Faculty OBE & Confidential Exam Paper Auditor |

---

## 3. Gaps & Technical Debt Identified

1. **PostgreSQL Unused**: `spring-boot-starter-data-jpa` and PostgreSQL 16 are configured in `pom.xml`, `application.yml`, and `docker-compose.yml`, but **zero JPA `@Entity` classes exist**. All state is currently in Neo4j or ephemeral in-memory maps (e.g., `DiagnosticAssessmentService.sessions`).
2. **No Goal-Driven Planning or Incremental Replanning**: No persistent `LearningGoal`, `LearningPlan`, or `LearningPlanItem` model to manage multi-day exam/course goals with dynamic replanning.
3. **No Autonomous Intervention & Closed-Loop Evaluation**: Interventions (targeted explanations, adaptive assessments, targeted revision, alternative strategies on repeated failure) are not tracked as formal entities with baseline mastery, measurable objectives, follow-up evaluation, and outcome classification (`SUCCESSFUL`, `PARTIALLY_SUCCESSFUL`, `UNSUCCESSFUL`, `INCONCLUSIVE`).
4. **No Durable Long-Running Workflows**: Multi-step study workflows (diagnose → plan → approve → execute session → assess → evaluate → replan) do not survive restarts or track step retries/recovery.
5. **No Persistent Learning Memory**: Repeated misconceptions, effective explanation strategies, and user study patterns are not stored as confidence-weighted, evidence-backed memory records.
6. **No Multi-User Isolation / Auth Layer**: Services default to `"default-user"` without formal user context propagation or role checks.
7. **No Spring Boot Integration / E2E Tests**: Current 14 tests are fast unit tests; no end-to-end closed-loop workflow or PostgreSQL+Neo4j persistence tests exist yet.

---

## 4. Recommended Implementation Boundaries

- **Keep Neo4j as the Knowledge Graph**: `:Concept`, `:Resource`, `:Chunk`, `:ConceptState`, `:PREREQUISITE_OF`, `:COVERS`, `:MENTIONS`, `:SemesterCurriculum`.
- **Use PostgreSQL (JPA) as the Transactional & Workflow Store**: `AppUser`, `LearningGoal`, `LearningPlan`, `LearningPlanItem`, `LearningWorkflow`, `WorkflowStepExecution`, `LearningSession`, `LearningIntervention`, `InterventionOutcome`, `KnowledgeDiagnosis`, `StudentLearningMemory`, `LearningDecision`, `AssessmentAttempt`.
- **Reuse Existing Intelligence**: `CognitiveStateService`, `GapDiagnosisService`, `RecommendationEngineService`, `LearningService`, `WhatIfSimulatorService`, `DiagnosticAssessmentService`, `KnowledgeAnalysisService`, and `AiServiceClient` remain the core cognitive & graph engines orchestrated by the new `intelligence` module.
