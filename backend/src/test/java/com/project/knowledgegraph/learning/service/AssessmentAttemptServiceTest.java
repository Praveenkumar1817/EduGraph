package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.auth.AuthException;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.learning.domain.AssessmentAttempt;
import com.project.knowledgegraph.learning.repository.AssessmentAttemptRepository;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import com.project.knowledgegraph.testsupport.StubNeo4jClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AssessmentAttemptServiceTest {

    private static final Map<String, Object> QUESTION =
            Map.of("question", "?", "options", List.of("a", "b", "c", "d"), "correctIndex", 2);

    private final AssessmentAttemptRepository repo = mock(AssessmentAttemptRepository.class);
    private final LearningService learning = mock(LearningService.class);
    private final CognitiveStateService states = mock(CognitiveStateService.class);
    private final AssessmentAttemptService service = new AssessmentAttemptService(repo, learning, states);

    /** Behaves like the table: each id can be claimed or inserted once. */
    @BeforeEach
    void storeInMemory() {
        Map<String, AssessmentAttempt> rows = new HashMap<>();
        Set<String> graded = new HashSet<>();
        when(repo.save(any())).thenAnswer(c -> {
            AssessmentAttempt a = c.getArgument(0);
            rows.put(a.getId(), a);
            return a;
        });
        when(repo.findById(any())).thenAnswer(c -> Optional.ofNullable(rows.get(c.<String>getArgument(0))));
        when(repo.claimForGrading(any(), anyDouble(), any())).thenAnswer(c -> graded.add(c.getArgument(0)) ? 1 : 0);
        when(repo.insertGradedIfAbsent(any(), any(), any(), anyDouble())).thenAnswer(c -> graded.add(c.getArgument(0)) ? 1 : 0);
        when(learning.generateConceptMicroQuiz("sql")).thenReturn(Map.of("questions", List.of(QUESTION)));
    }

    private static AssessmentSubmission answer(int index) {
        return AssessmentSubmission.from(Map.of("answers", List.of(index)));
    }

    @Test
    void duplicateSubmissionIsRejectedWithoutASecondMasteryUpdate() {
        String attempt = (String) service.startMicroQuiz("sql", "u1").get("attemptId");

        service.submitMicroQuiz(attempt, "sql", "u1", answer(2));
        assertThrows(ConflictException.class, () -> service.submitMicroQuiz(attempt, "sql", "u1", answer(2)));

        verify(learning, times(1)).submitConceptQuiz(any(), any(), anyDouble());
        verify(learning).submitConceptQuiz("sql", "u1", 1.0);

        String second = (String) service.startMicroQuiz("sql", "u1").get("attemptId");
        service.submitMicroQuiz(second, "sql", "u1", answer(0));
        verify(learning).submitConceptQuiz("sql", "u1", 0.0);
    }

    @Test
    void invalidSubmissionsLeaveTheAttemptOpen() {
        String attempt = (String) service.startMicroQuiz("sql", "u1").get("attemptId");

        assertThrows(IllegalArgumentException.class, () -> service.submitMicroQuiz(attempt, "sql", "u1", answer(4)));
        assertThrows(IllegalArgumentException.class, () -> service.submitMicroQuiz(attempt, "joins", "u1", answer(2)));
        assertThrows(IllegalArgumentException.class, () -> service.submitMicroQuiz(null, "sql", "u1", answer(2)));
        assertThrows(ResourceNotFoundException.class, () -> service.submitMicroQuiz("nope", "sql", "u1", answer(2)));
        assertEquals(403, assertThrows(AuthException.class,
                () -> service.submitMicroQuiz(attempt, "sql", "u2", answer(2))).status().value());
        verify(learning, never()).submitConceptQuiz(any(), any(), anyDouble());

        service.submitMicroQuiz(attempt, "sql", "u1", answer(2));
    }

    @Test
    void sameExplanationCountsOncePerUserAndConcept() {
        service.recordExplanation("sql", "u1", "SQL is declarative.", 0.8);
        assertThrows(ConflictException.class, () -> service.recordExplanation("sql", "u1", " sql  is declarative. ", 0.8));
        service.recordExplanation("sql", "u1", "SQL describes the result, not the steps.", 0.9);
        service.recordExplanation("sql", "u2", "SQL is declarative.", 0.8);
        verify(states, times(3)).updateFromObservation(any(), eq("sql"), eq("QUIZ_ANSWER"), anyDouble());
    }

    @Test
    void diagnosticStepIsGradedOnceAndOnlyForItsOwner() {
        AiServiceClient ai = mock(AiServiceClient.class);
        when(ai.generateMicroQuiz(any(), any(), any(), any())).thenReturn(Map.of("questions", List.of(QUESTION)));
        DiagnosticAssessmentService diagnostics = new DiagnosticAssessmentService(StubNeo4jClient.answering((cypher, params) -> {
            if (cypher.contains("LIMIT 31")) {
                return List.of("a", "b", "c").stream()
                        .map(id -> Map.<String, Object>of("id", id, "name", id, "domain", "DBMS", "description", "")).toList();
            }
            return cypher.contains("AS chunkId") ? List.of(Map.of("chunkId", "ch")) : List.of();
        }), ai, states, service);
        String session = (String) diagnostics.startDiagnostic("u1", "DBMS").get("sessionId");

        assertThrows(IllegalArgumentException.class, () -> diagnostics.submitDiagnosticAnswer(session, "u1", 1, 4));
        assertThrows(IllegalArgumentException.class, () -> diagnostics.submitDiagnosticAnswer(session, "u1", 1, -1));
        assertThrows(AuthException.class, () -> diagnostics.submitDiagnosticAnswer(session, "u2", 1, 2));
        verifyNoInteractions(states);

        assertEquals(2, diagnostics.submitDiagnosticAnswer(session, "u1", 1, 2).get("stepNumber"));
        verify(states).updateFromObservation("u1", "b", "MARK_MASTERED", 1.0);
        assertThrows(ConflictException.class, () -> diagnostics.submitDiagnosticAnswer(session, "u1", 1, 2));
        verifyNoMoreInteractions(states);
    }
}
