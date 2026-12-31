package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.placement.domain.AdaptiveTurn;
import com.project.knowledgegraph.placement.domain.Dimension;
import com.project.knowledgegraph.placement.domain.FollowUpAction;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.CriterionResult;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.Status;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.Verdict;
import com.project.knowledgegraph.placement.dto.InterviewTask;
import com.project.knowledgegraph.placement.dto.InterviewTask.Criterion;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What a question and its follow-ups showed together. They are one observation, because each follow-up leads towards the
 * answer; something that only came with help counts less than what came by itself.
 */
public final class ThreadOutcome {

    static final double WITH_HELP = 0.75;
    static final double TOUCHED_ON = 0.5;
    static final double AFTER_CONTRADICTION = 0.6;
    /** An answer that could not be compared with the reference says little about the student. */
    static final double UNSUPPORTED_CERTAINTY = 0.35;
    /** An essential point that was missing, but that the interviewer never got to ask for */
    private static final double NOT_ASKED = 0.5;

    /** @param score null if it says nothing about the student */
    public record CriterionOutcome(Criterion criterion, Status status, Double score, double weight, boolean probed, String sentence, String note, boolean contradictedBefore) {}

    public record DimensionScore(Dimension dimension, double score, double certainty) {}

    private final InterviewTask task;
    private final List<CriterionOutcome> criteria;
    private final boolean judgeable;
    private final int withoutProgress;

    private ThreadOutcome(InterviewTask task, List<CriterionOutcome> criteria, boolean judgeable, int withoutProgress) {
        this.task = task;
        this.criteria = criteria;
        this.judgeable = judgeable;
        this.withoutProgress = withoutProgress;
    }

    /** @param turns of one thread in their order; those without an answer are left out */
    public static ThreadOutcome of(List<AdaptiveTurn> turns) {
        InterviewTask task = turns.get(0).getTask();
        List<AdaptiveTurn> answered = turns.stream().filter(AdaptiveTurn::answered).toList();
        Map<String, Criterion> known = new LinkedHashMap<>();
        task.criteria().forEach(c -> known.put(c.id(), c));
        Map<String, CriterionResult> best = new LinkedHashMap<>();
        Map<String, Integer> reached = new LinkedHashMap<>();
        java.util.Set<String> contradicted = new java.util.HashSet<>();
        int withoutProgress = 0;
        for (int n = 0; n < answered.size(); n++) {
            boolean progress = false;
            for (CriterionResult r : answered.get(n).getEvaluation().criteria()) {
                if (!known.containsKey(r.id())) continue;
                CriterionResult before = best.get(r.id());
                boolean retraction = r.status() == Status.CONTRADICTED && before != null && before.status() != Status.CONTRADICTED;
                if (r.status() == Status.CONTRADICTED) contradicted.add(r.id());
                boolean better = before == null || rank(r.status()) > rank(before.status());
                if (better || retraction) {
                    best.put(r.id(), r);
                    reached.put(r.id(), n);
                }
                progress |= better && rank(r.status()) >= rank(Status.PARTIAL);
            }
            withoutProgress = progress ? 0 : withoutProgress + 1;
        }
        java.util.Set<String> probed = new java.util.HashSet<>(answered.stream().map(AdaptiveTurn::getCriterionId).filter(Objects::nonNull).toList());
        List<CriterionOutcome> outcomes = new ArrayList<>();
        for (Criterion c : task.criteria()) {
            CriterionResult r = best.get(c.id());
            Status status = r == null ? Status.UNVERIFIED : r.status();
            boolean helped = reached.getOrDefault(c.id(), 0) > 0;
            boolean wasWrong = contradicted.contains(c.id());
            Double score = switch (status) {
                case MET -> wasWrong ? AFTER_CONTRADICTION : helped ? WITH_HELP : 1.0;
                case PARTIAL -> wasWrong ? TOUCHED_ON * AFTER_CONTRADICTION : TOUCHED_ON;
                case CONTRADICTED -> 0.0;
                case NOT_SHOWN -> c.core() || probed.contains(c.id()) ? 0.0 : null; // nobody has to mention everything
                case UNVERIFIED -> null;
            };
            double weight = status == Status.NOT_SHOWN && !probed.contains(c.id()) ? NOT_ASKED : c.core() ? 1.0 : 0.5;
            outcomes.add(new CriterionOutcome(c, status, score, weight, probed.contains(c.id()), r == null ? null : r.sentence(), r == null ? null : r.note(), wasWrong));
        }
        boolean judgeable = answered.stream().map(AdaptiveTurn::getEvaluation).anyMatch(e -> e.declined() || (e.verdict() != Verdict.UNSUPPORTED && e.verdict() != Verdict.UNCLEAR));
        return new ThreadOutcome(task, outcomes, judgeable, withoutProgress);
    }

    private static int rank(Status status) {
        return switch (status) { case NOT_SHOWN, CONTRADICTED -> 0; case UNVERIFIED -> 1; case PARTIAL -> 2; case MET -> 3; };
    }

    public InterviewTask task() { return task; }

    public List<CriterionOutcome> criteria() { return criteria; }

    /** How many answers in a row, up to the last one, added nothing */
    public int withoutProgress() { return withoutProgress; }

    /** 0 to 1, or null if nothing could be judged */
    public Double score() {
        return average(criteria);
    }

    public boolean complete() {
        return criteria.stream().filter(c -> c.criterion().core()).allMatch(c -> c.status() == Status.MET);
    }

    public boolean contradicted() {
        return criteria.stream().anyMatch(c -> c.status() == Status.CONTRADICTED);
    }

    /** What the student could not say, although it is essential */
    public List<CriterionOutcome> unresolved() {
        return criteria.stream().filter(c -> c.criterion().core() && c.score() != null && c.score() < TOUCHED_ON).toList();
    }

    public List<DimensionScore> dimensions() {
        Map<Dimension, List<CriterionOutcome>> byDimension = new EnumMap<>(Dimension.class);
        criteria.stream().filter(c -> c.score() != null).forEach(c -> byDimension.computeIfAbsent(c.criterion().dimension(), d -> new ArrayList<>()).add(c));
        return byDimension.entrySet().stream().map(e -> new DimensionScore(e.getKey(), average(e.getValue()),
                judgeable ? Math.min(1, e.getValue().stream().mapToDouble(CriterionOutcome::weight).sum()) : UNSUPPORTED_CERTAINTY)).toList();
    }

    private static Double average(List<CriterionOutcome> criteria) {
        double weights = 0, sum = 0;
        for (CriterionOutcome c : criteria) {
            if (c.score() == null) continue;
            weights += c.weight();
            sum += c.weight() * c.score();
        }
        return weights == 0 ? null : sum / weights;
    }

    /** The score of the first answer alone, which is what the knowledge model learns from. Null if nothing could be judged. */
    public static Double unaided(AdaptiveTurn opening) {
        AnswerEvaluation e = opening.getEvaluation();
        if (e == null || (!e.declined() && (e.verdict() == Verdict.UNSUPPORTED || e.verdict() == Verdict.UNCLEAR))) return null;
        Double score = of(List.of(opening)).score();
        return score == null ? null : e.contradictions().isEmpty() ? score : Math.min(score, 0.5);
    }

    static boolean isCounterexample(AdaptiveTurn turn) {
        return turn.getAction() == FollowUpAction.COUNTEREXAMPLE;
    }
}
