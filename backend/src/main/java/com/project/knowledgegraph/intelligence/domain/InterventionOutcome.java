package com.project.knowledgegraph.intelligence.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "intervention_outcomes", indexes = {
        @Index(name = "idx_outcomes_intervention", columnList = "interventionId"),
        @Index(name = "idx_outcomes_user", columnList = "userId,evaluatedAt")
})
public class InterventionOutcome {

    @Id
    @Column(length = 64)
    private String id = UUID.randomUUID().toString();

    @Column(nullable = false, length = 64)
    private String interventionId;

    @Column(nullable = false, length = 64)
    private String userId;

    @Column(nullable = false, length = 64)
    private String conceptId;

    @Column(nullable = false)
    private double postMastery;

    @Column(nullable = false)
    private double postRetrievability;

    @Column(nullable = false)
    private double assessmentScore;

    @Column(nullable = false)
    private double masteryDelta;

    @Column(nullable = false, length = 32)
    private String outcomeStatus;

    @Column(columnDefinition = "TEXT")
    private String evaluationSummary;

    @Column(length = 64)
    private String nextActionRecommended;

    @Column(nullable = false, updatable = false)
    private Instant evaluatedAt = Instant.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getInterventionId() { return interventionId; }
    public void setInterventionId(String interventionId) { this.interventionId = interventionId; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getConceptId() { return conceptId; }
    public void setConceptId(String conceptId) { this.conceptId = conceptId; }
    public double getPostMastery() { return postMastery; }
    public void setPostMastery(double postMastery) { this.postMastery = postMastery; }
    public double getPostRetrievability() { return postRetrievability; }
    public void setPostRetrievability(double postRetrievability) { this.postRetrievability = postRetrievability; }
    public double getAssessmentScore() { return assessmentScore; }
    public void setAssessmentScore(double assessmentScore) { this.assessmentScore = assessmentScore; }
    public double getMasteryDelta() { return masteryDelta; }
    public void setMasteryDelta(double masteryDelta) { this.masteryDelta = masteryDelta; }
    public String getOutcomeStatus() { return outcomeStatus; }
    public void setOutcomeStatus(String outcomeStatus) { this.outcomeStatus = outcomeStatus; }
    public String getEvaluationSummary() { return evaluationSummary; }
    public void setEvaluationSummary(String evaluationSummary) { this.evaluationSummary = evaluationSummary; }
    public String getNextActionRecommended() { return nextActionRecommended; }
    public void setNextActionRecommended(String nextActionRecommended) { this.nextActionRecommended = nextActionRecommended; }
    public Instant getEvaluatedAt() { return evaluatedAt; }
}
