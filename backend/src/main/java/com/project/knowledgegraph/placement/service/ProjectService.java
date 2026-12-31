package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.auth.CurrentUser;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.placement.domain.PlacementProject;
import com.project.knowledgegraph.placement.dto.PlacementViews;
import com.project.knowledgegraph.placement.dto.PlacementViews.ProjectRequest;
import com.project.knowledgegraph.placement.repository.PlacementProjectRepository;
import com.project.knowledgegraph.resource.service.DocumentText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** The projects that a student describes for interviews. Their documents stay in the database, visible to nobody else. */
@Service
public class ProjectService {

    static final int MAX_DOCUMENT_BYTES = 10_000_000;
    static final int MAX_DOCUMENT_CHARS = 60_000;
    private static final int MAX_PROJECTS = 20;
    private static final Set<String> EXTENSIONS = Set.of("pdf", "txt", "md", "docx", "pptx");

    private static final Logger log = LoggerFactory.getLogger(ProjectService.class);

    private final PlacementProjectRepository projects;

    public ProjectService(PlacementProjectRepository projects) {
        this.projects = projects;
    }

    public List<PlacementViews.Project> list(String userId) {
        return projects.findTop50ByUserIdOrderByCreatedAtDesc(userId).stream().map(PlacementMapper::project).toList();
    }

    public PlacementViews.Project create(String userId, ProjectRequest request) {
        if (projects.countByUserId(userId) >= MAX_PROJECTS) throw new ConflictException("You can describe at most " + MAX_PROJECTS + " projects");
        PlacementProject project = new PlacementProject(userId);
        return apply(project, request);
    }

    public PlacementViews.Project update(String userId, UUID id, ProjectRequest request) {
        return apply(require(userId, id), request);
    }

    private PlacementViews.Project apply(PlacementProject project, ProjectRequest r) {
        String name = OpportunityService.line(r.name(), 200, "name"), summary = OpportunityService.text(r.summary(), 8000, "summary");
        if (name == null || summary == null) throw new IllegalArgumentException("name and summary are required");
        List<String> technologies = r.technologies() == null ? List.of() : r.technologies().stream().map(t -> OpportunityService.line(t, 60, "A technology")).filter(Objects::nonNull).distinct().toList();
        if (technologies.size() > 40) throw new IllegalArgumentException("Name at most 40 technologies");
        project.describe(name, summary, OpportunityService.text(r.contribution(), 8000, "contribution"), technologies);
        if (r.documentation() != null) project.document(OpportunityService.text(r.documentation(), MAX_DOCUMENT_CHARS, "documentation"), project.getDocumentName());
        return PlacementMapper.project(projects.save(project));
    }

    /** Takes the text out of a document. The file itself is not kept. */
    public PlacementViews.Project upload(String userId, UUID id, MultipartFile file) {
        PlacementProject project = require(userId, id);
        String name = Path.of(Objects.requireNonNullElse(file.getOriginalFilename(), "").replace('\\', '/')).getFileName().toString().replaceAll("\\p{Cntrl}", "");
        String extension = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        if (!EXTENSIONS.contains(extension)) throw new IllegalArgumentException("Upload a file of type pdf, docx, pptx, txt or md");
        if (file.isEmpty() || file.getSize() > MAX_DOCUMENT_BYTES) throw new IllegalArgumentException("The file has to have between 1 byte and " + MAX_DOCUMENT_BYTES / 1_000_000 + " MB");
        String text;
        Path temporary = null;
        try {
            temporary = Files.createTempFile("placement-", "." + extension);
            file.transferTo(temporary);
            text = String.join("\n\n", DocumentText.pages(temporary, extension)).replace("\0", "").trim();
        } catch (IOException | RuntimeException e) {
            log.warn("A project document could not be read: {}", e.getClass().getSimpleName());
            throw new IllegalArgumentException("This file could not be read. Paste its text instead");
        } finally {
            try {
                if (temporary != null) Files.deleteIfExists(temporary);
            } catch (IOException e) {
                log.warn("A temporary file could not be deleted");
            }
        }
        if (text.isBlank()) throw new IllegalArgumentException("This file contains no text");
        project.document(text.substring(0, Math.min(text.length(), MAX_DOCUMENT_CHARS)), name.substring(0, Math.min(name.length(), 255)));
        return PlacementMapper.project(projects.save(project));
    }

    public void delete(String userId, UUID id) {
        projects.delete(require(userId, id));
    }

    PlacementProject require(String userId, UUID id) {
        PlacementProject project = projects.findById(id).orElseThrow(() -> new ResourceNotFoundException("Project not found"));
        CurrentUser.requireOwner(project.getUserId(), userId);
        return project;
    }

    /** For an interview that was started by the owner of the project */
    Optional<PlacementProject> find(UUID id) {
        return projects.findById(id);
    }

    Optional<PlacementProject> latest(String userId) {
        return projects.findTop50ByUserIdOrderByCreatedAtDesc(userId).stream().findFirst();
    }
}
