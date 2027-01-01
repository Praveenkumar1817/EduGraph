package com.project.knowledgegraph.interview.service;

import com.project.knowledgegraph.auth.AuthException;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.intelligence.domain.LearningWorkflow;
import com.project.knowledgegraph.intelligence.domain.StudentLearningMemory;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import com.project.knowledgegraph.intelligence.repository.StudentLearningMemoryRepository;
import com.project.knowledgegraph.intelligence.service.LearningMemoryService;
import com.project.knowledgegraph.intelligence.service.LearningWorkflowEngine;
import com.project.knowledgegraph.interview.domain.*;
import com.project.knowledgegraph.interview.domain.InterviewQuestion.*;
import com.project.knowledgegraph.interview.dto.GeneratedQuestions;
import com.project.knowledgegraph.interview.dto.InterviewEvaluation;
import com.project.knowledgegraph.interview.dto.InterviewEvaluation.*;
import com.project.knowledgegraph.interview.dto.InterviewViews;
import com.project.knowledgegraph.interview.dto.InterviewViews.*;
import com.project.knowledgegraph.interview.repository.*;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import com.project.knowledgegraph.testsupport.StubNeo4jClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static com.project.knowledgegraph.interview.dto.InterviewEvaluation.Classification.*;
import static com.project.knowledgegraph.interview.dto.InterviewEvaluation.RubricBand.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Interview sessions with in-memory tables, scripted AI answers, and the real BKT/FSRS update on a stubbed graph. */
@ExtendWith(OutputCaptureExtension.class)
class InterviewPrepServiceTest {

    private static final String FOREVER = "A deadlock is a situation in which processes wait for each other forever.";
    private static final String BREAK = "A deadlock is prevented by breaking one condition.";
    private static final String CONTENT = FOREVER + " " + BREAK;
    private static final String ANSWER = "My secret answer about processes.";

    private final InterviewSessionRepository sessions = mock(InterviewSessionRepository.class);
    private final InterviewQuestionRepository questions = mock(InterviewQuestionRepository.class);
    private final InterviewAttemptRepository attempts = mock(InterviewAttemptRepository.class);
    private final StudentLearningMemoryRepository memories = mock(StudentLearningMemoryRepository.class);
    private final LearningWorkflowEngine workflows = mock(LearningWorkflowEngine.class);
    private final AiServiceClient ai = mock(AiServiceClient.class);

    private final Map<UUID, InterviewSession> sessionRows = new LinkedHashMap<>();
    private final Map<UUID, InterviewQuestion> questionRows = new LinkedHashMap<>();
    private final Map<UUID, InterviewAttempt> attemptRows = new LinkedHashMap<>();
    private final Map<String, StudentLearningMemory> memoryRows = new LinkedHashMap<>();

    // The graph: deadlock builds on process, only these two have material; one state per student and concept
    private final Map<String, Map<String, Object>> stateRows = new HashMap<>();
    private final List<String> receipts = new ArrayList<>();
    private final Set<String> material = new HashSet<>(Set.of("deadlock", "process"));
    private final Neo4jClient graph = StubNeo4jClient.answering(this::graph);
    private final CognitiveStateService states = spy(new CognitiveStateService(graph));
    private final LearningMemoryService memoryService = new LearningMemoryService(memories);
    private final RoleProfileRegistry roles = new RoleProfileRegistry();
    private final InterviewReadinessService readiness = spy(new InterviewReadinessService(roles, states, memoryService, graph));
    private final InterviewPrepService service = new InterviewPrepService(roles, readiness,
            new InterviewRecorder(sessions, questions, attempts, memoryService, states, mock(PlatformTransactionManager.class)),
            sessions, questions, attempts, memoryService, states, workflows, ai, graph);

    private static final List<String> CONCEPTS = List.of("process", "deadlock", "paging");

