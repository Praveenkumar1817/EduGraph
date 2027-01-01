package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.auth.AuthException;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.placement.domain.*;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.Status;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.Verdict;
import com.project.knowledgegraph.placement.dto.InterviewTask.Offer;
import com.project.knowledgegraph.placement.dto.PlacementViews;
import com.project.knowledgegraph.placement.dto.PlacementViews.Answer;
import com.project.knowledgegraph.placement.dto.PlacementViews.Interview;
import com.project.knowledgegraph.placement.dto.PlacementViews.StartInterview;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.project.knowledgegraph.placement.PlacementFixtures.*;
import static com.project.knowledgegraph.placement.service.PlacementStack.ANN;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** A whole interview, from the first question to the evidence, with the real rules and rows in memory */
class AdaptiveInterviewServiceTest {

    private static final AnswerEvaluation COMPLETE = evaluation(Verdict.CORRECT_COMPLETE, Status.MET, Status.MET, Status.MET);
    private static final AnswerEvaluation HALF = evaluation(Verdict.CORRECT_INCOMPLETE, Status.MET);
    private static final AnswerEvaluation WRONG = evaluation(Verdict.CONTRADICTED, Status.CONTRADICTED);

    private final PlacementStack s = new PlacementStack();
    private final UUID job = s.job().getId();

    private Interview start(int questions) {
        return s.interviews.start(ANN, job, new StartInterview(InterviewMode.FUNDAMENTALS, null, null, 30, questions));
    }

    private Interview say(Interview i, String text) {
        return s.interviews.answer(ANN, i.id(), new Answer(i.turns().get(i.turns().size() - 1).id(), text, null, null));
    }

    private static PlacementViews.Turn last(Interview i) {
        return i.turns().get(i.turns().size() - 1);
    }

    @Test
    void itAdaptsFollowsUpEndsAndLeavesEvidence() {
        s.answersAre(HALF, evaluation(Verdict.CORRECT_COMPLETE, Status.NOT_SHOWN, Status.MET), COMPLETE);
        Interview i = start(3);
        assertEquals("java", last(i).competencyId());
        assertNotNull(last(i).reason());
        i = say(i, "My sentence.");
        assertEquals(FollowUpAction.PROBE, last(i).followUp());
        assertEquals("Probe B?", last(i).prompt(), "without the AI service the prepared question is used");
        i = say(i, "My sentence. More.");
        i = say(i, "My sentence. Even more.");
        assertEquals(AdaptiveInterview.Status.COMPLETED, i.status());
        assertNotNull(i.endReason());
        assertFalse(s.evidenceRows.isEmpty());
        assertTrue(s.evidenceRows.values().stream().allMatch(CompetencyEvidence::isIndependent));
        assertTrue(s.revisionRows.size() >= 1);

        PlacementViews.Report report = s.interviews.report(ANN, i.id());
        assertEquals(List.of(), report.gaps());
        PlacementViews.ThreadReport first = report.threads().get(0);
        assertEquals("My sentence.", first.criteria().get(0).sentence());
        assertTrue(first.criteria().get(1).withHelp());
        assertEquals(first.threadId(), first.evidence().get(0).threadId());
        assertTrue(first.knowledge().contains("20% → 50%"), first.knowledge());
        assertFalse(report.competencies().isEmpty());
    }

    @Test
    void whatWasOnlyTouchedOnIsStillAGap() {
        s.answersAre(evaluation(Verdict.PARTIALLY_CORRECT, Status.PARTIAL, Status.MET));
        Interview i = say(start(5), "My sentence.");
        assertEquals(List.of("JAVA: Fact A"), s.interviews.report(ANN, s.interviews.complete(ANN, i.id()).id()).gaps());
    }

