package com.project.knowledgegraph.intelligence.domain;

import jakarta.persistence.*;
import java.time.Instant;

/** One evaluated explanation of a session's concept. The id is derived from the session and the text, so a text is evaluated once. */
@Entity
@Table(name = "feynman_evaluations", indexes = {
        @Index(name = "idx_feynman_session", columnList = "sessionId"),
        @Index(name = "idx_feynman_text", columnList = "userId,conceptId,explanationHash")
})
public class FeynmanAttempt {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String userId;

    /** The {@link LearningIntervention} this was written in. */
    @Column(nullable = false, length = 64)
    private String sessionId;

    @Column(nullable = false, length = 64)
    private String conceptId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String explanation;

    @Column(nullable = false, length = 64)
    private String explanationHash;

    @Column(nullable = false)
    private int coverageScore;

    /** Whether it updated mastery and memory, and with which score. */
    @Column(nullable = false)
    private boolean counted;

    private Double evidenceScore;

    /** The response that was sent, for repeating it. */
    @Column(columnDefinition = "TEXT")
    private String resultJson;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public String getConceptId() { return conceptId; }
    public void setConceptId(String conceptId) { this.conceptId = conceptId; }
    public String getExplanation() { return explanation; }
    public void setExplanation(String explanation) { this.explanation = explanation; }
    public String getExplanationHash() { return explanationHash; }
    public void setExplanationHash(String explanationHash) { this.explanationHash = explanationHash; }
    public int getCoverageScore() { return coverageScore; }
    public void setCoverageScore(int coverageScore) { this.coverageScore = coverageScore; }
    public boolean isCounted() { return counted; }
    public void setCounted(boolean counted) { this.counted = counted; }
    public Double getEvidenceScore() { return evidenceScore; }
    public void setEvidenceScore(Double evidenceScore) { this.evidenceScore = evidenceScore; }
    public String getResultJson() { return resultJson; }
    public void setResultJson(String resultJson) { this.resultJson = resultJson; }
    public Instant getCreatedAt() { return createdAt; }
}
