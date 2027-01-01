package com.project.knowledgegraph.resource.controller;

import com.project.knowledgegraph.resource.domain.Resource;
import com.project.knowledgegraph.resource.service.ResourceService;
import com.project.knowledgegraph.resource.service.PdfProcessingService;
import com.project.knowledgegraph.resource.service.UploadJobService;
import com.project.knowledgegraph.section.domain.Section;
import com.project.knowledgegraph.section.service.SectionService;
import com.project.knowledgegraph.chunk.domain.Chunk;
import com.project.knowledgegraph.chunk.service.ChunkService;
import com.project.knowledgegraph.chunk.service.ChunkTagger;
import com.project.knowledgegraph.concept.service.PrerequisiteLinker;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.*;
import java.io.IOException;

@RestController
@RequestMapping("/api/resources")
public class ResourceController {
    private final ResourceService service;
    private final SectionService sectionService;
    private final ChunkService chunkService;
    private final PdfProcessingService pdfProcessingService;
    private final UploadJobService uploadJobService;
    private final ChunkTagger chunkTagger;
    private final PrerequisiteLinker prerequisiteLinker;
    
    public ResourceController(ResourceService service, SectionService sectionService, ChunkService chunkService, PdfProcessingService pdfProcessingService, UploadJobService uploadJobService, ChunkTagger chunkTagger, PrerequisiteLinker prerequisiteLinker) { 
        this.service = service; 
        this.sectionService = sectionService;
        this.chunkService = chunkService;
        this.pdfProcessingService = pdfProcessingService;
        this.uploadJobService = uploadJobService;
        this.chunkTagger = chunkTagger;
        this.prerequisiteLinker = prerequisiteLinker;
    }
    
    @GetMapping
    public List<Resource> getAll() { return service.findAll(); }
    
    @GetMapping("/{id}")
    public ResponseEntity<Resource> getById(@PathVariable String id) {
        return service.findById(id).map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }
    
