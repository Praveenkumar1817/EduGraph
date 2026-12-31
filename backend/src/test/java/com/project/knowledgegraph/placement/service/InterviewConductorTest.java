package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.placement.domain.*;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.Status;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.Verdict;
import com.project.knowledgegraph.placement.service.InterviewConductor.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.project.knowledgegraph.placement.PlacementFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** What the interviewer does next, for every situation that the rules distinguish */
class InterviewConductorTest {

    private static final AnswerEvaluation COMPLETE = evaluation(Verdict.CORRECT_COMPLETE, Status.MET, Status.MET, Status.MET);
    private final AdaptiveInterview interview = interview("ann", UUID.randomUUID(), "java", "dbms");

    private static Subject subject(String id, CompetencyEstimator.Observation... observations) {
        return new Subject(id, id, KNOWLEDGE, CompetencyEstimator.estimate(KNOWLEDGE, List.of(observations), null, 0, Level.INTERMEDIATE, Instant.now()));
    }

    private static Decision decide(List<AdaptiveTurn> turns, int max, int secondsLeft, Subject... subjects) {
        return InterviewConductor.decide(new Situation(InterviewMode.FUNDAMENTALS, Level.INTERMEDIATE, List.of(subjects), turns, max, Instant.now().plusSeconds(secondsLeft), Instant.now()));
    }

    private Decision after(AnswerEvaluation... evaluations) {
        return decide(thread(interview, 1, task("t1", "java", Level.INTERMEDIATE, null), evaluations), 10, 600, subject("java"), subject("dbms"));
    }

    private static Opening first(Decision d) {
        return assertInstanceOf(NewQuestion.class, d).openings().get(0);
    }

    @Test
    void itStartsWithTheFirstSubject() {
        Opening o = first(decide(List.of(), 10, 600, subject("java"), subject("dbms")));
        assertEquals("java", o.competencyId());
        assertEquals(Level.INTERMEDIATE, o.level());
        assertTrue(o.reason().contains("Nothing is known yet"));
    }

    @Test
    void theFollowUpAimsAtWhatIsMissing() {
        FollowUp f = assertInstanceOf(FollowUp.class, after(evaluation(Verdict.CORRECT_INCOMPLETE, Status.MET)));
        assertEquals(FollowUpAction.PROBE, f.action());
        assertEquals("b", f.criterionId());
    }

    @Test
    void somethingUnclearIsClarifiedFirst() {
        FollowUp f = assertInstanceOf(FollowUp.class, after(evaluation(Verdict.PARTIALLY_CORRECT, Status.NOT_SHOWN, Status.PARTIAL)));
        assertEquals(FollowUpAction.CLARIFY, f.action());
        assertEquals("b", f.criterionId());
        assertEquals("My sentence.", f.sentence());
    }

    @Test
    void aContradictionGetsOneCounterexample() {
        AnswerEvaluation wrong = evaluation(Verdict.CONTRADICTED, Status.CONTRADICTED, Status.MET, Status.MET);
        FollowUp f = assertInstanceOf(FollowUp.class, after(wrong));
        assertEquals(FollowUpAction.COUNTEREXAMPLE, f.action());
        assertEquals("My sentence.", f.sentence());
        List<AdaptiveTurn> turns = new ArrayList<>(thread(interview, 1, task("t1", "java", Level.INTERMEDIATE, null), wrong));
        turns.add(answered(AdaptiveTurn.followUp(interview, 2, turns.get(0), FollowUpAction.COUNTEREXAMPLE, "COUNTEREXAMPLE", "a", "?", "because"), wrong));
        assertInstanceOf(NewQuestion.class, decide(turns, 10, 600, subject("java"), subject("dbms")), "the same point is not asked twice");
    }

    @Test
    void aCompleteAnswerIsFollowedByOneDeeperQuestion() {
        FollowUp f = assertInstanceOf(FollowUp.class, after(evaluation(Verdict.CORRECT_COMPLETE, Status.MET, Status.MET)));
        assertEquals("c", f.criterionId());
        assertTrue(f.reason().contains("deeper"));
    }

