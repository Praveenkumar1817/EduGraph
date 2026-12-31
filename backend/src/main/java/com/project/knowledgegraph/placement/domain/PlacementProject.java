package com.project.knowledgegraph.placement.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A project as its student describes it. Interview questions about it use nothing else. */
@Entity
@Table(name = "placement_projects", indexes = @Index(name = "idx_placement_projects_user", columnList = "user_id,created_at"))
public class PlacementProject {

    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "user_id", nullable = false, updatable = false, length = 64)
    private String userId;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String summary;

    /** The student's own part */
    @Column(columnDefinition = "TEXT")
    private String contribution;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "technologies_json", nullable = false, columnDefinition = "jsonb")
    private List<String> technologies = List.of();

    @Column(columnDefinition = "TEXT")
    private String documentation;

    @Column(name = "document_name", length = 255)
    private String documentName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected PlacementProject() {}

    public PlacementProject(String userId) {
        this.userId = userId;
    }

    public void describe(String name, String summary, String contribution, List<String> technologies) {
        this.name = name;
        this.summary = summary;
        this.contribution = contribution;
        this.technologies = List.copyOf(technologies);
        this.updatedAt = Instant.now();
    }

    public void document(String documentation, String documentName) {
        this.documentation = documentation;
        this.documentName = documentName;
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getUserId() { return userId; }
    public String getName() { return name; }
    public String getSummary() { return summary; }
    public String getContribution() { return contribution; }
    public List<String> getTechnologies() { return technologies; }
    public String getDocumentation() { return documentation; }
    public String getDocumentName() { return documentName; }
    public Instant getUpdatedAt() { return updatedAt; }
}
