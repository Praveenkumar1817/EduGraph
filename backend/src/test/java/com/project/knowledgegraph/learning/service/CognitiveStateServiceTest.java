package com.project.knowledgegraph.learning.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.*;

class CognitiveStateServiceTest {

    @Test
    void bktPosteriorIncreasesOnCorrectAndDropsOnRepeatedWrongAnswers() {
        double p = 0.20;
        double afterCorrect = CognitiveStateService.applyBktUpdate(p, true);
        assertTrue(afterCorrect > p, "Correct answer should increase mastery probability");

        double afterWrong1 = CognitiveStateService.applyBktUpdate(0.75, false);
        double afterWrong2 = CognitiveStateService.applyBktUpdate(afterWrong1, false);
        double afterWrong3 = CognitiveStateService.applyBktUpdate(afterWrong2, false);
        assertTrue(afterWrong1 < 0.75);
        assertTrue(afterWrong3 < afterWrong1);
        assertTrue(afterWrong3 >= 0.02, "Mastery should remain bounded above 0.02");
    }

    @Test
    void fsrsLapseReducesStabilityAndIncrementsLapses() {
        CognitiveStateService.FsrsUpdate lapse = CognitiveStateService.applyFsrsUpdate(10.0, 5.0, 1, 0.70, 1);
        assertEquals(2, lapse.lapses());
        assertEquals(4.5, lapse.stability(), 0.01);
        assertEquals(5.8, lapse.difficulty(), 0.01);
    }

    @Test
    void fsrsEasyReviewGrowsStabilityAndLowersDifficulty() {
        CognitiveStateService.FsrsUpdate easy = CognitiveStateService.applyFsrsUpdate(4.0, 5.0, 0, 0.65, 4);
        assertEquals(0, easy.lapses());
        assertTrue(easy.stability() > 4.0);
        assertTrue(easy.difficulty() < 5.0);
    }

    @Test
    void fsrsRetrievabilityHandlesLongTimeDecayIntervals() {
        String now = Instant.now().toString();
        assertEquals(1.0, CognitiveStateService.computeRetrievability(3.0, now), 0.02);

        // At t = 9 * S = 27 days, R = 0.50
        String twentySevenDaysAgo = Instant.now().minus(27, ChronoUnit.DAYS).toString();
        assertEquals(0.50, CognitiveStateService.computeRetrievability(3.0, twentySevenDaysAgo), 0.03);

        // At t = 90 * S = 270 days, R = (1 + 10)^-1 = 0.0909
        String longAgo = Instant.now().minus(270, ChronoUnit.DAYS).toString();
        assertEquals(0.0909, CognitiveStateService.computeRetrievability(3.0, longAgo), 0.02);
    }
}
