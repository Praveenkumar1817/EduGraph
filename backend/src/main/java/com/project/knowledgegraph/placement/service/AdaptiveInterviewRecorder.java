package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.intelligence.domain.StudentLearningMemory;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import com.project.knowledgegraph.intelligence.service.LearningMemoryService;
import com.project.knowledgegraph.learning.dto.ConceptLearningState;
import com.project.knowledgegraph.learning.dto.ConceptStateDto;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import com.project.knowledgegraph.placement.domain.AdaptiveInterview;
import com.project.knowledgegraph.placement.domain.AdaptiveTurn;
import com.project.knowledgegraph.placement.domain.CompetencyEvidence;
import com.project.knowledgegraph.placement.domain.Dimension;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation;
import com.project.knowledgegraph.placement.dto.InterviewTask;
import com.project.knowledgegraph.placement.repository.AdaptiveInterviewRepository;
import com.project.knowledgegraph.placement.repository.AdaptiveTurnRepository;
import com.project.knowledgegraph.placement.repository.CompetencyEvidenceRepository;
import com.project.knowledgegraph.placement.service.ThreadOutcome.DimensionScore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntFunction;

/**
 * Stores adaptive interviews. Each method is one short transaction without calls to the AI service, holds the lock of
 * the student, and can be repeated without storing or counting anything twice.
 */
@Service
public class AdaptiveInterviewRecorder {

    static final String OBSERVATION = "ADAPTIVE_INTERVIEW";
    private static final double TOO_LATE = 0.4;

    private final AdaptiveInterviewRepository interviews;
    private final AdaptiveTurnRepository turns;
    private final CompetencyEvidenceRepository evidence;
    private final StudentLock lock;
    private final LearningMemoryService memoryService;
    private final CognitiveStateService cognitiveStateService;
    private final TransactionTemplate neo4jTransaction;

    public AdaptiveInterviewRecorder(AdaptiveInterviewRepository interviews, AdaptiveTurnRepository turns, CompetencyEvidenceRepository evidence,
                                     StudentLock lock, LearningMemoryService memoryService, CognitiveStateService cognitiveStateService,
                                     @Qualifier("neo4jTransactionManager") PlatformTransactionManager neo4jTransactionManager) {
        this.interviews = interviews;
        this.turns = turns;
        this.evidence = evidence;
        this.lock = lock;
        this.memoryService = memoryService;
        this.cognitiveStateService = cognitiveStateService;
        this.neo4jTransaction = new TransactionTemplate(neo4jTransactionManager);
    }

    @Transactional
    public AdaptiveInterview start(AdaptiveInterview interview, AdaptiveTurn first) {
        lock.acquire(interview.getUserId());
        if (interviews.findFirstByOpportunityIdAndStatus(interview.getOpportunityId(), AdaptiveInterview.Status.ACTIVE).isPresent()) {
            throw new ConflictException("Another interview for this job is still open. Continue or end it first");
        }
        interviews.saveAndFlush(interview);
        turns.save(first);
        return interview;
    }

    /** Stores an answer once. The same answer from a parallel request changes nothing, another one is refused. */
    @Transactional
    public void answer(UUID turnId, String userId, String answer, String code, String language, AnswerEvaluation evaluation) {
        lock.acquire(userId);
        AdaptiveTurn turn = turns.findById(turnId).orElseThrow();
        if (turn.answered()) {
            if (answer.equals(turn.getAnswer()) && java.util.Objects.equals(code, turn.getCode())) return;
            throw new ConflictException("This question was answered already");
        }
        if (interviews.findById(turn.getInterviewId()).orElseThrow().getStatus() != AdaptiveInterview.Status.ACTIVE) {
            throw new ConflictException("This interview has ended");
        }
        turn.answer(answer, code, language, evaluation);
        turns.save(turn);
    }

    /** Adds the next question, unless a parallel request already did. @param create makes the turn for a position */
    @Transactional
    public void ask(UUID interviewId, String userId, UUID afterTurn, IntFunction<AdaptiveTurn> create) {
        lock.acquire(userId);
        List<AdaptiveTurn> asked = turns.findByInterviewIdOrderByPositionAsc(interviewId);
        AdaptiveTurn last = asked.get(asked.size() - 1);
        if (!last.getId().equals(afterTurn) || interviews.findById(interviewId).orElseThrow().getStatus() != AdaptiveInterview.Status.ACTIVE) return;
        turns.save(create.apply(last.getPosition() + 1));
    }

    @Transactional
    public void end(UUID interviewId, String userId, AdaptiveInterview.Status status, String reason) {
        lock.acquire(userId);
        AdaptiveInterview interview = interviews.findById(interviewId).orElseThrow();
        if (interview.getStatus() != AdaptiveInterview.Status.ACTIVE) return;
        interview.end(status, reason);
        interviews.save(interview);
    }

    // --- evidence -----------------------------------------------------------------------------------------

