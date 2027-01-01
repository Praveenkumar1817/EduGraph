package com.project.knowledgegraph.interview.dto;

import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import com.project.knowledgegraph.interview.domain.InterviewQuestion.Difficulty;
import com.project.knowledgegraph.interview.domain.InterviewQuestion.GenerationMode;
import com.project.knowledgegraph.interview.domain.InterviewQuestion.Type;
import com.project.knowledgegraph.interview.domain.InterviewSession.Status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** What the interview API receives and returns, besides {@link RoleReadiness} and the role profiles. */
public final class InterviewViews {

    private InterviewViews() {}

    // --- requests

    public record StartSession(String roleId, String targetCompany, List<String> focusConceptIds, Integer questionCount) {}

    /** All fields are optional: without a concept, the most important gap that was not asked about yet is next. */
    public record GenerateQuestions(String conceptId, List<Difficulty> difficulties, Integer count, Boolean spreadConcepts) {
        public GenerateQuestions(String conceptId, List<Difficulty> difficulties, Integer count) {
            this(conceptId, difficulties, count, null);
        }
    }

    public record SubmitAnswer(String answer) {}

    /** @param conceptIds optional; without them, failed concepts and the top gaps are planned */
    public record ConvertToGoal(Integer deadlineDays, Integer dailyMinutes, List<String> conceptIds) {}

    // --- responses

    /** @param questions null in the list of sessions */
    public record Session(
            UUID id, String roleId, String roleTitle, String targetCompany, String focusArea, List<String> focusConceptIds,
            int questionCount, Status status, Double initialReadinessPct, Double currentReadinessPct, String linkedGoalId,
            Instant createdAt, Instant updatedAt, int answeredCount, int totalQuestions, List<Question> questions) {}

    /**
     * What a good answer contains is only shown after the first attempt.
     *
     * @param expectedKeyPoints null before the first attempt
     * @param sources           without their quotes before the first attempt
     * @param masteryPct        current mastery of the concept, null if it was never assessed
     */
    public record Question(
            UUID id, String conceptId, String conceptName, String domain, Difficulty difficulty, Type questionType,
            String prompt, GenerationMode generationMode, int sequenceOrder, Integer masteryPct, int expectedPointCount,
            List<String> expectedKeyPoints, List<Evidence> sources, List<Attempt> attempts) {}

    public record Attempt(
            UUID id, UUID questionId, String answer, InterviewEvaluation evaluation, boolean bktCounted, String bktReason,
            Double masteryBefore, Double masteryAfter, Double readinessDelta, Instant submittedAt) {}

    /** @param created false if the questions were there already and wait for an answer */
    public record QuestionSet(String conceptId, String conceptName, boolean created, List<Question> questions) {}

    /**
     * @param question       the question as it is now, with the expected points
     * @param readinessPct   of the session, after this answer
     * @param replayed       whether this answer had been graded before
     */
    public record AnswerResult(
            Attempt attempt, Question question, Double readinessPct, Double readinessDelta, Status sessionStatus, boolean replayed) {}

    /** @param existing whether the session had been turned into this goal before */
    public record GoalLink(
            String goalId, String planId, String workflowId, String title, List<String> conceptIds, int planItemCount, boolean existing) {}
}