    private List<Map<String, Object>> graph(String cypher, Map<String, Object> params) {
        String key = params.get("uid") + "/" + params.get("cid");
        if (cypher.contains("RETURN DISTINCT c.domain")) return List.of(Map.of("domain", "OS"));
        if (cypher.contains("AS passages")) {
            return CONCEPTS.stream().map(id -> Map.<String, Object>of("id", id, "name", id, "domain", "OS",
                    "passages", material.contains(id) ? 1 : 0, "coveredBy", List.of("r1"), "mentionedIn", List.of())).toList();
        }
        if (cypher.contains("AS src")) return List.of(Map.of("src", "process", "dst", "deadlock", "conf", 0.9));
        if (cypher.contains("c.id IN $ids")) {
            return CONCEPTS.stream().filter(((Collection<?>) params.get("ids"))::contains)
                    .map(id -> Map.<String, Object>of("id", id, "name", id, "domain", "OS")).toList();
        }
        if (cypher.contains("AS chunk_id")) {
            if (!material.contains(params.get("cid"))) return List.of();
            return List.of(Map.of("chunk_id", "ch1", "content", CONTENT, "resource_id", "r1", "resource_title", "OS Notes", "page_number", 4));
        }
        if (cypher.contains("AS applied")) return List.of(Map.of("applied", List.copyOf(receipts)));
        if (cypher.contains("AS conceptId")) {
            return stateRows.entrySet().stream().filter(e -> e.getKey().startsWith(params.get("uid") + "/")).map(Map.Entry::getValue).toList();
        }
        return List.of(stateRows.getOrDefault(key, Map.of("pMastery", 0.2, "stability", 1.0, "difficulty", 5.0, "lapses", 0, "conceptName", "x")));
    }

