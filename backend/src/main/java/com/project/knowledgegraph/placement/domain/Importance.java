package com.project.knowledgegraph.placement.domain;

/** How much a competency matters for one job. */
public enum Importance {
    CRITICAL, IMPORTANT, SUPPORTING, OPTIONAL;

    public Importance higher() {
        return values()[Math.max(ordinal() - 1, 0)];
    }

    public Importance lower() {
        return values()[Math.min(ordinal() + 1, OPTIONAL.ordinal())];
    }

    /** Whether readiness for the job depends on it */
    public boolean required() {
        return this == CRITICAL || this == IMPORTANT;
    }
}
