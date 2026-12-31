package com.project.knowledgegraph.placement.domain;

/** The abilities that an interview can show. They are kept apart, because knowing something is not being able to use it. */
public enum Dimension {
    CONCEPTUAL_UNDERSTANDING("Conceptual understanding"),
    TECHNICAL_EXPLANATION("Technical explanation"),
    PRACTICAL_APPLICATION("Practical application"),
    PROBLEM_SOLVING("Problem solving"),
    DEBUGGING("Debugging"),
    COMPLEXITY_ANALYSIS("Complexity analysis"),
    TRADE_OFF_REASONING("Trade-off reasoning"),
    COMMUNICATION("Communication"),
    TIME_CONSTRAINED_PERFORMANCE("Performance under time pressure");

    private final String label;

    Dimension(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