    @BeforeEach
    void tables() {
        // The stub ignores writes, so the state that an update returns is kept here.
        doAnswer(call -> {
            var state = (com.project.knowledgegraph.learning.dto.ConceptStateDto) call.callRealMethod();
            stateRows.put(call.getArgument(0) + "/" + call.getArgument(1), new HashMap<>(Map.of(
                    "conceptId", call.getArgument(1), "pMastery", state.pMastery(), "stability", state.stability(), "difficulty", 5.0,
                    "lapses", 0, "conceptName", "x", "channelSource", call.getArgument(2), "lastReviewedAt", Instant.now().toString())));
            return state;
        }).when(states).updateFromObservation(any(), any(), any(), any());
        doAnswer(call -> receipts.add(call.getArgument(2) + "/" + call.getArgument(3)))
                .when(states).markEvaluationApplied(any(), any(), any(), any());

        when(sessions.save(any())).thenAnswer(c -> put(sessionRows, c.<InterviewSession>getArgument(0).getId(), c.getArgument(0)));
        when(sessions.findById(any())).thenAnswer(c -> Optional.ofNullable(sessionRows.get(c.<UUID>getArgument(0))));
        when(sessions.findTop50ByUserIdOrderByCreatedAtDesc(any())).thenAnswer(c -> sessionRows.values().stream()
                .filter(s -> s.getUserId().equals(c.getArgument(0))).toList());
        doAnswer(c -> set(sessionRows, c.getArgument(0), "status", c.getArgument(1))).when(sessions).setStatus(any(), any(), any());
        doAnswer(c -> set(sessionRows, c.getArgument(0), "currentReadinessPct", c.getArgument(1))).when(sessions).setReadiness(any(), any(), any());
        doAnswer(c -> set(sessionRows, c.getArgument(0), "linkedGoalId", c.getArgument(1))).when(sessions).setGoal(any(), any(), any());

        when(questions.saveAll(any())).thenAnswer(c -> {
            List<InterviewQuestion> all = c.getArgument(0);
            all.forEach(q -> questionRows.put(q.getId(), q));
            return all;
        });
        when(questions.findById(any())).thenAnswer(c -> Optional.ofNullable(questionRows.get(c.<UUID>getArgument(0))));
        when(questions.findBySessionIdOrderBySequenceOrderAsc(any())).thenAnswer(c -> questionRows.values().stream()
                .filter(q -> q.getSessionId().equals(c.getArgument(0))).toList());
        when(questions.findBySessionIdIn(any())).thenAnswer(c -> questionRows.values().stream()
                .filter(q -> c.<Collection<?>>getArgument(0).contains(q.getSessionId())).toList());

        when(attempts.save(any())).thenAnswer(c -> put(attemptRows, c.<InterviewAttempt>getArgument(0).getId(), c.getArgument(0)));
        when(attempts.saveAndFlush(any())).thenAnswer(c -> put(attemptRows, c.<InterviewAttempt>getArgument(0).getId(), c.getArgument(0)));
        when(attempts.findById(any())).thenAnswer(c -> Optional.ofNullable(attemptRows.get(c.<UUID>getArgument(0))));
        when(attempts.findBySessionIdOrderBySubmittedAtAsc(any())).thenAnswer(c -> attemptRows.values().stream()
                .filter(a -> a.getSessionId().equals(c.getArgument(0))).toList());
        when(attempts.existsByQuestionIdAndBktCountedTrue(any())).thenAnswer(c -> attemptRows.values().stream()
                .anyMatch(a -> a.isBktCounted() && a.getQuestionId().equals(c.getArgument(0))));
        when(attempts.alreadyCounted(any(), any(), any())).thenAnswer(c -> attemptRows.values().stream().anyMatch(a -> a.isBktCounted()
                && a.getUserId().equals(c.getArgument(0)) && a.getStudentAnswer().equals(c.getArgument(2))
                && questionRows.get(a.getQuestionId()).getConceptId().equals(c.getArgument(1))));
        when(attempts.findAnswered(any())).thenAnswer(c -> attemptRows.values().stream()
                .map(a -> new Object[]{a.getSessionId(), a.getQuestionId()}).toList());
        doAnswer(c -> set(attemptRows, c.getArgument(0), "readinessDelta", c.getArgument(1))).when(attempts).setReadinessDelta(any(), any());

        when(memories.save(any())).thenAnswer(c -> put(memoryRows, c.<StudentLearningMemory>getArgument(0).getId(), c.getArgument(0)));
        when(memories.findById(any())).thenAnswer(c -> Optional.ofNullable(memoryRows.get(c.<String>getArgument(0))));
        when(memories.findByUserIdAndMemoryKey(any(), any())).thenAnswer(c -> memoryRows.values().stream()
                .filter(m -> m.getUserId().equals(c.getArgument(0)) && m.getMemoryKey().equals(c.getArgument(1))).findFirst());
        when(memories.findByUserIdAndResolutionStatus(any(), any())).thenAnswer(c -> memoryRows.values().stream()
                .filter(m -> m.getUserId().equals(c.getArgument(0)) && c.getArgument(1).equals(m.getResolutionStatus())).toList());
        when(memories.findTop10ByUserIdAndConceptIdAndResolutionStatusOrderByLastValidatedAtDesc(any(), any(), any()))
                .thenAnswer(c -> memoryRows.values().stream().filter(m -> m.getUserId().equals(c.getArgument(0))
                        && c.getArgument(1).equals(m.getConceptId()) && c.getArgument(2).equals(m.getResolutionStatus())).toList());

        when(ai.generateInterviewQuestions(any())).thenAnswer(c -> {
            Map<String, Object> request = c.getArgument(0);
            int before = ((List<?>) request.get("excludePrompts")).size();
            List<GeneratedQuestions.Question> made = new ArrayList<>();
            for (int i = 0; i < (int) request.get("count"); i++) {
                made.add(new GeneratedQuestions.Question(Difficulty.BASIC, Type.CONCEPTUAL, "Question " + (before + i),
                        List.of(FOREVER, BREAK), List.of(quote(FOREVER)), GenerationMode.DETERMINISTIC_FALLBACK));
            }
            return new GeneratedQuestions(made);
        });
    }

    private static <K, V> V put(Map<K, V> rows, K key, V row) {
        rows.put(key, row);
        return row;
    }

    private static Object set(Map<UUID, ?> rows, UUID id, String field, Object value) {
        ReflectionTestUtils.setField(rows.get(id), field, value);
        return null;
    }

    private static Evidence quote(String text) {
        return new Evidence("ch1", "r1", "OS Notes", 4, 0, text);
    }

    private static Sentence sentence(String text, Classification c) {
        return new Sentence(text, c, 0.95, "why", c == SUPPORTED ? List.of(quote(FOREVER)) : List.of(),
                c == CONTRADICTED ? List.of(quote(FOREVER)) : List.of(),
                c == CONTRADICTED ? "You wrote \"" + text + "\", which conflicts with OS Notes, p. 4." : null, null, null);
    }

