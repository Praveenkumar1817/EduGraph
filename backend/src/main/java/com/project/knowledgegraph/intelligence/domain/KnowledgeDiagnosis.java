package com.project.knowledgegraph.intelligence.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "knowledge_diagnoses", indexes = {
        @Index(name = "idx_diagnoses_user_concept", columnList = "userId,conceptId,diagnosedAt")
})
public class KnowledgeDiagnosis {

    @Id
    @Column(length = 64)
    private String id = UUID.randomUUID().toString();

    @Column(nullable = false, length = 64)
    private String userId;

    @Column(nullable = false, length = 64)
    private String conceptId;

    @Column(nullable = false, length = 200)
    private String conceptName;

    @Column(nullable = false, length = 24)
    private String severity;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String diagnosisMessage;

    @Column(columnDefinition = "TEXT")
    private String rootCausesSummary;

    @Column(nullable = false)
    private double confidence = 0.5;

    @Column(nullable = false)
    private int evidenceCount = 0;

    @Column(nullable = false, updatable = false)
    private Instant diagnosedAt = Instant.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getConceptId() { return conceptId; }
    public void setConceptId(String conceptId) { this.conceptId = conceptId; }
    public String getConceptName() { return conceptName; }
    public void setConceptName(String conceptName) { this.conceptName = conceptName; }
    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }
    public String getDiagnosisMessage() { return diagnosisMessage; }
    public void setDiagnosisMessage(String diagnosisMessage) { this.diagnosisMessage = diagnosisMessage; }
    public String getRootCausesSummary() { return rootCausesSummary; }
    public void setRootCausesSummary(String rootCausesSummary) { this.rootCausesSummary = rootCausesSummary; }
    public double getConfidence() { return confidence; }
    public void setConfidence(double confidence) { this.confidence = confidence; }
    public int getEvidenceCount() { return evidenceCount; }
    public void setEvidenceCount(int evidenceCount) { this.evidenceCount = evidenceCount; }
    public Instant getDiagnosedAt() { return diagnosedAt; }
}
