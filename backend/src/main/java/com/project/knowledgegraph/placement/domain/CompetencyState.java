package com.project.knowledgegraph.placement.domain;

/** What the evidence says. It is never a probability of passing an interview. */
public enum CompetencyState {
    INSUFFICIENT_EVIDENCE, DEVELOPING, DEMONSTRATED, CONSISTENTLY_DEMONSTRATED;

    public boolean demonstrated() {
        return compareTo(DEMONSTRATED) >= 0;
    }
}
