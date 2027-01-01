package com.project.knowledgegraph.placement.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** One job that a student prepares for. */
@Entity
@Table(name = "placement_opportunities", indexes = @Index(name = "idx_placement_opportunities_user", columnList = "user_id,created_at"))
public class PlacementOpportunity {

    public enum Status { ACTIVE, ARCHIVED }

    @Id
    private UUID id = UUID.randomUUID();

    @Version
    private Long version; // null until it is stored, which tells a new row from a known one

    @Column(name = "user_id", nullable = false, updatable = false, length = 64)
    private String userId;

    @Column(length = 120)
    private String company;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(name = "job_description", nullable = false, columnDefinition = "TEXT")
    private String jobDescription = "";

    @Column(name = "job_url", length = 2000)
    private String jobUrl;

    @Column(name = "interview_date")
    private LocalDate interviewDate;

    @Column(name = "daily_minutes", nullable = false)
    private int dailyMinutes;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "preferred_modes_json", nullable = false, columnDefinition = "jsonb")
    private List<InterviewMode> preferredModes;

    /** What the student adds in their own words, such as what a recruiter said. Only shown back to them. */
    @Column(name = "extra_context", columnDefinition = "TEXT")
    private String extraContext;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status = Status.ACTIVE;

    /** learning_goals(id), if a study goal was made from the plan */
    @Column(name = "linked_goal_id", length = 64)
    private String linkedGoalId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected PlacementOpportunity() {}

    public PlacementOpportunity(String userId) {
        this.userId = userId;
    }

    public void describe(String company, String title, String jobDescription, String jobUrl, String extraContext) {
        this.company = company;
        this.title = title;
        this.jobDescription = jobDescription == null ? "" : jobDescription;
        this.jobUrl = jobUrl;
        this.extraContext = extraContext;
        this.updatedAt = Instant.now();
    }

    public void schedule(LocalDate interviewDate, int dailyMinutes, List<InterviewMode> preferredModes) {
        this.interviewDate = interviewDate;
        this.dailyMinutes = dailyMinutes;
        this.preferredModes = List.copyOf(preferredModes);
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getUserId() { return userId; }
    public String getCompany() { return company; }
    public String getTitle() { return title; }
    /** Null if the student prepares for a role in general, which is then researched in current postings */
    public String getJobDescription() { return jobDescription.isEmpty() ? null : jobDescription; }

    public boolean isForRole() { return jobDescription.isEmpty(); }
    public String getJobUrl() { return jobUrl; }
    public LocalDate getInterviewDate() { return interviewDate; }
    public int getDailyMinutes() { return dailyMinutes; }
    public List<InterviewMode> getPreferredModes() { return preferredModes; }
    public String getExtraContext() { return extraContext; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; this.updatedAt = Instant.now(); }
    public String getLinkedGoalId() { return linkedGoalId; }
    public void setLinkedGoalId(String linkedGoalId) { this.linkedGoalId = linkedGoalId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
