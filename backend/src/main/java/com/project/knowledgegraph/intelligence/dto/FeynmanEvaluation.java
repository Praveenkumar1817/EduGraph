package com.project.knowledgegraph.intelligence.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

import java.util.List;

/** The AI service's verdict on an explanation. It is read in snake_case and passed on in camelCase. */
public record FeynmanEvaluation(
        @JsonAlias("concept_name") String conceptName,
        @JsonAlias("coverage_score") Integer coverageScore,
        @JsonAlias("sentence_evaluations") List<Sentence> sentenceEvaluations,
        @JsonAlias("misconception_summary") String misconceptionSummary,
        @JsonAlias("covered_key_points") List<Evidence> coveredKeyPoints,
        @JsonAlias("missing_key_points") List<Evidence> missingKeyPoints,
        @JsonAlias("overall_feedback") String overallFeedback,
        @JsonAlias("corrected_misconception_ids") List<String> correctedMisconceptionIds
) {
    public enum Classification { ENTAILED, CONTRADICTED, UNSUPPORTED }

    public record Sentence(
            @JsonAlias("original_sentence") String originalSentence,
            Classification classification,
            Double confidence,
            String explanation,
            @JsonAlias("supporting_evidence") List<Evidence> supportingEvidence,
            @JsonAlias("counter_evidence") List<Evidence> counterEvidence,
            String misconception,
            @JsonAlias("suggested_correction") String suggestedCorrection,
            @JsonAlias("repeats_misconception_id") String repeatsMisconceptionId
    ) {}

    /** An exact quote from a chunk. */
    public record Evidence(
            @JsonAlias("chunk_id") String chunkId,
            @JsonAlias("resource_id") String resourceId,
            @JsonAlias("resource_title") String resourceTitle,
            @JsonAlias("page_number") Integer pageNumber,
            @JsonAlias("sentence_index") Integer sentenceIndex,
            String quote
    ) {}
}
