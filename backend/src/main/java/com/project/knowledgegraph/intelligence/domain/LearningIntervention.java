package com.project.knowledgegraph.intelligence.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "learning_interventions", indexes = {
        @Index(name = "idx_interventions_user", columnList = "userId,status"),
        @Index(name = "idx_interventions_concept", columnList = "userId,conceptId")
})
public class LearningIntervention {

    @Id
    @Column(length = 64)
    private String id = UUID.randomUUID().toString();

    @Column(nullable = false, length = 64)
    private String userId;

    @Column(length = 64)
    private String workflowId;

    @Column(length = 64)
    private String planItemId;

    @Column(nullable = false, length = 64)
    private String conceptId;

    @Column(nullable = false, length = 200)
    private String conceptName;

    @Column(nullable = false, length = 48)
    private String interventionType;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String objective;

    @Column(columnDefinition = "TEXT")
    private String strategyReason;

    @Column(columnDefinition = "TEXT")
    private String contentSummary;

    @Column(columnDefinition = "TEXT")
    private String citationsJson;

    /** Answer key of the follow-up assessment; null for rows created before it was recorded. */
    @JsonIgnore
    @Column(columnDefinition = "TEXT")
    private String answerKeyJson;

    @Column(nullable = false)
    private double baselineMastery = 0.20;

    @Column(nullable = false)
    private double baselineRetrievability = 1.0;

    @Column(nullable = false, length = 24)
    private String status = "EXECUTED";

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    private Instant executedAt = Instant.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getWorkflowId() { return workflowId; }
    public void setWorkflowId(String workflowId) { this.workflowId = workflowId; }
    public String getPlanItemId() { return planItemId; }
    public void setPlanItemId(String planItemId) { this.planItemId = planItemId; }
    public String getConceptId() { return conceptId; }
    public void setConceptId(String conceptId) { this.conceptId = conceptId; }
    public String getConceptName() { return conceptName; }
    public void setConceptName(String conceptName) { this.conceptName = conceptName; }
    public String getInterventionType() { return interventionType; }
    public void setInterventionType(String interventionType) { this.interventionType = interventionType; }
    public String getObjective() { return objective; }
    public void setObjective(String objective) { this.objective = objective; }
    public String getStrategyReason() { return strategyReason; }
    public void setStrategyReason(String strategyReason) { this.strategyReason = strategyReason; }
    public String getContentSummary() { return contentSummary; }
    public void setContentSummary(String contentSummary) { this.contentSummary = contentSummary; }
    public String getCitationsJson() { return citationsJson; }
    public void setCitationsJson(String citationsJson) { this.citationsJson = citationsJson; }
    public String getAnswerKeyJson() { return answerKeyJson; }
    public void setAnswerKeyJson(String answerKeyJson) { this.answerKeyJson = answerKeyJson; }
    public double getBaselineMastery() { return baselineMastery; }
    public void setBaselineMastery(double baselineMastery) { this.baselineMastery = baselineMastery; }
    public double getBaselineRetrievability() { return baselineRetrievability; }
    public void setBaselineRetrievability(double baselineRetrievability) { this.baselineRetrievability = baselineRetrievability; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExecutedAt() { return executedAt; }
    public void setExecutedAt(Instant executedAt) { this.executedAt = executedAt; }
}
