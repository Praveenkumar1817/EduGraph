package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.auth.CurrentUser;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.learning.domain.AssessmentAttempt;
import com.project.knowledgegraph.learning.dto.ConceptStateDto;
import com.project.knowledgegraph.learning.repository.AssessmentAttemptRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Makes sure each assessment attempt updates BKT/FSRS once. The attempt is claimed in PostgreSQL before the mastery
 * update; if that update throws, the claim rolls back and the attempt can be submitted again.
 */
@Service
public class AssessmentAttemptService {

    private final AssessmentAttemptRepository attemptRepo;
    private final LearningService learningService;
    private final CognitiveStateService cognitiveStateService;

    public AssessmentAttemptService(
            AssessmentAttemptRepository attemptRepo,
            LearningService learningService,
            CognitiveStateService cognitiveStateService) {
        this.attemptRepo = attemptRepo;
        this.learningService = learningService;
        this.cognitiveStateService = cognitiveStateService;
    }

    /** Generates a micro-quiz. If it has questions, the result carries the {@code attemptId} to submit it with. */
    public Map<String, Object> startMicroQuiz(String conceptId, String userId) {
        Map<String, Object> quiz = learningService.generateConceptMicroQuiz(conceptId);
        AnswerKey key = AnswerKey.ofQuiz(quiz);
        if (key.questions().isEmpty()) return quiz;

        AssessmentAttempt attempt = new AssessmentAttempt();
        attempt.setUserId(userId);
        attempt.setConceptId(conceptId);
        attempt.setAnswerKeyJson(key.toJson());
        attemptRepo.save(attempt);

        Map<String, Object> out = new LinkedHashMap<>(quiz);
        out.put("attemptId", attempt.getId());
        return out;
    }

    /** Attaches a single-use server-graded attemptId to each question in the Student Hub quiz deck. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> attachStudyDeckAttempts(String userId, Map<String, Object> deck) {
        if (deck == null || !(deck.get("quiz") instanceof List<?> quizList) || quizList.isEmpty()) {
            return deck;
        }
        for (Object item : quizList) {
            if (!(item instanceof Map<?, ?> raw)) continue;
            Map<String, Object> q = (Map<String, Object>) raw;
            if (!(q.get("conceptId") instanceof String conceptId) || conceptId.isBlank()) continue;
            if (!(q.get("options") instanceof List<?> options) || options.isEmpty()) continue;
            String answer = q.get("answer") != null ? String.valueOf(q.get("answer")) : "";
            int correctIdx = -1;
            for (int i = 0; i < options.size(); i++) {
                if (answer.equals(String.valueOf(options.get(i)))) {
                    correctIdx = i;
                    break;
                }
            }
            if (correctIdx < 0) continue;
            AnswerKey key = new AnswerKey(List.of(new AnswerKey.Question(correctIdx, options.size())));
            AssessmentAttempt attempt = new AssessmentAttempt();
            attempt.setUserId(userId);
            attempt.setConceptId(conceptId);
            attempt.setAnswerKeyJson(key.toJson());
            attemptRepo.save(attempt);
            q.put("attemptId", attempt.getId());
        }
        return deck;
    }

    @Transactional
    public ConceptStateDto submitMicroQuiz(String attemptId, String conceptId, String userId, AssessmentSubmission submission) {
        if (attemptId == null || attemptId.isBlank()) {
            throw new IllegalArgumentException("attemptId is required; it is returned by the micro-quiz endpoint");
        }
        AssessmentAttempt attempt = attemptRepo.findById(attemptId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment attempt not found"));
        CurrentUser.requireOwner(attempt.getUserId(), userId);
        if (!attempt.getConceptId().equals(conceptId)) {
            throw new IllegalArgumentException("The attempt belongs to another concept");
        }
        double score = submission.grade(AnswerKey.fromJson(attempt.getAnswerKeyJson()));
        if (attemptRepo.claimForGrading(attemptId, score, Instant.now()) == 0) {
            throw new ConflictException("This assessment attempt was already submitted");
        }
        return learningService.submitConceptQuiz(conceptId, userId, score);
    }

    /** Free-text explanations have no attempt id: the same text for the same concept is the same attempt. */
    @Transactional
    public ConceptStateDto recordExplanation(String conceptId, String userId, String explanation, double score) {
        String normalized = explanation.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        String id = UUID.nameUUIDFromBytes((userId + "|" + conceptId + "|" + normalized).getBytes(StandardCharsets.UTF_8)).toString();
        if (attemptRepo.insertGradedIfAbsent(id, userId, conceptId, score) == 0) {
            throw new ConflictException("This explanation was already graded; try rephrasing or extending it");
        }
        return cognitiveStateService.updateFromObservation(userId, conceptId, "QUIZ_ANSWER", score);
    }
}