    private static InterviewEvaluation verdict(int score, RubricBand band, Sentence... sentences) {
        int wrong = (int) Arrays.stream(sentences).filter(s -> s.classification() == CONTRADICTED).count();
        int right = (int) Arrays.stream(sentences).filter(s -> s.classification() == SUPPORTED).count();
        return new InterviewEvaluation(score, band, 0.5, 1, 0, 1, right, wrong, sentences.length - right - wrong, 1, 2, List.of(sentences),
                List.of(new KeyPoint(FOREVER, PointStatus.COVERED, "s", quote(FOREVER)), new KeyPoint(BREAK, PointStatus.MISSING, null, null)),
                "feedback", null, null);
    }

    private void grade(InterviewEvaluation evaluation) {
        when(ai.evaluateInterviewAnswer(any())).thenReturn(evaluation);
    }

    private Session start(String user) {
        return service.startSession(user, new StartSession("backend-developer", " Acme  Corp ", null, 2));
    }

    private List<InterviewViews.Question> ask(Session s) {
        return service.generateQuestions("ann", s.id(), new GenerateQuestions(null, null, null)).questions();
    }

    private AnswerResult answer(Session s, InterviewViews.Question q, String text) {
        return service.evaluateAnswer("ann", s.id(), q.id(), text);
    }

    // --- sessions and questions -------------------------------------------------------------------

    @Test
    void aSessionStartsWithTheReadinessOfTheRoleAndClosesUnansweredOnes() {
        Session s = start("ann");
        assertEquals(List.of("Backend Developer", "Acme Corp"), List.of(s.roleTitle(), s.targetCompany()));
        assertEquals(14.0, s.initialReadinessPct());
        assertEquals(s.initialReadinessPct(), s.currentReadinessPct());
        assertEquals(InterviewSession.Status.ACTIVE, s.status());
        verify(sessions).abandonUnanswered(eq("ann"), eq("backend-developer"), any());
        assertThrows(IllegalArgumentException.class, () -> service.startSession("ann", new StartSession("astronaut", null, null, null)));
        assertThrows(IllegalArgumentException.class, () -> service.startSession("ann", new StartSession("backend-developer", null, List.of("nope"), null)));
        assertThrows(IllegalArgumentException.class, () -> service.startSession("ann", new StartSession("backend-developer", null, null, 0)));
    }

    @Test
    void questionsStartWithTheFoundationThatHasMaterialAndHideTheExpectedPoints() {
        Session s = start("ann");
        List<InterviewViews.Question> first = ask(s);
        assertEquals(List.of("process", "process"), first.stream().map(InterviewViews.Question::conceptId).toList());
        assertEquals(List.of(1, 2), first.stream().map(InterviewViews.Question::sequenceOrder).toList());
        assertNull(first.get(0).expectedKeyPoints(), "the answer is not given away");
        assertEquals(2, first.get(0).expectedPointCount());
        assertEquals(List.of(new Evidence("ch1", "r1", "OS Notes", 4, null, null)), first.get(0).sources());

        ArgumentCaptor<Map<String, Object>> request = ArgumentCaptor.captor();
        verify(ai).generateInterviewQuestions(request.capture());
        assertEquals("Backend Developer", request.getValue().get("roleTitle"));
        assertEquals("Acme Corp", request.getValue().get("targetCompany"));
        assertEquals(CONTENT, ((Map<?, ?>) ((List<?>) request.getValue().get("chunks")).get(0)).get("content"));
    }

    @Test
    void unansweredQuestionsAreReturnedInsteadOfNewOnes() {
        Session s = start("ann");
        List<InterviewViews.Question> first = ask(s);
        QuestionSet again = service.generateQuestions("ann", s.id(), new GenerateQuestions("process", null, null));
        assertFalse(again.created());
        assertEquals(first, again.questions());
        verify(ai, times(1)).generateInterviewQuestions(any());

        assertEquals("deadlock", ask(s).get(0).conceptId(), "without a choice, the next concept is asked about");
        assertEquals(List.of(3, 4), questionRows.values().stream().skip(2).map(InterviewQuestion::getSequenceOrder).toList());
    }

