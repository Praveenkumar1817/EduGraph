package com.project.knowledgegraph.placement.domain;

/** What kind of interview round it is, with the limits that apply unless the student chooses others. */
public enum InterviewMode {
    FUNDAMENTALS("Technical fundamentals", 10, 30),
    DSA("Coding", 6, 60),
    DEBUGGING("Debugging", 8, 40),
    SYSTEM_DESIGN("System design", 7, 45),
    PROJECT("Project deep-dive", 8, 30),
    BEHAVIOURAL("Behavioural", 8, 30);

    private final String label;
    private final int maxTurns;
    private final int minutes;

    InterviewMode(String label, int maxTurns, int minutes) {
        this.label = label;
        this.maxTurns = maxTurns;
        this.minutes = minutes;
    }

    public String label() { return label; }
    public int maxTurns() { return maxTurns; }
    public int minutes() { return minutes; }
}
