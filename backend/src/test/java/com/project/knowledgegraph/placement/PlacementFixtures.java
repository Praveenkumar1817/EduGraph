package com.project.knowledgegraph.placement;

import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import com.project.knowledgegraph.placement.domain.*;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.*;
import com.project.knowledgegraph.placement.dto.InterviewTask;
import com.project.knowledgegraph.placement.dto.InterviewTask.*;
import com.project.knowledgegraph.placement.dto.JobAnalysis;
import com.project.knowledgegraph.placement.dto.JobAnalysis.Classification;
import com.project.knowledgegraph.placement.service.CompetencyEstimator.Observation;
import com.project.knowledgegraph.placement.service.CompetencyEstimator.Source;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Small builders that the placement tests share */
public final class PlacementFixtures {

    public static final List<Dimension> KNOWLEDGE = List.of(Dimension.CONCEPTUAL_UNDERSTANDING, Dimension.TECHNICAL_EXPLANATION, Dimension.PRACTICAL_APPLICATION, Dimension.TRADE_OFF_REASONING);
    public static final String JD = "Requirements: strong knowledge of Java and relational databases. Docker is a plus.";

    private PlacementFixtures() {}

    public static JobAnalysis.Competency competency(String id, Classification classification, int mentions, boolean inTitle, List<String> buildsOn, List<InterviewMode> modes, String... conceptIds) {
        return new JobAnalysis.Competency(id, id.toUpperCase(), "AREA", "about " + id, KNOWLEDGE, modes, buildsOn, classification, 0.9, List.of("r1"), mentions, inTitle, false, List.of(id), false,
                Arrays.stream(conceptIds).map(c -> new JobAnalysis.Concept(c, "Concept " + c, "OS", "NAME", 1, false)).toList(), List.of());
    }

    public static JobAnalysis.Competency competency(String id, Classification classification, String... conceptIds) {
        return competency(id, classification, 1, false, List.of(), List.of(InterviewMode.FUNDAMENTALS), conceptIds);
    }

    public static JobAnalysis analysis(JobAnalysis.Competency... competencies) {
        return new JobAnalysis(List.of(new JobAnalysis.Requirement("r1", "strong knowledge of Java and relational databases", 1, "REQUIRED", null, "java", Classification.EXPLICIT_MANDATORY, 0.9, "NAMED", "Java", true, "COMPETENCY")),
                List.of(competencies), null, Level.INTERMEDIATE, "entry level", "RULES", 2);
    }

    public static PlacementOpportunity opportunity(String userId) {
        PlacementOpportunity o = new PlacementOpportunity(userId);
        o.describe("Acme", "Backend Engineer", JD, null, null);
        o.schedule(LocalDate.now().plusDays(14), 60, List.of());
        return o;
    }

    /** With the criteria a, b (essential) and c (not essential) */
    public static InterviewTask task(String key, String competencyId, Level level, String conceptId) {
        return new InterviewTask(key, InterviewMode.FUNDAMENTALS, Kind.CONCEPTUAL, competencyId, conceptId, conceptId == null ? null : "Concept " + conceptId, level, "Title", "Question " + key + "?", Grounding.REFERENCE,
                List.of(new Criterion("a", Dimension.CONCEPTUAL_UNDERSTANDING, "Fact A", "Probe A?", true), new Criterion("b", Dimension.TECHNICAL_EXPLANATION, "Fact B", "Probe B?", true),
                        new Criterion("c", Dimension.TRADE_OFF_REASONING, "Fact C", "Probe C?", false)), 8, null, null, null, null, List.of(), null);
    }

    /** @param statuses of the criteria a, b and c */
    public static AnswerEvaluation evaluation(Verdict verdict, Status... statuses) {
        List<CriterionResult> criteria = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Status s = i < statuses.length ? statuses[i] : Status.NOT_SHOWN;
            criteria.add(new CriterionResult(String.valueOf((char) ('a' + i)), s, s == Status.NOT_SHOWN ? null : "My sentence.", null, "MEANING", 0.8));
        }
        boolean wrong = Arrays.asList(statuses).contains(Status.CONTRADICTED);
        return new AnswerEvaluation(verdict, false, criteria, wrong ? List.of(new Contradiction("My sentence.", new Evidence("k1", null, "Notes", 1, 0, "Fact A"), "no", null)) : List.of(),
                List.of(), List.of(), null, "RULES", "feedback");
    }

    public static AnswerEvaluation declined() {
        AnswerEvaluation e = evaluation(Verdict.UNCLEAR);
        return new AnswerEvaluation(e.verdict(), true, e.criteria(), List.of(), List.of(), List.of(), null, "RULES", "ok");
    }

    public static AdaptiveInterview interview(String userId, UUID opportunityId, String... competencies) {
        return new AdaptiveInterview(userId, opportunityId, InterviewMode.FUNDAMENTALS, List.of(competencies), null, Level.INTERMEDIATE, 30, 10);
    }

    public static AdaptiveTurn answered(AdaptiveTurn turn, AnswerEvaluation evaluation) {
        turn.answer("My sentence.", null, null, evaluation);
        return turn;
    }

    /** A thread with one evaluation for each question; the follow-ups ask about b, a and c */
    public static List<AdaptiveTurn> thread(AdaptiveInterview interview, int from, InterviewTask task, AnswerEvaluation... evaluations) {
        List<AdaptiveTurn> turns = new ArrayList<>(List.of(answered(AdaptiveTurn.opening(interview, from, task, "because", false), evaluations[0])));
        for (int i = 1; i < evaluations.length; i++) {
            turns.add(answered(AdaptiveTurn.followUp(interview, from + i, turns.get(0), FollowUpAction.PROBE, "X", List.of("b", "a", "c").get(i - 1), "Probe " + i, "because"), evaluations[i]));
        }
        return turns;
    }

    public static Observation observed(Dimension d, Level level, double score, int daysAgo) {
        return new Observation(d, level, score, 1, true, Instant.now().minus(daysAgo, ChronoUnit.DAYS), Source.ADAPTIVE_INTERVIEW);
    }
}