    @Test
    void aChosenConceptIsAskedAboutAndOneWithoutMaterialIsRefused() {
        Session focused = service.startSession("ann", new StartSession("backend-developer", null, List.of("deadlock"), 1));
        assertEquals("deadlock", focused.focusArea());
        assertEquals("deadlock", ask(focused).get(0).conceptId());
        ConflictException e = assertThrows(ConflictException.class,
                () -> service.generateQuestions("ann", focused.id(), new GenerateQuestions("paging", null, null)));
        assertTrue(e.getMessage().contains("paging"));
        assertThrows(IllegalArgumentException.class,
                () -> service.generateQuestions("ann", focused.id(), new GenerateQuestions("nope", null, null)));

        material.clear();
        assertThrows(ConflictException.class, () -> ask(start("ann")));
    }

    @Test
    void questionsWithInventedQuotesAreRefused() {
        doReturn(new GeneratedQuestions(List.of(new GeneratedQuestions.Question(Difficulty.BASIC, Type.CONCEPTUAL, "Q?",
                List.of("p"), List.of(quote("This is not in the notes.")), GenerationMode.OLLAMA)))).when(ai).generateInterviewQuestions(any());
        Session s = start("ann");
        assertEquals(HttpStatus.BAD_GATEWAY, assertThrows(DependencyException.class, () -> ask(s)).status());
        assertTrue(questionRows.isEmpty());
    }

    // --- answers ----------------------------------------------------------------------------------

    @Test
    void theFirstAnswerUpdatesMasteryOnceThroughTheCognitiveStateAndMovesReadiness() {
        Session s = start("ann");
        InterviewViews.Question q = ask(s).get(0);
        grade(verdict(86, STRONG, sentence("own words", SUPPORTED)));
        AnswerResult result = answer(s, q, ANSWER);

        verify(states, times(1)).updateFromObservation("ann", "process", "INTERVIEW_DRILL", 0.86);
        assertTrue(result.attempt().bktCounted());
        assertEquals(0.2, result.attempt().masteryBefore());
        assertTrue(result.attempt().masteryAfter() > 0.2);
        assertEquals(stateRows.get("ann/process").get("pMastery"), result.attempt().masteryAfter());
        assertTrue(result.readinessDelta() > 0);
        assertEquals(result.readinessPct(), sessionRows.get(s.id()).getCurrentReadinessPct());
        assertEquals(result.readinessDelta(), InterviewReadinessService.oneDecimal(result.readinessPct() - s.initialReadinessPct()));
        assertEquals(List.of(FOREVER, BREAK), result.question().expectedKeyPoints(), "shown once it was answered");
        assertEquals(FOREVER, result.question().sources().get(0).quote());
        assertEquals(InterviewSession.Status.ACTIVE, result.sessionStatus());
    }

    @Test
    void aRetryIsPracticeAndARepeatedRequestIsReplayed() {
        Session s = start("ann");
        InterviewViews.Question q = ask(s).get(0);
        grade(verdict(40, NEEDS_IMPROVEMENT, sentence("own words", SUPPORTED)));
        AnswerResult first = answer(s, q, ANSWER);
        AnswerResult replay = answer(s, q, "  my SECRET answer\nabout processes. ");
        assertTrue(replay.replayed());
        assertEquals(first.attempt(), replay.attempt());
        verify(ai, times(1)).evaluateInterviewAnswer(any());

        grade(verdict(95, STRONG, sentence("own words", SUPPORTED)));
        AnswerResult retry = answer(s, q, "A better answer.");
        assertFalse(retry.attempt().bktCounted());
        assertEquals("Practice retry: mastery already updated on initial attempt.", retry.attempt().bktReason());
        assertEquals(95, retry.attempt().evaluation().rubricScore(), "the feedback is complete");
        assertNull(retry.attempt().masteryAfter());
        assertNull(retry.readinessDelta());
        verify(states, times(1)).updateFromObservation(any(), any(), any(), any());
        assertEquals(2, retry.question().attempts().size());
    }

    @Test
    void aReceiptInTheGraphKeepsALostAnswerFromCountingTwice() {
        Session s = start("ann");
        InterviewViews.Question q = ask(s).get(0);
        receipts.add(q.id() + "/some-attempt");
        grade(verdict(86, STRONG, sentence("own words", SUPPORTED)));
        assertFalse(answer(s, q, ANSWER).attempt().bktCounted());
        verify(states, never()).updateFromObservation(any(), any(), any(), any());
    }

