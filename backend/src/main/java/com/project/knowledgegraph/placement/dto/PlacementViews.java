package com.project.knowledgegraph.placement.dto;

import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import com.project.knowledgegraph.placement.domain.AdaptiveInterview;
import com.project.knowledgegraph.placement.domain.CompetencyState;
import com.project.knowledgegraph.placement.domain.Dimension;
import com.project.knowledgegraph.placement.domain.FollowUpAction;
import com.project.knowledgegraph.placement.domain.Importance;
import com.project.knowledgegraph.placement.domain.InterviewMode;
import com.project.knowledgegraph.placement.domain.Level;
import com.project.knowledgegraph.placement.domain.PlacementOpportunity;
import com.project.knowledgegraph.placement.domain.PreparationActivity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Requests and responses of the placement API. Percentages are whole numbers, and null where nothing is known. */
public final class PlacementViews {

    private PlacementViews() {}

    // --- requests -----------------------------------------------------------------------------------------

    public record OpportunityRequest(String company, String title, String jobDescription, String jobUrl, LocalDate interviewDate, Integer dailyMinutes,
                                     List<InterviewMode> preferredModes, String extraContext, PlacementOpportunity.Status status, Boolean forRole) {

        public OpportunityRequest(String company, String title, String jobDescription, String jobUrl, LocalDate interviewDate, Integer dailyMinutes,
                                  List<InterviewMode> preferredModes, String extraContext, PlacementOpportunity.Status status) {
            this(company, title, jobDescription, jobUrl, interviewDate, dailyMinutes, preferredModes, extraContext, status, null);
        }
    }

    public record ProjectRequest(String name, String summary, String contribution, List<String> technologies, String documentation) {}

    public record StartInterview(InterviewMode mode, List<String> competencyIds, UUID projectId, Integer minutes, Integer maxQuestions) {}

    public record Answer(UUID turnId, String answer, String code, String language) {}

    public record RunCode(UUID turnId, String code, String language) {}

    // --- opportunities ------------------------------------------------------------------------------------

    /**
     * @param openInterviewId the interview that can be continued, if any
     * @param forRole         whether the title is a role that was researched, and not one job with a description
     */
    public record Opportunity(UUID id, String company, String title, LocalDate interviewDate, Long daysLeft, int dailyMinutes, List<InterviewMode> preferredModes,
                              PlacementOpportunity.Status status, Instant createdAt, boolean analysed, Readiness readiness, Activity next, UUID openInterviewId, boolean forRole) {}

    /** @param stale whether title or text changed since the last analysis */
    public record OpportunityDetail(Opportunity opportunity, String jobDescription, String jobUrl, String extraContext, String linkedGoalId,
                                    Requirements requirements, boolean stale, List<AnalysisVersion> history) {}

    public record AnalysisVersion(int version, Instant createdAt, int competencies, int requirements) {}

    public record Requirements(int version, Instant analysedAt, Level targetLevel, String targetLevelReason, JobAnalysis.Experience experience, String extractor,
                               List<JobAnalysis.Requirement> requirements, JobAnalysis.Research research) {}

    /** @param running whether pages are being looked for right now */
    public record StudyMaterial(boolean running, List<StudyMaterialItem> items) {}

    /** The page that was found for a competency. @param state WAITING, SEARCHING, ADDED, NOT_FOUND or FAILED */
    public record StudyMaterialItem(String competencyId, String competencyName, String state, String resourceId, String title, String url, String source, String licence) {}

    // --- competencies -------------------------------------------------------------------------------------

    public record Concept(String id, String name, boolean uncertain, Integer masteryPct, Integer recallPct, boolean hasMaterial, int openMisconceptions) {}

    public record DimensionState(Dimension dimension, String label, CompetencyState state, Integer abilityPct, int confidencePct, int observations, Level shownAt, Level required) {}

    /**
     * @param masteryPct from the knowledge model, about its concepts; shown next to the estimate, and no part of it
     * @param practice   observations that repeat something and therefore do not count
     */
    public record Competency(String id, String name, String area, String description, JobAnalysis.Classification classification, Importance importance, List<String> reasons,
                             boolean standing, List<String> namedAs, List<String> requirementIds, List<InterviewMode> modes, List<String> buildsOn,
                             List<Concept> concepts, List<String> missingConcepts, Integer masteryPct,
                             CompetencyState state, String stateReason, Integer abilityPct, int confidencePct, int observations, int practice, Instant lastObservedAt,
                             List<DimensionState> dimensions) {}

    /** @param demonstrated of the {@code required} competencies. This is not a probability of passing. */
    public record Readiness(CompetencyState state, String reason, int demonstrated, int assessed, int required, List<String> open) {}