    @Test
    void theKnowledgeModelIsUpdatedOncePerThread() {
        s.answersAre(HALF, COMPLETE);
        Interview i = say(say(start(2), "My sentence."), "My sentence. More.");
        AdaptiveInterview row = s.interviewRows.get(i.id());
        for (int n = 0; n < 3; n++) s.recorder.closeThread(row, i.turns().get(0).threadId(), List.of(Dimension.values()), false);
        verify(s.states, times(1)).updateFromObservation(eq(ANN), eq("c1"), eq("ADAPTIVE_INTERVIEW"), anyDouble());
        assertEquals(s.evidenceRows.size(), s.evidenceRows.values().stream().map(e -> e.getThreadId() + "" + e.getDimension()).distinct().count());
    }

    @Test
    void aMasteryUpdateThatWasAlreadyAppliedIsNotAppliedAgain() { // Neo4j committed, PostgreSQL did not
        s.answersAre(COMPLETE);
        Interview i = start(2);
        s.receipts.add(last(i).threadId().toString());
        i = say(i, "My sentence.");
        s.interviews.complete(ANN, i.id());
        verify(s.states, never()).updateFromObservation(any(), any(), any(), anyDouble());
        assertTrue(s.turnRows.get(i.turns().get(0).id()).getClosingNote().contains("already updated"));
    }

    @Test
    void sendingAnAnswerAgainChangesNothing() {
        s.answersAre(HALF);
        Interview i = start(5);
        UUID turn = last(i).id();
        Interview once = say(i, "My sentence.");
        Interview twice = s.interviews.answer(ANN, i.id(), new Answer(turn, "My sentence.", null, null));
        assertEquals(once.turns().size(), twice.turns().size());
        verify(s.ai, times(1)).evaluate(any(), any(), any(), any());
        assertThrows(ConflictException.class, () -> s.interviews.answer(ANN, i.id(), new Answer(turn, "Something else.", null, null)));
    }

    @Test
    void aParallelRequestCannotAskTwoNextQuestions() {
        Interview i = start(5);
        AdaptiveTurn first = s.turnRows.get(last(i).id());
        AdaptiveInterview row = s.interviewRows.get(i.id());
        for (int n = 0; n < 2; n++) s.recorder.ask(i.id(), ANN, first.getId(), position -> AdaptiveTurn.opening(row, position, task("x", "java", Level.INTERMEDIATE, null), "", false));
        assertEquals(List.of(1, 2), s.turnsOf(i.id()).stream().map(AdaptiveTurn::getPosition).toList());
    }

    /** While the first request waits for its evaluation, the same request again is answered completely. */
    private Interview sayTwiceAtOnce(Interview i, String text) {
        doAnswer(first -> {
            doReturn(HALF).when(s.ai).evaluate(any(), any(), any(), any());
            say(i, text);
            return HALF;
        }).when(s.ai).evaluate(any(), any(), any(), any());
        return say(i, text);
    }

    @Test
    void anAnswerSentTwiceAtOnceShowsTheQuestionThatTheOtherRequestAsked() {
        Interview i = sayTwiceAtOnce(start(5), "My sentence.");
        assertEquals(2, i.turns().size());
        assertNull(last(i).answer());
        assertEquals(AdaptiveInterview.Status.ACTIVE, i.status());
    }

    @Test
    void theLastAnswerSentTwiceAtOnceEndsTheInterviewOnce() {
        s.answersAre(HALF);
        Interview i = sayTwiceAtOnce(say(start(2), "My sentence."), "My second sentence.");
        assertEquals(AdaptiveInterview.Status.COMPLETED, i.status());
        verify(s.recorder, times(1)).end(any(), any(), any(), any());
        verify(s.states, times(1)).updateFromObservation(any(), any(), any(), anyDouble());
    }

    @Test
    void theSameAnswerToAnotherQuestionIsPractice() {
        s.answersAre(COMPLETE);
        Interview i = start(2);
        i = say(i, "My sentence.");
        assertEquals("java", last(i).competencyId(), "a strong answer is followed by a harder question on it");
        say(i, "  my   SENTENCE. ");
        assertEquals(2, s.evidenceRows.values().stream().map(CompetencyEvidence::getThreadId).distinct().count());
        assertEquals(1, s.evidenceRows.values().stream().filter(CompetencyEvidence::isIndependent).map(CompetencyEvidence::getThreadId).distinct().count());
        verify(s.states, times(1)).updateFromObservation(any(), any(), any(), anyDouble());
    }

