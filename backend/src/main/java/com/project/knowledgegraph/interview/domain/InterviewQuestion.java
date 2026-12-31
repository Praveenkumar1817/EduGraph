package com.project.knowledgegraph.interview.domain;

import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A question of a session, with what a good answer says and where the material says it. It never changes. */
@Entity
@Table(name = "interview_questions", indexes = @Index(name = "idx_interview_questions_session", columnList = "session_id,sequence_order"))
public class InterviewQuestion {

    public enum Difficulty { BASIC, INTERMEDIATE, PRACTICAL }
    public enum Type { CONCEPTUAL, SCENARIO, CODING }
    public enum GenerationMode { OLLAMA, DETERMINISTIC_FALLBACK }

    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "session_id", nullable = false)
    private UUID sessionId;

    /** Only here for the foreign key. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "session_id", insertable = false, updatable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private InterviewSession session;

    @Column(nullable = false, length = 64)
    private String conceptId;

    @Column(nullable = false, length = 250)
    private String conceptName;

    @Column(nullable = false, length = 120)
    private String domain;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Difficulty difficulty;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Type questionType;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String promptText;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "expected_key_points_json", nullable = false, columnDefinition = "jsonb")
    private List<String> expectedKeyPoints;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "source_citations_json", nullable = false, columnDefinition = "jsonb")
    private List<Evidence> sourceCitations;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private GenerationMode generationMode;

    @Column(nullable = false)
    private int sequenceOrder;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected InterviewQuestion() {}

    public InterviewQuestion(UUID sessionId, String conceptId, String conceptName, String domain, Difficulty difficulty,
                             Type questionType, String promptText, List<String> expectedKeyPoints,
                             List<Evidence> sourceCitations, GenerationMode generationMode, int sequenceOrder) {
        this.sessionId = sessionId;
        this.conceptId = conceptId;
        this.conceptName = conceptName;
        this.domain = domain;
        this.difficulty = difficulty;
        this.questionType = questionType;
        this.promptText = promptText;
        this.expectedKeyPoints = List.copyOf(expectedKeyPoints);
        this.sourceCitations = List.copyOf(sourceCitations);
        this.generationMode = generationMode;
        this.sequenceOrder = sequenceOrder;
    }

    public UUID getId() { return id; }
    public UUID getSessionId() { return sessionId; }
    public String getConceptId() { return conceptId; }
    public String getConceptName() { return conceptName; }
    public String getDomain() { return domain; }
    public Difficulty getDifficulty() { return difficulty; }
    public Type getQuestionType() { return questionType; }
    public String getPromptText() { return promptText; }
    public List<String> getExpectedKeyPoints() { return expectedKeyPoints; }
    public List<Evidence> getSourceCitations() { return sourceCitations; }
    public GenerationMode getGenerationMode() { return generationMode; }
    public int getSequenceOrder() { return sequenceOrder; }
    public Instant getCreatedAt() { return createdAt; }
}
