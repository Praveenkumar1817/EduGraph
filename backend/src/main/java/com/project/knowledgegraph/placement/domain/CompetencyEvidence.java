package com.project.knowledgegraph.placement.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.Instant;
import java.util.UUID;

/**
 * What one thread of an interview showed about one ability of a competency. Estimates are computed from these rows and
 * never stored.
 */
@Entity
@Table(name = "competency_evidence",
        uniqueConstraints = @UniqueConstraint(name = "uq_competency_evidence_thread", columnNames = {"thread_id", "competency_id", "dimension"}),
        indexes = @Index(name = "idx_competency_evidence_user", columnList = "user_id,competency_id,observed_at"))
public class CompetencyEvidence {

    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "user_id", nullable = false, updatable = false, length = 64)
    private String userId;

    @Column(name = "interview_id", nullable = false, updatable = false)
    private UUID interviewId;

    @Column(name = "thread_id", nullable = false, updatable = false)
    private UUID threadId;

    // Only here for the foreign key
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "thread_id", insertable = false, updatable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private AdaptiveTurn thread;

    @Column(name = "competency_id", nullable = false, updatable = false, length = 64)
    private String competencyId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 32)
    private Dimension dimension;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 16)
    private Level level;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 24)
    private InterviewMode mode;

    /** 0 to 1: how much of what the task asks for in this dimension was shown */
    @Column(nullable = false, updatable = false)
    private double score;

    /** 0 to 1: how much of that could be judged */
    @Column(nullable = false, updatable = false)
    private double certainty;

    /** False if it repeats something known, such as a task that was solved before */
    @Column(nullable = false, updatable = false)
    private boolean independent;

    /** Why it counts or does not count */
    @Column(nullable = false, updatable = false, columnDefinition = "TEXT")
    private String note;

    @Column(name = "task_key", nullable = false, updatable = false, length = 200)
    private String taskKey;

    /** Of the first answer, to recognise the same text under another question */
    @Column(name = "answer_hash", nullable = false, updatable = false, length = 64)
    private String answerHash;

    @Column(name = "observed_at", nullable = false, updatable = false)
    private Instant observedAt = Instant.now();

    protected CompetencyEvidence() {}

    public CompetencyEvidence(AdaptiveInterview interview, AdaptiveTurn opening, Dimension dimension, double score, double certainty,
                              boolean independent, String note, String answerHash) {
        this.userId = interview.getUserId();
        this.interviewId = interview.getId();
        this.threadId = opening.getThreadId();
        this.competencyId = opening.getTask().competencyId();
        this.dimension = dimension;
        this.level = opening.getTask().difficulty();
        this.mode = interview.getMode();
        this.score = score;
        this.certainty = certainty;
        this.independent = independent;
        this.note = note;
        this.taskKey = opening.getTask().taskKey();
        this.answerHash = answerHash;
    }

    public UUID getId() { return id; }
    public String getUserId() { return userId; }
    public UUID getInterviewId() { return interviewId; }
    public UUID getThreadId() { return threadId; }
    public String getCompetencyId() { return competencyId; }
    public Dimension getDimension() { return dimension; }
    public Level getLevel() { return level; }
    public InterviewMode getMode() { return mode; }
    public double getScore() { return score; }
    public double getCertainty() { return certainty; }
    public boolean isIndependent() { return independent; }
    public String getNote() { return note; }
    public String getTaskKey() { return taskKey; }
    public String getAnswerHash() { return answerHash; }
    public Instant getObservedAt() { return observedAt; }
}
