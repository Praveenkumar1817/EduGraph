package com.project.knowledgegraph.interview.dto;

import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;

import java.util.List;

/**
 * The AI service's verdict on an answer. The score follows from the counts by a fixed formula.
 *
 * @param coaching                 advice from Ollama, or null; it has no influence on the score
 * @param resolvedMisconceptions   claims of earlier answers that this one settled; added by the backend
 */
public record InterviewEvaluation(
        int rubricScore,
        RubricBand rubricBand,
        double keyPointCoverage,
        double factualPrecision,
        double contradictionPenalty,
        double supportRatio,
        int supportedCount,
        int contradictedCount,
        int notVerifiableCount,
        int pointsCovered,
        int pointsTotal,
        List<Sentence> sentences,
        List<KeyPoint> keyPoints,
        String feedback,
        String coaching,
        List<String> resolvedMisconceptions) {

    public enum RubricBand { STRONG, DEVELOPING, NEEDS_IMPROVEMENT, MISCONCEPTION }
    public enum Classification { SUPPORTED, CONTRADICTED, NOT_VERIFIABLE }
    public enum PointStatus { COVERED, MISSING }

    public record Sentence(
            String sentence,
            Classification classification,
            Double confidence,
            String explanation,
            List<Evidence> supportingEvidence,
            List<Evidence> counterEvidence,
            String misconception,
            String suggestedCorrection,
            String repeatsMisconceptionId) {}

    public record KeyPoint(String point, PointStatus status, String matchedSentence, Evidence source) {}

    public InterviewEvaluation withResolved(List<String> claims) {
        return new InterviewEvaluation(rubricScore, rubricBand, keyPointCoverage, factualPrecision, contradictionPenalty,
                supportRatio, supportedCount, contradictedCount, notVerifiableCount, pointsCovered, pointsTotal, sentences,
                keyPoints, feedback, coaching, claims);
    }
}
