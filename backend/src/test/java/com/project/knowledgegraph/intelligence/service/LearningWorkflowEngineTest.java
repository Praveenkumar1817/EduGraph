package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.DomainMatcher;
import com.project.knowledgegraph.intelligence.domain.*;
import com.project.knowledgegraph.intelligence.repository.*;
import com.project.knowledgegraph.learning.service.AssessmentSubmission;
import com.project.knowledgegraph.learning.service.GapDiagnosisService;
import com.project.knowledgegraph.testsupport.StubNeo4jClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LearningWorkflowEngineTest {

    private final LearningWorkflowRepository workflowRepo = mock(LearningWorkflowRepository.class);
    private final WorkflowStepExecutionRepository stepRepo = mock(WorkflowStepExecutionRepository.class);
    private final KnowledgeDiagnosisRepository diagnosisRepo = mock(KnowledgeDiagnosisRepository.class);
    private final LearningPlanItemRepository itemRepo = mock(LearningPlanItemRepository.class);
    private final GoalAndPlanningEngine planningEngine = mock(GoalAndPlanningEngine.class);
    private final LearningInterventionEngine interventionEngine = mock(LearningInterventionEngine.class);

    private final ProgressEvaluationEngine evaluationEngine = mock(ProgressEvaluationEngine.class);
    private final Set<WorkflowStepExecution> savedSteps = new LinkedHashSet<>();
    private static final AssessmentSubmission FULL_SCORE = AssessmentSubmission.from(Map.of("score", 1));

    @BeforeEach
    void echoSaves() {
        when(workflowRepo.save(any())).thenAnswer(c -> c.getArgument(0));
        when(stepRepo.save(any())).thenAnswer(c -> {
            savedSteps.add(c.getArgument(0));
            return c.getArgument(0);
        });
    }

    @Test
    void dbmsGoalPersistsOnlyDiagnosesFromItsOwnScope() {
        // The graph knows a Networks gap, but only an unscoped query may return it.
        GapDiagnosisService gaps = new GapDiagnosisService(StubNeo4jClient.answering((cypher, params) -> {
            if (cypher.contains("AS hopDistance")) return List.of();
            if (cypher.contains("LIMIT 5")) {
                return DomainMatcher.pattern("DBMS").equals(params.get("domainPattern")) && cypher.contains("$domainPattern")
                        ? List.of(Map.of("id", "sql"))
                        : List.of(Map.of("id", "sql"), Map.of("id", "tcp"));
            }
            String id = String.valueOf(params.get("cid"));
            return List.of(Map.of("id", id, "name", id, "domain", "sql".equals(id) ? "DBMS" : "Networks", "pMastery", 0.2, "stability", 1.0));
        }));
        when(planningEngine.createGoalAndPlan(any(), any(), any(), any(), any(), anyInt(), any(), any()))
                .thenReturn(Map.of("goal", new LearningGoal(), "plan", new LearningPlan()));

        Map<String, Object> view = engine(gaps).startGoalWorkflow(
                "u1", "DBMS Exam", "", "DBMS", LocalDate.now().plusDays(7), 60, List.of(), null);

        assertEquals("AWAITING_APPROVAL", ((LearningWorkflow) view.get("workflow")).getCurrentState());
        ArgumentCaptor<KnowledgeDiagnosis> saved = ArgumentCaptor.forClass(KnowledgeDiagnosis.class);
        verify(diagnosisRepo).save(saved.capture());
        assertEquals("sql", saved.getValue().getConceptId());
    }

    @Test
    void overCapacityItemsAreOfferedOnlyAfterEverythingScheduled() {
        LearningWorkflow wf = workflow("PAUSED", true);
        LearningPlanItem scheduled = item("a", "PENDING");
        LearningPlanItem overCapacity = item("b", GoalAndPlanningEngine.UNSCHEDULED);
        when(itemRepo.findByPlanIdOrderByOrderIndexAsc("p1")).thenReturn(List.of(scheduled, overCapacity));
        LearningWorkflowEngine engine = engine(mock(GapDiagnosisService.class));

        engine.transitionControl("w1", "u1", "RESUME");
        verify(interventionEngine).executeIntervention(any(), eq("a"), any(), any(), any());

        scheduled.setStatus("COMPLETED");
        engine.transitionControl("w1", "u1", "PAUSE");
        engine.transitionControl("w1", "u1", "RESUME");
        verify(interventionEngine).executeIntervention(any(), eq("b"), any(), any(), any());
        assertEquals("AWAITING_ASSESSMENT", wf.getCurrentState());
    }

    @Test
    void unapprovedWorkflowCannotBeResumedAssessedOrExecuted() {
        for (String state : List.of("AWAITING_APPROVAL", "PAUSED")) {
            LearningWorkflow wf = workflow(state, false);
            when(itemRepo.findByPlanIdOrderByOrderIndexAsc("p1")).thenReturn(List.of(item("a", "PENDING")));
            LearningWorkflowEngine engine = engine(mock(GapDiagnosisService.class));

            assertThrows(ConflictException.class, () -> engine.transitionControl("w1", "u1", "RESUME"), state);
            assertThrows(ConflictException.class, () -> engine.requireExecutableWorkflow("w1", "u1"), state);
            assertThrows(ConflictException.class, () -> engine.submitAssessmentAndAdapt("w1", "u1", "i1", FULL_SCORE), state);
            assertEquals(state, wf.getCurrentState());
        }
        verifyNoInteractions(interventionEngine, evaluationEngine);
    }

    @Test
    void workflowPausedBeforeApprovalRunsOnceApproved() {
        LearningWorkflow wf = workflow("AWAITING_APPROVAL", false);
        when(itemRepo.findByPlanIdOrderByOrderIndexAsc("p1")).thenReturn(List.of(item("a", "PENDING")));
        when(stepRepo.findByWorkflowIdOrderByStartedAtAsc(wf.getId())).thenAnswer(c -> List.copyOf(savedSteps));
        LearningWorkflowEngine engine = engine(mock(GapDiagnosisService.class));

        assertEquals(false, engine.transitionControl("w1", "u1", "PAUSE").get("approved"));
        Map<String, Object> view = engine.approveAndStartSession("w1", "u1");

        assertEquals(true, view.get("approved"));
        assertEquals("AWAITING_ASSESSMENT", wf.getCurrentState());
        verify(planningEngine).approvePlan("p1", "u1");
        verify(interventionEngine).executeIntervention(any(), eq("a"), any(), any(), any());
    }

    @Test
    void finishedWorkflowsRejectEveryTransition() {
        for (String state : List.of("COMPLETED", "CANCELLED")) {
            LearningWorkflow wf = workflow(state, true);
            LearningWorkflowEngine engine = engine(mock(GapDiagnosisService.class));
            for (String action : List.of("PAUSE", "RESUME", "CANCEL")) {
                assertThrows(ConflictException.class, () -> engine.transitionControl("w1", "u1", action), state + " " + action);
            }
            assertThrows(ConflictException.class, () -> engine.approveAndStartSession("w1", "u1"));
            assertThrows(ConflictException.class, () -> engine.submitAssessmentAndAdapt("w1", "u1", "i1", FULL_SCORE));
            assertEquals(state, wf.getCurrentState());
        }
    }

    private LearningWorkflow workflow(String state, boolean approved) {
        LearningWorkflow wf = new LearningWorkflow();
        wf.setPlanId("p1");
        wf.setCurrentState(state);
        when(workflowRepo.findByIdAndUserId("w1", "u1")).thenReturn(Optional.of(wf));
        WorkflowStepExecution approval = new WorkflowStepExecution();
        approval.setStepName(LearningWorkflowEngine.APPROVAL_STEP);
        approval.setStatus("SUCCEEDED");
        when(stepRepo.findByWorkflowIdOrderByStartedAtAsc(wf.getId())).thenReturn(approved ? List.of(approval) : List.of());
        return wf;
    }

    private LearningWorkflowEngine engine(GapDiagnosisService gaps) {
        return new LearningWorkflowEngine(workflowRepo, stepRepo, diagnosisRepo, itemRepo, gaps,
                planningEngine, interventionEngine, evaluationEngine);
    }

    private static LearningPlanItem item(String conceptId, String status) {
        LearningPlanItem item = new LearningPlanItem();
        item.setConceptId(conceptId);
        item.setConceptName(conceptId);
        item.setStatus(status);
        return item;
    }
}
