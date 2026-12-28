package com.project.knowledgegraph.intelligence.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AutonomousIntelligenceEngineTest {

    @Test
    void contextManagerDistinguishesInsufficientEvidenceFromAtRisk() {
        assertEquals("INSUFFICIENT_EVIDENCE",
                LearningContextManager.classifyKnowledgeState(0.20, 1.0, 0, "MIGRATION", null));
        assertEquals("MASTERED",
                LearningContextManager.classifyKnowledgeState(0.90, 0.92, 0, "QUIZ_ANSWER", "MASTERED"));
        assertEquals("AT_RISK",
                LearningContextManager.classifyKnowledgeState(0.28, 0.80, 2, "QUIZ_ANSWER", "NEEDS_REVIEW"));
        assertEquals("NEEDS_ATTENTION",
                LearningContextManager.classifyKnowledgeState(0.86, 0.72, 0, "QUIZ_ANSWER", "MASTERED"));
        assertEquals("DEVELOPING",
                LearningContextManager.classifyKnowledgeState(0.62, 0.90, 0, "QUIZ_ANSWER", null));
    }

    @Test
    void strategyEngineSelectsExplainableActionsByCognitiveState() {
        LearningStrategyEngine.ActionCandidate diag = LearningStrategyEngine.evaluateConceptAction(
                "c1", "2PL", "DBMS", "INSUFFICIENT_EVIDENCE", 0.20, 1.0, 1.0,
                15, 2, 1, false, true, 0.5
        );
        assertEquals("ATTEMPT_DIAGNOSTIC_ASSESSMENT", diag.selectedAction());
        assertFalse(diag.whyThisAction().isBlank());
        assertFalse(diag.whyNow().isBlank());

        LearningStrategyEngine.ActionCandidate prereq = LearningStrategyEngine.evaluateConceptAction(
                "c2", "Recursion", "Algorithms", "AT_RISK", 0.25, 0.9, 1.0,
                20, 3, 2, true, true, 0.8
        );
        assertEquals("STRENGTHEN_PREREQUISITE", prereq.selectedAction());

        LearningStrategyEngine.ActionCandidate review = LearningStrategyEngine.evaluateConceptAction(
                "c3", "Normalization", "DBMS", "NEEDS_ATTENTION", 0.84, 0.65, 1.0,
                10, 1, 2, false, false, 0.0
        );
        assertEquals("REVIEW_EXISTING_CONCEPT", review.selectedAction());
    }

    @Test
    void evaluationEngineClassifiesInterventionOutcomesAccurately() {
        assertEquals("SUCCESSFUL", ProgressEvaluationEngine.classifyOutcome(0.85, 0.22, 0.72));
        assertEquals("PARTIALLY_SUCCESSFUL", ProgressEvaluationEngine.classifyOutcome(0.55, 0.05, 0.55));
        assertEquals("UNSUCCESSFUL", ProgressEvaluationEngine.classifyOutcome(0.25, -0.05, 0.20));
    }
}
