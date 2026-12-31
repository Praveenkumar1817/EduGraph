package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.placement.domain.CompetencyState;
import com.project.knowledgegraph.placement.domain.Dimension;
import com.project.knowledgegraph.placement.domain.Level;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Estimates what a student can do from what they did. Pure: the same evidence always gives the same estimate. */
public final class CompetencyEstimator {

    private CompetencyEstimator() {}

    public enum Source { ADAPTIVE_INTERVIEW, ROLE_DRILL, TEACH_BACK }

    /** @param independent whether it shows something that was not known from an earlier observation */
    public record Observation(Dimension dimension, Level level, double score, double certainty, boolean independent, Instant observedAt, Source source) {}

    /**
     * @param ability    0 to 1, null without evidence
     * @param confidence 0 to 1: how much evidence there is, whatever it says
     * @param shownAt    the highest level with a success, or null
     */
    public record DimensionEstimate(
            Dimension dimension, CompetencyState state, Double ability, double confidence, int observations, Level shownAt, Level required, Instant lastObservedAt) {}

    /** @param reason how the state comes about, for the student */
    public record Estimate(CompetencyState state, String reason, Double ability, double confidence, int observations, int practice,
                           List<DimensionEstimate> dimensions, Instant lastObservedAt) {

        public DimensionEstimate dimension(Dimension d) {
            return dimensions.stream().filter(e -> e.dimension() == d).findFirst().orElse(null);
        }
    }

    /**
     * @param dimensions         the abilities that belong to the competency
     * @param mastery            average mastery of its concepts from the knowledge model, or null. It only shifts the
     *                           estimate of conceptual understanding, and never counts as evidence.
     * @param openMisconceptions of its concepts; while one is open, nothing is called demonstrated
     */
    public static Estimate estimate(Collection<Dimension> dimensions, Collection<Observation> observations, Double mastery, int openMisconceptions, Level target, Instant now) {
        Map<Dimension, List<Observation>> byDimension = new EnumMap<>(Dimension.class);
        observations.stream().filter(Observation::independent).filter(o -> dimensions.contains(o.dimension()))
                .forEach(o -> byDimension.computeIfAbsent(o.dimension(), d -> new java.util.ArrayList<>()).add(o));
        List<DimensionEstimate> estimates = dimensions.stream()
                .map(d -> estimate(d, byDimension.getOrDefault(d, List.of()), d == Dimension.CONCEPTUAL_UNDERSTANDING ? mastery : null, target, now)).toList();

        List<DimensionEstimate> judged = estimates.stream().filter(e -> e.state() != CompetencyState.INSUFFICIENT_EVIDENCE).toList();
        List<DimensionEstimate> seen = estimates.stream().filter(e -> e.observations() > 0).toList();
        long demonstrated = judged.stream().filter(e -> e.state().demonstrated()).count();
        int needed = Math.max(1, (dimensions.size() + 1) / 2);
        CompetencyState state;
        String reason;
        List<DimensionEstimate> weak = judged.stream().filter(e -> !e.state().demonstrated()).toList();
        if (judged.isEmpty()) {
            state = CompetencyState.INSUFFICIENT_EVIDENCE;
            reason = seen.isEmpty() ? "Nothing has been shown yet." : "There are too few observations to say anything reliable.";
        } else if (!weak.isEmpty()) {
            state = CompetencyState.DEVELOPING;
            reason = "Not yet reliable: " + names(weak) + "." + below(weak);
        } else if (demonstrated < needed) {
            state = CompetencyState.DEVELOPING;
            reason = "Shown so far: " + names(judged) + ". At least " + needed + " of " + dimensions.size() + " abilities are needed.";
        } else if (judged.size() == dimensions.size() && judged.stream().allMatch(e -> e.state() == CompetencyState.CONSISTENTLY_DEMONSTRATED)) {
            state = CompetencyState.CONSISTENTLY_DEMONSTRATED;
            reason = "Shown repeatedly and on different days in every ability.";
        } else {
            state = CompetencyState.DEMONSTRATED;
            reason = "Shown: " + names(judged) + "." + (judged.size() < dimensions.size()
                    ? " Not yet shown: " + names(estimates.stream().filter(e -> !judged.contains(e)).toList()) + "." : "");
        }
        if (openMisconceptions > 0 && state.demonstrated()) {
            state = CompetencyState.DEVELOPING;
            reason = "A misconception about its concepts is still open. " + reason;
        }

        double weights = seen.stream().mapToDouble(DimensionEstimate::confidence).sum();
        Double ability = seen.isEmpty() || weights == 0 ? null : seen.stream().mapToDouble(e -> e.ability() * e.confidence()).sum() / weights;
        double confidence = estimates.isEmpty() ? 0 : estimates.stream().mapToDouble(DimensionEstimate::confidence).average().orElse(0);
        return new Estimate(state, reason, ability, confidence, byDimension.values().stream().mapToInt(List::size).sum(),
                (int) observations.stream().filter(o -> !o.independent()).count(), estimates,
                observations.stream().map(Observation::observedAt).max(Comparator.naturalOrder()).orElse(null));
    }

    private static DimensionEstimate estimate(Dimension dimension, List<Observation> observations, Double mastery, Level target, Instant now) {
        double good = 1, bad = 1, evidence = 0; // without evidence, both outcomes are equally likely
        if (mastery != null) {
            good += EvidencePolicy.KNOWLEDGE_WEIGHT * (mastery - 0.5);
            bad -= EvidencePolicy.KNOWLEDGE_WEIGHT * (mastery - 0.5);
        }
        for (Observation o : observations) {
            double weight = o.certainty() * EvidencePolicy.recency(o.observedAt(), now);
            evidence += weight;
            weight *= EvidencePolicy.weight(o.level(), o.score());
            good += weight * o.score();
            bad += weight * (1 - o.score());
        }
        Double ability = observations.isEmpty() ? null : good / (good + bad);
        Level shownAt = observations.stream().filter(o -> o.score() >= EvidencePolicy.SUCCESS).map(Observation::level).max(Comparator.naturalOrder()).orElse(null);
        int days = (int) observations.stream().filter(o -> o.score() >= EvidencePolicy.SUCCESS).map(o -> o.observedAt().atZone(ZoneOffset.UTC).toLocalDate()).distinct().count();
        Level required = EvidencePolicy.required(target, dimension);
        return new DimensionEstimate(dimension,
                observations.isEmpty() ? CompetencyState.INSUFFICIENT_EVIDENCE : EvidencePolicy.state(evidence, ability, days, shownAt, required),
                ability, EvidencePolicy.confidence(evidence), observations.size(), shownAt, required,
                observations.stream().map(Observation::observedAt).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null));
    }

    private static String names(List<DimensionEstimate> estimates) {
        return String.join(", ", estimates.stream().map(e -> e.dimension().label().toLowerCase(java.util.Locale.ROOT)).toList());
    }

    private static String below(List<DimensionEstimate> weak) {
        boolean easierOnly = weak.stream().allMatch(e -> e.ability() >= EvidencePolicy.DEMONSTRATED_ABILITY);
        return easierOnly ? " It was only shown in questions below the level of this job." : "";
    }
}