    @Test
    void theSameTextForAnotherQuestionAboutTheConceptDoesNotCountAgain() {
        Session s = start("ann");
        List<InterviewViews.Question> both = ask(s);
        grade(verdict(86, STRONG, sentence("own words", SUPPORTED)));
        answer(s, both.get(0), ANSWER);
        AnswerResult second = answer(s, both.get(1), ANSWER);
        assertFalse(second.attempt().bktCounted());
        assertEquals(InterviewSession.Status.COMPLETED, second.sessionStatus(), "every question has an answer");
        verify(states, times(1)).updateFromObservation(any(), any(), any(), any());
    }

    @Test
    void anAnswerCopiedFromTheMaterialGetsFeedbackButDoesNotCount() {
        Session s = start("ann");
        InterviewViews.Question q = ask(s).get(0);
        memoryService.recordMisconception("ann", "process", null, "old claim", "summary", FOREVER, "ch1");
        grade(verdict(100, STRONG, sentence(FOREVER, SUPPORTED)));
        AnswerResult copied = answer(s, q, FOREVER);
        assertFalse(copied.attempt().bktCounted());
        assertTrue(copied.attempt().bktReason().contains("copied"));
        assertEquals("OPEN", memoryRows.values().iterator().next().getResolutionStatus());

        grade(verdict(73, DEVELOPING, sentence("own words", SUPPORTED)));
        assertTrue(answer(s, q, "own words").attempt().bktCounted(), "the first genuine answer counts");
    }

    @Test
    void anAnswerWithoutASentenceDoesNotCount() {
        Session s = start("ann");
        grade(verdict(0, NEEDS_IMPROVEMENT));
        assertFalse(answer(s, ask(s).get(0), "dunno").attempt().bktCounted());
        verify(states, never()).updateFromObservation(any(), any(), any(), any());
    }

    /** 0.6 and more is "knows it" for the mastery model, which an answer with a misconception does not show. */
    @ParameterizedTest
    @CsvSource({"64, MISCONCEPTION, 0.5", "30, MISCONCEPTION, 0.3", "71, DEVELOPING, 0.71", "100, STRONG, 1.0", "0, NEEDS_IMPROVEMENT, 0.0"})
    void theRubricBecomesOneObservation(int score, RubricBand band, double observation) {
        assertEquals(observation, InterviewRecorder.evidenceScore(verdict(score, band)));
    }

    @Test
    void aContradictionIsRememberedWithItsQuoteAndPageAndAStrongAnswerSettlesIt() {
        Session s = start("ann");
        List<InterviewViews.Question> both = ask(s);
        grade(verdict(20, MISCONCEPTION, sentence("Processes never wait.", CONTRADICTED)));
        AnswerResult wrong = answer(s, both.get(0), ANSWER);
        assertTrue(wrong.attempt().masteryAfter() < 0.3);
        StudentLearningMemory memory = memoryRows.values().iterator().next();
        assertEquals(List.of("MISCONCEPTION", "OPEN", "process", "Processes never wait.", FOREVER, "ch1"), List.of(memory.getMemoryType(),
                memory.getResolutionStatus(), memory.getConceptId(), memory.getClaim(), memory.getEvidenceQuote(), memory.getSourceChunkId()));
        assertTrue(memory.getSummary().contains("OS Notes, p. 4"));
        assertEquals(1, readiness.assess("ann", "backend-developer", null).gaps().get(0).openMisconceptions());

        grade(verdict(79, DEVELOPING, sentence("own words", SUPPORTED)));
        answer(s, both.get(1), "Nearly there.");
        assertEquals("OPEN", memory.getResolutionStatus());
        grade(verdict(80, STRONG, sentence("own words", SUPPORTED)));
        AnswerResult right = answer(s, both.get(1), "Right.");
        assertEquals("RESOLVED", memory.getResolutionStatus());
        assertEquals(List.of("Processes never wait."), right.attempt().evaluation().resolvedMisconceptions());
    }

    @Test
    void theOpenMisconceptionsAreSentToTheChecker() {
        Session s = start("ann");
        InterviewViews.Question q = ask(s).get(0);
        memoryService.recordMisconception("ann", "process", null, "old claim", "summary", FOREVER, "ch1");
        grade(verdict(50, NEEDS_IMPROVEMENT, sentence("own words", SUPPORTED)));
        answer(s, q, ANSWER);
        ArgumentCaptor<Map<String, Object>> request = ArgumentCaptor.captor();
        verify(ai).evaluateInterviewAnswer(request.capture());
        assertEquals("old claim", ((Map<?, ?>) ((List<?>) request.getValue().get("openMisconceptions")).get(0)).get("claim"));
        assertEquals(List.of(FOREVER, BREAK), request.getValue().get("expectedKeyPoints"));
    }