    @Test
    void aTaskThatComesAgainIsPractice() {
        s.answersAre(COMPLETE);
        doReturn(new Offer(task("same", "java", Level.INTERMEDIATE, null), null, false)).when(s.ai).nextTask(any(), any());
        s.interviews.complete(ANN, say(start(3), "My sentence.").id());
        long before = s.evidenceRows.values().stream().filter(CompetencyEvidence::isIndependent).count();
        s.interviews.complete(ANN, say(start(3), "My sentence, said differently.").id());
        assertEquals(before, s.evidenceRows.values().stream().filter(CompetencyEvidence::isIndependent).count());
    }

    @Test
    @SuppressWarnings("unchecked")
    void itRemembersWhatWasAskedAndWhatWasMissing() {
        s.answersAre(declined());
        Interview first = say(say(start(5), "I don't know"), "No idea");
        s.interviews.complete(ANN, first.id());
        clearInvocations(s.ai);
        start(5);
        verify(s.ai).nextTask(argThat((Map<String, Object> request) -> ((List<String>) request.get("excludeTasks")).contains("t1")
                && ((List<String>) request.get("excludePrompts")).contains("Question t1?")), any());
        List<Map<String, String>> open = AdaptiveInterviewService.unresolved(s.turnRepo.findTop400ByUserIdOrderByAskedAtDesc(ANN), UUID.randomUUID(), "java");
        assertTrue(open.contains(Map.of("taskKey", "t1", "criterionId", "a")), open::toString);
    }

    @Test
    void aFailedEvaluationStoresNothing() {
        when(s.ai.evaluate(any(), any(), any(), any())).thenThrow(new DependencyException(HttpStatus.GATEWAY_TIMEOUT, "slow"));
        Interview i = start(5);
        assertThrows(DependencyException.class, () -> say(i, "My sentence."));
        assertFalse(s.turnRows.get(last(i).id()).answered());
        assertTrue(s.evidenceRows.isEmpty());
    }

    @Test
    void anAnswerSurvivesWhenTheNextQuestionFails() {
        s.answersAre(COMPLETE);
        Interview i = start(5);
        doThrow(new DependencyException(HttpStatus.SERVICE_UNAVAILABLE, "down")).when(s.ai).nextTask(any(), any());
        Interview pending = say(i, "My sentence.");
        assertTrue(pending.pending());
        assertNotNull(pending.notice());
        assertTrue(s.turnRows.get(last(i).id()).answered());
        doReturn(new Offer(task("later", "dbms", Level.INTERMEDIATE, null), null, false)).when(s.ai).nextTask(any(), any());
        Interview resumed = s.interviews.proceed(ANN, i.id());
        assertFalse(resumed.pending());
        assertEquals("Question later?", last(resumed).prompt());
        assertEquals(resumed.turns().size(), s.interviews.proceed(ANN, i.id()).turns().size(), "asking again changes nothing");
    }

