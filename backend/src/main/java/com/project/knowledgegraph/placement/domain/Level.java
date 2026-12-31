package com.project.knowledgegraph.placement.domain;

/** How demanding a question is, from the easiest to the hardest. */
public enum Level {
    FOUNDATIONAL, INTERMEDIATE, ADVANCED, EXPERT;

    public Level harder() {
        return values()[Math.min(ordinal() + 1, EXPERT.ordinal())];
    }

    public Level easier() {
        return values()[Math.max(ordinal() - 1, 0)];
    }

    public boolean atLeast(Level other) {
        return compareTo(other) >= 0;
    }
}
