package com.project.knowledgegraph.placement.domain;

import com.project.knowledgegraph.placement.dto.JobAnalysis;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** What a job description was found to ask for. Every analysis stays, so that a change can be traced. */
@Entity
@Table(name = "placement_jd_analyses", uniqueConstraints = @UniqueConstraint(name = "uq_placement_analysis_version", columnNames = {"opportunity_id", "version"}))
public class PlacementAnalysis {

    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "opportunity_id", nullable = false)
    private UUID opportunityId;

    // Only here for the foreign key
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "opportunity_id", insertable = false, updatable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private PlacementOpportunity opportunity;

    @Column(nullable = false)
    private int version;

    /** Of title and text, to recognise that nothing changed */
    @Column(name = "source_hash", nullable = false, length = 64)
    private String sourceHash;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "result_json", nullable = false, columnDefinition = "jsonb")
    private JobAnalysis result;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected PlacementAnalysis() {}

    public PlacementAnalysis(UUID opportunityId, int version, String sourceHash, JobAnalysis result) {
        this.opportunityId = opportunityId;
        this.version = version;
        this.sourceHash = sourceHash;
        this.result = result;
    }

    public UUID getId() { return id; }
    public UUID getOpportunityId() { return opportunityId; }
    public int getVersion() { return version; }
    public String getSourceHash() { return sourceHash; }
    public JobAnalysis getResult() { return result; }
    public Instant getCreatedAt() { return createdAt; }
}
