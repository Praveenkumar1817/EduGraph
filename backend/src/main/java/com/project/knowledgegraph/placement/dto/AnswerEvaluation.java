package com.project.knowledgegraph.placement.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;

import java.util.List;
import java.util.Map;

/**
 * The judgement of one answer.
 *
 * @param declined       the student said that they do not know
 * @param contradictions sentences that contradict the reference
 * @param differences    sentences that contradict the student's own description of a project; which of the two is right is not known
 * @param execution      the result of running the program, if one was sent
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AnswerEvaluation(
        Verdict verdict, boolean declined, List<CriterionResult> criteria, List<Contradiction> contradictions, List<Contradiction> differences,
        List<Map<String, Object>> sentences, Execution execution, String judge, String feedback
) {
    public enum Verdict { CORRECT_COMPLETE, CORRECT_INCOMPLETE, PARTIALLY_CORRECT, CONTRADICTED, UNSUPPORTED, UNCLEAR }

    /** UNVERIFIED means that nobody knows, such as for a program that could not be executed. It never counts as a failure. */
    public enum Status { NOT_SHOWN, UNVERIFIED, PARTIAL, CONTRADICTED, MET }

    /** @param sentence the student's own words that decided it */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CriterionResult(String id, Status status, String sentence, String note, String basis, Double confidence) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Contradiction(String sentence, Evidence source, String explanation, String repeatsMisconceptionId) {}

    /** @param tests name, hidden, kind, outcome and ms; for visible ones also what was put in, expected and printed */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Execution(String status, String message, List<Map<String, Object>> tests, int passed, int total) {}
}
