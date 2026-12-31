package com.project.knowledgegraph.intelligence.service;

import java.util.ArrayList;
import java.util.List;

/**
 * Lays an ordered list of concept durations out over the days before a deadline.
 *
 * <ul>
 *   <li>A concept longer than one day's budget becomes consecutive parts on successive days.</li>
 *   <li>Shorter concepts stay whole, unless keeping them whole would miss the deadline.</li>
 *   <li>When there is slack, load is spread over all available days instead of being front-loaded.</li>
 *   <li>Minutes that do not fit before the deadline are returned as {@link #UNSCHEDULED_DAY} blocks.</li>
 * </ul>
 * Input order (prerequisites first) is always preserved and no day exceeds the budget.
 */
public final class StudyPlanScheduler {

    public static final int UNSCHEDULED_DAY = 0;

    /** Splitting never produces a study block shorter than this. */
    private static final int MIN_BLOCK_MINUTES = 5;

    public record StudyBlock(int conceptIndex, int part, int partCount, int day, int minutes) {
        public boolean scheduled() {
            return day != UNSCHEDULED_DAY;
        }
    }

    private StudyPlanScheduler() {}

    public static List<StudyBlock> schedule(List<Integer> durations, int days, int dailyBudget) {
        if (days < 1 || dailyBudget < 2 * MIN_BLOCK_MINUTES) {
            throw new IllegalArgumentException("Need at least 1 day and " + 2 * MIN_BLOCK_MINUTES + " minutes per day");
        }
        boolean fits = daysNeeded(durations, dailyBudget) <= days;
        int minutesLeft = durations.stream().mapToInt(Integer::intValue).sum();

        List<StudyBlock> blocks = new ArrayList<>();
        int day = 1;
        int used = 0;
        for (int i = 0; i < durations.size(); i++) {
            int duration = durations.get(i);

            // Move on early once today has its even share, but only while the rest still fits by the deadline.
            if (fits && used > 0) {
                double evenShare = (used + minutesLeft) / (double) (days - day + 1);
                boolean overshoots = used + Math.min(duration, dailyBudget) / 2.0 > evenShare;
                if (overshoots && daysNeeded(durations.subList(i, durations.size()), dailyBudget) <= days - day) {
                    day++;
                    used = 0;
                }
            }

            List<int[]> parts = new ArrayList<>(); // {day, minutes}
            boolean splittable = !fits || duration > dailyBudget;
            int remaining = duration;
            while (remaining > 0 && day <= days) {
                int block = nextBlock(remaining, dailyBudget - used, splittable);
                if (block == 0) {
                    day++;
                    used = 0;
                    continue;
                }
                parts.add(new int[]{day, block});
                used += block;
                remaining -= block;
            }
            if (remaining > 0) {
                parts.add(new int[]{UNSCHEDULED_DAY, remaining});
            }
            for (int p = 0; p < parts.size(); p++) {
                blocks.add(new StudyBlock(i, p + 1, parts.size(), parts.get(p)[0], parts.get(p)[1]));
            }
            minutesLeft -= duration;
        }
        return blocks;
    }

    /** Days used when each day is filled in order and only concepts longer than a day are split. */
    private static int daysNeeded(List<Integer> durations, int dailyBudget) {
        int day = 1;
        int used = 0;
        for (int duration : durations) {
            int remaining = duration;
            while (remaining > 0) {
                int block = nextBlock(remaining, dailyBudget - used, duration > dailyBudget);
                if (block == 0) {
                    day++;
                    used = 0;
                }
                used += block;
                remaining -= block;
            }
        }
        return day;
    }

    /** Minutes to place in today's free time, or 0 if the work has to wait for the next day. */
    private static int nextBlock(int remaining, int free, boolean splittable) {
        if (remaining <= free) return remaining;
        if (!splittable) return 0;
        int block = Math.min(free, remaining - MIN_BLOCK_MINUTES);
        return block >= MIN_BLOCK_MINUTES ? block : 0;
    }
}
