package com.project.knowledgegraph.intelligence.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "learning_decisions", indexes = {
        @Index(name = "idx_decisions_user", columnList = "userId,createdAt")
})
public class LearningDecision {

    @Id
    @Column(length = 64)
    private String id = UUID.randomUUID().toString();

    @Column(nullable = false, length = 64)
    private String userId;

    @Column(nullable = false, length = 64)
    private String conceptId;

    @Column(nullable = false, length = 200)
    private String conceptName;

    @Column(nullable = false, length = 48)
    private String selectedAction;

    @Column(nullable = false)
    private double expectedValueScore;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String whyThisAction;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String whyNow;

    @Column(columnDefinition = "TEXT")
    private String supportingEvidence;

    @Column(columnDefinition = "TEXT")
    private String expectedBenefit;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getConceptId() { return conceptId; }
    public void setConceptId(String conceptId) { this.conceptId = conceptId; }
    public String getConceptName() { return conceptName; }
    public void setConceptName(String conceptName) { this.conceptName = conceptName; }
    public String getSelectedAction() { return selectedAction; }
    public void setSelectedAction(String selectedAction) { this.selectedAction = selectedAction; }
    public double getExpectedValueScore() { return expectedValueScore; }
    public void setExpectedValueScore(double expectedValueScore) { this.expectedValueScore = expectedValueScore; }
    public String getWhyThisAction() { return whyThisAction; }
    public void setWhyThisAction(String whyThisAction) { this.whyThisAction = whyThisAction; }
    public String getWhyNow() { return whyNow; }
    public void setWhyNow(String whyNow) { this.whyNow = whyNow; }
    public String getSupportingEvidence() { return supportingEvidence; }
    public void setSupportingEvidence(String supportingEvidence) { this.supportingEvidence = supportingEvidence; }
    public String getExpectedBenefit() { return expectedBenefit; }
    public void setExpectedBenefit(String expectedBenefit) { this.expectedBenefit = expectedBenefit; }
    public Instant getCreatedAt() { return createdAt; }
}
