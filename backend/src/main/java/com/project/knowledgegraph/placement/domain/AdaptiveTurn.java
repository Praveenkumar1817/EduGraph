package com.project.knowledgegraph.placement.domain;

import com.project.knowledgegraph.placement.dto.AnswerEvaluation;
import com.project.knowledgegraph.placement.dto.InterviewTask;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * One question with its answer and evaluation. A question on a new task opens a thread, which its follow-ups belong to,
 * so every piece of evidence leads back to a question and an answer.
 */
@Entity
@Table(name = "adaptive_turns", uniqueConstraints = @UniqueConstraint(name = "uq_adaptive_turn_position", columnNames = {"interview_id", "position"}),
        indexes = @Index(name = "idx_adaptive_turns_user", columnList = "user_id,asked_at"))
public class AdaptiveTurn {

    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "interview_id", nullable = false, updatable = false)
    private UUID interviewId;

    // Only here for the foreign key
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "interview_id", insertable = false, updatable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private AdaptiveInterview interview;

    @Column(name = "user_id", nullable = false, updatable = false, length = 64)
    private String userId;

    /** From 1. That it is unique in an interview keeps parallel requests from asking two questions at once. */
    @Column(nullable = false, updatable = false)
    private int position;

    /** The first turn of the thread; its own id if this is the first one */
    @Column(name = "thread_id", nullable = false, updatable = false)
    private UUID threadId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "task_json", nullable = false, updatable = false, columnDefinition = "jsonb")
    private InterviewTask task;

    @Column(nullable = false, updatable = false, columnDefinition = "TEXT")
    private String prompt;

    /** Null for the first question of a thread */
    @Enumerated(EnumType.STRING)
    @Column(name = "follow_up_action", updatable = false, length = 24)
    private FollowUpAction action;

    @Column(name = "follow_up_type", updatable = false, length = 32)
    private String followUpType;

    /** The criterion that a follow-up asks about */
    @Column(name = "criterion_id", updatable = false, length = 64)
    private String criterionId;

    /** Why this question was asked */
    @Column(nullable = false, updatable = false, columnDefinition = "TEXT")
    private String reason;

    /** Whether it returns to something that was missing in an earlier interview */
    @Column(nullable = false, updatable = false)
    private boolean revisit;

    @Column(name = "asked_at", nullable = false, updatable = false)
    private Instant askedAt = Instant.now();

    @Column(columnDefinition = "TEXT")
    private String answer;

    @Column(columnDefinition = "TEXT")
    private String code;

    @Column(name = "code_language", length = 16)
    private String language;

    @Column(name = "answered_at")
    private Instant answeredAt;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "evaluation_json", columnDefinition = "jsonb")
    private AnswerEvaluation evaluation;

    /** Set when the thread is finished: what it changed in the knowledge model, or why nothing. Only in its first turn. */
    @Column(name = "closing_note", columnDefinition = "TEXT")
    private String closingNote;

    protected AdaptiveTurn() {}

    /** The first question about a task */
    public static AdaptiveTurn opening(AdaptiveInterview interview, int position, InterviewTask task, String reason, boolean revisit) {
        AdaptiveTurn t = new AdaptiveTurn();
        t.of(interview, position, task, task.prompt(), reason);
        t.threadId = t.id;
        t.revisit = revisit;
        return t;
    }

    public static AdaptiveTurn followUp(AdaptiveInterview interview, int position, AdaptiveTurn opening, FollowUpAction action, String type,
                                        String criterionId, String prompt, String reason) {
        AdaptiveTurn t = new AdaptiveTurn();
        t.of(interview, position, opening.task, prompt, reason);
        t.threadId = opening.id;
        t.action = action;
        t.followUpType = type;
        t.criterionId = criterionId;
        return t;
    }

    private void of(AdaptiveInterview interview, int position, InterviewTask task, String prompt, String reason) {
        this.interviewId = interview.getId();
        this.userId = interview.getUserId();
        this.position = position;
        this.task = task;
        this.prompt = prompt;
        this.reason = reason;
    }

    public void answer(String answer, String code, String language, AnswerEvaluation evaluation) {
        this.answer = answer;
        this.code = code;
        this.language = language;
        this.evaluation = evaluation;
        this.answeredAt = Instant.now();
    }

    public void close(String note) {
        this.closingNote = note;
    }

    public boolean opens() {
        return id.equals(threadId);
    }

    public boolean answered() {
        return answeredAt != null;
    }

    public UUID getId() { return id; }
    public UUID getInterviewId() { return interviewId; }
    public String getUserId() { return userId; }
    public int getPosition() { return position; }
    public UUID getThreadId() { return threadId; }
    public InterviewTask getTask() { return task; }
    public String getPrompt() { return prompt; }
    public FollowUpAction getAction() { return action; }
    public String getFollowUpType() { return followUpType; }
    public String getCriterionId() { return criterionId; }
    public String getReason() { return reason; }
    public boolean isRevisit() { return revisit; }
    public Instant getAskedAt() { return askedAt; }
    public String getAnswer() { return answer; }
    public String getCode() { return code; }
    public String getLanguage() { return language; }
    public Instant getAnsweredAt() { return answeredAt; }
    public String getClosingNote() { return closingNote; }
    public AnswerEvaluation getEvaluation() { return evaluation; }
}
