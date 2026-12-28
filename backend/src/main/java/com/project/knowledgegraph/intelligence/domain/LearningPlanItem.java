package com.project.knowledgegraph.intelligence.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "learning_plan_items", indexes = {
        @Index(name = "idx_plan_items_plan", columnList = "planId,orderIndex")
})
public class LearningPlanItem {

    @Id
    @Column(length = 64)
    private String id = UUID.randomUUID().toString();

    @Column(nullable = false, length = 64)
    private String planId;

    @Column(nullable = false, length = 64)
    private String conceptId;

    @Column(nullable = false, length = 200)
    private String conceptName;

    @Column(nullable = false)
    private int orderIndex;

    @Column(nullable = false)
    private int scheduledDay = 1;

    @Column(nullable = false, length = 48)
    private String actionType;

    @Column(nullable = false)
    private int estimatedMinutes = 15;

    @Column(nullable = false, length = 32)
    private String status = "PENDING";

    @Column(columnDefinition = "TEXT")
    private String rationale;

    private Instant completedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getPlanId() { return planId; }
    public void setPlanId(String planId) { this.planId = planId; }
    public String getConceptId() { return conceptId; }
    public void setConceptId(String conceptId) { this.conceptId = conceptId; }
    public String getConceptName() { return conceptName; }
    public void setConceptName(String conceptName) { this.conceptName = conceptName; }
    public int getOrderIndex() { return orderIndex; }
    public void setOrderIndex(int orderIndex) { this.orderIndex = orderIndex; }
    public int getScheduledDay() { return scheduledDay; }
    public void setScheduledDay(int scheduledDay) { this.scheduledDay = scheduledDay; }
    public String getActionType() { return actionType; }
    public void setActionType(String actionType) { this.actionType = actionType; }
    public int getEstimatedMinutes() { return estimatedMinutes; }
    public void setEstimatedMinutes(int estimatedMinutes) { this.estimatedMinutes = estimatedMinutes; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getRationale() { return rationale; }
    public void setRationale(String rationale) { this.rationale = rationale; }
    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant completedAt) { this.completedAt = completedAt; }
}
