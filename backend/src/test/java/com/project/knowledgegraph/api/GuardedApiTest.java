package com.project.knowledgegraph.api;

import com.project.knowledgegraph.auth.*;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.intelligence.service.*;
import com.project.knowledgegraph.learning.service.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class GuardedApiTest extends GuardedApiTestBase {

    @Test
    void learningApiUsesThePrincipalAndRejectsAnotherUserId() throws Exception {
        String alice = bearer("alice", Role.STUDENT);
        mvc.perform(get("/api/learning/diagnose").header("Authorization", alice)).andExpect(status().isOk());
        mvc.perform(get("/api/learning/diagnose?userId=alice").header("Authorization", alice)).andExpect(status().isOk());
        verify(gapDiagnosisService, times(2)).diagnoseTopGaps("alice");

        for (String url : List.of("/diagnose", "/diagnose/sql", "/path/sql", "/behavior-recommendations", "/recommender-metrics")) {
            mvc.perform(get("/api/learning" + url + "?userId=bob").header("Authorization", alice)).andExpect(status().isForbidden());
        }
        for (String url : List.of("/simulate", "/behavior", "/diagnostic-test/start", "/concepts/sql/quiz-submit",
                "/concepts/sql/verify-explanation")) {
            mvc.perform(json("/api/learning" + url, "{\"userId\":\"bob\"}").header("Authorization", alice)).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/learning/diagnose?userId=bob").header("X-User-Id", "alice")).andExpect(status().isForbidden());
        verifyNoMoreInteractions(gapDiagnosisService);
        verifyNoInteractions(learningService, simulatorService, diagnosticService, attemptService);
    }

    @Test
    void demoModeStillAcceptsASelfDeclaredUser() throws Exception {
        mvc.perform(get("/api/learning/diagnose")).andExpect(status().isOk());
        verify(gapDiagnosisService).diagnoseTopGaps("default-user");
        mvc.perform(get("/api/learning/diagnose?userId=bob")).andExpect(status().isOk());
        verify(gapDiagnosisService).diagnoseTopGaps("bob");
        mvc.perform(get("/api/learning/diagnose").param("userId", "b o b")).andExpect(status().isBadRequest());
    }

    @Test
    void masteryMarksAreRecordedForTheCaller() throws Exception {
        mvc.perform(json("/api/learning/behavior", "{\"actionType\":\"MARK_MASTERED\",\"targetId\":\"sql\"}")
                .header("X-User-Id", "alice")).andExpect(status().isOk());
        verify(learningService).recordBehavior("alice", "MARK_MASTERED", "sql", null, null);
    }

    @Test
    void duplicatesAreConflictsAndMalformedSubmissionsBadRequests() throws Exception {
        when(attemptService.submitMicroQuiz(eq("a1"), any(), any(), any())).thenThrow(new ConflictException("already submitted"));
        mvc.perform(json("/api/learning/concepts/sql/quiz-submit", "{\"attemptId\":\"a1\",\"answers\":[0]}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("already submitted"));
        when(workflowEngine.submitAssessmentAndAdapt(any(), any(), any(), any())).thenThrow(new ConflictException("already submitted"));
        mvc.perform(json("/api/intelligence/workflows/w1/assess", "{\"interventionId\":\"i1\",\"score\":1}"))
                .andExpect(status().isConflict());

        mvc.perform(json("/api/learning/concepts/sql/quiz-submit", "{\"attemptId\":\"a2\",\"answers\":[0.5]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json("/api/intelligence/interventions/i1/evaluate", "{\"score\":\"high\"}")).andExpect(status().isBadRequest());
        mvc.perform(json("/api/learning/diagnostic-test/answer", "{\"sessionId\":\"s\",\"selectedIndex\":0}")).andExpect(status().isBadRequest());
        mvc.perform(json("/api/learning/diagnostic-test/answer", "{\"sessionId\":\"s\",\"stepNumber\":1}")).andExpect(status().isBadRequest());
        verifyNoInteractions(evaluationEngine, diagnosticService);
    }

    @Test
    void resumeBeforeApprovalIsAConflict() throws Exception {
        when(workflowEngine.transitionControl("w1", "default-user", "resume")).thenThrow(new ConflictException("approve first"));
        mvc.perform(json("/api/intelligence/workflows/w1/resume", "{}")).andExpect(status().isConflict());
        doThrow(new ConflictException("approve first")).when(workflowEngine).requireExecutableWorkflow("w1", "default-user");
        mvc.perform(json("/api/intelligence/interventions/execute", "{\"conceptId\":\"sql\",\"workflowId\":\"w1\"}"))
                .andExpect(status().isConflict());
        verifyNoInteractions(interventionEngine);
    }

    @Test
    void goalsAcceptOptionalTargetConcepts() throws Exception {
        mvc.perform(json("/api/intelligence/goals", "{\"targetConceptIds\":[\"sql\",\"joins\",\"sql\"]}")).andExpect(status().isOk());
        verify(planningEngine).createGoalAndPlan(any(), any(), any(), any(), any(), anyInt(), any(), eq(List.of("sql", "joins")));
        mvc.perform(json("/api/intelligence/workflows/start", "{}")).andExpect(status().isOk());
        verify(workflowEngine).startGoalWorkflow(any(), any(), any(), any(), any(), anyInt(), eq(List.of()), any());
        for (String bad : List.of("\"sql\"", "[1]", "[\"\"]", "[\"a,b\"]", "[null]")) {
            mvc.perform(json("/api/intelligence/goals", "{\"targetConceptIds\":" + bad + "}")).andExpect(status().isBadRequest());
        }
    }

    @Test
    void facultyCannotTouchAnotherFacultyMembersCourse() throws Exception {
        String owner = bearer("prof-a", Role.FACULTY);
        String other = bearer("prof-b", Role.FACULTY);
        mvc.perform(get("/api/governance/courses/c1").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.course.ownerId").value("prof-a"));
        mvc.perform(get("/api/governance/courses/unknown").header("Authorization", owner)).andExpect(status().isNotFound());

        mvc.perform(get("/api/governance/courses/c1").header("Authorization", other)).andExpect(status().isForbidden());
        mvc.perform(delete("/api/governance/courses/c1").header("Authorization", other)).andExpect(status().isForbidden());
        mvc.perform(delete("/api/governance/courses/c1/materials?fileName=x").header("Authorization", other)).andExpect(status().isForbidden());
        mvc.perform(multipart("/api/governance/courses/c1/materials").file("file", new byte[]{1}).header("Authorization", other))
                .andExpect(status().isForbidden());
        mvc.perform(multipart("/api/governance/courses/c1/audit-exam").param("examText", "Q1").header("Authorization", other))
                .andExpect(status().isForbidden());
    }
}
