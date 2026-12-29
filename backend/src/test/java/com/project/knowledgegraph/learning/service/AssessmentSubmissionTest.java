package com.project.knowledgegraph.learning.service;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AssessmentSubmissionTest {

    private static final AnswerKey KEY = new AnswerKey(List.of(
            new AnswerKey.Question(0, 4), new AnswerKey.Question(3, 4), new AnswerKey.Question(1, 2)));

    private static double grade(Map<String, Object> payload) {
        return AssessmentSubmission.from(payload).grade(KEY);
    }

    @Test
    void gradesAnswersOnTheServer() {
        assertEquals(1.0, grade(Map.of("answers", List.of(0, 3, 1))));
        assertEquals(1.0 / 3, grade(Map.of("answers", Arrays.asList(0, null, 0))), 1e-9);
        assertEquals(0.0, grade(Map.of("answers", List.of(1, 0, 0), "score", 1.0)), "a claimed score does not override answers");
    }

    @Test
    void normalizesScoresByMaxScore() {
        assertEquals(0.0, grade(Map.of("score", 0)));
        assertEquals(1.0, grade(Map.of("score", 1.0)));
        assertEquals(0.75, grade(Map.of("score", 3, "maxScore", 4)));
    }

    @Test
    void rejectsOutOfRangeAndMalformedInput() {
        for (Map<String, Object> bad : List.<Map<String, Object>>of(
                Map.of(),
                Map.of("score", -0.01), Map.of("score", 1.01), Map.of("score", 5, "maxScore", 4),
                Map.of("score", 0, "maxScore", 0), Map.of("score", 0, "maxScore", -1),
                Map.of("score", "1"), Map.of("score", Double.NaN),
                Map.of("score", Double.POSITIVE_INFINITY),
                Map.of("answers", List.of(0, 4, 1)), Map.of("answers", List.of(-1, 3, 1)), Map.of("answers", List.of(0, 3, 2)),
                Map.of("answers", List.of(0, 3)), Map.of("answers", List.of(0, 3, 1, 1)),
                Map.of("answers", List.of(0, 3, 1.5)), Map.of("answers", List.of(0, 3, "1")), Map.of("answers", "0,3,1"),
                Map.of("answers", List.of(0, 3, 1), "score", 7))) {
            assertThrows(IllegalArgumentException.class, () -> grade(bad), bad.toString());
        }
    }

    @Test
    void answerKeySurvivesStorageAndIgnoresUngradableQuizzes() {
        assertEquals(KEY, AnswerKey.fromJson(KEY.toJson()));
        assertTrue(AnswerKey.fromJson(null).questions().isEmpty());
        assertTrue(AnswerKey.ofQuiz(Map.of("questions", List.of(Map.of("question", "?")))).questions().isEmpty());
        assertEquals(List.of(new AnswerKey.Question(1, 2)), AnswerKey.ofQuiz(Map.of("questions",
                List.of(Map.of("options", List.of("a", "b"), "correctIndex", 1)))).questions());
    }
}
