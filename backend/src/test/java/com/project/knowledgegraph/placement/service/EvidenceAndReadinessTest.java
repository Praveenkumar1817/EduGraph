package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.placement.domain.*;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.Status;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.Verdict;
import com.project.knowledgegraph.placement.dto.JobAnalysis.Classification;
import com.project.knowledgegraph.placement.service.CompetencyEstimator.Estimate;
import com.project.knowledgegraph.placement.service.CompetencyEstimator.Observation;
import com.project.knowledgegraph.placement.service.ReadinessPolicy.Item;
import com.project.knowledgegraph.placement.service.RequirementPrioritizer.Priority;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.project.knowledgegraph.placement.PlacementFixtures.*;
import static com.project.knowledgegraph.placement.domain.CompetencyState.*;
import static com.project.knowledgegraph.placement.domain.Dimension.*;
import static com.project.knowledgegraph.placement.domain.Level.*;
import static org.junit.jupiter.api.Assertions.*;

/** The rules that turn answers into evidence, evidence into estimates, and estimates into readiness */
class EvidenceAndReadinessTest {

    private static Estimate estimate(List<Observation> observations) {
        return CompetencyEstimator.estimate(KNOWLEDGE, observations, null, 0, INTERMEDIATE, Instant.now());
    }

    private static List<Observation> times(int n, Dimension d, Level level, double score) {
        return IntStream.range(0, n).mapToObj(i -> observed(d, level, score, i)).toList();
    }

    private static List<Observation> all(int n, double score) {
        return KNOWLEDGE.stream().flatMap(d -> times(n, d, INTERMEDIATE, score).stream()).toList();
    }

    // --- priorities ---