    /** One ability over all competencies that a job requires */
    public record DimensionReadiness(Dimension dimension, String label, int demonstrated, int developing, int unknown) {}

    public record ReadinessDetail(Readiness readiness, List<DimensionReadiness> dimensions, String note) {}

    /** From the question to the evidence */
    public record EvidenceItem(UUID interviewId, UUID threadId, Dimension dimension, Level level, InterviewMode mode, int scorePct, int certaintyPct, boolean counts,
                               String note, Instant observedAt, String question, String answer, int followUps) {}

    // --- interviews ---------------------------------------------------------------------------------------

    /**
     * @param sources where the question comes from, without the quotes that would answer it
     * @param coding  languages, starters and examples, if a program can be sent
     */
    public record Turn(UUID id, int position, UUID threadId, FollowUpAction followUp, String followUpType, String prompt, String reason, boolean revisit,
                       String competencyId, String competencyName, String conceptName, Level difficulty, String title, InterviewTask.Kind kind,
                       InterviewTask.Grounding grounding, List<Evidence> sources, String code, String codeLanguage, String log, Map<String, Object> coding, int minutes,
                       Instant askedAt, Instant answeredAt, String answer, String program, String language,
                       AnswerEvaluation.Verdict verdict, String feedback, AnswerEvaluation.Execution execution) {}

    /** @param pending the last answer is stored, but the next question could not be asked yet */
    public record Interview(UUID id, UUID opportunityId, InterviewMode mode, String modeLabel, AdaptiveInterview.Status status, Level targetLevel, int minutes, int maxQuestions,
                            Instant startedAt, Instant deadline, Instant endedAt, String endReason, List<Turn> turns, boolean pending, String notice) {}

    public record InterviewSummary(UUID id, InterviewMode mode, String modeLabel, AdaptiveInterview.Status status, Instant startedAt, Instant endedAt, int questions,
                                   Integer scorePct) {}

    /** @param withHelp whether it only came after a follow-up question */
    public record CriterionReport(String text, Dimension dimension, boolean core, AnswerEvaluation.Status status, boolean withHelp, String sentence, String note) {}

    public record ThreadReport(UUID threadId, String title, String competencyName, Level difficulty, InterviewTask.Grounding grounding, List<Evidence> citations, Integer scorePct,
                               List<CriterionReport> criteria, List<AnswerEvaluation.Contradiction> contradictions, List<AnswerEvaluation.Contradiction> differences,
                               List<EvidenceItem> evidence, String knowledge, String nextChallenge, List<Turn> turns) {}

    public record Report(Interview interview, Integer scorePct, List<String> strengths, List<String> gaps, List<ThreadReport> threads, List<Competency> competencies,
                         List<Activity> next) {}

    // --- plan ---------------------------------------------------------------------------------------------

    public record Activity(UUID id, PreparationActivity.Type type, String title, String competencyId, String competencyName, Dimension dimension, InterviewMode mode,
                           String conceptId, String conceptName, Importance importance, String reason, String evidence, String prerequisite, String demonstrates, int minutes,
                           LocalDate scheduledFor, boolean overdue, PreparationActivity.Status status, String statusReason, Instant closedAt) {}

    public record Revision(String reason, List<String> changes, Instant createdAt) {}

    public record Plan(UUID opportunityId, LocalDate interviewDate, int dailyMinutes, List<Activity> planned, List<Activity> closed, List<Revision> revisions, String linkedGoalId) {}

    public record GoalLink(String goalId, String planId, int concepts) {}

    // --- projects -----------------------------------------------------------------------------------------

    public record Project(UUID id, String name, String summary, String contribution, List<String> technologies, String documentation, String documentName, Instant updatedAt) {}

    // --- analytics ----------------------------------------------------------------------------------------

    public record ModeStats(InterviewMode mode, String label, int interviews, int questions, int averagePct) {}

    public record LevelStats(Level level, int questions, int averagePct) {}

    public record Progress(UUID interviewId, InterviewMode mode, Instant at, int questions, int scorePct) {}

    /** @param times in how many different questions it was missing */
    public record Mistake(String text, String competencyName, int times, Instant lastSeen) {}

    /** Earlier and later half of the observations of a competency. Only given if there are enough to compare. */
    public record Improvement(String competencyId, String competencyName, int beforePct, int afterPct, int observations) {}

    public record Analytics(int interviews, int answeredQuestions, int independentObservations, List<Progress> progression, List<ModeStats> modes, List<LevelStats> levels,
                            List<Competency> strengths, List<Competency> weaknesses, List<Mistake> recurring, List<Improvement> improvements, List<String> patterns,
                            List<Activity> next, String note) {}
}
