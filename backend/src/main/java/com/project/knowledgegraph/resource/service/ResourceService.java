package com.project.knowledgegraph.resource.service;

import com.project.knowledgegraph.resource.domain.Resource;
import com.project.knowledgegraph.resource.repository.ResourceRepository;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Optional;

@Service
public class ResourceService {
    private static final String UPLOAD_DIR = "uploads/";
    private final ResourceRepository repository;

    public ResourceService(ResourceRepository repository) { this.repository = repository; }
    public List<Resource> findAll() { return repository.findAll(); }
    public Optional<Resource> findById(String id) { return repository.findById(id); }
    public Resource save(Resource resource) { return repository.save(resource); }
    public List<Resource> findByConceptId(String conceptId) { return repository.findByConceptId(conceptId); }

    public void deleteById(String id) {
        repository.findById(id).ifPresent(res -> {
            String url = res.getUrl();
            if (url != null && url.startsWith("/api/files/")) {
                try {
                    String relative = url.substring("/api/files/".length());
                    Path uploadPath = Paths.get(System.getProperty("user.dir"), UPLOAD_DIR).toAbsolutePath().normalize();
                    Path target = uploadPath.resolve(relative).normalize();
                    if (target.startsWith(uploadPath)) {
                        Files.deleteIfExists(target);
                    }
                } catch (Exception ignored) {
                }
            }
        });
        repository.deleteResourceWithCascade(id);
    }
}
