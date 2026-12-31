package com.project.knowledgegraph.placement.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Says what changed in a preparation plan and why. Only real changes are written down. */
@Entity
@Table(name = "preparation_plan_revisions", indexes = @Index(name = "idx_preparation_revisions_opportunity", columnList = "opportunity_id,created_at"))
public class PlanRevision {

    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "opportunity_id", nullable = false, updatable = false)
    private UUID opportunityId;

    // Only here for the foreign key
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "opportunity_id", insertable = false, updatable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private PlacementOpportunity opportunity;

    @Column(nullable = false, updatable = false, columnDefinition = "TEXT")
    private String reason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "changes_json", nullable = false, updatable = false, columnDefinition = "jsonb")
    private List<String> changes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected PlanRevision() {}

    public PlanRevision(UUID opportunityId, String reason, List<String> changes) {
        this.opportunityId = opportunityId;
        this.reason = reason;
        this.changes = List.copyOf(changes);
    }

    public UUID getId() { return id; }
    public String getReason() { return reason; }
    public List<String> getChanges() { return changes; }
    public Instant getCreatedAt() { return createdAt; }
}
