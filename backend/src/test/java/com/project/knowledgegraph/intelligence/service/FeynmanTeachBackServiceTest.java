package com.project.knowledgegraph.intelligence.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.intelligence.domain.FeynmanAttempt;
import com.project.knowledgegraph.intelligence.domain.LearningIntervention;
import com.project.knowledgegraph.intelligence.domain.StudentLearningMemory;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Classification;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Sentence;
import com.project.knowledgegraph.intelligence.dto.FeynmanResult;
import com.project.knowledgegraph.intelligence.repository.FeynmanAttemptRepository;
import com.project.knowledgegraph.intelligence.repository.LearningInterventionRepository;
import com.project.knowledgegraph.intelligence.repository.StudentLearningMemoryRepository;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import com.project.knowledgegraph.testsupport.StubNeo4jClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Classification.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The teach-back rules with in-memory tables, scripted AI verdicts, and the real BKT/FSRS update on a stubbed graph. */
@ExtendWith(OutputCaptureExtension.class)
class FeynmanTeachBackServiceTest {

    private static final String ORIENTED = "TCP is a connection-oriented protocol.";
    private static final String RESENDS = "TCP retransmits segments that were not acknowledged.";
    private static final String CONTENT = ORIENTED + " " + RESENDS;
    private static final String TEXT = "My secret explanation. It has three sentences. This is the last.";

    private final LearningInterventionRepository sessions = mock(LearningInterventionRepository.class);
    private final FeynmanAttemptRepository attempts = mock(FeynmanAttemptRepository.class);
    private final StudentLearningMemoryRepository memories = mock(StudentLearningMemoryRepository.class);
    private final LearningWorkflowEngine workflows = mock(LearningWorkflowEngine.class);
    private final AiServiceClient ai = mock(AiServiceClient.class);

    private final Map<String, LearningIntervention> sessionRows = new HashMap<>();
    private final Map<String, FeynmanAttempt> attemptRows = new LinkedHashMap<>();
    private final Map<String, StudentLearningMemory> memoryRows = new LinkedHashMap<>();
    private final List<String> transactions = new ArrayList<>();
    private List<Map<String, Object>> chunkRows = List.of(chunk("ch1", CONTENT));

    private final Neo4jClient graph = StubNeo4jClient.answering((cypher, params) -> {
        if (cypher.contains("AS chunk_id")) return "tcp".equals(params.get("cid")) ? chunkRows : List.of();
        return List.of(Map.of("pMastery", 0.2, "stability", 2.0, "difficulty", 5.0, "lapses", 0, "conceptName", "TCP"));
    });
    private final CognitiveStateService states = spy(new CognitiveStateService(graph));
    private AnnotationConfigApplicationContext context;
    private FeynmanTeachBackService service;

