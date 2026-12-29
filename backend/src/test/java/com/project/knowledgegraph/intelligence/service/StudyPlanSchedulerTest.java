package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.intelligence.service.StudyPlanScheduler.StudyBlock;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.stream.IntStream;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.summingInt;
import static org.junit.jupiter.api.Assertions.*;

class StudyPlanSchedulerTest {

    @Test
    void conceptLongerThanADaySplitsIntoPartsStartingOnDayOne() {
        assertEquals(List.of(
                new StudyBlock(0, 1, 3, 1, 30),
                new StudyBlock(0, 2, 3, 2, 30),
                new StudyBlock(0, 3, 3, 3, 15),
                new StudyBlock(1, 1, 1, 4, 10)
        ), StudyPlanScheduler.schedule(List.of(75, 10), 7, 30));
    }

    @Test
    void itemsSpreadEvenlyOverAllDaysInsteadOfFrontLoading() {
        assertEquals(Map.of(1, 30, 2, 30, 3, 30, 4, 30, 5, 30),
                minutesPerDay(StudyPlanScheduler.schedule(Collections.nCopies(10, 15), 5, 120)));
        assertEquals(7, minutesPerDay(StudyPlanScheduler.schedule(Collections.nCopies(10, 15), 7, 120)).size());
    }

    @Test
    void deficitIsUnscheduledInsteadOfPiledOntoTheLastDay() {
        List<StudyBlock> blocks = StudyPlanScheduler.schedule(List.of(60, 60, 60, 60), 3, 60);
        assertEquals(Map.of(1, 60, 2, 60, 3, 60), minutesPerDay(blocks));
        assertEquals(new StudyBlock(3, 1, 1, StudyPlanScheduler.UNSCHEDULED_DAY, 60), blocks.get(3));
    }

    @Test
    void shortConceptsAreSplitOnlyWhenThatAvoidsAFalseDeficit() {
        List<StudyBlock> tight = StudyPlanScheduler.schedule(List.of(20, 20, 20), 2, 30);
        assertTrue(tight.stream().allMatch(StudyBlock::scheduled));
        assertEquals(Map.of(1, 30, 2, 30), minutesPerDay(tight));

        List<StudyBlock> relaxed = StudyPlanScheduler.schedule(List.of(20, 20, 20), 3, 30);
        assertTrue(relaxed.stream().allMatch(b -> b.partCount() == 1));
    }

    @Test
    void invariantsHoldForArbitraryPlans() {
        Random random = new Random(42);
        for (int run = 0; run < 5_000; run++) {
            int days = 1 + random.nextInt(14);
            int budget = 15 + random.nextInt(120);
            List<Integer> durations = IntStream.range(0, random.nextInt(26)).mapToObj(i -> 10 + random.nextInt(160)).toList();
            List<StudyBlock> blocks = StudyPlanScheduler.schedule(durations, days, budget);
            String input = durations + " days=" + days + " budget=" + budget;

            Map<Integer, Integer> perConcept = blocks.stream()
                    .collect(groupingBy(StudyBlock::conceptIndex, summingInt(StudyBlock::minutes)));
            for (int i = 0; i < durations.size(); i++) {
                assertEquals(durations.get(i), perConcept.get(i), "no minutes lost: " + input);
            }

            Map<Integer, Integer> perDay = minutesPerDay(blocks);
            assertTrue(perDay.values().stream().allMatch(m -> m <= budget), "budget respected: " + input);
            assertEquals(IntStream.rangeClosed(1, perDay.size()).boxed().toList(), List.copyOf(perDay.keySet()), "no empty day: " + input);
            assertTrue(perDay.size() <= days, "deadline respected: " + input);

            List<Integer> dayOrder = blocks.stream().map(b -> b.scheduled() ? b.day() : Integer.MAX_VALUE).toList();
            assertEquals(dayOrder.stream().sorted().toList(), dayOrder, "order preserved: " + input);

            // Capacity left unused in an over-capacity plan is only what the minimum block length forces.
            if (blocks.stream().anyMatch(b -> !b.scheduled())) {
                assertEquals(days, perDay.size(), input);
                assertTrue(perDay.values().stream().allMatch(m -> m > budget - 10), "days filled before deficit: " + input);
            }
        }
    }

    private static Map<Integer, Integer> minutesPerDay(List<StudyBlock> blocks) {
        return blocks.stream().filter(StudyBlock::scheduled)
                .collect(groupingBy(StudyBlock::day, TreeMap::new, summingInt(StudyBlock::minutes)));
    }
}
