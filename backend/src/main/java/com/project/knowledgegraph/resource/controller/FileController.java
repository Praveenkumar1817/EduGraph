package com.project.knowledgegraph.resource.controller;

import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.MalformedURLException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

@RestController
@RequestMapping("/api/files")
@CrossOrigin(origins = "*")
public class FileController {

    private static final String UPLOAD_DIR = "uploads/";

    @GetMapping("/{fileName:.+}")
    public ResponseEntity<Resource> downloadFile(@PathVariable String fileName) {
        return serveFile(Paths.get(fileName));
    }

    @GetMapping("/{topic}/{fileName:.+}")
    public ResponseEntity<Resource> downloadTopicFile(
            @PathVariable String topic,
            @PathVariable String fileName) {
        return serveFile(Paths.get(topic, fileName));
    }

    private ResponseEntity<Resource> serveFile(Path relativePath) {
        try {
            Path uploadPath = Paths.get(System.getProperty("user.dir"), UPLOAD_DIR).toAbsolutePath().normalize();
            Path filePath = uploadPath.resolve(relativePath).normalize();
            if (!filePath.startsWith(uploadPath)) {
                return ResponseEntity.badRequest().build();
            }
            Resource resource = new UrlResource(filePath.toUri());

            if (resource.exists()) {
                String filename = resource.getFilename() != null ? resource.getFilename() : "file";
                MediaType mediaType = resolveMediaType(filename);
                String disposition = (mediaType.equals(MediaType.APPLICATION_PDF) || mediaType.equals(MediaType.TEXT_PLAIN))
                        ? "inline"
                        : "attachment";
                return ResponseEntity.ok()
                        .contentType(mediaType)
                        .header(HttpHeaders.CONTENT_DISPOSITION, disposition + "; filename=\"" + filename + "\"")
                        .body(resource);
            } else {
                return ResponseEntity.notFound().build();
            }
        } catch (MalformedURLException ex) {
            return ResponseEntity.internalServerError().build();
        }
    }

    private MediaType resolveMediaType(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pdf")) return MediaType.APPLICATION_PDF;
        if (lower.endsWith(".txt") || lower.endsWith(".md")) return MediaType.TEXT_PLAIN;
        if (lower.endsWith(".docx")) {
            return MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        }
        if (lower.endsWith(".pptx")) {
            return MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.presentationml.presentation");
        }
        return MediaType.APPLICATION_OCTET_STREAM;
    }
}
