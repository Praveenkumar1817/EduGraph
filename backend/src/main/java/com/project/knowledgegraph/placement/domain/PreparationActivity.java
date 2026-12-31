package com.project.knowledgegraph.placement.domain;

import com.project.knowledgegraph.placement.service.PreparationPlanner.Proposal;
import jakarta.persistence.*;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One step of the preparation for a job, with the reasons for it. */
@Entity
@Table(name = "preparation_activities", indexes = @Index(name = "idx_preparation_activities_opportunity", columnList = "opportunity_id,status,position"))
public class PreparationActivity {

    public enum Type {
        STUDY_CONCEPT, REVISE_CONCEPT, FEYNMAN_EXPLANATION, REVISIT_MISCONCEPTION, ADD_MATERIAL,
        CODING_PROBLEM, DEBUGGING, INTERVIEW_QUESTION, SYSTEM_DESIGN, MOCK_INTERVIEW;

        /** Whether an interview does it, which then completes it */
        public boolean practice() {
            return compareTo(CODING_PROBLEM) >= 0;
        }
    }

    public enum Status { PLANNED, COMPLETED, SUPERSEDED }

    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "opportunity_id", nullable = false, updatable = false)
    private UUID opportunityId;

    // Only here for the foreign key
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "opportunity_id", insertable = false, updatable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private PlacementOpportunity opportunity;

    /** Says what it is for, so that a new plan recognises an activity that it still wants */
    @Column(name = "activity_key", nullable = false, updatable = false, length = 300)
    private String key;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 32)
    private Type type;

    @Column(nullable = false, length = 300)
    private String title;

    @Column(name = "competency_id", length = 64)
    private String competencyId;

    @Column(name = "competency_name", length = 200)
    private String competencyName;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private Dimension dimension;

    @Enumerated(EnumType.STRING)
    @Column(length = 24)
    private InterviewMode mode;

    @Column(name = "concept_id", length = 64)
    private String conceptId;

    @Column(name = "concept_name", length = 250)
    private String conceptName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Importance importance;

    /** Why it was chosen */
    @Column(nullable = false, columnDefinition = "TEXT")
    private String reason;

    /** What was known about the student when it was chosen */
    @Column(nullable = false, columnDefinition = "TEXT")
    private String evidence;

    /** What it builds on, or null */
    @Column(columnDefinition = "TEXT")
    private String prerequisite;

    /** What completing it would show */
    @Column(nullable = false, columnDefinition = "TEXT")
    private String demonstrates;

    @Column(nullable = false)
    private int minutes;

    @Column(name = "scheduled_for")
    private LocalDate scheduledFor;

    @Column(nullable = false)
    private int position;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status = Status.PLANNED;

    /** How it was completed, or why it is no longer needed */
    @Column(name = "status_reason", columnDefinition = "TEXT")
    private String statusReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "closed_at")
    private Instant closedAt;

    protected PreparationActivity() {}

    public PreparationActivity(UUID opportunityId, Proposal p) {
        this.opportunityId = opportunityId;
        this.key = p.key();
        this.type = p.type();
        update(p);
    }

    /** Takes over what changed about an activity that is still wanted. */
    public void update(Proposal p) {
        this.title = p.title();
        this.competencyId = p.competencyId();
        this.competencyName = p.competencyName();
        this.dimension = p.dimension();
        this.mode = p.mode();
        this.conceptId = p.conceptId();
        this.conceptName = p.conceptName();
        this.importance = p.importance();
        this.reason = p.reason();
        this.evidence = p.evidence();
        this.prerequisite = p.prerequisite();
        this.demonstrates = p.demonstrates();
        this.minutes = p.minutes();
    }

    public void schedule(LocalDate day, int position) {
        this.scheduledFor = day;
        this.position = position;
    }

    public void close(Status status, String reason) {
        this.status = status;
        this.statusReason = reason;
        this.closedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getOpportunityId() { return opportunityId; }
    public String getKey() { return key; }
    public Type getType() { return type; }
    public String getTitle() { return title; }
    public String getCompetencyId() { return competencyId; }
    public String getCompetencyName() { return competencyName; }
    public Dimension getDimension() { return dimension; }
    public InterviewMode getMode() { return mode; }
    public String getConceptId() { return conceptId; }
    public String getConceptName() { return conceptName; }
    public Importance getImportance() { return importance; }
    public String getReason() { return reason; }
    public String getEvidence() { return evidence; }
    public String getPrerequisite() { return prerequisite; }
    public String getDemonstrates() { return demonstrates; }
    public int getMinutes() { return minutes; }
    public LocalDate getScheduledFor() { return scheduledFor; }
    public int getPosition() { return position; }
    public Status getStatus() { return status; }
    public String getStatusReason() { return statusReason; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getClosedAt() { return closedAt; }
}
