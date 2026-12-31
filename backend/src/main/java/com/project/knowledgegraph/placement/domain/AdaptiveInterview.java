package com.project.knowledgegraph.placement.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.type.SqlTypes;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** An interview whose next question depends on the answers so far. Its whole state is this row and its turns. */
@Entity
@Table(name = "adaptive_interviews", indexes = {
        @Index(name = "idx_adaptive_interviews_user", columnList = "user_id,started_at"),
        @Index(name = "idx_adaptive_interviews_opportunity", columnList = "opportunity_id,started_at")
})
public class AdaptiveInterview {

    public enum Status { ACTIVE, COMPLETED, ABANDONED }

    @Id
    private UUID id = UUID.randomUUID();

    @Version
    private Long version; // null until it is stored, which tells a new row from a known one

    @Column(name = "user_id", nullable = false, updatable = false, length = 64)
    private String userId;

    @Column(name = "opportunity_id", nullable = false, updatable = false)
    private UUID opportunityId;

    // Only here for the foreign key
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "opportunity_id", insertable = false, updatable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private PlacementOpportunity opportunity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 24)
    private InterviewMode mode;

    /** What it is about, the most important first */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "competency_ids_json", nullable = false, columnDefinition = "jsonb")
    private List<String> competencyIds;

    @Column(name = "project_id")
    private UUID projectId;

    @Enumerated(EnumType.STRING)
    @Column(name = "target_level", nullable = false, length = 16)
    private Level targetLevel;

    @Column(name = "minutes", nullable = false)
    private int minutes;

    @Column(name = "max_turns", nullable = false)
    private int maxTurns;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status = Status.ACTIVE;

    /** Why it ended, for the student */
    @Column(name = "end_reason", columnDefinition = "TEXT")
    private String endReason;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt = Instant.now();

    @Column(name = "ended_at")
    private Instant endedAt;

    protected AdaptiveInterview() {}

    public AdaptiveInterview(String userId, UUID opportunityId, InterviewMode mode, List<String> competencyIds, UUID projectId, Level targetLevel,
                             int minutes, int maxTurns) {
        this.userId = userId;
        this.opportunityId = opportunityId;
        this.mode = mode;
        this.competencyIds = List.copyOf(competencyIds);
        this.projectId = projectId;
        this.targetLevel = targetLevel;
        this.minutes = minutes;
        this.maxTurns = maxTurns;
    }

    public void end(Status status, String reason) {
        this.status = status;
        this.endReason = reason;
        this.endedAt = Instant.now();
    }

    public Instant deadline() {
        return startedAt.plus(Duration.ofMinutes(minutes));
    }

    public UUID getId() { return id; }
    public String getUserId() { return userId; }
    public UUID getOpportunityId() { return opportunityId; }
    public InterviewMode getMode() { return mode; }
    public List<String> getCompetencyIds() { return competencyIds; }
    public UUID getProjectId() { return projectId; }
    public Level getTargetLevel() { return targetLevel; }
    public int getMinutes() { return minutes; }
    public int getMaxTurns() { return maxTurns; }
    public Status getStatus() { return status; }
    public String getEndReason() { return endReason; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getEndedAt() { return endedAt; }
}
