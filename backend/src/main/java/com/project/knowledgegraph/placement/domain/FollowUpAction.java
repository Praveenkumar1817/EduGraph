package com.project.knowledgegraph.placement.domain;

/** Why the interviewer asks again. */
public enum FollowUpAction {
    /** Nothing was said about a point */
    PROBE,
    /** A point was only touched on */
    CLARIFY,
    /** A statement contradicts the reference */
    COUNTEREXAMPLE
}
