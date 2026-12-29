package com.project.knowledgegraph.intelligence.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.intelligence.domain.FeynmanAttempt;
import com.project.knowledgegraph.intelligence.domain.LearningIntervention;
import com.project.knowledgegraph.intelligence.domain.StudentLearningMemory;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Classification;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Sentence;
import com.project.knowledgegraph.intelligence.dto.FeynmanResult;
import com.project.knowledgegraph.intelligence.dto.FeynmanResult.LearningEvidence;
import com.project.knowledgegraph.intelligence.dto.FeynmanResult.Misconception;
import com.project.knowledgegraph.intelligence.repository.FeynmanAttemptRepository;
import com.project.knowledgegraph.intelligence.repository.LearningInterventionRepository;
import com.project.knowledgegraph.learning.dto.ConceptStateDto;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Stores an evaluated explanation together with everything that follows from it, or nothing at all.
 *
 * <p>PostgreSQL and Neo4j cannot share a transaction. The mastery update in Neo4j therefore comes last, in a
 * transaction of its own, once PostgreSQL has accepted every row: if it fails, the PostgreSQL transaction rolls back.
 * If PostgreSQL then fails to commit, the receipt that the update left in Neo4j keeps a retry from counting again.
 */
@Service
public class FeynmanRecorder {

    static final String OBSERVATION = "FEYNMAN_TEACH_BACK";

    /** What a flawless explanation scores that covers no key point: enough for FSRS "Good", not for "Easy". */
    private static final double CORRECT_BUT_INCOMPLETE = 0.65;

    private static final LearningEvidence ALREADY_COUNTED = new LearningEvidence(false, null,
            "Practice: your first explanation in this session already updated your mastery.");

    private final LearningInterventionRepository interventionRepo;
    private final FeynmanAttemptRepository attemptRepo;
    private final LearningMemoryService memoryService;
    private final CognitiveStateService cognitiveStateService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate neo4jTransaction;

    public FeynmanRecorder(
            LearningInterventionRepository interventionRepo,
            FeynmanAttemptRepository attemptRepo,
            LearningMemoryService memoryService,
            CognitiveStateService cognitiveStateService,
            ObjectMapper objectMapper,
            @Qualifier("neo4jTransactionManager") PlatformTransactionManager neo4jTransactionManager) {
        this.interventionRepo = interventionRepo;
        this.attemptRepo = attemptRepo;
        this.memoryService = memoryService;
        this.cognitiveStateService = cognitiveStateService;
        this.objectMapper = objectMapper;
        this.neo4jTransaction = new TransactionTemplate(neo4jTransactionManager);
    }