    @Test
    void invalidAnswersAreRejectedBeforeAnythingHappens() {
        Session s = start("ann");
        InterviewViews.Question q = ask(s).get(0);
        for (String text : Arrays.asList(null, "", " \n ", "a".repeat(4001), "a\0b")) {
            assertThrows(IllegalArgumentException.class, () -> answer(s, q, text));
        }
        assertThrows(ResourceNotFoundException.class, () -> service.evaluateAnswer("ann", start("ann").id(), q.id(), ANSWER));
        verify(ai, never()).evaluateInterviewAnswer(any());
    }

    @Test
    void anUnusableVerdictRecordsNothing() {
        Session s = start("ann");
        InterviewViews.Question q = ask(s).get(0);
        Sentence invented = new Sentence("x", CONTRADICTED, 0.9, "", List.of(), List.of(quote("Not in the notes.")), "m", null, null);
        for (InterviewEvaluation bad : Arrays.asList(null, verdict(101, STRONG, sentence("x", SUPPORTED)), verdict(10, MISCONCEPTION, invented),
                verdict(10, MISCONCEPTION, new Sentence("x", CONTRADICTED, 0.9, "", List.of(), List.of(), "m", null, null)))) {
            grade(bad);
            assertEquals(HttpStatus.BAD_GATEWAY, assertThrows(DependencyException.class, () -> answer(s, q, ANSWER)).status());
        }
        assertTrue(attemptRows.isEmpty() && memoryRows.isEmpty());
        verify(states, never()).updateFromObservation(any(), any(), any(), any());
    }

