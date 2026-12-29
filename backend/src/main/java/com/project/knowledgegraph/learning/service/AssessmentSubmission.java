package com.project.knowledgegraph.learning.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Submitted assessment result: chosen option indices, graded here against the {@link AnswerKey}, or a score between
 * 0 and {@code maxScore} (default 1). Anything malformed is an {@link IllegalArgumentException} (HTTP 400).
 *
 * @param answers one option index per question, null for an unanswered one; the whole list is null if not submitted
 */
public record AssessmentSubmission(List<Integer> answers, Double score, double maxScore) {

    public static AssessmentSubmission from(Map<String, Object> payload) {
        List<Integer> answers = null;
        if (payload.get("answers") != null) {
            if (!(payload.get("answers") instanceof List<?> list)) {
                throw new IllegalArgumentException("answers must be a list of option indices");
            }
            answers = new ArrayList<>();
            for (Object a : list) answers.add(a == null ? null : optionIndex(a, "answers"));
        }
        Double score = number(payload.get("score"), "score");
        Double maxScore = number(payload.get("maxScore"), "maxScore");
        return new AssessmentSubmission(answers, score, maxScore == null ? 1.0 : maxScore);
    }

    public static int optionIndex(Object value, String field) {
        if (value instanceof Integer i) return i;
        throw new IllegalArgumentException(field + " must contain whole-number option indices");
    }

    /** Validates the submission and returns the achieved fraction in [0, 1]. Server-graded answers win over a score. */
    public double grade(AnswerKey key) {
        if (score != null) {
            if (!(maxScore > 0)) throw new IllegalArgumentException("maxScore must be positive");
            if (score < 0 || score > maxScore) {
                throw new IllegalArgumentException("score must be between 0 and " + maxScore);
            }
        }
        if (answers == null) {
            if (score == null) throw new IllegalArgumentException("Either answers or score is required");
            return score / maxScore;
        }

        List<AnswerKey.Question> questions = key.questions();
        if (questions.isEmpty()) {
            throw new IllegalArgumentException("This assessment has no questions to answer");
        }
        if (answers.size() != questions.size()) {
            throw new IllegalArgumentException("Expected " + questions.size() + " answers but got " + answers.size());
        }
        int correct = 0;
        for (int i = 0; i < questions.size(); i++) {
            Integer answer = answers.get(i);
            if (answer == null) continue;
            requireOption(answer, questions.get(i).optionCount());
            if (answer == questions.get(i).correctIndex()) correct++;
        }
        return correct / (double) questions.size();
    }

    static void requireOption(int index, int optionCount) {
        if (index < 0 || index >= optionCount) {
            throw new IllegalArgumentException("Option index " + index + " is out of range [0, " + (optionCount - 1) + "]");
        }
    }

    private static Double number(Object value, String field) {
        if (value == null) return null;
        if (value instanceof Number n && Double.isFinite(n.doubleValue())) return n.doubleValue();
        throw new IllegalArgumentException(field + " must be a number");
    }
}
