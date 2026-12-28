package com.project.knowledgegraph.intelligence.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "learning_plans", indexes = {
        @Index(name = "idx_learning_plans_goal", columnList = "goalId"),
        @Index(name = "idx_learning_plans_user", columnList = "userId,status")
})
public class LearningPlan {

    @Id
    @Column(length = 64)
    private String id = UUID.randomUUID().toString();

    @Column(nullable = false, length = 64)
    private String goalId;

    @Column(nullable = false, length = 64)
    private String userId;

    @Column(nullable = false)
    private int version = 1;

    @Column(nullable = false, length = 32)
    private String status = "DRAFT";

    @Column(nullable = false)
    private int totalEstimatedMinutes = 0;

    @Column(columnDefinition = "TEXT")
    private String rationale;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.id == null) this.id = UUID.randomUUID().toString();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getGoalId() { return goalId; }
    public void setGoalId(String goalId) { this.goalId = goalId; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public int getTotalEstimatedMinutes() { return totalEstimatedMinutes; }
    public void setTotalEstimatedMinutes(int totalEstimatedMinutes) { this.totalEstimatedMinutes = totalEstimatedMinutes; }
    public String getRationale() { return rationale; }
    public void setRationale(String rationale) { this.rationale = rationale; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
