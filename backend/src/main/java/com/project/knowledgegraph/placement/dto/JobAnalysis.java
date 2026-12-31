package com.project.knowledgegraph.placement.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.project.knowledgegraph.placement.domain.Dimension;
import com.project.knowledgegraph.placement.domain.InterviewMode;
import com.project.knowledgegraph.placement.domain.Level;

import java.util.List;

/** What the AI service read in a job description. It is stored as it is; priorities are derived from it. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record JobAnalysis(
        List<Requirement> requirements,
        List<Competency> competencies,
        Experience experience,
        Level targetLevel,
        String targetLevelReason,
        String extractor,
        int statementCount
) {
    public enum Classification { EXPLICIT_MANDATORY, EXPLICIT_PREFERRED, STRONGLY_IMPLIED, WEAKLY_INFERRED }

    /**
     * One statement of the description that asks for something.
     *
     * @param line         where it is, from 1; 0 for the title of the job
     * @param competencyId null for degrees, years of experience and what was not recognised
     * @param evidence     the words that decided it
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Requirement(
            String id, String text, int line, String section, String heading, String competencyId, Classification classification,
            double confidence, String method, String evidence, boolean explicit, String category) {}

    /**
     * @param standing        asked in most interviews, although the description does not mention it
     * @param concepts        the concepts of the knowledge graph that belong to it
     * @param missingConcepts what the graph has nothing about
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Competency(
            String id, String name, String area, String description, List<Dimension> dimensions, List<InterviewMode> modes, List<String> buildsOn,
            Classification classification, double confidence, List<String> requirementIds, int mentions, boolean inTitle, boolean specific,
            List<String> namedAs, boolean standing, List<Concept> concepts, List<String> missingConcepts) {}

    /** @param uncertain whether it was found by its meaning and not by its name */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Concept(String conceptId, String conceptName, String domain, String method, double confidence, boolean uncertain) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Experience(int minYears, Integer maxYears, String text, int line) {}
}