    @Test
    void aFailedTransactionIsReportedAndCanBeRepeated() {
        s.answersAre(HALF);
        Interview i = start(5);
        doThrow(new DataAccessResourceFailureException("no connection")).doCallRealMethod().when(s.recorder).answer(any(), any(), any(), any(), any(), any());
        DependencyException e = assertThrows(DependencyException.class, () -> say(i, "My sentence."));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.status());
        assertFalse(s.turnRows.get(last(i).id()).answered());
        assertEquals(2, say(i, "My sentence.").turns().size());
    }

    @Test
    void anInterviewWithoutQuestionsIsNotFilledWithOthers() {
        doReturn(new Offer(null, "No material", false)).when(s.ai).nextTask(any(), any());
        assertEquals("No material", assertThrows(ConflictException.class, () -> start(5)).getMessage());
        assertTrue(s.interviewRows.isEmpty());
        ConflictException e = assertThrows(ConflictException.class, () -> s.interviews.start(ANN, job, new StartInterview(InterviewMode.DSA, null, null, null, null)));
        assertTrue(e.getMessage().contains("Nothing that this job asks for"));
    }

    @Test
    void misconceptionsAreRememberedWithTheirSource() {
        s.answersAre(WRONG, WRONG);
        Interview i = say(start(2), "My sentence.");
        assertEquals(FollowUpAction.COUNTEREXAMPLE, last(i).followUp());
        assertTrue(last(i).prompt().contains("My sentence."));
        say(i, "My sentence.");
        verify(s.memory, times(1)).recordMisconception(eq(ANN), eq("c1"), isNull(), eq("My sentence."), any(), eq("Fact A"), eq("k1"));
    }

    @Test
    void nobodyElseSeesOrChangesIt() {
        Interview i = start(5);
        UUID turn = last(i).id();
        for (org.junit.jupiter.api.function.Executable e : List.<org.junit.jupiter.api.function.Executable>of(
                () -> s.interviews.get("bob", i.id()), () -> s.interviews.answer("bob", i.id(), new Answer(turn, "x", null, null)), () -> s.interviews.proceed("bob", i.id()),
                () -> s.interviews.complete("bob", i.id()), () -> s.interviews.report("bob", i.id()), () -> s.interviews.list("bob", job),
                () -> s.interviews.start("bob", job, new StartInterview(InterviewMode.FUNDAMENTALS, null, null, null, null)),
                () -> s.interviews.run("bob", i.id(), new PlacementViews.RunCode(turn, "x", "python")))) {
            assertThrows(AuthException.class, e);
        }
        assertThrows(ResourceNotFoundException.class, () -> s.interviews.get(ANN, UUID.randomUUID()));
    }

    @Test
    void theStateDecidesWhatIsPossible() {
        Interview i = start(5);
        assertThrows(ConflictException.class, () -> start(5), "one open interview for a job");
        assertThrows(ConflictException.class, () -> s.interviews.report(ANN, i.id()));
        Interview ended = s.interviews.complete(ANN, i.id());
        assertEquals(AdaptiveInterview.Status.ABANDONED, ended.status(), "nothing was answered");
        assertTrue(s.evidenceRows.isEmpty());
        assertEquals(ended.endedAt(), s.interviews.complete(ANN, i.id()).endedAt());
        assertThrows(ConflictException.class, () -> say(ended, "My sentence."));
    }

    @Test
    void requestsAreChecked() {
        Interview i = start(5);
        assertThrows(IllegalArgumentException.class, () -> say(i, " "));
        assertThrows(IllegalArgumentException.class, () -> say(i, "x".repeat(AdaptiveInterviewService.MAX_ANSWER_CHARS + 1)));
        assertThrows(ResourceNotFoundException.class, () -> s.interviews.answer(ANN, i.id(), new Answer(UUID.randomUUID(), "x", null, null)));
        assertThrows(ConflictException.class, () -> s.interviews.run(ANN, i.id(), new PlacementViews.RunCode(last(i).id(), "print(1)", "python")), "no program was asked for");
        s.interviews.complete(ANN, i.id());
        assertThrows(IllegalArgumentException.class, () -> s.interviews.start(ANN, job, new StartInterview(InterviewMode.FUNDAMENTALS, List.of("cooking"), null, null, null)));
        assertThrows(IllegalArgumentException.class, () -> s.interviews.start(ANN, job, new StartInterview(InterviewMode.FUNDAMENTALS, null, null, 1, null)));
        assertThrows(IllegalArgumentException.class, () -> s.interviews.start(ANN, job, new StartInterview(null, null, null, null, null)));
    }

    @Test
    void theQuestionDoesNotGiveAwayWhatIsExpected() {
        String shown = start(5).turns().toString();
        assertFalse(shown.contains("Fact A") || shown.contains("Probe A?"), shown);
    }

    @Test
    void whatWasCopiedFromTheMaterialIsRecognised() {
        String text = "TCP opens a connection with a three-way handshake. It retransmits lost segments after a timeout.";
        assertTrue(AdaptiveInterviewService.isCopied(text, List.of(text)));
        assertFalse(AdaptiveInterviewService.isCopied("Both sides exchange three messages first. Whatever gets lost is sent once more.", List.of(text)));
    }
}
