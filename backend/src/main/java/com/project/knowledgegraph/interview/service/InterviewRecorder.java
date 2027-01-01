package com.project.knowledgegraph.interview.service;

import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import com.project.knowledgegraph.intelligence.domain.StudentLearningMemory;
import com.project.knowledgegraph.intelligence.service.LearningMemoryService;
import com.project.knowledgegraph.interview.domain.InterviewAttempt;
import com.project.knowledgegraph.interview.domain.InterviewQuestion;
import com.project.knowledgegraph.interview.domain.InterviewSession;
import com.project.knowledgegraph.interview.dto.InterviewEvaluation;
import com.project.knowledgegraph.interview.dto.InterviewEvaluation.Classification;
import com.project.knowledgegraph.interview.dto.InterviewEvaluation.RubricBand;
import com.project.knowledgegraph.interview.dto.InterviewEvaluation.Sentence;
import com.project.knowledgegraph.interview.repository.InterviewAttemptRepository;
import com.project.knowledgegraph.interview.repository.InterviewQuestionRepository;
import com.project.knowledgegraph.interview.repository.InterviewSessionRepository;
import com.project.knowledgegraph.learning.dto.ConceptLearningState;
import com.project.knowledgegraph.learning.dto.ConceptStateDto;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;

/**
 * Stores everything about interview sessions. A graded answer is stored together with what follows from it, or not at
 * all, in the same way as {@code FeynmanRecorder} does it: PostgreSQL and Neo4j cannot share a transaction, so the
 * mastery update comes last and leaves a receipt that keeps a repetition from counting again.
 */
@Service
public class InterviewRecorder {

    static final String OBSERVATION = "INTERVIEW_DRILL";

    static final String COUNTED = "Your mastery and review schedule were updated.";
    static final String PRACTICE_RETRY = "Practice retry: mastery already updated on initial attempt.";
    static final String COPIED = "This answer is copied from your material. Use your own words to update your mastery.";
    static final String NOTHING_TO_JUDGE = "Nothing could be judged, so your mastery is unchanged. Answer in full sentences.";
    static final String NOT_COVERED_IN_MATERIAL = "Your uploaded material did not verify these points, so your mastery was not penalized.";
    static final String SAME_ANSWER = "Practice: this answer already counted for another question about the concept.";

    /**
     * The most that an answer with a misconception counts as evidence of mastery. The rubric gives such an answer up
     * to 64 points, and the mastery model reads 60 and more as "knows it".
     */
    private static final double MISCONCEPTION_LIMIT = 0.50;

    private final InterviewSessionRepository sessions;
    private final InterviewQuestionRepository questions;
    private final InterviewAttemptRepository attempts;
    private final LearningMemoryService memoryService;
    private final CognitiveStateService cognitiveStateService;
    private final TransactionTemplate neo4jTransaction;

    public InterviewRecorder(
            InterviewSessionRepository sessions,
            InterviewQuestionRepository questions,
            InterviewAttemptRepository attempts,
            LearningMemoryService memoryService,
            CognitiveStateService cognitiveStateService,
            @Qualifier("neo4jTransactionManager") PlatformTransactionManager neo4jTransactionManager) {
        this.sessions = sessions;
        this.questions = questions;
        this.attempts = attempts;
        this.memoryService = memoryService;
        this.cognitiveStateService = cognitiveStateService;
        this.neo4jTransaction = new TransactionTemplate(neo4jTransactionManager);
    }

    // --- sessions ---------------------------------------------------------------------------------

    /** Also closes earlier sessions for the role that were never answered. */
    @Transactional
    public InterviewSession start(InterviewSession session) {
        attempts.lockStudent(session.getUserId());
        sessions.abandonUnanswered(session.getUserId(), session.getRoleId(), Instant.now());
        return sessions.save(session);
    }

    @Transactional
    public void linkGoal(UUID sessionId, String goalId) {
        sessions.setGoal(sessionId, goalId, Instant.now());
    }

