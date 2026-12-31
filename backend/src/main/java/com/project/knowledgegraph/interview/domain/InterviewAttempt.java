package com.project.knowledgegraph.interview.domain;

import com.project.knowledgegraph.interview.dto.InterviewEvaluation;
import com.project.knowledgegraph.interview.dto.InterviewEvaluation.RubricBand;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** One graded answer. The id is derived from the question and the text, so sending an answer twice stores it once. */
@Entity
@Table(name = "interview_attempts", indexes = {
        @Index(name = "idx_interview_attempts_question", columnList = "question_id,submitted_at"),
        @Index(name = "idx_interview_attempts_session", columnList = "session_id,submitted_at")
})
public class InterviewAttempt {

    @Id
    private UUID id;

    @Column(name = "question_id", nullable = false)
    private UUID questionId;

    @Column(name = "session_id", nullable = false)
    private UUID sessionId;

    // Only here for the foreign keys
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "question_id", insertable = false, updatable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private InterviewQuestion question;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "session_id", insertable = false, updatable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private InterviewSession session;

    @Column(nullable = false, length = 64)
    private String userId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String studentAnswer;

    @Column(nullable = false)
    private int rubricScore;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private RubricBand rubricBand;

    @Column(nullable = false)
    private int pointsCoveredCount;

    @Column(nullable = false)
    private int pointsTotalCount;

    @Column(nullable = false)
    private double supportRatio;

    @Column(nullable = false)
    private int contradictionCount;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "evaluation_json", nullable = false, columnDefinition = "jsonb")
    private InterviewEvaluation evaluation;

    /** Whether it updated mastery and review schedule, and why or why not. */
    @Column(nullable = false)
    private boolean bktCounted;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String bktReason;

    private Double masteryBefore;
    private Double masteryAfter;

    /** How much the session's readiness changed, in percentage points. */
    private Double readinessDelta;

    @Column(nullable = false, updatable = false)
    private Instant submittedAt = Instant.now();

    protected InterviewAttempt() {}

    public InterviewAttempt(UUID id, InterviewQuestion question, String userId, String studentAnswer, InterviewEvaluation evaluation) {
        this.id = id;
        this.questionId = question.getId();
        this.sessionId = question.getSessionId();
        this.userId = userId;
        this.studentAnswer = studentAnswer;
        this.rubricScore = evaluation.rubricScore();
        this.rubricBand = evaluation.rubricBand();
        this.pointsCoveredCount = evaluation.pointsCovered();
        this.pointsTotalCount = evaluation.pointsTotal();
        this.supportRatio = evaluation.supportRatio();
        this.contradictionCount = evaluation.contradictedCount();
        this.evaluation = evaluation;
    }

    public void counted(boolean counted, String reason) {
        this.bktCounted = counted;
        this.bktReason = reason;
    }

    public void mastery(Double before, Double after) {
        this.masteryBefore = before;
        this.masteryAfter = after;
    }

    public UUID getId() { return id; }
    public UUID getQuestionId() { return questionId; }
    public UUID getSessionId() { return sessionId; }
    public String getUserId() { return userId; }
    public String getStudentAnswer() { return studentAnswer; }
    public int getRubricScore() { return rubricScore; }
    public RubricBand getRubricBand() { return rubricBand; }
    public int getPointsCoveredCount() { return pointsCoveredCount; }
    public int getPointsTotalCount() { return pointsTotalCount; }
    public double getSupportRatio() { return supportRatio; }
    public int getContradictionCount() { return contradictionCount; }
    public InterviewEvaluation getEvaluation() { return evaluation; }
    public void setEvaluation(InterviewEvaluation evaluation) { this.evaluation = evaluation; }
    public boolean isBktCounted() { return bktCounted; }
    public String getBktReason() { return bktReason; }
    public Double getMasteryBefore() { return masteryBefore; }
    public Double getMasteryAfter() { return masteryAfter; }
    public Double getReadinessDelta() { return readinessDelta; }
    public Instant getSubmittedAt() { return submittedAt; }
}
