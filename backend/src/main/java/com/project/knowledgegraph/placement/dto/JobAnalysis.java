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
        int statementCount,
        Research research
) {
    /** The analysis of one job description, which needed no research */
    public JobAnalysis(List<Requirement> requirements, List<Competency> competencies, Experience experience, Level targetLevel, String targetLevelReason, String extractor, int statementCount) {
        this(requirements, competencies, experience, targetLevel, targetLevelReason, extractor, statementCount, null);
    }

    /**
     * Where the profile of a role comes from.
     *
     * @param postings   how many current postings were read
     * @param limitation what could not be looked up, or null
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Research(String role, String source, String sourceUrl, int postings, String limitation, List<Posting> examples) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Posting(String title, String company, String url) {}

    public enum Classification { EXPLICIT_MANDATORY, EXPLICIT_PREFERRED, STRONGLY_IMPLIED, WEAKLY_INFERRED }

    /**
     * One statement of the description that asks for something.
     *
     * @param line         where it is, from 1; 0 for the title of the job
     * @param competencyId null for degrees, years of experience and what was not recognised
     * @param evidence     the words that decided it
     * @param sourceName   for a role, the posting that says so; null for the description of one job
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Requirement(
            String id, String text, int line, String section, String heading, String competencyId, Classification classification,
            double confidence, String method, String evidence, boolean explicit, String category, String sourceName, String sourceUrl) {

        public Requirement(String id, String text, int line, String section, String heading, String competencyId, Classification classification,
                           double confidence, String method, String evidence, boolean explicit, String category) {
            this(id, text, line, section, heading, competencyId, classification, confidence, method, evidence, explicit, category, null, null);
        }
    }

    /**
     * @param standing        asked in most interviews, although the description does not mention it
     * @param concepts        the concepts of the knowledge graph that belong to it
     * @param missingConcepts what the graph has nothing about
     * @param postings        for a role, in how many of the postings it is asked for; null for the description of one job
     * @param requiredIn      in how many of them it is a requirement
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Competency(
            String id, String name, String area, String description, List<Dimension> dimensions, List<InterviewMode> modes, List<String> buildsOn,
            Classification classification, double confidence, List<String> requirementIds, int mentions, boolean inTitle, boolean specific,
            List<String> namedAs, boolean standing, List<Concept> concepts, List<String> missingConcepts, Integer postings, Integer requiredIn) {

        public Competency(String id, String name, String area, String description, List<Dimension> dimensions, List<InterviewMode> modes, List<String> buildsOn,
                          Classification classification, double confidence, List<String> requirementIds, int mentions, boolean inTitle, boolean specific,
                          List<String> namedAs, boolean standing, List<Concept> concepts, List<String> missingConcepts) {
            this(id, name, area, description, dimensions, modes, buildsOn, classification, confidence, requirementIds, mentions, inTitle, specific, namedAs, standing, concepts,
                    missingConcepts, null, null);
        }
    }

    /** @param uncertain whether it was found by its meaning and not by its name */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Concept(String conceptId, String conceptName, String domain, String method, double confidence, boolean uncertain) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Experience(int minYears, Integer maxYears, String text, int line) {}
}
