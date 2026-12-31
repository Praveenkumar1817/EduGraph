package com.project.knowledgegraph.interview.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A mock interview for one role. Once stored, it is only changed by the update queries of its repository, which cannot
 * overwrite what a parallel request changed.
 */
@Entity
@Table(name = "interview_sessions", indexes = @Index(name = "idx_interview_sessions_user", columnList = "user_id,created_at"))
public class InterviewSession {

    public enum Status { ACTIVE, COMPLETED, ABANDONED }

    @Id
    private UUID id = UUID.randomUUID();

    @Column(nullable = false, length = 64)
    private String userId;

    @Column(nullable = false, length = 64)
    private String roleId;

    @Column(length = 120)
    private String targetCompany;

    /** Names of the concepts the student chose, or null if the weakest prerequisites come first. */
    @Column(columnDefinition = "TEXT")
    private String focusArea;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "focus_concept_ids_json", nullable = false, columnDefinition = "jsonb")
    private List<String> focusConceptIds = List.of();

    @Column(nullable = false)
    private int questionCount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status = Status.ACTIVE;

    /** Null as long as nothing about the role can be assessed. */
    private Double initialReadinessPct;
    private Double currentReadinessPct;

    @Column(length = 64)
    private String linkedGoalId;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(nullable = false)
    private Instant updatedAt = createdAt;

    protected InterviewSession() {}

    public InterviewSession(String userId, String roleId, String targetCompany, String focusArea,
                            List<String> focusConceptIds, int questionCount, Double readinessPct) {
        this.userId = userId;
        this.roleId = roleId;
        this.targetCompany = targetCompany;
        this.focusArea = focusArea;
        this.focusConceptIds = List.copyOf(focusConceptIds);
        this.questionCount = questionCount;
        this.initialReadinessPct = readinessPct;
        this.currentReadinessPct = readinessPct;
    }

    public UUID getId() { return id; }
    public String getUserId() { return userId; }
    public String getRoleId() { return roleId; }
    public String getTargetCompany() { return targetCompany; }
    public String getFocusArea() { return focusArea; }
    public List<String> getFocusConceptIds() { return focusConceptIds; }
    public int getQuestionCount() { return questionCount; }
    public Status getStatus() { return status; }
    public Double getInitialReadinessPct() { return initialReadinessPct; }
    public Double getCurrentReadinessPct() { return currentReadinessPct; }
    public String getLinkedGoalId() { return linkedGoalId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
