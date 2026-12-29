package com.project.knowledgegraph.learning.dto;

/**
 * What is known about one student and one concept, as stored.
 *
 * @param lastReviewedAt ISO-8601, null if the concept was never reviewed
 */
public record ConceptLearningState(Double pMastery, Double stability, String lastReviewedAt, Status learningState) {

    public enum Status {
        /** At least one observation of the student. */
        REVIEWED,
        /** There is a state, but it holds an initial assumption or a mark from before reviews were recorded. */
        UNREVIEWED,
        /** There is no state, or the caller is not known. */
        UNKNOWN
    }

    public static final ConceptLearningState UNKNOWN = new ConceptLearningState(null, null, null, Status.UNKNOWN);
}
