package com.project.knowledgegraph.intelligence.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "student_learning_memory", indexes = {
        @Index(name = "idx_memory_user_key", columnList = "userId,memoryKey", unique = true)
})
public class StudentLearningMemory {

    @Id
    @Column(length = 64)
    private String id = UUID.randomUUID().toString();

    @Column(nullable = false, length = 64)
    private String userId;

    @Column(nullable = false, length = 160)
    private String memoryKey;

    @Column(nullable = false, length = 40)
    private String memoryType;

    @Column(length = 64)
    private String conceptId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String summary;

    @Column(nullable = false)
    private double confidence = 0.5;

    @Column(nullable = false)
    private int evidenceCount = 1;

    @Column(nullable = false)
    private Instant lastValidatedAt = Instant.now();

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    // Only set for the memory type MISCONCEPTION

    /** What the student wrote. */
    @Column(columnDefinition = "TEXT")
    private String claim;

    /** The sentence of the material that contradicts it, and the chunk it is in. */
    @Column(columnDefinition = "TEXT")
    private String evidenceQuote;

    @Column(length = 64)
    private String sourceChunkId;

    /** OPEN or RESOLVED */
    @Column(length = 16)
    private String resolutionStatus;

    private Instant resolvedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getMemoryKey() { return memoryKey; }
    public void setMemoryKey(String memoryKey) { this.memoryKey = memoryKey; }
    public String getMemoryType() { return memoryType; }
    public void setMemoryType(String memoryType) { this.memoryType = memoryType; }
    public String getConceptId() { return conceptId; }
    public void setConceptId(String conceptId) { this.conceptId = conceptId; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public double getConfidence() { return confidence; }
    public void setConfidence(double confidence) { this.confidence = confidence; }
    public int getEvidenceCount() { return evidenceCount; }
    public void setEvidenceCount(int evidenceCount) { this.evidenceCount = evidenceCount; }
    public Instant getLastValidatedAt() { return lastValidatedAt; }
    public void setLastValidatedAt(Instant lastValidatedAt) { this.lastValidatedAt = lastValidatedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public String getClaim() { return claim; }
    public void setClaim(String claim) { this.claim = claim; }
    public String getEvidenceQuote() { return evidenceQuote; }
    public void setEvidenceQuote(String evidenceQuote) { this.evidenceQuote = evidenceQuote; }
    public String getSourceChunkId() { return sourceChunkId; }
    public void setSourceChunkId(String sourceChunkId) { this.sourceChunkId = sourceChunkId; }
    public String getResolutionStatus() { return resolutionStatus; }
    public void setResolutionStatus(String resolutionStatus) { this.resolutionStatus = resolutionStatus; }
    public Instant getResolvedAt() { return resolvedAt; }
    public void setResolvedAt(Instant resolvedAt) { this.resolvedAt = resolvedAt; }
}
