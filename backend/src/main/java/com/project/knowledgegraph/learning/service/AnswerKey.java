package com.project.knowledgegraph.learning.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** What the server needs to remember about a generated quiz to grade its answers. */
public record AnswerKey(List<Question> questions) {

    public record Question(int correctIndex, int optionCount) {}

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Empty if the quiz has no questions, or one that cannot be graded by option index. */
    public static AnswerKey ofQuiz(Map<String, Object> quiz) {
        List<Question> questions = new ArrayList<>();
        if (quiz != null && quiz.get("questions") instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> q) || !(q.get("options") instanceof List<?> options)
                        || !(q.get("correctIndex") instanceof Number correct)) {
                    return new AnswerKey(List.of());
                }
                questions.add(new Question(correct.intValue(), options.size()));
            }
        }
        return new AnswerKey(List.copyOf(questions));
    }

    public static AnswerKey fromJson(String json) {
        if (json == null) return new AnswerKey(List.of());
        try {
            return JSON.readValue(json, AnswerKey.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable answer key", e);
        }
    }

    public String toJson() {
        try {
            return JSON.writeValueAsString(this);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize answer key", e);
        }
    }
}