    @Test
    void storageFailuresAreReportedWithoutTheAnswer(CapturedOutput output) {
        Session s = start("ann");
        InterviewViews.Question q = ask(s).get(0);
        grade(verdict(86, STRONG, sentence("own words", SUPPORTED)));
        doThrow(new TransientDataAccessResourceException(ANSWER)).doThrow(new DataIntegrityViolationException(ANSWER))
                .when(attempts).saveAndFlush(any());
        DependencyException e = assertThrows(DependencyException.class, () -> answer(s, q, ANSWER));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.status());
        assertFalse(e.getMessage().contains(ANSWER));
        assertThrows(ConflictException.class, () -> answer(s, q, ANSWER));
        verify(states, never()).updateFromObservation(any(), any(), any(), any());
        assertFalse(output.getAll().contains("secret"));
    }

    @Test
    void anAnswerIsKeptWhenOnlyTheReadinessCannotBeUpdated() {
        Session s = start("ann");
        InterviewViews.Question q = ask(s).get(0);
        grade(verdict(86, STRONG, sentence("own words", SUPPORTED)));
        doThrow(new TransientDataAccessResourceException("x")).when(readiness).assess(any(), any(), any());
        AnswerResult result = answer(s, q, ANSWER);
        assertTrue(result.attempt().bktCounted());
        assertNull(result.readinessDelta());
    }

    // --- isolation and goals ----------------------------------------------------------------------

    @Test
    void anotherStudentsSessionIsForbidden() {
        Session s = start("ann");
        InterviewViews.Question q = ask(s).get(0);
        for (org.junit.jupiter.api.function.Executable call : List.<org.junit.jupiter.api.function.Executable>of(
                () -> service.getSession("bob", s.id()),
                () -> service.generateQuestions("bob", s.id(), new GenerateQuestions(null, null, null)),
                () -> service.evaluateAnswer("bob", s.id(), q.id(), ANSWER),
                () -> service.convertToGoal("bob", s.id(), new ConvertToGoal(null, null, null)))) {
            assertEquals(HttpStatus.FORBIDDEN, assertThrows(AuthException.class, call).status());
        }
        assertEquals(List.of(), service.listSessions("bob"));
        assertThrows(ResourceNotFoundException.class, () -> service.getSession("ann", UUID.randomUUID()));
        verify(ai, never()).evaluateInterviewAnswer(any());
        verifyNoInteractions(workflows);
    }

    @Test
    void sessionsAreListedWithTheirProgress() {
        Session s = start("ann");
        List<InterviewViews.Question> both = ask(s);
        grade(verdict(86, STRONG, sentence("own words", SUPPORTED)));
        answer(s, both.get(0), ANSWER);
        Session listed = service.listSessions("ann").get(0);
        assertEquals(List.of(1, 2), List.of(listed.answeredCount(), listed.totalQuestions()));
        assertNull(listed.questions());
        assertTrue(listed.currentReadinessPct() > listed.initialReadinessPct());
        Session opened = service.getSession("ann", s.id());
        assertEquals(1, opened.questions().get(0).attempts().size());
        assertNull(opened.questions().get(1).expectedKeyPoints());
    }

    @Test
    void failedConceptsAndTopGapsBecomeAGoalWithAPlanOnce() {
        LearningWorkflow workflow = new LearningWorkflow();
        workflow.setGoalId("goal-1");
        workflow.setPlanId("plan-1");
        when(workflows.startGoalWorkflow(any(), any(), any(), any(), any(), anyInt(), any(), any()))
                .thenReturn(Map.of("workflow", workflow, "planItems", List.of("a", "b")));
        Session s = service.startSession("ann", new StartSession("backend-developer", "Acme", List.of("deadlock"), 1));
        grade(verdict(20, MISCONCEPTION, sentence("Processes never wait.", CONTRADICTED)));
        answer(s, ask(s).get(0), ANSWER);

        GoalLink goal = service.convertToGoal("ann", s.id(), new ConvertToGoal(10, 45, null));
        verify(workflows).startGoalWorkflow("ann", "Interview prep: Backend Developer at Acme", "Gaps from a mock interview, prerequisites first.",
                null, LocalDate.now().plusDays(10), 45, List.of("deadlock", "process", "paging"), "interview-" + s.id());
        assertEquals(List.of("goal-1", "plan-1"), List.of(goal.goalId(), goal.planId()));
        assertEquals(2, goal.planItemCount());
        assertFalse(goal.existing());
        assertEquals("goal-1", sessionRows.get(s.id()).getLinkedGoalId());
        assertTrue(service.convertToGoal("ann", s.id(), new ConvertToGoal(10, 45, List.of("process"))).existing());
        verify(sessions, times(1)).setGoal(any(), any(), any());

        assertThrows(IllegalArgumentException.class, () -> service.convertToGoal("ann", s.id(), new ConvertToGoal(0, 45, null)));
        assertThrows(IllegalArgumentException.class, () -> service.convertToGoal("ann", s.id(), new ConvertToGoal(10, 5, null)));
        assertThrows(IllegalArgumentException.class, () -> service.convertToGoal("ann", s.id(), new ConvertToGoal(10, 45, List.of("nope"))));
    }

    @Test
    void spreadConceptsDistributesQuestionsAcrossRoleConcepts() {
        Session s = start("ann");
        QuestionSet created = service.generateQuestions("ann", s.id(), new GenerateQuestions(null, null, 2, true));

        assertTrue(created.created());
        assertEquals(2, created.questions().size());
        assertEquals(Set.of("process", "deadlock"),
                created.questions().stream().map(InterviewViews.Question::conceptId).collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    void notVerifiableAnswerWithoutContradictionDoesNotPenalizeBkt() {
        Session s = start("ann");
        InterviewViews.Question q = ask(s).get(0);
        String msg = "This topic is not in the uploaded slides.";
        grade(new InterviewEvaluation(
                20, NEEDS_IMPROVEMENT, 0.0, 0, 1, 0, 0, 0, 1, 0, 2,
                List.of(sentence(msg, NOT_VERIFIABLE)),
                List.of(new KeyPoint(FOREVER, PointStatus.MISSING, null, null),
                        new KeyPoint(BREAK, PointStatus.MISSING, null, null)),
                "Not covered in your uploaded notes.", null, null));

        AnswerResult res = answer(s, q, msg);

        assertFalse(res.attempt().bktCounted());
        assertEquals(InterviewRecorder.NOT_COVERED_IN_MATERIAL, res.attempt().bktReason());
        verify(states, never()).updateFromObservation(any(), any(), any(), any());
    }
}
