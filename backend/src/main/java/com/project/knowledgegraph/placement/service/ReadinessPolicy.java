package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.placement.domain.CompetencyState;
import com.project.knowledgegraph.placement.domain.Importance;
import com.project.knowledgegraph.placement.service.CompetencyEstimator.Estimate;

import java.util.List;

/** Whether what a job requires has been demonstrated. It is a statement about evidence, not a prediction. */
public final class ReadinessPolicy {

    /** For less than this share of the requirements, evidence says nothing about the job as a whole. */
    static final double MIN_COVERED = 0.5;
    static final double MOST = 0.8;

    private ReadinessPolicy() {}

    public record Item(String competencyId, String name, Importance importance, Estimate estimate) {}

    /**
     * @param demonstrated of the required competencies
     * @param open         required competencies that still need work or evidence, the most important first
     */
    public record Readiness(CompetencyState state, String reason, int demonstrated, int assessed, int required, List<String> open) {}

    /** @param items the most important first */
    public static Readiness assess(List<Item> items) {
        List<Item> required = items.stream().filter(i -> i.importance().required()).toList();
        if (required.isEmpty()) required = items; // a description without clear requirements
        int assessed = (int) required.stream().filter(i -> i.estimate().state() != CompetencyState.INSUFFICIENT_EVIDENCE).count();
        int demonstrated = (int) required.stream().filter(i -> i.estimate().state().demonstrated()).count();
        List<String> open = required.stream().filter(i -> !i.estimate().state().demonstrated()).map(Item::name).toList();
        boolean critical = required.stream().filter(i -> i.importance() == Importance.CRITICAL).allMatch(i -> i.estimate().state().demonstrated());

        CompetencyState state;
        String reason;
        if (required.isEmpty() || assessed < Math.max(1, Math.ceil(MIN_COVERED * required.size()))) {
            state = CompetencyState.INSUFFICIENT_EVIDENCE;
            reason = assessed == 0 ? "None of the requirements has been assessed in enough interviews yet."
                    : "Only " + assessed + " of " + required.size() + " requirements have enough evidence to say something about the job.";
        } else if (critical && required.stream().allMatch(i -> i.estimate().state() == CompetencyState.CONSISTENTLY_DEMONSTRATED)) {
            state = CompetencyState.CONSISTENTLY_DEMONSTRATED;
            reason = "Every requirement was shown repeatedly and on different days.";
        } else if (critical && demonstrated >= MOST * required.size()) {
            state = CompetencyState.DEMONSTRATED;
            reason = demonstrated + " of " + required.size() + " requirements are demonstrated, including all critical ones.";
        } else {
            state = CompetencyState.DEVELOPING;
            reason = demonstrated + " of " + required.size() + " requirements are demonstrated."
                    + (critical ? "" : " A critical one is still open.");
        }
        return new Readiness(state, reason, demonstrated, assessed, required.size(), open);
    }
}
