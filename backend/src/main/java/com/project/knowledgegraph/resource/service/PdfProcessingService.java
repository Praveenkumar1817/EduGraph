package com.project.knowledgegraph.resource.service;

import com.project.knowledgegraph.resource.domain.Resource;
import com.project.knowledgegraph.resource.domain.ResourceType;
import com.project.knowledgegraph.resource.repository.ResourceRepository;
import com.project.knowledgegraph.section.domain.Section;
import com.project.knowledgegraph.section.repository.SectionRepository;
import com.project.knowledgegraph.chunk.domain.Chunk;
import com.project.knowledgegraph.chunk.repository.ChunkRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class PdfProcessingService {

    @Autowired private ResourceRepository resourceRepository;
    @Autowired private SectionRepository sectionRepository;
    @Autowired private ChunkRepository chunkRepository;
    @Autowired private AiServiceClient aiServiceClient;

    private static final String UPLOAD_DIR = "uploads/";

    public Resource processPdf(MultipartFile file, String title, String description, String difficulty, String topic) throws IOException {
        Path uploadPath = Paths.get(System.getProperty("user.dir"), UPLOAD_DIR).toAbsolutePath().normalize();
        if (!Files.exists(uploadPath)) {
            Files.createDirectories(uploadPath);
        }

        String originalFilename = file.getOriginalFilename() != null ? file.getOriginalFilename() : "upload.pdf";
        String ext = getExtension(originalFilename);
        String fileName = UUID.randomUUID() + "_" + originalFilename;
        Path filePath = uploadPath.resolve(fileName);
        file.transferTo(filePath.toFile());

        String resolvedTopic = (topic != null && !topic.trim().isEmpty() && !"AUTO".equalsIgnoreCase(topic.trim()))
                ? topic.trim()
                : null;

        Resource resource = new Resource();
        resource.setId("res-" + UUID.randomUUID().toString().substring(0, 8));
        resource.setTitle(title != null && !title.isEmpty() ? title : originalFilename);
        resource.setDescription(description);
        resource.setResourceType(resolveResourceType(ext));
        resource.setUrl("/api/files/" + fileName);
        resource.setSource("User Upload");
        resource.setDifficulty(difficulty != null ? difficulty : "Intermediate");
        resource.setTopic(resolvedTopic != null ? resolvedTopic : "General");
        resource.setPublicationDate(LocalDate.now().toString());

        resource = resourceRepository.save(resource);

        try {
            List<String> pages = extractPages(filePath, ext);
            createSectionAndIndexPages(resource, "Document Body", pages);
        } catch (Exception e) {
            e.printStackTrace();
            throw new IOException("Failed to process file: " + e.getMessage());
        }

        // Resolve final topic (manual or auto-detected from dominant concept domain) and move file to topic folder
        resolvedTopic = resolveFinalTopic(resolvedTopic, resource.getId());
        String topicFolder = toTopicSlug(resolvedTopic);
        Path targetDir = uploadPath.resolve(topicFolder);
        if (!Files.exists(targetDir)) {
            Files.createDirectories(targetDir);
        }
        Path targetPath = targetDir.resolve(fileName);
        Files.move(filePath, targetPath, StandardCopyOption.REPLACE_EXISTING);

        String organizedUrl = "/api/files/" + topicFolder + "/" + fileName;
        resource.setTopic(resolvedTopic);
        resource.setUrl(organizedUrl);
        resourceRepository.updateResourceTopicAndUrl(resource.getId(), resolvedTopic, organizedUrl);

        return resource;
    }

    public Resource processUrl(String url, String title, String description, String difficulty, String topic) throws IOException {
        if (url == null || (!url.startsWith("http://") && !url.startsWith("https://"))) {
            throw new IOException("URL must start with http:// or https://");
        }

        Document doc = Jsoup.connect(url)
                .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .timeout(15000)
                .get();

        String pageTitle = doc.title();
        doc.select("script, style, nav, footer, header, aside, noscript").remove();
        String text = doc.body() != null ? doc.body().text() : doc.text();
        if (text == null || text.trim().isEmpty()) {
            throw new IOException("No readable text content found at URL.");
        }

        String resolvedTopic = (topic != null && !topic.trim().isEmpty() && !"AUTO".equalsIgnoreCase(topic.trim()))
                ? topic.trim()
                : null;

        String host = "Website";
        try {
            String parsedHost = new URI(url).getHost();
            if (parsedHost != null && !parsedHost.isBlank()) host = parsedHost;
        } catch (Exception ignored) {
        }

        Resource resource = new Resource();
        resource.setId("res-" + UUID.randomUUID().toString().substring(0, 8));
        resource.setTitle((title != null && !title.isBlank()) ? title.trim() : (!pageTitle.isBlank() ? pageTitle : url));
        resource.setDescription(description);
        resource.setResourceType(ResourceType.DOCUMENTATION);
        resource.setUrl(url);
        resource.setSource(host);
        resource.setDifficulty(difficulty != null ? difficulty : "Intermediate");
        resource.setTopic(resolvedTopic != null ? resolvedTopic : "General");
        resource.setPublicationDate(LocalDate.now().toString());

        resource = resourceRepository.save(resource);

        try {
            createSectionAndIndexPages(resource, "Webpage Content", List.of(text));
        } catch (Exception e) {
            e.printStackTrace();
            throw new IOException("Failed to index webpage: " + e.getMessage());
        }

        resolvedTopic = resolveFinalTopic(resolvedTopic, resource.getId());
        String topicFolder = toTopicSlug(resolvedTopic);
        Path uploadPath = Paths.get(System.getProperty("user.dir"), UPLOAD_DIR).toAbsolutePath().normalize();
        Path targetDir = uploadPath.resolve(topicFolder);
        if (!Files.exists(targetDir)) {
            Files.createDirectories(targetDir);
        }
        String fileSlug = toTopicSlug(resource.getTitle());
        Path snapshotPath = targetDir.resolve(resource.getId() + "_" + fileSlug + ".txt");
        Files.writeString(snapshotPath, "Title: " + resource.getTitle() + "\nURL: " + url + "\nTopic: " + resolvedTopic + "\n\n" + text, StandardCharsets.UTF_8);

        resource.setTopic(resolvedTopic);
        resourceRepository.updateResourceTopicAndUrl(resource.getId(), resolvedTopic, url);

        return resource;
    }

    private void createSectionAndIndexPages(Resource resource, String sectionTitle, List<String> pages) {
        int totalPages = Math.max(1, pages.size());
        Section section = new Section();
        section.setId("sec-" + UUID.randomUUID().toString().substring(0, 8));
        section.setResourceId(resource.getId());
        section.setTitle(sectionTitle);
        section.setSectionNumber(1);
        section.setPageStart(1);
        section.setPageEnd(totalPages);
        section = sectionRepository.save(section);

        int chunkGlobalIndex = 1;
        for (int idx = 0; idx < pages.size(); idx++) {
            String pageText = pages.get(idx);
            if (pageText == null || pageText.trim().isEmpty()) {
                continue;
            }
            chunkGlobalIndex = chunkAndIndexPage(resource, section, pageText, idx + 1, chunkGlobalIndex);
        }
    }

    private String resolveFinalTopic(String resolvedTopic, String resourceId) {
        if (resolvedTopic != null) {
            return resolvedTopic;
        }
        String detected = resourceRepository.findDominantDomainForResource(resourceId);
        return (detected != null && !detected.isBlank()) ? detected : "General";
    }

    private List<String> extractPages(Path filePath, String ext) throws IOException {
        List<String> pages = new ArrayList<>();
        switch (ext) {
            case "pdf":
                try (PDDocument document = PDDocument.load(filePath.toFile())) {
                    PDFTextStripper pdfStripper = new PDFTextStripper();
                    int totalPages = document.getNumberOfPages();
                    for (int page = 1; page <= totalPages; page++) {
                        pdfStripper.setStartPage(page);
                        pdfStripper.setEndPage(page);
                        pages.add(pdfStripper.getText(document));
                    }
                }
                break;
            case "txt":
            case "md":
                pages.add(Files.readString(filePath, StandardCharsets.UTF_8));
                break;
            case "docx":
                try (InputStream is = Files.newInputStream(filePath);
                     XWPFDocument doc = new XWPFDocument(is);
                     XWPFWordExtractor extractor = new XWPFWordExtractor(doc)) {
                    pages.add(extractor.getText());
                }
                break;
            case "pptx":
                try (InputStream is = Files.newInputStream(filePath);
                     XMLSlideShow ppt = new XMLSlideShow(is)) {
                    for (XSLFSlide slide : ppt.getSlides()) {
                        StringBuilder slideText = new StringBuilder();
                        for (XSLFShape shape : slide.getShapes()) {
                            if (shape instanceof XSLFTextShape textShape && textShape.getText() != null) {
                                slideText.append(textShape.getText()).append("\n");
                            }
                        }
                        pages.add(slideText.toString());
                    }
                }
                break;
            default:
                throw new IOException("Unsupported file extension: " + ext);
        }
        return pages;
    }

    private int chunkAndIndexPage(Resource resource, Section section, String pageText, int pageNumber, int chunkGlobalIndex) {
        String[] words = pageText.split("\\s+");
        StringBuilder chunkContent = new StringBuilder();
        int wordCount = 0;

        for (int i = 0; i < words.length; i++) {
            chunkContent.append(words[i]).append(" ");
            wordCount++;

            if (wordCount >= 300 || i == words.length - 1) {
                String content = chunkContent.toString().trim();
                if (!content.isEmpty()) {
                    Chunk chunk = new Chunk();
                    chunk.setId("chk-" + UUID.randomUUID().toString().substring(0, 8));
                    chunk.setSectionId(section.getId());
                    chunk.setResourceId(resource.getId());
                    chunk.setContent(content);
                    chunk.setPageNumber(pageNumber);
                    chunk.setChunkIndex(chunkGlobalIndex++);

                    AiServiceClient.AiAnalysisResponse analysis = aiServiceClient.analyzeText(content);
                    if (analysis != null && analysis.chunk_embedding != null) {
                        chunk.setEmbedding(analysis.chunk_embedding);
                    }

                    chunkRepository.save(chunk);

                    if (analysis != null) {
                        int matched = 0;
                        if (analysis.chunk_embedding != null) {
                            matched = chunkRepository.linkChunkToConcepts(chunk.getId(), analysis.chunk_embedding);
                        }
                        if (matched == 0 && analysis.extracted_concepts != null) {
                            for (AiServiceClient.ConceptData cd : analysis.extracted_concepts) {
                                chunkRepository.linkDynamicConcept(chunk.getId(), cd.name, cd.embedding);
                            }
                        }
                    }
                }

                chunkContent = new StringBuilder();
                wordCount = 0;
                if (i != words.length - 1) {
                    int backtrack = Math.min(50, i);
                    for (int j = i - backtrack + 1; j <= i; j++) {
                        chunkContent.append(words[j]).append(" ");
                        wordCount++;
                    }
                }
            }
        }
        return chunkGlobalIndex;
    }

    private String getExtension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot >= 0 ? filename.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }

    private ResourceType resolveResourceType(String ext) {
        return switch (ext) {
            case "pdf" -> ResourceType.PDF;
            case "txt" -> ResourceType.TEXT;
            case "md" -> ResourceType.MARKDOWN;
            case "docx" -> ResourceType.DOCX;
            case "pptx" -> ResourceType.PPTX;
            default -> ResourceType.DOCUMENTATION;
        };
    }

    private String toTopicSlug(String topic) {
        String slug = topic.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        return slug.isEmpty() ? "general" : slug;
    }
}
