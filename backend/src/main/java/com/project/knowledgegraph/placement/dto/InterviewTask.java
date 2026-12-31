package com.project.knowledgegraph.placement.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import com.project.knowledgegraph.placement.domain.Dimension;
import com.project.knowledgegraph.placement.domain.InterviewMode;
import com.project.knowledgegraph.placement.domain.Level;

import java.util.List;
import java.util.Map;

/**
 * A question with what a good answer shows. The criteria are for the evaluation and are not shown before the interview ends.
 *
 * @param grounding what it is based on: the student's MATERIAL, the REFERENCE notes of EduGraph, or the student's own PROJECT
 * @param coding    languages, starters and examples, if a program can be sent
 * @param extension a harder variant to think about afterwards
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InterviewTask(
        String taskKey, InterviewMode mode, Kind kind, String competencyId, String conceptId, String conceptName, Level difficulty, String title,
        String prompt, Grounding grounding, List<Criterion> criteria, int minutes, String code, String codeLanguage, String log,
        Map<String, Object> coding, List<Evidence> citations, String extension
) {
    public enum Kind { CONCEPTUAL, CODING, DEBUGGING, DESIGN, PROJECT, BEHAVIOURAL }

    public enum Grounding { MATERIAL, REFERENCE, PROJECT }

    /** @param core whether an answer without it is incomplete */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Criterion(String id, Dimension dimension, String text, String probe, boolean core) {}

    /** The result of asking for a question: either a task, or the reason why there is none. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Offer(InterviewTask task, String limitation, boolean revisits) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FollowUp(String prompt, String type, String purpose, String wordedBy) {}
}
