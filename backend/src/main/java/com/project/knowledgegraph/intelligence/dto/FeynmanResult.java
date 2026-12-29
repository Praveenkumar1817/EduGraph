package com.project.knowledgegraph.intelligence.dto;

import com.project.knowledgegraph.intelligence.domain.StudentLearningMemory;
import com.project.knowledgegraph.learning.dto.ConceptStateDto;

import java.time.Instant;
import java.util.List;

/**
 * What the student gets back for an explanation.
 *
 * @param updatedState the mastery and memory state after the update, null if the explanation did not count
 * @param replayed     whether this repeats the stored result of the same explanation, which is never evaluated twice
 */
public record FeynmanResult(
        String evaluationId,
        String sessionId,
        String conceptId,
        String conceptName,
        Instant evaluatedAt,
        FeynmanEvaluation evaluation,
        LearningEvidence learningEvidence,
        ConceptStateDto updatedState,
        List<Misconception> recordedMisconceptions,
        List<Misconception> resolvedMisconceptions,
        boolean replayed
) {
    /** @param score what mastery was updated with, from 0 to 1; null if the explanation did not count */
    public record LearningEvidence(boolean counted, Double score, String reason) {}

    public record Misconception(
            String id, String claim, String evidenceQuote, String sourceChunkId, String resolutionStatus, int evidenceCount) {
        public static Misconception of(StudentLearningMemory m) {
            return new Misconception(m.getId(), m.getClaim(), m.getEvidenceQuote(), m.getSourceChunkId(),
                    m.getResolutionStatus(), m.getEvidenceCount());
        }
    }

    public FeynmanResult asReplay() {
        return new FeynmanResult(evaluationId, sessionId, conceptId, conceptName, evaluatedAt, evaluation,
                learningEvidence, updatedState, recordedMisconceptions, resolvedMisconceptions, true);
    }
}
