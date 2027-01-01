package com.project.knowledgegraph.resource.service;

import com.project.knowledgegraph.resource.domain.Resource;
import com.project.knowledgegraph.resource.repository.ResourceRepository;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

@Service
public class ResourceService {
    private static final String UPLOAD_DIR = "uploads/";
    private final ResourceRepository repository;

    public ResourceService(ResourceRepository repository) { this.repository = repository; }
    public List<Resource> findAll() { return repository.findAll(); }
    public Optional<Resource> findById(String id) { return repository.findById(id); }
    public Resource save(Resource resource) { return repository.save(resource); }
    public List<Resource> findByConceptId(String conceptId) { return repository.findByConceptId(conceptId); }
    public Set<String> findCoveredConceptIds() {
        Set<String> ids = repository.findCoveredConceptIds();
        return ids != null ? ids : Set.of();
    }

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

    public Optional<Resource> moveTopic(String id, String newTopic) {
        Optional<Resource> opt = repository.findById(id);
        if (opt.isEmpty() || newTopic == null || newTopic.trim().isEmpty()) {
            return opt;
        }
        Resource res = opt.get();
        String cleanTopic = newTopic.trim();
        String topicSlug = cleanTopic.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (topicSlug.isEmpty()) topicSlug = "general";

        String newUrl = res.getUrl();
        if (newUrl != null && newUrl.startsWith("/api/files/")) {
            try {
                String relative = newUrl.substring("/api/files/".length());
                Path uploadPath = Paths.get(System.getProperty("user.dir"), UPLOAD_DIR).toAbsolutePath().normalize();
                Path oldFile = uploadPath.resolve(relative).normalize();
                if (oldFile.startsWith(uploadPath) && Files.exists(oldFile)) {
                    Path newDir = uploadPath.resolve(topicSlug);
                    Files.createDirectories(newDir);
                    String fileName = oldFile.getFileName().toString();
                    Path newFile = newDir.resolve(fileName);
                    Files.move(oldFile, newFile, StandardCopyOption.REPLACE_EXISTING);
                    newUrl = "/api/files/" + topicSlug + "/" + fileName;
                }
            } catch (Exception ignored) {
            }
        }

        res.setTopic(cleanTopic);
        res.setUrl(newUrl);
        repository.updateResourceTopicAndUrl(id, cleanTopic, newUrl);
        return Optional.of(res);
    }
}