    private static Priority priorityOf(String id, com.project.knowledgegraph.placement.dto.JobAnalysis.Competency... all) {
        return RequirementPrioritizer.prioritize(analysis(all)).stream().filter(p -> p.competency().id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void importanceFollowsFromTheDescriptionAndSaysWhy() {
        List<InterviewMode> f = List.of(InterviewMode.FUNDAMENTALS);
        assertEquals(Importance.IMPORTANT, priorityOf("java", competency("java", Classification.EXPLICIT_MANDATORY)).importance());
        assertEquals(Importance.SUPPORTING, priorityOf("docker", competency("docker", Classification.EXPLICIT_PREFERRED, 5, false, List.of(), f)).importance(), "an advantage stays one");
        assertEquals(Importance.OPTIONAL, priorityOf("ml", competency("ml", Classification.WEAKLY_INFERRED)).importance());
        Priority title = priorityOf("java", competency("java", Classification.EXPLICIT_MANDATORY, 1, true, List.of(), f));
        assertEquals(Importance.CRITICAL, title.importance());
        assertTrue(title.reasons().contains("It is part of the job title"));
        Priority base = priorityOf("os", competency("os", Classification.EXPLICIT_MANDATORY), competency("a", Classification.EXPLICIT_MANDATORY, 1, false, List.of("os"), f),
                competency("b", Classification.EXPLICIT_MANDATORY, 1, false, List.of("os"), f));
        assertEquals(Importance.CRITICAL, base.importance());
        assertTrue(base.reasons().stream().anyMatch(r -> r.contains("A, B")), () -> "" + base.reasons());
    }

    // --- one thread ---

    private static ThreadOutcome outcome(com.project.knowledgegraph.placement.dto.AnswerEvaluation... evaluations) {
        return ThreadOutcome.of(thread(interview("ann", UUID.randomUUID(), "java"), 1, task("t", "java", INTERMEDIATE, null), evaluations));
    }

    @Test
    void whatOnlyCameWithHelpCountsLess() {
        double alone = outcome(evaluation(Verdict.CORRECT_COMPLETE, Status.MET, Status.MET)).score();
        double helped = outcome(evaluation(Verdict.CORRECT_INCOMPLETE, Status.MET), evaluation(Verdict.CORRECT_COMPLETE, Status.NOT_SHOWN, Status.MET)).score();
        double never = outcome(evaluation(Verdict.CORRECT_INCOMPLETE, Status.MET), evaluation(Verdict.UNCLEAR)).score();
        assertEquals(1, alone);
        assertTrue(alone > helped && helped > never, alone + " " + helped + " " + never);
        assertEquals(ThreadOutcome.WITH_HELP, outcome(evaluation(Verdict.CORRECT_INCOMPLETE, Status.MET), evaluation(Verdict.CORRECT_COMPLETE, Status.NOT_SHOWN, Status.MET))
                .dimensions().stream().filter(d -> d.dimension() == TECHNICAL_EXPLANATION).findFirst().orElseThrow().score());
    }

    @Test
    void whatNobodyAskedForIsNotHeldAgainstTheStudent() {
        ThreadOutcome o = outcome(evaluation(Verdict.CORRECT_COMPLETE, Status.MET, Status.MET));
        assertTrue(o.dimensions().stream().noneMatch(d -> d.dimension() == TRADE_OFF_REASONING));
    }

    @Test
    void unverifiedIsNoEvidenceAndUnsupportedIsWeakEvidence() {
        assertNull(outcome(evaluation(Verdict.UNSUPPORTED, Status.UNVERIFIED, Status.UNVERIFIED, Status.UNVERIFIED)).score());
        assertTrue(outcome(evaluation(Verdict.UNSUPPORTED)).dimensions().stream().allMatch(d -> d.certainty() == ThreadOutcome.UNSUPPORTED_CERTAINTY));
        assertTrue(outcome(declined()).dimensions().stream().allMatch(d -> d.certainty() >= 0.5), "passing is a clear answer");
    }

    @Test
    void aContradictionTakesBackWhatWasSaidAndCanBeCorrected() {
        assertTrue(outcome(evaluation(Verdict.CORRECT_COMPLETE, Status.MET, Status.MET), evaluation(Verdict.CONTRADICTED, Status.CONTRADICTED)).contradicted());
        ThreadOutcome corrected = outcome(evaluation(Verdict.CONTRADICTED, Status.CONTRADICTED, Status.MET), evaluation(Verdict.CORRECT_COMPLETE, Status.MET));
        assertFalse(corrected.contradicted());
        assertEquals(ThreadOutcome.AFTER_CONTRADICTION, corrected.criteria().get(0).score());
    }

    @Test
    void theKnowledgeModelLearnsFromTheFirstAnswerOnly() {
        List<AdaptiveTurn> t = thread(interview("ann", UUID.randomUUID(), "java"), 1, task("t", "java", INTERMEDIATE, "c1"), evaluation(Verdict.CORRECT_INCOMPLETE, Status.MET), evaluation(Verdict.CORRECT_COMPLETE, Status.MET, Status.MET));
        assertTrue(ThreadOutcome.unaided(t.get(0)) < 0.8);
        assertNull(ThreadOutcome.unaided(answered(AdaptiveTurn.opening(interview("a", UUID.randomUUID(), "java"), 1, task("t", "java", INTERMEDIATE, null), "", false), evaluation(Verdict.UNSUPPORTED))));
        assertTrue(ThreadOutcome.unaided(answered(AdaptiveTurn.opening(interview("a", UUID.randomUUID(), "java"), 1, task("t", "java", INTERMEDIATE, null), "", false),
                evaluation(Verdict.PARTIALLY_CORRECT, Status.CONTRADICTED, Status.MET, Status.MET))) <= 0.5);
    }

    // --- estimates ---

    @Test
    void oneAnswerIsNotEnoughForAnyStatement() {
        assertEquals(INSUFFICIENT_EVIDENCE, estimate(List.of()).state());
        assertNull(estimate(List.of()).ability());
        assertEquals(INSUFFICIENT_EVIDENCE, estimate(all(1, 1)).state());
        assertEquals(INSUFFICIENT_EVIDENCE, estimate(all(1, 0)).state());
    }

    @Test
    void repeatedEvidenceStrengthensTheEstimate() {
        assertEquals(DEMONSTRATED, estimate(all(2, 1)).state());
        assertEquals(CONSISTENTLY_DEMONSTRATED, estimate(all(4, 1)).state());
        assertTrue(estimate(all(4, 1)).confidence() > estimate(all(2, 1)).confidence());
        List<Observation> sameDay = KNOWLEDGE.stream().flatMap(d -> IntStream.range(0, 5).mapToObj(i -> observed(d, INTERMEDIATE, 1, 0))).toList();
        assertEquals(DEMONSTRATED, estimate(sameDay).state(), "consistency needs more than one day");
    }

    @Test
    void confidenceSaysHowMuchIsKnownAndNotHowGoodItIs() {
        assertEquals(estimate(all(3, 1)).confidence(), estimate(all(3, 0)).confidence(), 1e-9);
        assertEquals(DEVELOPING, estimate(all(3, 0)).state());
    }

    @Test
    void oneDifficultFailureDoesNotDestroyWhatWasShown() {
        List<Observation> observations = new ArrayList<>(all(4, 1));
        observations.add(observed(CONCEPTUAL_UNDERSTANDING, EXPERT, 0, 0));
        assertTrue(estimate(observations).state().demonstrated());
        double before = estimate(all(2, 1)).ability();
        List<Observation> hard = new ArrayList<>(all(2, 1)), easy = new ArrayList<>(all(2, 1));
        hard.add(observed(CONCEPTUAL_UNDERSTANDING, ADVANCED, 0, 0));
        easy.add(observed(CONCEPTUAL_UNDERSTANDING, FOUNDATIONAL, 0, 0));
        double afterHard = estimate(hard).dimension(CONCEPTUAL_UNDERSTANDING).ability(), afterEasy = estimate(easy).dimension(CONCEPTUAL_UNDERSTANDING).ability();
        assertTrue(before > afterHard && afterHard > afterEasy);
    }

    @Test
    void repetitionsDoNotCount() {
        List<Observation> practice = all(6, 1).stream().map(o -> new Observation(o.dimension(), o.level(), 1, 1, false, o.observedAt(), o.source())).toList();
        Estimate e = estimate(practice);
        assertEquals(INSUFFICIENT_EVIDENCE, e.state());
        assertEquals(0, e.observations());
        assertEquals(practice.size(), e.practice());
    }

    @Test
    void easyQuestionsDoNotShowTheLevelOfTheJob() {
        List<Observation> easy = KNOWLEDGE.stream().flatMap(d -> times(6, d, FOUNDATIONAL, 1).stream()).toList();
        assertEquals(DEVELOPING, estimate(easy).state());
        assertTrue(estimate(easy).reason().contains("below the level"));
    }

    @Test
    void knowledgeIsOnlyAnAssumptionAndNeverEvidence() {
        Estimate known = CompetencyEstimator.estimate(KNOWLEDGE, List.of(), 0.95, 0, INTERMEDIATE, Instant.now());
        assertEquals(INSUFFICIENT_EVIDENCE, known.state());
        assertNull(known.ability());
        List<Observation> one = List.of(observed(CONCEPTUAL_UNDERSTANDING, INTERMEDIATE, 0.5, 0), observed(TECHNICAL_EXPLANATION, INTERMEDIATE, 0.5, 0));
        Estimate high = CompetencyEstimator.estimate(KNOWLEDGE, one, 0.95, 0, INTERMEDIATE, Instant.now()), low = CompetencyEstimator.estimate(KNOWLEDGE, one, 0.05, 0, INTERMEDIATE, Instant.now());
        assertTrue(high.dimension(CONCEPTUAL_UNDERSTANDING).ability() > low.dimension(CONCEPTUAL_UNDERSTANDING).ability());
        assertEquals(high.dimension(TECHNICAL_EXPLANATION).ability(), low.dimension(TECHNICAL_EXPLANATION).ability());
        assertEquals(high.confidence(), low.confidence());
    }

    @Test
    void anOpenMisconceptionAndOldEvidenceHoldTheStateBack() {
        assertEquals(DEVELOPING, CompetencyEstimator.estimate(KNOWLEDGE, all(4, 1), null, 1, INTERMEDIATE, Instant.now()).state());
        List<Observation> old = all(2, 1).stream().map(o -> observed(o.dimension(), INTERMEDIATE, 1, 400)).toList();
        assertEquals(INSUFFICIENT_EVIDENCE, estimate(old).state());
    }

    // --- readiness ---

    private static Item item(Importance importance, int observations, double score) {
        return new Item("x" + importance, "X", importance, estimate(all(observations, score)));
    }

    @Test
    void readinessIsAboutWhatTheJobRequires() {
        assertEquals(INSUFFICIENT_EVIDENCE, ReadinessPolicy.assess(List.of()).state());
        Item good = item(Importance.IMPORTANT, 2, 1), critical = item(Importance.CRITICAL, 2, 1), none = item(Importance.IMPORTANT, 0, 0), bad = item(Importance.CRITICAL, 3, 0);
        assertEquals(INSUFFICIENT_EVIDENCE, ReadinessPolicy.assess(List.of(good, none, none)).state());
        assertEquals(DEMONSTRATED, ReadinessPolicy.assess(List.of(critical, good)).state());
        assertEquals(DEVELOPING, ReadinessPolicy.assess(List.of(bad, good, good, good, good, good)).state(), "a critical gap cannot be made up for");
        ReadinessPolicy.Readiness r = ReadinessPolicy.assess(List.of(critical, good, item(Importance.SUPPORTING, 3, 0)));
        assertEquals(DEMONSTRATED, r.state(), "an advantage is no requirement");
        assertEquals(2, r.required());
        assertEquals(CONSISTENTLY_DEMONSTRATED, ReadinessPolicy.assess(List.of(item(Importance.CRITICAL, 4, 1))).state());
    }
}