    @GetMapping("/{id}/structure")
    public ResponseEntity<Map<String, Object>> getStructure(@PathVariable String id) {
        Optional<Resource> resOpt = service.findById(id);
        if (resOpt.isEmpty()) return ResponseEntity.notFound().build();
        
        Resource r = resOpt.get();
        Map<String, Object> response = new HashMap<>();
        response.put("resource", r);
        
        List<Section> sections = sectionService.findByResourceId(id);
        List<Map<String, Object>> sectionData = new ArrayList<>();
        
        for (Section sec : sections) {
            Map<String, Object> secMap = new HashMap<>();
            secMap.put("section", sec);
            List<Chunk> chunks = chunkService.findBySectionId(sec.getId());
            secMap.put("chunks", chunks);
            sectionData.add(secMap);
        }
        
        response.put("sections", sectionData);
        return ResponseEntity.ok(response);
    }
    
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> uploadPdf(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "description", required = false) String description,
            @RequestParam(value = "difficulty", required = false) String difficulty,
            @RequestParam(value = "topic", required = false) String topic) {
        
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body("Please select a file to upload.");
        }
        
        String originalName = file.getOriginalFilename() != null ? file.getOriginalFilename().toLowerCase() : "";
        boolean supported = originalName.endsWith(".pdf")
                || originalName.endsWith(".txt")
                || originalName.endsWith(".md")
                || originalName.endsWith(".docx")
                || originalName.endsWith(".pptx");
        if (!supported) {
            return ResponseEntity.badRequest().body("Supported formats: PDF, TXT, MD, DOCX, PPTX.");
        }
        
        try {
            Resource resource = pdfProcessingService.processPdf(file, title, description, difficulty, topic);
            return ResponseEntity.ok(resource);
        } catch (IOException e) {
            e.printStackTrace();
            return ResponseEntity.internalServerError().body("Failed to process file: " + e.getMessage());
        }
    }

    @PostMapping(value = "/upload-async", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> uploadAsync(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "description", required = false) String description,
            @RequestParam(value = "difficulty", required = false) String difficulty,
            @RequestParam(value = "topic", required = false) String topic) {
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body("Please select a file to upload.");
        }
        String originalName = file.getOriginalFilename() != null ? file.getOriginalFilename().toLowerCase() : "";
        boolean supported = originalName.endsWith(".pdf")
                || originalName.endsWith(".txt")
                || originalName.endsWith(".md")
                || originalName.endsWith(".docx")
                || originalName.endsWith(".pptx");
        if (!supported) {
            return ResponseEntity.badRequest().body("Supported formats: PDF, TXT, MD, DOCX, PPTX.");
        }

        try {
            java.nio.file.Path uploadPath = java.nio.file.Paths.get(System.getProperty("user.dir"), "uploads/").toAbsolutePath().normalize();
            if (!java.nio.file.Files.exists(uploadPath)) {
                java.nio.file.Files.createDirectories(uploadPath);
            }
            String origFilename = file.getOriginalFilename() != null ? file.getOriginalFilename() : "upload.pdf";
            String fileName = UUID.randomUUID() + "_" + origFilename;
            java.nio.file.Path savedPath = uploadPath.resolve(fileName);
            file.transferTo(savedPath.toFile());

            String jobId = UUID.randomUUID().toString().substring(0, 8);
            uploadJobService.createJob(jobId);

            java.util.concurrent.CompletableFuture.runAsync(() -> {
                try {
                    pdfProcessingService.processSavedFile(savedPath, origFilename, fileName, title, description, difficulty, topic, jobId);
                } catch (Exception ex) {
                    uploadJobService.fail(jobId, ex.getMessage());
                }
            });

            return ResponseEntity.accepted().body(Map.of("jobId", jobId));
        } catch (IOException e) {
            return ResponseEntity.internalServerError().body("Failed to start upload: " + e.getMessage());
        }
    }

    @GetMapping("/upload-status/{jobId}")
    public ResponseEntity<?> getUploadStatus(@PathVariable String jobId) {
        UploadJobService.UploadJobStatus status = uploadJobService.getJob(jobId);
        if (status == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(status);
    }

    @PostMapping("/import-url")
    public ResponseEntity<?> importUrl(@RequestBody Map<String, String> payload) {
        String url = payload.get("url");
        if (url == null || url.trim().isEmpty()) {
            return ResponseEntity.badRequest().body("Please provide a valid URL.");
        }
        try {
            Resource resource = pdfProcessingService.processUrl(
                    url.trim(),
                    payload.get("title"),
                    payload.get("description"),
                    payload.get("difficulty"),
                    payload.get("topic")
            );
            return ResponseEntity.ok(resource);
        } catch (IOException e) {
            e.printStackTrace();
            return ResponseEntity.internalServerError().body("Failed to import URL: " + e.getMessage());
        }
    }

    @PostMapping("/quick-note")
    public ResponseEntity<?> createQuickNote(@RequestBody Map<String, String> payload) {
        String content = payload.get("content");
        if (content == null || content.trim().isEmpty()) {
            return ResponseEntity.badRequest().body("Please enter note content to save.");
        }
        try {
            Resource resource = pdfProcessingService.processQuickNote(
                    payload.get("title"),
                    content,
                    payload.get("difficulty"),
                    payload.get("topic")
            );
            return ResponseEntity.ok(resource);
        } catch (IOException e) {
            return ResponseEntity.internalServerError().body("Failed to save study note: " + e.getMessage());
        }
    }
    
    @PostMapping
    public Resource create(@RequestBody Resource resource) {
        if (resource.getId() == null || resource.getId().isEmpty()) {
            resource.setId(UUID.randomUUID().toString());
        }
        return service.save(resource);
    }
    
    @PutMapping("/{id}")
    public ResponseEntity<Resource> update(@PathVariable String id, @RequestBody Resource resource) {
        if (!service.findById(id).isPresent()) return ResponseEntity.notFound().build();
        resource.setId(id);
        return ResponseEntity.ok(service.save(resource));
    }
    
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        if (!service.findById(id).isPresent()) return ResponseEntity.notFound().build();
        service.deleteById(id);
        return ResponseEntity.ok().build();
    }

    /** Links the passages of a resource to its concepts anew, for material that was uploaded before the concepts changed. */
    @PostMapping("/{id}/retag")
    public ResponseEntity<Map<String, Object>> retag(@PathVariable String id) {
        if (service.findById(id).isEmpty()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(chunkTagger.retagResource(id));
    }

    /** The prerequisites that were added to the graph because this resource tells of them. */
    @GetMapping("/{id}/prerequisites")
    public Collection<Map<String, Object>> prerequisites(@PathVariable String id) {
        return prerequisiteLinker.learnedFrom(id);
    }

    @DeleteMapping("/{id}/prerequisites")
    public ResponseEntity<Void> removePrerequisite(@PathVariable String id, @RequestParam String prerequisiteId, @RequestParam String dependentId) {
        return prerequisiteLinker.remove(id, prerequisiteId, dependentId) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }

    @PatchMapping("/{id}/topic")
    public ResponseEntity<Resource> moveTopic(@PathVariable String id, @RequestBody Map<String, String> payload) {
        String topic = payload.get("topic");
        if (topic == null || topic.trim().isEmpty()) {
            return ResponseEntity.badRequest().build();
        }
        return service.moveTopic(id, topic)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