    @Test
    void itMovesOnWhenTheStudentIsStuck() {
        assertInstanceOf(FollowUp.class, after(declined()));
        Opening o = first(after(declined(), declined()));
        assertEquals("dbms", o.competencyId());
    }

    @Test
    void aStrongAnswerIsFollowedByAHarderQuestionOnTheSameSubject() {
        Opening o = first(after(COMPLETE));
        assertEquals("java", o.competencyId());
        assertEquals(Level.ADVANCED, o.level());
    }

    @Test
    void aWeakResultMakesTheNextQuestionOnItEasier() {
        List<AdaptiveTurn> turns = thread(interview, 1, task("t1", "java", Level.INTERMEDIATE, null), declined(), declined());
        Opening again = first(decide(turns, 10, 600, subject("java")));
        assertEquals(Level.FOUNDATIONAL, again.level());
    }

    @Test
    void whatWasDifficultBeforeStartsWithTheBasics() {
        CompetencyEstimator.Observation[] failures = KNOWLEDGE.stream().flatMap(d -> java.util.stream.Stream.of(observed(d, Level.INTERMEDIATE, 0, 1), observed(d, Level.INTERMEDIATE, 0, 2))).toArray(CompetencyEstimator.Observation[]::new);
        assertEquals(Level.FOUNDATIONAL, first(decide(List.of(), 10, 600, subject("java", failures))).level());
    }

    @Test
    void itAsksForTheAbilityThatIsKnownLeast() {
        Opening o = first(decide(List.of(), 10, 600, subject("java", observed(Dimension.CONCEPTUAL_UNDERSTANDING, Level.INTERMEDIATE, 1, 0))));
        assertNotEquals(Dimension.CONCEPTUAL_UNDERSTANDING, o.dimension());
    }

    @Test
    void itEndsWithTheTimeTheQuestionsOrTheSubjects() {
        List<AdaptiveTurn> turns = thread(interview, 1, task("t1", "java", Level.INTERMEDIATE, null), evaluation(Verdict.CORRECT_INCOMPLETE, Status.MET));
        assertEquals("The time is up.", assertInstanceOf(Finish.class, decide(turns, 10, -1, subject("java"))).reason());
        assertInstanceOf(Finish.class, decide(turns, 1, 600, subject("java")));
        List<AdaptiveTurn> many = new ArrayList<>();
        for (int i = 0; i < 6; i++) many.addAll(thread(interview, i + 1, task("t" + i, i % 2 == 0 ? "java" : "dbms", Level.INTERMEDIATE, null), COMPLETE));
        assertInstanceOf(Finish.class, decide(many, 20, 600, subject("java"), subject("dbms")));
    }

    @Test
    void itAlwaysEnds() {
        // The worst case: every answer leaves something open
        List<AdaptiveTurn> turns = new ArrayList<>();
        int position = 1;
        Decision d = decide(turns, 20, 600, subject("java"), subject("dbms"));
        while (!(d instanceof Finish) && position < 100) {
            AdaptiveTurn next;
            if (d instanceof FollowUp f) {
                AdaptiveTurn last = turns.get(turns.size() - 1);
                next = AdaptiveTurn.followUp(interview, position, InterviewConductor.thread(turns, last.getThreadId()).get(0), f.action(), "X", f.criterionId(), "?", "");
            } else {
                Opening o = ((NewQuestion) d).openings().get(0);
                next = AdaptiveTurn.opening(interview, position, task("t" + position, o.competencyId(), o.level(), null), "", false);
            }
            position++;
            turns.add(answered(next, evaluation(Verdict.PARTIALLY_CORRECT, Status.PARTIAL, position % 2 == 0 ? Status.NOT_SHOWN : Status.PARTIAL)));
            d = decide(turns, 20, 600, subject("java"), subject("dbms"));
        }
        assertInstanceOf(Finish.class, d);
        assertTrue(turns.size() <= 20);
    }

    @Test
    void anUnansweredQuestionCannotBeSkipped() {
        assertThrows(IllegalStateException.class, () -> decide(List.of(AdaptiveTurn.opening(interview, 1, task("t", "java", Level.INTERMEDIATE, null), "", false)), 10, 600, subject("java")));
    }
}
