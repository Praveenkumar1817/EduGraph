package com.project.knowledgegraph.api;

import com.project.knowledgegraph.auth.*;
import com.project.knowledgegraph.common.ApiExceptionHandler;
import com.project.knowledgegraph.governance.controller.ExamGovernanceController;
import com.project.knowledgegraph.governance.service.ExamGovernanceService;
import com.project.knowledgegraph.intelligence.controller.AutonomousIntelligenceController;
import com.project.knowledgegraph.intelligence.repository.AppUserRepository;
import com.project.knowledgegraph.intelligence.repository.KnowledgeDiagnosisRepository;
import com.project.knowledgegraph.intelligence.service.*;
import com.project.knowledgegraph.learning.controller.LearningController;
import com.project.knowledgegraph.learning.service.*;
import com.project.knowledgegraph.testsupport.StubNeo4jClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Runs the three guarded APIs with their real controllers, route guards and error mapping on mocked services. */
@WebMvcTest
@ContextConfiguration(classes = GuardedApiTestBase.App.class)
abstract class GuardedApiTestBase {

    /** Replaces KnowledgeGraphApplication, whose Neo4j repositories need a database. */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({LearningController.class, AutonomousIntelligenceController.class, ExamGovernanceController.class,
            ApiExceptionHandler.class, AuthConfig.class, PrincipalResolver.class, TokenService.class, CurrentUser.class,
            UserContextResolver.class})
    static class App {
        /** Governance runs for real on a graph with one course owned by prof-a. */
        @Bean
        ExamGovernanceService governanceService() {
            return new ExamGovernanceService(StubNeo4jClient.answering((cypher, params) -> {
                if (!"c1".equals(params.get("courseId"))) return List.of();
                return cypher.contains("(c:ObeCourse {id: $courseId})\nRETURN")
                        ? List.of(Map.of("id", "c1", "name", "DBMS", "ownerId", "prof-a"))
                        : List.of();
            }), null);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired TokenService tokens;
    @MockBean LearningService learningService;
    @MockBean StudyGuideService studyGuideService;
    @MockBean GapDiagnosisService gapDiagnosisService;
    @MockBean WhatIfSimulatorService simulatorService;
    @MockBean DiagnosticAssessmentService diagnosticService;
    @MockBean AssessmentAttemptService attemptService;
    @MockBean LearningContextManager contextManager;
    @MockBean LearningStrategyEngine strategyEngine;
    @MockBean GoalAndPlanningEngine planningEngine;
    @MockBean LearningWorkflowEngine workflowEngine;
    @MockBean LearningInterventionEngine interventionEngine;
    @MockBean ProgressEvaluationEngine evaluationEngine;
    @MockBean LearningMemoryService memoryService;
    @MockBean KnowledgeDiagnosisRepository diagnosisRepo;
    @MockBean AppUserRepository userRepository;

    String bearer(String user, Role role) {
        return "Bearer " + tokens.issue(user, role);
    }

    static MockHttpServletRequestBuilder json(String url, String body) {
        return post(url).contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