    @BeforeEach
    void setUp() {
        when(sessions.findByIdAndUserId(any(), any())).thenAnswer(c -> Optional.ofNullable(sessionRows.get(c.<String>getArgument(0)))
                .filter(s -> s.getUserId().equals(c.getArgument(1))));
        when(sessions.holdIfOpen(any())).thenAnswer(c -> "EXECUTED".equals(sessionRows.get(c.<String>getArgument(0)).getStatus()) ? 1 : 0);

        when(attempts.findById(any())).thenAnswer(c -> Optional.ofNullable(attemptRows.get(c.<String>getArgument(0))));
        when(attempts.save(any())).thenAnswer(c -> store(c.getArgument(0)));
        when(attempts.saveAndFlush(any())).thenAnswer(c -> store(c.getArgument(0)));
        when(attempts.existsBySessionIdAndCountedTrue(any())).thenAnswer(c -> attemptRows.values().stream()
                .anyMatch(a -> a.isCounted() && a.getSessionId().equals(c.getArgument(0))));
        when(attempts.existsByUserIdAndConceptIdAndExplanationHashAndCountedTrue(any(), any(), any())).thenAnswer(c -> attemptRows.values()
                .stream().anyMatch(a -> a.isCounted() && a.getUserId().equals(c.getArgument(0))
                        && a.getConceptId().equals(c.getArgument(1)) && a.getExplanationHash().equals(c.getArgument(2))));

        when(memories.save(any())).thenAnswer(c -> {
            StudentLearningMemory m = c.getArgument(0);
            memoryRows.put(m.getId(), m);
            return m;
        });
        when(memories.findById(any())).thenAnswer(c -> Optional.ofNullable(memoryRows.get(c.<String>getArgument(0))));
        when(memories.findByUserIdAndMemoryKey(any(), any())).thenAnswer(c -> memoryRows.values().stream()
                .filter(m -> m.getUserId().equals(c.getArgument(0)) && m.getMemoryKey().equals(c.getArgument(1))).findFirst());
        when(memories.findTop10ByUserIdAndConceptIdAndResolutionStatusOrderByLastValidatedAtDesc(any(), any(), any()))
                .thenAnswer(c -> memoryRows.values().stream().filter(m -> m.getUserId().equals(c.getArgument(0))
                        && c.getArgument(1).equals(m.getConceptId()) && c.getArgument(2).equals(m.getResolutionStatus())).toList());

        LearningMemoryService memoryService = new LearningMemoryService(memories);
        ObjectMapper mapper = Jackson2ObjectMapperBuilder.json().build();
        context = new AnnotationConfigApplicationContext();
        context.register(Transactions.class);
        context.registerBean("transactionManager", PlatformTransactionManager.class,
                () -> new LoggingTransactionManager("pg", transactions), d -> d.setPrimary(true));
        context.registerBean("neo4jTransactionManager", PlatformTransactionManager.class,
                () -> new LoggingTransactionManager("neo4j", transactions));
        context.registerBean(FeynmanRecorder.class, () -> new FeynmanRecorder(sessions, attempts, memoryService, states, mapper,
                context.getBean("neo4jTransactionManager", PlatformTransactionManager.class)));
        context.refresh();
        service = new FeynmanTeachBackService(sessions, workflows, memoryService, context.getBean(FeynmanRecorder.class), ai, graph,
                Duration.ofHours(24));
        session("s1");
    }

    @AfterEach
    void close() {
        context.close();
    }

    @EnableTransactionManagement
    static class Transactions {}

    private static class LoggingTransactionManager extends AbstractPlatformTransactionManager {
        private final String name;
        private final transient List<String> log;

