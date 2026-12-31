package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.placement.domain.CompetencyState;
import com.project.knowledgegraph.placement.domain.Dimension;
import com.project.knowledgegraph.placement.domain.Level;

import java.time.Duration;
import java.time.Instant;

/**
 * Every number that decides what evidence means, in one place. Estimates, readiness, the interviewer and the planner
 * all ask here, so they cannot disagree.
 */
public final class EvidencePolicy {

    /** Below this, nothing is claimed about an ability: a single answer can be luck or a bad day. */
    public static final double MIN_EVIDENCE = 1.5;
    /** From here on it can be called consistent, if it also comes from different days. */
    public static final double CONSISTENT_EVIDENCE = 3.5;
    public static final int CONSISTENT_DAYS = 2;

    public static final double DEMONSTRATED_ABILITY = 0.65;
    public static final double CONSISTENT_ABILITY = 0.75;

    /** From this score on, a thread shows an ability; up to LOW it shows a gap. */
    public static final double SUCCESS = 0.60;
    public static final double STRONG = 0.75;
    public static final double LOW = 0.40;

    /** Evidence loses half of its weight in this time. */
    private static final double HALF_LIFE_DAYS = 90;

    /** What role drills and teach-backs weigh: they are graded by what was restated, not by how a question was handled. */
    public static final double OTHER_ACTIVITY_CERTAINTY = 0.6;

    /** How much a mastery from the knowledge model weighs as an assumption, compared with one observation. */
    public static final double KNOWLEDGE_WEIGHT = 1.0;

    private EvidencePolicy() {}

    /** To succeed at something hard says more than to succeed at something easy, and to fail at something easy says more. */
    public static double weight(Level level, double score) {
        double success = switch (level) { case FOUNDATIONAL -> 0.7; case INTERMEDIATE -> 1.0; case ADVANCED -> 1.3; case EXPERT -> 1.5; };
        double failure = switch (level) { case FOUNDATIONAL -> 1.3; case INTERMEDIATE -> 1.0; case ADVANCED -> 0.7; case EXPERT -> 0.5; };
        return score * success + (1 - score) * failure;
    }

    public static double recency(Instant observedAt, Instant now) {
        double days = Math.max(0, Duration.between(observedAt, now).toHours() / 24.0);
        return Math.pow(0.5, days / HALF_LIFE_DAYS);
    }

    /** From the amount of evidence alone: a clear failure is as certain as a clear success. */
    public static double confidence(double evidence) {
        return evidence / (evidence + 2);
    }

    /**
     * The level at which an ability has to be shown for a job. There are no tasks of the expert level for most subjects,
     * and stories and projects have no harder version, so these are not held against anybody.
     */
    public static Level required(Level target, Dimension dimension) {
        Level reachable = target == Level.EXPERT ? Level.ADVANCED : target;
        boolean open = dimension == Dimension.COMMUNICATION || dimension == Dimension.TIME_CONSTRAINED_PERFORMANCE;
        return open && reachable.atLeast(Level.INTERMEDIATE) ? Level.INTERMEDIATE : reachable;
    }

    /** @param shownAt the highest level with a success, or null */
    public static CompetencyState state(double evidence, double ability, int days, Level shownAt, Level required) {
        if (evidence < MIN_EVIDENCE) return CompetencyState.INSUFFICIENT_EVIDENCE;
        if (ability < DEMONSTRATED_ABILITY || shownAt == null || !shownAt.atLeast(required)) return CompetencyState.DEVELOPING;
        return evidence >= CONSISTENT_EVIDENCE && ability >= CONSISTENT_ABILITY && days >= CONSISTENT_DAYS
                ? CompetencyState.CONSISTENTLY_DEMONSTRATED : CompetencyState.DEMONSTRATED;
    }
}