    /**
     * Turns a finished thread into evidence: one row per ability, one observation for the knowledge model from the
     * unaided first answer, and misconceptions that were not cleared up. The knowledge model is in Neo4j, which cannot
     * share this transaction, so it comes last and leaves a receipt that keeps a repetition from counting again.
     *
     * @param abilities those that belong to the competency
     * @param copied    whether the first answer was taken word for word from the material
     */
    @Transactional
    public void closeThread(AdaptiveInterview interview, UUID threadId, Collection<Dimension> abilities, boolean copied) {
        lock.acquire(interview.getUserId());
        List<AdaptiveTurn> thread = InterviewConductor.thread(turns.findByInterviewIdOrderByPositionAsc(interview.getId()), threadId);
        AdaptiveTurn opening = thread.get(0);
        if (opening.getClosingNote() != null || !opening.answered()) return;

        String userId = interview.getUserId();
        InterviewTask task = opening.getTask();
        ThreadOutcome outcome = ThreadOutcome.of(thread);
        String hash = hash(opening.getAnswer() + "\n" + (opening.getCode() == null ? "" : opening.getCode()));
        String repeats = copied ? "Copied from the material, so it shows nothing about you."
                : evidence.existsByUserIdAndTaskKeyAndThreadIdNot(userId, task.taskKey(), threadId) ? "Practice: this task was already used as evidence."
                : !opening.getEvaluation().declined() && evidence.existsByUserIdAndCompetencyIdAndAnswerHashAndThreadIdNot(userId, task.competencyId(), hash, threadId)
                ? "Practice: the same answer already counted for another question." : null;
        List<DimensionScore> scores = new ArrayList<>(outcome.dimensions());
        if (abilities.contains(Dimension.TIME_CONSTRAINED_PERFORMANCE) && outcome.score() != null) {
            boolean inTime = Duration.between(opening.getAskedAt(), opening.getAnsweredAt()).toMinutes() <= task.minutes();
            scores.add(new DimensionScore(Dimension.TIME_CONSTRAINED_PERFORMANCE, inTime ? outcome.score() : Math.min(TOO_LATE, outcome.score()), 1));
        }
        scores.stream().filter(s -> abilities.contains(s.dimension())).forEach(s -> evidence.save(new CompetencyEvidence(interview, opening, s.dimension(), s.score(), s.certainty(),
                repeats == null, repeats != null ? repeats : thread.size() == 1 ? "From your first answer." : "From your answer and " + (thread.size() - 1) + " follow-up(s).", hash)));

        String conceptId = task.conceptId();
        if (conceptId != null && !copied) updateMisconceptions(userId, conceptId, thread, outcome);
        Double score = repeats == null ? ThreadOutcome.unaided(opening) : null;
        opening.close(conceptId == null ? "This question belongs to no concept of your knowledge graph, so your mastery is unchanged."
                : repeats != null ? repeats + " Your mastery is unchanged." : score == null ? "Nothing could be judged reliably, so your mastery is unchanged." : "");
        turns.saveAndFlush(opening);
        if (conceptId != null && score != null) {
            opening.close(neo4jTransaction.execute(tx -> updateMasteryOnce(userId, task, threadId, score)));
            turns.save(opening);
        }
    }

    private String updateMasteryOnce(String userId, InterviewTask task, UUID threadId, double score) {
        String conceptId = task.conceptId();
        if (cognitiveStateService.findAppliedEvaluation(userId, conceptId, threadId.toString()).isPresent()) {
            return "Your mastery of " + task.conceptName() + " was already updated by this answer.";
        }
        Double before = cognitiveStateService.findStates(userId).getOrDefault(conceptId, ConceptLearningState.UNKNOWN).pMastery();
        ConceptStateDto state = cognitiveStateService.updateFromObservation(userId, conceptId, OBSERVATION, score);
        if (!state.updated()) return "The concept " + task.conceptName() + " no longer exists, so no mastery was updated.";
        cognitiveStateService.markEvaluationApplied(userId, conceptId, threadId.toString(), threadId.toString());
        return "Mastery of " + task.conceptName() + ": " + Math.round((before == null ? CognitiveStateService.P_INIT : before) * 100) + "% → " + Math.round(state.pMastery() * 100) + "%.";
    }

    private void updateMisconceptions(String userId, String conceptId, List<AdaptiveTurn> thread, ThreadOutcome outcome) {
        boolean clearedUp = outcome.complete() && thread.get(thread.size() - 1).answered() && thread.get(thread.size() - 1).getEvaluation().contradictions().isEmpty();
        if (clearedUp) {
            if (thread.get(0).getEvaluation().contradictions().isEmpty()) {
                List<String> open = memoryService.getOpenMisconceptions(userId, conceptId).stream().map(StudentLearningMemory::getId).toList();
                memoryService.resolveMisconceptions(userId, conceptId, open);
            }
            return;
        }
        Set<String> seen = new HashSet<>();
        for (AdaptiveTurn turn : thread) {
            if (!turn.answered()) continue;
            for (AnswerEvaluation.Contradiction c : turn.getEvaluation().contradictions()) {
                if (!seen.add(c.repeatsMisconceptionId() == null ? c.sentence() : c.repeatsMisconceptionId())) continue;
                Evidence source = c.source();
                memoryService.recordMisconception(userId, conceptId, c.repeatsMisconceptionId(), c.sentence(),
                        "You said \"" + c.sentence() + "\", which conflicts with " + Optional.ofNullable(source.resourceTitle()).orElse("your material") + ".",
                        source.quote(), source.chunkId());
            }
        }
    }

    static String hash(String text) {
        try {
            String normalized = text.trim().replaceAll("(?U)\\s+", " ").toLowerCase(Locale.ROOT);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