    /**
     * Adds questions at the end of a session, unless a parallel request was faster.
     *
     * @param waiting picks those of the session's questions that make new ones unnecessary
     */
    @Transactional
    public List<InterviewQuestion> addQuestions(
            InterviewSession session, Function<List<InterviewQuestion>, List<InterviewQuestion>> waiting,
            Function<Integer, List<InterviewQuestion>> create) {
        attempts.lockStudent(session.getUserId());
        List<InterviewQuestion> existing = questions.findBySessionIdOrderBySequenceOrderAsc(session.getId());
        List<InterviewQuestion> unanswered = waiting.apply(existing);
        if (!unanswered.isEmpty()) return unanswered;
        int next = existing.stream().mapToInt(InterviewQuestion::getSequenceOrder).max().orElse(0) + 1;
        List<InterviewQuestion> added = questions.saveAll(create.apply(next));
        sessions.setStatus(session.getId(), InterviewSession.Status.ACTIVE, Instant.now());
        return added;
    }

    // --- answers ----------------------------------------------------------------------------------

    private static UUID attemptId(UUID questionId, String answer) {
        String normalized = answer.trim().replaceAll("(?U)\\s+", " ").toLowerCase(Locale.ROOT);
        return UUID.nameUUIDFromBytes((questionId + "|" + normalized).getBytes(StandardCharsets.UTF_8));
    }

    /** The stored result, if this text was already graded for this question. */
    public Optional<InterviewAttempt> findAttempt(UUID questionId, String answer) {
        return attempts.findById(attemptId(questionId, answer));
    }

    /** @param replayed whether the answer had been graded before, possibly by a parallel request */
    public record Recorded(InterviewAttempt attempt, boolean replayed) {}

    /**
     * Mastery is updated by the first answer to a question that can be judged, as one observation on the regular BKT
     * and FSRS pathway. Later ones follow the feedback, which quotes the source, so they are practice.
     *
     * @param copied sentences taken word for word from the material; they say nothing about understanding
     */
    @Transactional
    public Recorded record(InterviewQuestion question, String userId, String answer, InterviewEvaluation evaluation, Set<String> copied) {
        attempts.lockStudent(userId); // parallel submissions of the student wait here
        Optional<InterviewAttempt> existing = findAttempt(question.getId(), answer);
        if (existing.isPresent()) return new Recorded(existing.get(), true);

        InterviewAttempt attempt = new InterviewAttempt(attemptId(question.getId(), answer), question, userId, answer, evaluation);
        String reason = weigh(question, userId, answer, evaluation, copied);
        attempt.counted(COUNTED.equals(reason), reason);

        recordMisconceptions(question, userId, evaluation);
        attempt.setEvaluation(evaluation.withResolved(
                reason.equals(COPIED) ? List.of() : resolveMisconceptions(question, userId, evaluation)));
        attempts.saveAndFlush(attempt);

        List<InterviewAttempt> all = attempts.findBySessionIdOrderBySubmittedAtAsc(question.getSessionId());
        long answered = all.stream().map(InterviewAttempt::getQuestionId).distinct().count();
        int asked = questions.findBySessionIdOrderBySequenceOrderAsc(question.getSessionId()).size();
        int planned = sessions.findById(question.getSessionId()).map(InterviewSession::getQuestionCount).orElse(asked);
        boolean complete = answered == asked && asked >= planned; // questions are asked concept by concept
        sessions.setStatus(question.getSessionId(),
                complete ? InterviewSession.Status.COMPLETED : InterviewSession.Status.ACTIVE, Instant.now());

        if (attempt.isBktCounted()) {
            neo4jTransaction.executeWithoutResult(tx -> updateMasteryOnce(question, userId, evaluation, attempt));
        }
        return new Recorded(attempts.save(attempt), false);
    }