    static String hash(String text) {
        String normalized = text.trim().replaceAll("(?U)\\s+", " ").toLowerCase(Locale.ROOT);
        return UUID.nameUUIDFromBytes(normalized.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static String attemptId(String sessionId, String explanation) {
        return UUID.nameUUIDFromBytes((sessionId + "|" + hash(explanation)).getBytes(StandardCharsets.UTF_8)).toString();
    }

    /** The stored result, if this text was already evaluated in this session. */
    public Optional<FeynmanResult> findResult(String sessionId, String explanation) {
        return attemptRepo.findById(attemptId(sessionId, explanation)).map(a -> {
            try {
                return objectMapper.readValue(a.getResultJson(), FeynmanResult.class).asReplay();
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Unreadable Feynman result " + a.getId());
            }
        });
    }

    /**
     * Mastery is updated by the first explanation of a session that can be judged, as one observation on the regular
     * BKT and FSRS pathway. Later ones follow the feedback, which quotes the source, so they are practice: they are no
     * new evidence of recall, and scheduling from them would stretch the review interval for no reason.
     *
     * @param copied sentences taken word for word from the material; they say nothing about understanding
     */
    @Transactional
    public FeynmanResult record(LearningIntervention session, String explanation, FeynmanEvaluation evaluation, Set<String> copied) {
        // Parallel submissions of the student wait here, whatever session they belong to.
        attemptRepo.lockStudent(session.getUserId());
        // Holds the session's row until the end, so that its assessment waits too.
        boolean open = interventionRepo.holdIfOpen(session.getId()) == 1;
        Optional<FeynmanResult> existing = findResult(session.getId(), explanation);
        if (existing.isPresent()) return existing.get();
        if (!open) throw new ConflictException("This session was already completed");

        String userId = session.getUserId();
        String attemptId = attemptId(session.getId(), explanation);
        LearningEvidence evidence = weigh(session, explanation, evaluation, copied);

        FeynmanAttempt attempt = new FeynmanAttempt();
        attempt.setId(attemptId);
        attempt.setUserId(userId);
        attempt.setSessionId(session.getId());
        attempt.setConceptId(session.getConceptId());
        attempt.setExplanation(explanation);
        attempt.setExplanationHash(hash(explanation));
        attempt.setCoverageScore(evaluation.coverageScore());
        attempt.setCounted(evidence.counted());
        attempt.setEvidenceScore(evidence.score());

        List<Misconception> recorded = recordMisconceptions(session, evaluation);
        List<Misconception> resolved = evidence.counted()
                ? memoryService.resolveMisconceptions(userId, session.getConceptId(), evaluation.correctedMisconceptionIds())
                        .stream().map(Misconception::of).toList()
                : List.of();
        attempt = attemptRepo.saveAndFlush(attempt);

        ConceptStateDto state = null;
        if (evidence.counted()) {
            double score = evidence.score();
            Applied applied = neo4jTransaction.execute(tx -> updateMasteryOnce(session, score, attemptId));
            state = applied.state();
            if (!applied.evaluationId().equals(attemptId)) {
                evidence = ALREADY_COUNTED;
                attempt.setCounted(false);
                attempt.setEvidenceScore(null);
            }
        }

        FeynmanResult result = new FeynmanResult(attempt.getId(), session.getId(), session.getConceptId(),
                session.getConceptName(), attempt.getCreatedAt(), evaluation, evidence, state, recorded, resolved, false);
        attempt.setResultJson(toJson(result));
        attemptRepo.save(attempt);
        return result;
    }

    private LearningEvidence weigh(
            LearningIntervention session, String explanation, FeynmanEvaluation evaluation, Set<String> copied) {
        long wrong = count(evaluation, Classification.CONTRADICTED);
        long correct = count(evaluation, Classification.ENTAILED);
        long own = evaluation.sentenceEvaluations().stream()
                .filter(s -> s.classification() == Classification.ENTAILED && !copied.contains(s.originalSentence())).count();
        if (own + wrong == 0) {
            return new LearningEvidence(false, null, correct == 0
                    ? "Nothing in this explanation could be checked against your material, so your mastery is unchanged."
                    : "The supported sentences are copied from the material. Use your own words to update your mastery.");
        }
        if (attemptRepo.existsBySessionIdAndCountedTrue(session.getId())) {
            return ALREADY_COUNTED;
        }
        if (attemptRepo.existsByUserIdAndConceptIdAndExplanationHashAndCountedTrue(
                session.getUserId(), session.getConceptId(), hash(explanation))) {
            return new LearningEvidence(false, null, "Practice: this explanation already counted in an earlier session.");
        }
        return new LearningEvidence(true, evidenceScore(own, wrong, evaluation.coverageScore()),
                "Your mastery and review schedule were updated.");
    }

    private static long count(FeynmanEvaluation evaluation, Classification classification) {
        return evaluation.sentenceEvaluations().stream().filter(s -> s.classification() == classification).count();
    }

    /** The share of correct sentences among those that could be judged, reduced by up to 35% for missing key points. */
    static double evidenceScore(long correct, long wrong, int coverage) {
        return (double) correct / (correct + wrong)
                * (CORRECT_BUT_INCOMPLETE + (1 - CORRECT_BUT_INCOMPLETE) * coverage / 100.0);
    }

    private List<Misconception> recordMisconceptions(LearningIntervention session, FeynmanEvaluation evaluation) {
        Set<String> seen = new HashSet<>();
        List<Misconception> recorded = new ArrayList<>();
        for (Sentence s : evaluation.sentenceEvaluations()) {
            if (s.classification() != Classification.CONTRADICTED) continue;
            String known = s.repeatsMisconceptionId();
            if (known != null && !seen.add(known)) continue; // one explanation is one occurrence
            FeynmanEvaluation.Evidence counter = s.counterEvidence().get(0);
            StudentLearningMemory memory = memoryService.recordMisconception(session.getUserId(), session.getConceptId(),
                    known, s.originalSentence(), s.misconception(), counter.quote(), counter.chunkId());
            recorded.add(Misconception.of(memory));
        }
        return recorded;
    }

    /** The evaluation that updated the mastery for a session, and the new state if that happened just now. */
    private record Applied(String evaluationId, ConceptStateDto state) {}

    private Applied updateMasteryOnce(LearningIntervention session, double score, String attemptId) {
        // Only present when an earlier submission updated the mastery, but PostgreSQL lost its rows
        Optional<String> earlier = cognitiveStateService.findAppliedEvaluation(
                session.getUserId(), session.getConceptId(), session.getId());
        if (earlier.isPresent()) return new Applied(earlier.get(), null);

        ConceptStateDto state = cognitiveStateService.updateFromObservation(
                session.getUserId(), session.getConceptId(), OBSERVATION, score);
        if (!state.updated()) throw new ResourceNotFoundException("Concept not found: " + session.getConceptId());
        cognitiveStateService.markEvaluationApplied(session.getUserId(), session.getConceptId(), session.getId(), attemptId);
        return new Applied(attemptId, state);
    }

    private String toJson(FeynmanResult result) {
        try {
            return objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize the Feynman result");
        }
    }
}
