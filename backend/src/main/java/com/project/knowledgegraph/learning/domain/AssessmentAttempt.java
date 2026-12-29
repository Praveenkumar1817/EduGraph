package com.project.knowledgegraph.learning.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** One micro-quiz handed to one user, together with its answer key. It can be graded once. */
@Entity
@Table(name = "assessment_attempts", indexes = {
        @Index(name = "idx_attempts_user", columnList = "userId,conceptId")
})
public class AssessmentAttempt {

    @Id
    @Column(length = 64)
    private String id = UUID.randomUUID().toString();

    @Column(nullable = false, length = 64)
    private String userId;

    @Column(nullable = false, length = 64)
    private String conceptId;

    @Column(columnDefinition = "TEXT")
    private String answerKeyJson;

    private Double score;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    /** Null until graded. */
    private Instant gradedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getConceptId() { return conceptId; }
    public void setConceptId(String conceptId) { this.conceptId = conceptId; }
    public String getAnswerKeyJson() { return answerKeyJson; }
    public void setAnswerKeyJson(String answerKeyJson) { this.answerKeyJson = answerKeyJson; }
    public Double getScore() { return score; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getGradedAt() { return gradedAt; }
}