    /** Why the answer counts or does not count as evidence of mastery. */
    private String weigh(InterviewQuestion question, String userId, String answer, InterviewEvaluation evaluation, Set<String> copied) {
        List<Sentence> sentences = evaluation.sentences();
        if (sentences.isEmpty()) return NOTHING_TO_JUDGE;
        long own = sentences.stream().filter(s -> s.classification() != Classification.NOT_VERIFIABLE
                && !copied.contains(s.sentence())).count();
        long taken = sentences.stream().filter(s -> copied.contains(s.sentence())).count();
        if (taken * 2 > sentences.size() || (taken > 0 && own == 0)) return COPIED;
        if (own == 0 && evaluation.contradictedCount() == 0 && evaluation.pointsCovered() == 0) {
            return NOT_COVERED_IN_MATERIAL;
        }
        if (attempts.existsByQuestionIdAndBktCountedTrue(question.getId())) return PRACTICE_RETRY;
        if (attempts.alreadyCounted(userId, question.getConceptId(), answer)) return SAME_ANSWER;
        return COUNTED;
    }

    static double evidenceScore(InterviewEvaluation evaluation) {
        double score = evaluation.rubricScore() / 100.0;
        return evaluation.rubricBand() == RubricBand.MISCONCEPTION ? Math.min(score, MISCONCEPTION_LIMIT) : score;
    }

    private void recordMisconceptions(InterviewQuestion question, String userId, InterviewEvaluation evaluation) {
        Set<String> seen = new HashSet<>();
        for (Sentence s : evaluation.sentences()) {
            if (s.classification() != Classification.CONTRADICTED) continue;
            String known = s.repeatsMisconceptionId();
            if (known != null && !seen.add(known)) continue; // one answer is one occurrence
            Evidence counter = s.counterEvidence().get(0);
            // The summary names the source and its page
            memoryService.recordMisconception(userId, question.getConceptId(), known, s.sentence(), s.misconception(),
                    counter.quote(), counter.chunkId());
        }
    }

    /** A strong answer without any contradiction settles what was wrong about the concept before. */
    private List<String> resolveMisconceptions(InterviewQuestion question, String userId, InterviewEvaluation evaluation) {
        if (evaluation.rubricBand() != RubricBand.STRONG || evaluation.contradictedCount() > 0) return List.of();
        List<String> open = memoryService.getOpenMisconceptions(userId, question.getConceptId()).stream()
                .map(StudentLearningMemory::getId).toList();
        return memoryService.resolveMisconceptions(userId, question.getConceptId(), open).stream()
                .map(StudentLearningMemory::getClaim).toList();
    }

    private void updateMasteryOnce(InterviewQuestion question, String userId, InterviewEvaluation evaluation, InterviewAttempt attempt) {
        String conceptId = question.getConceptId();
        // Only present when an earlier submission updated the mastery, but PostgreSQL lost its rows
        if (cognitiveStateService.findAppliedEvaluation(userId, conceptId, question.getId().toString()).isPresent()) {
            attempt.counted(false, PRACTICE_RETRY);
            return;
        }
        Double before = cognitiveStateService.findStates(userId)
                .getOrDefault(conceptId, ConceptLearningState.UNKNOWN).pMastery();
        ConceptStateDto state = cognitiveStateService.updateFromObservation(userId, conceptId, OBSERVATION, evidenceScore(evaluation));
        if (!state.updated()) throw new ResourceNotFoundException("Concept not found: " + conceptId);
        cognitiveStateService.markEvaluationApplied(userId, conceptId, question.getId().toString(), attempt.getId().toString());
        attempt.mastery(before == null ? CognitiveStateService.P_INIT : before, state.pMastery());
    }

    @Transactional
    public void recordReadiness(UUID sessionId, UUID attemptId, double readinessPct, double delta) {
        sessions.setReadiness(sessionId, readinessPct, Instant.now());
        attempts.setReadinessDelta(attemptId, delta);
    }
}