        LoggingTransactionManager(String name, List<String> log) {
            this.name = name;
            this.log = log;
        }

        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object tx, TransactionDefinition definition) { log.add(name + " begin"); }
        @Override protected void doCommit(DefaultTransactionStatus status) { log.add(name + " commit"); }
        @Override protected void doRollback(DefaultTransactionStatus status) { log.add(name + " rollback"); }
    }

    // --- evaluation and persistence ---------------------------------------------------------------

    @Test
    void anExplanationIsCheckedAgainstTheChunksOfTheSessionsConceptAndUpdatesMasteryOnce() {
        chunkRows = List.of(chunk("ch1", CONTENT), chunk("ch2", "UDP is connectionless."));
        judge(evaluation(100, right("TCP sets up a connection."), right("It resends lost data."), unknown("TCP is old.")));

        FeynmanResult result = service.evaluate("s1", "ann", "tcp", TEXT);

        verify(ai).evaluateFeynman("TCP", TEXT, chunkRows, List.of());
        // correct, and all key points covered: score 1.0 is a BKT success and FSRS grade 4
        verify(states).updateFromObservation("ann", "tcp", "FEYNMAN_TEACH_BACK", 1.0);
        assertEquals(CognitiveStateService.applyBktUpdate(0.2, true), result.updatedState().pMastery(), 0.001);
        assertEquals(CognitiveStateService.applyFsrsUpdate(2.0, 5.0, 0, 1.0, 4).stability(), result.updatedState().stability(), 0.01);
        assertTrue(result.learningEvidence().counted());
        assertFalse(result.replayed());
        assertEquals(List.of("pg begin", "neo4j begin", "neo4j commit", "pg commit"), transactions);

        FeynmanAttempt stored = attemptRows.get(result.evaluationId());
        assertEquals(List.of("ann", "s1", "tcp", TEXT, 100, true, 1.0), List.of(stored.getUserId(), stored.getSessionId(),
                stored.getConceptId(), stored.getExplanation(), stored.getCoverageScore(), stored.isCounted(), stored.getEvidenceScore()));
        assertTrue(memoryRows.isEmpty());
    }

    @ParameterizedTest
    @CsvSource({ // correct, wrong, coverage -> score, BKT success, FSRS grade
            "3, 0, 100, 1.0, true, 4",
            "3, 0,  50, 0.825, true, 3",
            "1, 0,   0, 0.65, true, 3", // one correct sentence is enough for "Good": unsupported ones do not count against it
            "2, 1, 100, 0.667, true, 3",
            "2, 1,  50, 0.55, false, 2",
            "1, 2,  30, 0.252, false, 1",
            "0, 1,   0, 0.0, false, 1"})
    void scoreIsTheShareOfCorrectSentencesWeightedByCoverage(int correct, int wrong, int coverage, double score, boolean success, int grade) {
        List<Sentence> sentences = new ArrayList<>(List.of(unknown("Nobody knows.")));
        for (int i = 0; i < correct; i++) sentences.add(right("Right " + i));
        for (int i = 0; i < wrong; i++) sentences.add(wrong("Wrong " + i, null));
        judge(evaluation(coverage, sentences.toArray(Sentence[]::new)));

        FeynmanResult result = service.evaluate("s1", "ann", null, TEXT);

        assertEquals(score, result.learningEvidence().score(), 0.001);
        assertEquals(grade, result.updatedState().grade());
        assertEquals(CognitiveStateService.applyBktUpdate(0.2, success), result.updatedState().pMastery(), 0.001);
    }

    @Test
    void repeatingTheSameTextReturnsTheStoredResult() {
        judge(evaluation(50, right("TCP sets up a connection."), wrong("TCP is connectionless.", null)));
        FeynmanResult first = service.evaluate("s1", "ann", null, TEXT);
        sessionRows.get("s1").setStatus("EVALUATED"); // also when the session is over

        FeynmanResult again = service.evaluate("s1", "ann", null, "  " + TEXT.toUpperCase(Locale.ROOT).replace(" ", "\n"));

        assertTrue(again.replayed());
        assertEquals(first.asReplay(), again);
        verify(ai, times(1)).evaluateFeynman(any(), any(), any(), any());
        verify(states, times(1)).updateFromObservation(any(), any(), any(), any());
        assertEquals(1, memoryRows.values().iterator().next().getEvidenceCount());
    }

    @Test
    void laterExplanationsOfASessionArePractice() {
        judge(evaluation(50, right("TCP sets up a connection.")));
        service.evaluate("s1", "ann", null, TEXT);
        judge(evaluation(80, wrong("TCP is connectionless.", null)));

        FeynmanResult second = service.evaluate("s1", "ann", null, "Something else entirely.");

        assertFalse(second.learningEvidence().counted());
        assertNull(second.updatedState());
        assertEquals(1, second.recordedMisconceptions().size()); // feedback and misconceptions still matter
        verify(states, times(1)).updateFromObservation(any(), any(), any(), any());
    }

    @Test
    void theSameTextCountsOnceAcrossSessions() {
        session("s2");
        judge(evaluation(50, right("TCP sets up a connection.")));
        service.evaluate("s1", "ann", null, TEXT);

        FeynmanResult second = service.evaluate("s2", "ann", null, TEXT);

        assertFalse(second.replayed());
        assertFalse(second.learningEvidence().counted());
        verify(states, times(1)).updateFromObservation(any(), any(), any(), any());
    }

    @Test
    void textThatProvesNothingLeavesMasteryAloneAndTheNextAttemptCounts() {
        judge(evaluation(0, unknown("TCP is old."), unknown("I like it.")));
        assertFalse(service.evaluate("s1", "ann", null, TEXT).learningEvidence().counted());

        judge(evaluation(50, right("tcp retransmits segments, that were not acknowledged [1]"), unknown("TCP is old.")));
        FeynmanResult copied = service.evaluate("s1", "ann", null, "Copied from the material.");
        assertFalse(copied.learningEvidence().counted());
        assertTrue(copied.learningEvidence().reason().contains("own words"));

        sessionRows.get("s1").setContentSummary("In short, TCP makes sure that nothing you send is lost [2].");
        judge(evaluation(50, right("TCP makes sure that nothing you send is lost.")));
        assertFalse(service.evaluate("s1", "ann", null, "Copied from the grounded answer.").learningEvidence().counted());
        verify(states, never()).updateFromObservation(any(), any(), any(), any());

        judge(evaluation(50, right("Lost data is sent again by TCP.")));
        assertTrue(service.evaluate("s1", "ann", null, "Own words.").learningEvidence().counted());
    }

    // --- misconceptions ---------------------------------------------------------------------------

    @Test
    void aContradictionIsRememberedWithItsEvidenceAndOnlyOnce() {
        judge(evaluation(0, wrong("TCP is connectionless.", null)));
        FeynmanResult.Misconception recorded = service.evaluate("s1", "ann", null, TEXT).recordedMisconceptions().get(0);

        StudentLearningMemory memory = memoryRows.get(recorded.id());
        assertEquals(List.of("ann", "MISCONCEPTION", "tcp", "TCP is connectionless.", ORIENTED, "ch1", "OPEN"),
                List.of(memory.getUserId(), memory.getMemoryType(), memory.getConceptId(), memory.getClaim(), memory.getEvidenceQuote(),
                        memory.getSourceChunkId(), memory.getResolutionStatus()));
        assertNotNull(memory.getLastValidatedAt());

        // The same claim again, and then twice in other words within one explanation, as recognised by the AI service
        judge(evaluation(0, wrong("tcp is connectionless", null)));
        service.evaluate("s1", "ann", null, "second");
        judge(evaluation(0, wrong("No connection in TCP.", recorded.id()), wrong("TCP has no connection.", recorded.id())));
        service.evaluate("s1", "ann", null, "third");
        assertEquals(1, memoryRows.size());
        assertEquals(3, memory.getEvidenceCount());

        ArgumentCaptor<List<Map<String, Object>>> known = ArgumentCaptor.captor();
        verify(ai, times(3)).evaluateFeynman(any(), any(), any(), known.capture());
        assertEquals(List.of(Map.of("id", recorded.id(), "claim", "TCP is connectionless.", "source_quote", ORIENTED)),
                known.getAllValues().get(1));

        judge(evaluation(0, wrong("TCP never resends.", null)));
        service.evaluate("s1", "ann", null, "fourth");
        assertEquals(2, memoryRows.size());
    }

    @Test
    void aMisconceptionIsResolvedByEvidenceAndNotByPractice() {
        judge(evaluation(0, wrong("TCP is connectionless.", null)));
        String id = service.evaluate("s1", "ann", null, TEXT).recordedMisconceptions().get(0).id();
        FeynmanEvaluation corrected = evaluation(50, List.of(id), right("TCP needs a connection."));

        judge(corrected);
        assertTrue(service.evaluate("s1", "ann", null, "right after reading the feedback").resolvedMisconceptions().isEmpty());
        assertEquals("OPEN", memoryRows.get(id).getResolutionStatus());

        session("s2");
        assertEquals(id, service.evaluate("s2", "ann", null, "a later session").resolvedMisconceptions().get(0).id());
        assertEquals("RESOLVED", memoryRows.get(id).getResolutionStatus());
        assertNotNull(memoryRows.get(id).getResolvedAt());

        judge(evaluation(0, wrong("TCP is connectionless.", null)));
        service.evaluate("s2", "ann", null, "relapse");
        assertEquals(1, memoryRows.size());
        assertEquals("OPEN", memoryRows.get(id).getResolutionStatus());
        assertNull(memoryRows.get(id).getResolvedAt());
    }

    // --- access and session state -----------------------------------------------------------------

    @Test
    void onlyTheOwnerCanUseAnActiveSession() {
        assertThrows(ResourceNotFoundException.class, () -> service.evaluate("s1", "bob", null, TEXT));
        assertThrows(ResourceNotFoundException.class, () -> service.evaluate("nope", "ann", null, TEXT));
        assertThrows(IllegalArgumentException.class, () -> service.evaluate("s1", "ann", "udp", TEXT));
        for (String text : Arrays.asList(null, " \n", "x".repeat(2001), "a\0b")) {
            assertThrows(IllegalArgumentException.class, () -> service.evaluate("s1", "ann", null, text));
        }

        session("done").setStatus("EVALUATED");
        assertThrows(ConflictException.class, () -> service.evaluate("done", "ann", null, TEXT));
        session("old").setExecutedAt(Instant.now().minus(Duration.ofHours(25)));
        assertTrue(assertThrows(ConflictException.class, () -> service.evaluate("old", "ann", null, TEXT)).getMessage().contains("expired"));
        session("paused").setWorkflowId("w1");
        doThrow(new ConflictException("paused")).when(workflows).requireExecutableWorkflow("w1", "ann");
        assertThrows(ConflictException.class, () -> service.evaluate("paused", "ann", null, TEXT));
        session("bare").setConceptId("concept-without-chunks");
        assertThrows(ConflictException.class, () -> service.evaluate("bare", "ann", null, TEXT));

        verifyNoInteractions(ai);
        assertNothingChanged();
    }

    @Test
    void aSessionThatIsCompletedDuringTheEvaluationIsNotTouched() {
        when(ai.evaluateFeynman(any(), any(), any(), any())).thenAnswer(c -> {
            sessionRows.get("s1").setStatus("EVALUATED"); // the assessment was submitted in another tab
            return evaluation(50, right("TCP sets up a connection."));
        });
        assertThrows(ConflictException.class, () -> service.evaluate("s1", "ann", null, TEXT));
        assertEquals(List.of("pg begin", "pg rollback"), transactions);
        assertNothingChanged();
    }

    // --- failures ---------------------------------------------------------------------------------

    @Test
    void nothingIsRecordedWhenTheAiServiceFails() {
        when(ai.evaluateFeynman(any(), any(), any(), any()))
                .thenThrow(new DependencyException(HttpStatus.GATEWAY_TIMEOUT, "too slow"))
                .thenThrow(new IllegalArgumentException("Explain the concept in 3 to 5 sentences"));
        assertThrows(DependencyException.class, () -> service.evaluate("s1", "ann", null, TEXT));
        assertThrows(IllegalArgumentException.class, () -> service.evaluate("s1", "ann", null, TEXT));
        assertEquals(List.of(), transactions);
        assertNothingChanged();
    }

    @Test
    void anAnswerThatDoesNotMatchTheMaterialIsRejected(CapturedOutput output) {
        Sentence good = right("TCP sets up a connection.");
        Evidence invented = evidence("ch1", "TCP was invented by aliens."), foreign = evidence("ch9", ORIENTED);
        List<FeynmanEvaluation> unusable = new ArrayList<>(Arrays.asList(
                null,
                evaluation(101, good),
                evaluation(-1, good),
                evaluation(50),
                evaluation(50, List.of("not-an-open-misconception"), good),
                evaluation(50, wrong("TCP is connectionless.", "not-an-open-misconception")),
                evaluation(50, sentence("x", null, 0.9, null, null, null)),
                evaluation(50, sentence("x", ENTAILED, 0.9, null, null, null)),
                evaluation(50, sentence("x", ENTAILED, 0.9, List.of(invented), null, null)),
                evaluation(50, sentence("x", ENTAILED, 0.9, List.of(foreign), null, null)),
                evaluation(50, sentence("x", ENTAILED, 1.2, List.of(evidence("ch1", ORIENTED)), null, null)),
                evaluation(50, sentence("x", CONTRADICTED, 0.9, null, null, "wrong")),
                evaluation(50, sentence("x", CONTRADICTED, 0.9, null, List.of(evidence("ch1", ORIENTED)), null)),
                new FeynmanEvaluation("TCP", 50, List.of(good), null, List.of(invented), List.of(), "", List.of()),
                new FeynmanEvaluation("TCP", 50, List.of(good), null, List.of(), null, "", List.of())));
        for (FeynmanEvaluation evaluation : unusable) {
            judge(evaluation);
            DependencyException e = assertThrows(DependencyException.class, () -> service.evaluate("s1", "ann", null, TEXT), "" + evaluation);
            assertEquals(HttpStatus.BAD_GATEWAY, e.status());
        }
        assertNothingChanged();
        assertFalse(output.getAll().contains("secret explanation"));
    }

    @Test
    void aFailedMasteryUpdateRollsEverythingBack(CapturedOutput output) {
        judge(evaluation(0, right("TCP sets up a connection."), wrong("TCP is connectionless.", null)));
        doThrow(new TransientDataAccessResourceException("graph is down: " + TEXT)).when(states)
                .updateFromObservation(any(), any(), any(), any());

        DependencyException e = assertThrows(DependencyException.class, () -> service.evaluate("s1", "ann", null, TEXT));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.status());
        assertEquals(List.of("pg begin", "neo4j begin", "neo4j rollback", "pg rollback"), transactions);
        assertFalse(output.getAll().contains("secret explanation"));
    }

    @Test
    void masteryIsNotUpdatedWhenPostgresRejectsTheRows() {
        judge(evaluation(50, right("TCP sets up a connection.")));
        doThrow(new DataIntegrityViolationException("duplicate key")).when(attempts).saveAndFlush(any());
        assertThrows(ConflictException.class, () -> service.evaluate("s1", "ann", null, TEXT));
        assertEquals(List.of("pg begin", "pg rollback"), transactions);
        verify(states, never()).updateFromObservation(any(), any(), any(), any());
    }

    @Test
    void aRetryAfterALostCommitDoesNotUpdateMasteryAgain() {
        judge(evaluation(50, right("TCP sets up a connection.")));
        FeynmanResult first = service.evaluate("s1", "ann", null, TEXT);
        verify(states).markEvaluationApplied("ann", "tcp", "s1", first.evaluationId());

        // PostgreSQL lost the rows after Neo4j had committed: only the receipt next to the mastery is left
        attemptRows.clear();
        doReturn(Optional.of(first.evaluationId())).when(states).findAppliedEvaluation("ann", "tcp", "s1");
        FeynmanResult other = service.evaluate("s1", "ann", null, "Another text. With three sentences. To be judged.");
        assertFalse(other.learningEvidence().counted());
        assertNull(other.learningEvidence().score());
        assertFalse(attemptRows.get(other.evaluationId()).isCounted());

        FeynmanResult retry = service.evaluate("s1", "ann", null, TEXT);
        assertTrue(retry.learningEvidence().counted());
        assertEquals(first.learningEvidence().score(), retry.learningEvidence().score());
        verify(states, times(1)).updateFromObservation(any(), any(), any(), any());
    }

    @Test
    void theReceiptIsReadAndWrittenInsideTheMasteryTransaction() {
        judge(evaluation(50, right("TCP sets up a connection.")));
        List<String> seen = new ArrayList<>();
        doAnswer(c -> { seen.addAll(transactions); return c.callRealMethod(); }).when(states).findAppliedEvaluation(any(), any(), any());
        service.evaluate("s1", "ann", null, TEXT);
        // Read any earlier, it would tie the Neo4j work to the PostgreSQL transaction
        assertEquals(List.of("pg begin", "neo4j begin"), seen);
        verify(attempts).lockStudent("ann");
    }

    @Test
    void whatCannotBeCheckedNeverChangesTheScore() {
        int n = 0;
        for (int correct = 0; correct <= 5; correct++) {
            for (int wrong = 0; correct + wrong <= 5; wrong++) {
                for (int unknown = 0; correct + wrong + unknown <= 5; unknown++) {
                    if (correct + wrong == 0) continue;
                    String id = "score" + n++;
                    session(id);
                    List<Sentence> sentences = new ArrayList<>();
                    for (int i = 0; i < correct; i++) sentences.add(right("Right " + i + "."));
                    for (int i = 0; i < wrong; i++) sentences.add(wrong("Wrong " + i + ".", null));
                    for (int i = 0; i < unknown; i++) sentences.add(unknown("Unknown " + i + "."));
                    judge(evaluation(40, sentences.toArray(Sentence[]::new)));
                    FeynmanResult r = service.evaluate(id, "ann", null, TEXT + " " + id);
                    assertEquals(FeynmanRecorder.evidenceScore(correct, wrong, 40), r.learningEvidence().score(), 1e-12);
                }
            }
        }
        // Without a mistake, a poor coverage alone never turns into a failed review
        for (int coverage = 0; coverage <= 100; coverage++) {
            assertTrue(FeynmanRecorder.evidenceScore(1, 0, coverage) >= 0.65);
        }
    }

    // --- fixtures ---------------------------------------------------------------------------------

    private void assertNothingChanged() {
        assertTrue(attemptRows.isEmpty());
        assertTrue(memoryRows.isEmpty());
        verify(states, never()).updateFromObservation(any(), any(), any(), any());
    }

    private FeynmanAttempt store(FeynmanAttempt attempt) {
        attemptRows.put(attempt.getId(), attempt);
        return attempt;
    }

    private LearningIntervention session(String id) {
        LearningIntervention s = new LearningIntervention();
        s.setId(id);
        s.setUserId("ann");
        s.setConceptId("tcp");
        s.setConceptName("TCP");
        sessionRows.put(id, s);
        return s;
    }

    private void judge(FeynmanEvaluation evaluation) {
        when(ai.evaluateFeynman(any(), any(), any(), any())).thenReturn(evaluation);
    }

    private static Map<String, Object> chunk(String id, String content) {
        return Map.of("chunk_id", id, "content", content, "resource_id", "r1", "resource_title", "Networks", "page_number", 4);
    }

    private static FeynmanEvaluation evaluation(int coverage, Sentence... sentences) {
        return evaluation(coverage, List.of(), sentences);
    }

    private static FeynmanEvaluation evaluation(int coverage, List<String> corrected, Sentence... sentences) {
        return new FeynmanEvaluation("TCP", coverage, List.of(sentences), null, List.of(evidence("ch1", ORIENTED)),
                List.of(evidence("ch1", RESENDS)), "Feedback", corrected);
    }

    private static Sentence right(String text) {
        return sentence(text, ENTAILED, 0.95, List.of(evidence("ch1", ORIENTED)), null, null);
    }

    private static Sentence unknown(String text) {
        return sentence(text, UNSUPPORTED, null, null, null, null);
    }

    private static Sentence wrong(String text, String repeats) {
        return new Sentence(text, CONTRADICTED, 0.97, "why", null, List.of(evidence("ch1", ORIENTED)),
                "You wrote something wrong", "Restate this", repeats);
    }

    private static Sentence sentence(String text, Classification classification, Double confidence,
                                     List<Evidence> supporting, List<Evidence> counter, String misconception) {
        return new Sentence(text, classification, confidence, "why", supporting, counter, misconception, null, null);
    }

    private static Evidence evidence(String chunkId, String quote) {
        return new Evidence(chunkId, "r1", "Networks", 4, 0, quote);
    }
}
