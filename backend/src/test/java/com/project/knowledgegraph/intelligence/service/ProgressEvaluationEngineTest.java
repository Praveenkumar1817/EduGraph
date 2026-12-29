package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.intelligence.domain.InterventionOutcome;
import com.project.knowledgegraph.intelligence.domain.LearningIntervention;
import com.project.knowledgegraph.intelligence.repository.InterventionOutcomeRepository;
import com.project.knowledgegraph.intelligence.repository.LearningInterventionRepository;
import com.project.knowledgegraph.learning.dto.ConceptStateDto;
import com.project.knowledgegraph.learning.service.AssessmentSubmission;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.*;

class ProgressEvaluationEngineTest {

    private final LearningInterventionRepository interventions = mock(LearningInterventionRepository.class);
    private final InterventionOutcomeRepository outcomes = mock(InterventionOutcomeRepository.class);
    private final CognitiveStateService states = mock(CognitiveStateService.class);
    private final ProgressEvaluationEngine engine = new ProgressEvaluationEngine(
            interventions, outcomes, states, mock(LearningMemoryService.class), mock(GoalAndPlanningEngine.class));

    @BeforeEach
    void oneOpenWorkflowSession() {
        LearningIntervention intervention = new LearningIntervention();
        intervention.setWorkflowId("w1");
        intervention.setConceptId("sql");
        intervention.setAnswerKeyJson("{\"questions\":[{\"correctIndex\":2,\"optionCount\":4}]}");
        when(interventions.findByIdAndUserId("i1", "u1")).thenReturn(Optional.of(intervention));
        when(interventions.claimForEvaluation("i1")).thenReturn(1, 0);
        when(outcomes.save(any())).thenAnswer(c -> c.getArgument(0));
        when(states.updateFromObservation(any(), any(), any(), anyDouble())).thenReturn(
                new ConceptStateDto(true, "u1", "sql", "SQL", 0.6, 60, 2, 5, 0, 100, 4, null, List.of()));
    }

    @Test
    void secondSubmissionOfTheSameAssessmentIsAConflict() {
        AssessmentSubmission right = AssessmentSubmission.from(Map.of("answers", List.of(2)));
        InterventionOutcome outcome = (InterventionOutcome) engine.evaluateIntervention("i1", "w1", "u1", right).get("outcome");
        assertEquals(1.0, outcome.getAssessmentScore());

        assertThrows(ConflictException.class, () -> engine.evaluateIntervention("i1", "w1", "u1", right));
        verify(states, times(1)).updateFromObservation(any(), any(), any(), anyDouble());
        verify(outcomes, times(1)).save(any());
    }

    @Test
    void invalidOrMisroutedSubmissionsAreNotClaimed() {
        AssessmentSubmission outOfRange = AssessmentSubmission.from(Map.of("answers", List.of(4)));
        AssessmentSubmission tooHigh = AssessmentSubmission.from(Map.of("score", 1.2));
        AssessmentSubmission valid = AssessmentSubmission.from(Map.of("score", 1));
        assertThrows(IllegalArgumentException.class, () -> engine.evaluateIntervention("i1", "w1", "u1", outOfRange));
        assertThrows(IllegalArgumentException.class, () -> engine.evaluateIntervention("i1", "w1", "u1", tooHigh));
        assertThrows(ConflictException.class, () -> engine.evaluateIntervention("i1", "w2", "u1", valid));
        assertThrows(ConflictException.class, () -> engine.evaluateIntervention("i1", null, "u1", valid));
        verify(interventions, never()).claimForEvaluation(any());
        verifyNoInteractions(states);
    }
}
