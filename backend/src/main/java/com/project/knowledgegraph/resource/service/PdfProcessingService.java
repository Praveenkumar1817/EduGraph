package com.project.knowledgegraph.resource.service;

import com.project.knowledgegraph.resource.domain.Resource;
import com.project.knowledgegraph.resource.domain.ResourceType;
import com.project.knowledgegraph.resource.repository.ResourceRepository;
import com.project.knowledgegraph.section.domain.Section;
import com.project.knowledgegraph.section.repository.SectionRepository;
import com.project.knowledgegraph.chunk.domain.Chunk;
import com.project.knowledgegraph.chunk.repository.ChunkRepository;
import com.project.knowledgegraph.chunk.service.ChunkTagger;
import com.project.knowledgegraph.concept.service.PrerequisiteLinker;
import org.jsoup.nodes.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class PdfProcessingService {

    @Autowired private ResourceRepository resourceRepository;
    @Autowired private SectionRepository sectionRepository;
    @Autowired private ChunkRepository chunkRepository;
    @Autowired private ChunkTagger chunkTagger;
    @Autowired private PrerequisiteLinker prerequisiteLinker;
    @Autowired private AiServiceClient aiServiceClient;
    @Autowired private UploadJobService uploadJobService;
    @Autowired private PublicPageFetcher publicPageFetcher;

    private static final String UPLOAD_DIR = "uploads/";
    /** Similarity of a keyword and its passage from which it is a subject of its own, not a word like "Friday" */
    private static final double NEW_CONCEPT_MIN_COSINE = 0.74;
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?](?=\\s|$)");

    public Resource processPdf(MultipartFile file, String title, String description, String difficulty, String topic) throws IOException {
        Path uploadPath = Paths.get(System.getProperty("user.dir"), UPLOAD_DIR).toAbsolutePath().normalize();
        if (!Files.exists(uploadPath)) {
            Files.createDirectories(uploadPath);
        }

        String originalFilename = file.getOriginalFilename() != null ? file.getOriginalFilename() : "upload.pdf";
        String fileName = UUID.randomUUID() + "_" + originalFilename;
        Path filePath = uploadPath.resolve(fileName);
        file.transferTo(filePath.toFile());
        return processSavedFile(filePath, originalFilename, fileName, title, description, difficulty, topic, null);
    }

    public Resource processSavedFile(Path filePath, String originalFilename, String fileName, String title, String description, String difficulty, String topic, String jobId) throws IOException {
        Path uploadPath = Paths.get(System.getProperty("user.dir"), UPLOAD_DIR).toAbsolutePath().normalize();
        String ext = getExtension(originalFilename);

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
            if (jobId != null) uploadJobService.updateProgress(jobId, "Extracting text...", 0, 0);
            List<String> pages = DocumentText.pages(filePath, ext);
            createSectionAndIndexPages(resource, "Document Body", pages, jobId);
        } catch (Exception e) {
            e.printStackTrace();
            if (jobId != null) uploadJobService.fail(jobId, e.getMessage());
            throw new IOException("Failed to process file: " + e.getMessage());
        }

        if (jobId != null) uploadJobService.updateProgress(jobId, "Organizing into topic folder...", 1, 1);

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
        if (jobId != null) uploadJobService.complete(jobId, resource.getId());

        return resource;
    }

    public Resource processUrl(String url, String title, String description, String difficulty, String topic) throws IOException {
        if (url == null || (!url.startsWith("http://") && !url.startsWith("https://"))) {
            throw new IOException("URL must start with http:// or https://");
        }

        Document doc;
        try {
            doc = publicPageFetcher.fetch(url);
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage());
        }

        String pageTitle = doc.title();
        String text = WebPageText.of(doc);
        if (text.isEmpty()) {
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
            createSectionAndIndexPages(resource, "Webpage Content", List.of(text), null);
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

    /** Saves student-written or pasted study notes directly into the library and indexes their chunks. */
    public Resource processQuickNote(String title, String content, String difficulty, String topic) throws IOException {
        if (content == null || content.isBlank()) {
            throw new IOException("Note content cannot be empty.");
        }
        String resolvedTitle = (title != null && !title.isBlank()) ? title.trim() : "Study Notes";
        String resolvedTopic = (topic != null && !topic.trim().isEmpty() && !"AUTO".equalsIgnoreCase(topic.trim()))
                ? topic.trim()
                : null;

        Resource resource = new Resource();
        resource.setId("res-" + UUID.randomUUID().toString().substring(0, 8));
        resource.setTitle(resolvedTitle);
        resource.setDescription("Student study note added from guided study");
        resource.setResourceType(ResourceType.TEXT);
        resource.setSource("Quick Study Note");
        resource.setDifficulty(difficulty != null && !difficulty.isBlank() ? difficulty : "Intermediate");
        resource.setTopic(resolvedTopic != null ? resolvedTopic : "General");
        resource.setPublicationDate(LocalDate.now().toString());
        resource = resourceRepository.save(resource);

        createSectionAndIndexPages(resource, "Study Notes", List.of(content.trim()), null);

        resolvedTopic = resolveFinalTopic(resolvedTopic, resource.getId());
        String topicFolder = toTopicSlug(resolvedTopic);
        Path uploadPath = Paths.get(System.getProperty("user.dir"), UPLOAD_DIR).toAbsolutePath().normalize();
        Path targetDir = uploadPath.resolve(topicFolder);
        if (!Files.exists(targetDir)) {
            Files.createDirectories(targetDir);
        }
        Path notePath = targetDir.resolve(resource.getId() + "_" + toTopicSlug(resolvedTitle) + ".txt");
        Files.writeString(notePath, "Title: " + resolvedTitle + "\nTopic: " + resolvedTopic + "\n\n" + content.trim(), StandardCharsets.UTF_8);

        resource.setTopic(resolvedTopic);
        resource.setUrl("/api/files/" + topicFolder + "/" + notePath.getFileName());
        resourceRepository.updateResourceTopicAndUrl(resource.getId(), resolvedTopic, resource.getUrl());
        return resource;
    }

    private void createSectionAndIndexPages(Resource resource, String sectionTitle, List<String> pages, String jobId) {
        List<String> cleanedPages = cleanExtractedPages(pages, resource.getTitle());
        int totalPages = Math.max(1, cleanedPages.size());
        Section section = new Section();
        section.setId("sec-" + UUID.randomUUID().toString().substring(0, 8));
        section.setResourceId(resource.getId());
        section.setTitle(sectionTitle);
        section.setSectionNumber(1);
        section.setPageStart(1);
        section.setPageEnd(totalPages);
        section = sectionRepository.save(section);

        int estimatedChunks = Math.max(1, cleanedPages.stream()
                .filter(p -> p != null && !p.trim().isEmpty())
                .mapToInt(p -> Math.max(1, (p.trim().split("\\s+").length + 249) / 250))
                .sum());

        int chunkGlobalIndex = 1;
        for (int idx = 0; idx < cleanedPages.size(); idx++) {
            String pageText = cleanedPages.get(idx);
            if (pageText == null || pageText.trim().isEmpty()) {
                continue;
            }
            chunkGlobalIndex = chunkAndIndexPage(resource, section, pageText, idx + 1, chunkGlobalIndex, jobId, estimatedChunks);
        }

        if (jobId != null) uploadJobService.updateProgress(jobId, "Looking for prerequisites...", chunkGlobalIndex - 1, chunkGlobalIndex - 1);
        try {
            prerequisiteLinker.learnFrom(resource.getId());
        } catch (RuntimeException e) {
            // The material itself is stored and usable
            System.err.println("No prerequisites were read from " + resource.getId() + ": " + e.getMessage());
        }
    }

    /**
     * Removes repeating headers/footers, page numbers, URLs, social handles,
     * TOC dot-leaders, and PDF hyphenation artifacts before semantic chunking.
     */
    public static List<String> cleanExtractedPages(List<String> rawPages, String resourceTitle) {
        if (rawPages == null || rawPages.isEmpty()) return List.of();

        // 1. Detect repeating short lines across pages (running headers/footers/titles)
        Map<String, Integer> linePageFreq = new HashMap<>();
        if (rawPages.size() >= 3) {
            for (String page : rawPages) {
                if (page == null) continue;
                Set<String> seenOnPage = new HashSet<>();
                for (String rawLine : page.split("\\r?\\n")) {
                    String norm = rawLine.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
                    if (norm.length() >= 3 && norm.length() <= 90 && seenOnPage.add(norm)) {
                        linePageFreq.merge(norm, 1, Integer::sum);
                    }
                }
            }
        }
        // Running heads that differ only in their page number, such as "Chapter 4 | Page 12"
        Map<String, Integer> edgeFreq = new HashMap<>();
        for (String page : rawPages) edgeLines(page).forEach(line -> edgeFreq.merge(line, 1, Integer::sum));

        int repeatThreshold = Math.max(3, (int) Math.ceil(rawPages.size() * 0.35));
        String normTitle = resourceTitle != null
                ? resourceTitle.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT)
                : "";

        List<String> cleanedPages = new ArrayList<>(rawPages.size());
        for (String page : rawPages) {
            if (page == null || page.isBlank()) {
                cleanedPages.add("");
                continue;
            }
            // Join PDF end-of-line hyphenations (e.g., "transac-\ntions" -> "transactions")
            String dehyphenated = page.replaceAll("(?m)([a-zA-Z])-[\\r\\n]+([a-zA-Z])", "$1$2");
            StringBuilder sb = new StringBuilder();
            Set<String> runningHeads = edgeLines(page);
            runningHeads.removeIf(line -> edgeFreq.get(line) < repeatThreshold);
            for (String rawLine : dehyphenated.split("\\r?\\n")) {
                String line = rawLine.trim();
                if (line.isEmpty()) {
                    if (sb.length() > 0 && !sb.toString().endsWith("\n\n")) {
                        sb.append("\n");
                    }
                    continue;
                }
                String norm = line.replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);

                // Skip repeating headers/footers across pages
                if (rawPages.size() >= 3 && linePageFreq.getOrDefault(norm, 0) >= repeatThreshold) {
                    continue;
                }
                if (runningHeads.contains(withoutNumbers(norm))) {
                    continue;
                }
                // Skip exact repeating document title lines
                if (!normTitle.isEmpty() && norm.equals(normTitle)) {
                    continue;
                }
                // Skip standalone page numbers & labels
                if (norm.matches("^\\d{1,4}$")
                        || norm.matches("^[-–—]\\s*\\d{1,4}\\s*[-–—]$")
                        || norm.matches("^page\\s*\\d+(\\s*(of|/)\\s*\\d+)?$")
                        || norm.matches("^\\d+\\s*/\\s*\\d+$")
                        || norm.matches("^\\d+\\s*\\|\\s*p\\s*a\\s*g\\s*e$")) {
                    continue;
                }
                // Skip Table of Contents dot-leader lines
                if (line.matches(".*\\.{4,}\\s*\\d+$")) {
                    continue;
                }
                // Strip URLs, emails, @handles, spaced watermarks, and web tutorial chrome
                line = stripBoilerplate(line);

                if (line.length() < 3) continue;
                sb.append(line).append("\n");
            }
            cleanedPages.add(sb.toString().trim());
        }
        return joinSentencesAcrossPages(cleanedPages.stream().map(PdfProcessingService::unwrapLines).toList());
    }

    /** The first and last two lines of a page that hold a number, with the number left out. */
    private static Set<String> edgeLines(String page) {
        if (page == null) return new HashSet<>();
        List<String> lines = page.lines().map(l -> l.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT)).filter(l -> !l.isEmpty()).toList();
        Set<String> edges = new HashSet<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if ((i < 2 || i >= lines.size() - 2) && line.length() <= 90 && line.matches(".*\\d.*")) edges.add(withoutNumbers(line));
        }
        return edges;
    }

    private static String withoutNumbers(String line) {
        return line.replaceAll("\\d+", "#");
    }

    /** Removes URLs, social handles, PDF split ligatures, and tutorial-site chrome from a line or passage. */
    public static String stripBoilerplate(String text) {
        if (text == null || text.isBlank()) return "";
        String cleaned = text
                .replaceAll("(?i)https?://\\S+", " ")
                .replaceAll("(?i)www\\.\\S+", " ")
                .replaceAll("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b", " ")
                .replaceAll("(?i)@[a-z0-9_.-]+", " ")
                .replaceAll("(?i)\\bw\\s+w\\s+w\\s*\\.\\s*\\S+", " ")
                .replaceAll("(?i)\\b(all rights reserved|copyright\\s*©[^\\n]*|follow us on[^\\n]*|subscribe to[^\\n]*)\\b", " ")
                .replaceAll("(?i)\\bPrint Page\\s+Previous\\s+Next\\s+Advertisements\\b", " ")
                .replaceAll("(?i)\\b(Home\\s+Whiteboard\\s+Practice\\s+Code\\s+.*?Quick Guide\\s+Resources\\s+Discussion)\\b", " ")
                .replaceAll("(?i)^(?:[^.?!\\n]*?\\bSelected Reading\\b.*?\\bQuick Guide\\s+Resources\\s+Discussion)\\s+", "")
                .replaceAll("(?i)^(?:c\\.content\\s+)?Home\\s+Whiteboard\\s+Practice\\s+Code\\b[^.?!]*$", "")
                .replaceAll("(?i)^Fit Algorithm\\s+Worst Fit Algorithm\\b.*?\\bQuick Guide\\s+Resources\\s+Discussion\\s*", "")
                .replaceAll("\\bPa\\s+ern\\b", "Pattern")
                .replaceAll("\\bpro\\s+cess\\s*es\\b", "processes")
                .replaceAll("\\s+", " ")
                .trim();
        if (cleaned.length() > 140 && !cleaned.matches(".*[.!?](\\s|$).*")) {
            return "";
        }
        return cleaned;
    }

    /** Joins the lines of a paragraph that were only broken at the margin of the page. */
    static String unwrapLines(String page) {
        return page.replaceAll("(?m)(?<=^.{60,400}[^.!?:;\\s])\\n(?=[^\\s•●▪*+–-])(?!\\(?\\w{1,3}[.)] |(?:Q|A|Ans)\\s*:)", " ");
    }

    /** A sentence that runs on to the next page belongs to the page it starts on. */
    static List<String> joinSentencesAcrossPages(List<String> pages) {
        List<String> joined = new ArrayList<>(pages);
        for (int i = 0; i + 1 < joined.size(); i++) {
            String page = joined.get(i), next = joined.get(i + 1);
            if (page.isEmpty() || !page.matches("(?s).*[\\p{L}\\p{N},]") || !next.matches("(?s)\\p{Ll}.*")) continue;
            Matcher end = SENTENCE_END.matcher(next);
            // Without an end in the first paragraph this is a list or a diagram, not a sentence
            if (!end.find() || next.substring(0, end.end()).contains("\n\n")) continue;
            joined.set(i, page + " " + next.substring(0, end.end()).trim());
            joined.set(i + 1, next.substring(end.end()).trim());
        }
        return joined;
    }

    private String resolveFinalTopic(String resolvedTopic, String resourceId) {
        if (resolvedTopic != null) {
            return resolvedTopic;
        }
        String detected = resourceRepository.findDominantDomainForResource(resourceId);
        return (detected != null && !detected.isBlank()) ? detected : "General";
    }

    private int chunkAndIndexPage(Resource resource, Section section, String pageText, int pageNumber, int chunkGlobalIndex, String jobId, int estimatedChunks) {
        List<String> semanticChunks = aiServiceClient.semanticChunk(pageText);
        if (semanticChunks == null || semanticChunks.isEmpty()) {
            semanticChunks = fallbackSentenceChunks(pageText, 280);
        }

        int totalForJob = Math.max(estimatedChunks, chunkGlobalIndex + semanticChunks.size() - 1);
        for (String content : semanticChunks) {
            String trimmed = content != null ? content.trim() : "";
            if (trimmed.isEmpty() || trimmed.split("\\s+").length < 6) continue;

            if (jobId != null) {
                uploadJobService.updateProgress(jobId, "Embedding & mapping chunk " + chunkGlobalIndex + "...", chunkGlobalIndex, totalForJob);
            }

            Chunk chunk = new Chunk();
            chunk.setId("chk-" + UUID.randomUUID().toString().substring(0, 8));
            chunk.setSectionId(section.getId());
            chunk.setResourceId(resource.getId());
            chunk.setContent(trimmed);
            chunk.setPageNumber(pageNumber);
            chunk.setChunkIndex(chunkGlobalIndex++);

            AiServiceClient.AiAnalysisResponse analysis = aiServiceClient.analyzeText(trimmed);
            if (analysis != null && analysis.chunk_embedding != null) {
                chunk.setEmbedding(analysis.chunk_embedding);
            }

            chunkRepository.save(chunk);

            if (analysis != null) {
                int matched = 0;
                if (analysis.chunk_embedding != null) {
                    matched = chunkTagger.tag(chunk.getId());
                }
                if (matched == 0 && analysis.extracted_concepts != null) {
                    for (AiServiceClient.ConceptData cd : analysis.extracted_concepts) {
                        if (cosine(analysis.chunk_embedding, cd.embedding) >= NEW_CONCEPT_MIN_COSINE) {
                            chunkRepository.linkDynamicConcept(chunk.getId(), cd.name, cd.embedding);
                        }
                    }
                }
            }
        }
        return chunkGlobalIndex;
    }

    static double cosine(List<Double> a, List<Double> b) {
        if (a == null || b == null || a.size() != b.size()) return 0;
        double dot = 0, normA = 0, normB = 0;
        for (int i = 0; i < a.size(); i++) {
            dot += a.get(i) * b.get(i);
            normA += a.get(i) * a.get(i);
            normB += b.get(i) * b.get(i);
        }
        return normA == 0 || normB == 0 ? 0 : dot / Math.sqrt(normA * normB);
    }

    private List<String> fallbackSentenceChunks(String text, int maxWords) {
        List<String> result = new ArrayList<>();
        String[] sentences = text.trim().split("(?<=[.!?])\\s+");
        StringBuilder buf = new StringBuilder();
        int count = 0;
        for (String s : sentences) {
            int w = s.split("\\s+").length;
            if (count + w > maxWords && count > 0) {
                result.add(buf.toString().trim());
                buf = new StringBuilder();
                count = 0;
            }
            buf.append(s).append(" ");
            count += w;
        }
        if (buf.length() > 0) {
            result.add(buf.toString().trim());
        }
        return result;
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
