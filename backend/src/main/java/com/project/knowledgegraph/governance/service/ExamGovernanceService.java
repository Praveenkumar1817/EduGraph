package com.project.knowledgegraph.governance.service;

import com.project.knowledgegraph.auth.CurrentUser;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.governance.dto.ExamAuditReportDto;
import com.project.knowledgegraph.learning.service.GraphMetricsService;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class ExamGovernanceService {

    /** Courses created before ownership was recorded belong to the demo user, the only one who could create them. */
    private static final String LEGACY_OWNER = GraphMetricsService.DEFAULT_USER_ID;

    private final Neo4jClient neo4jClient;
    private final AiServiceClient aiServiceClient;

    public ExamGovernanceService(Neo4jClient neo4jClient, AiServiceClient aiServiceClient) {
        this.neo4jClient = neo4jClient;
        this.aiServiceClient = aiServiceClient;
    }

    /** 404 for an unknown course, 403 for another faculty member's. */
    private void requireOwnedCourse(String courseId, String facultyId) {
        Map<String, Object> course = neo4jClient.query("""
                MATCH (c:ObeCourse {id: $courseId})
                RETURN coalesce(c.ownerId, $defaultOwner) AS ownerId
                """)
                .bind(courseId).to("courseId")
                .bind(LEGACY_OWNER).to("defaultOwner")
                .fetch()
                .one()
                .orElseThrow(() -> new ResourceNotFoundException("Course not found"));
        CurrentUser.requireOwner(String.valueOf(course.get("ownerId")), facultyId);
    }

    public List<Map<String, Object>> listCourses(String facultyId) {
        return new ArrayList<>(
                neo4jClient.query("""
                        MATCH (c:ObeCourse)
                        WHERE coalesce(c.ownerId, $defaultOwner) = $facultyId
                        OPTIONAL MATCH (c)-[:HAS_UNIT]->(u:ObeUnit)
                        OPTIONAL MATCH (m:ObeMaterial {courseId: c.id})
                        WITH c, collect(DISTINCT u) AS units, count(DISTINCT m) AS materialCount
                        RETURN c.id AS id,
                               c.name AS name,
                               c.code AS code,
                               c.createdAt AS createdAt,
                               coalesce(c.ownerId, $defaultOwner) AS ownerId,
                               size(units) AS unitCount,
                               materialCount
                        ORDER BY c.createdAt DESC
                        """)
                        .bind(facultyId).to("facultyId")
                        .bind(LEGACY_OWNER).to("defaultOwner")
                        .fetch()
                        .all()
        );
    }

    public Map<String, Object> createCourseFromSyllabus(
            String facultyId,
            String courseName,
            String courseCode,
            String syllabusText,
            MultipartFile syllabusFile
    ) throws IOException {
        String rawText = syllabusText != null ? syllabusText.trim() : "";
        if (syllabusFile != null && !syllabusFile.isEmpty()) {
            List<String> pages = extractPages(syllabusFile);
            rawText = String.join("\n", pages).trim();
        }
        if (rawText.isEmpty()) {
            throw new IOException("Syllabus text or file is required.");
        }

        List<String> unitLines = parseSyllabusUnits(rawText);
        if (unitLines.isEmpty()) {
            unitLines = List.of(rawText.substring(0, Math.min(400, rawText.length())));
        }

        List<List<Double>> embeddings = aiServiceClient.generateBatchEmbeddings(unitLines);
        String courseId = "obe-" + UUID.randomUUID().toString().substring(0, 8);
        String now = Instant.now().toString();

        neo4jClient.query("""
                CREATE (c:ObeCourse {
                    id: $id,
                    name: $name,
                    code: $code,
                    ownerId: $ownerId,
                    createdAt: $ts
                })
                """)
                .bind(courseId).to("id")
                .bind(facultyId).to("ownerId")
                .bind(courseName != null && !courseName.isBlank() ? courseName.trim() : "Untitled Course").to("name")
                .bind(courseCode != null ? courseCode.trim() : "CS-OBE").to("code")
                .bind(now).to("ts")
                .run();

        for (int i = 0; i < unitLines.size(); i++) {
            String unitText = unitLines.get(i);
            List<Double> emb = (i < embeddings.size()) ? embeddings.get(i) : List.of();
            String unitId = "unit-" + UUID.randomUUID().toString().substring(0, 8);
            String title = unitText.length() > 90 ? unitText.substring(0, 90) + "..." : unitText;
            String coCode = extractCoCode(unitText, i + 1);

            neo4jClient.query("""
                    MATCH (c:ObeCourse {id: $courseId})
                    CREATE (u:ObeUnit {
                        id: $unitId,
                        courseId: $courseId,
                        unitNumber: $num,
                        coCode: $coCode,
                        title: $title,
                        content: $content,
                        embedding: $embedding
                    })
                    CREATE (c)-[:HAS_UNIT]->(u)
                    """)
                    .bind(courseId).to("courseId")
                    .bind(unitId).to("unitId")
                    .bind(i + 1).to("num")
                    .bind(coCode).to("coCode")
                    .bind(title).to("title")
                    .bind(unitText).to("content")
                    .bind(emb).to("embedding")
                    .run();
        }

        return courseDetails(courseId);
    }

    public Map<String, Object> uploadCourseMaterial(String courseId, String facultyId, String sectionLabel, MultipartFile file) throws IOException {
        requireOwnedCourse(courseId, facultyId);
        if (file == null || file.isEmpty()) {
            throw new IOException("Material file is required.");
        }
        String fileName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "material.pdf";
        String section = (sectionLabel != null && !sectionLabel.isBlank()) ? sectionLabel.trim() : "Section A";
        List<String> pages = extractPages(file);

        List<String> validPages = new ArrayList<>();
        List<Integer> pageNums = new ArrayList<>();
        for (int i = 0; i < pages.size(); i++) {
            String p = pages.get(i) != null ? pages.get(i).trim() : "";
            if (!p.isEmpty()) {
                validPages.add(p);
                pageNums.add(i + 1);
            }
        }
        if (validPages.isEmpty()) {
            throw new IOException("No readable text found in uploaded file.");
        }

        List<List<Double>> embeddings = aiServiceClient.generateBatchEmbeddings(validPages);

        for (int i = 0; i < validPages.size(); i++) {
            String content = validPages.get(i);
            int pageNum = pageNums.get(i);
            List<Double> emb = (i < embeddings.size()) ? embeddings.get(i) : List.of();
            String matId = "mat-" + UUID.randomUUID().toString().substring(0, 8);

            neo4jClient.query("""
                    CREATE (m:ObeMaterial {
                        id: $matId,
                        courseId: $courseId,
                        fileName: $fileName,
                        sectionLabel: $section,
                        pageNumber: $pageNum,
                        content: $content,
                        embedding: $embedding
                    })
                    WITH m
                    MATCH (u:ObeUnit {courseId: $courseId})
                    WHERE size(u.embedding) > 0 AND size($embedding) > 0
                    WITH m, u, vector.similarity.cosine(u.embedding, $embedding) AS sim
                    WHERE sim > 0.35
                    WITH m, u, sim
                    ORDER BY sim DESC
                    LIMIT 2
                    MERGE (m)-[rel:COVERS_UNIT]->(u)
                    SET rel.similarity = sim
                    """)
                    .bind(matId).to("matId")
                    .bind(courseId).to("courseId")
                    .bind(fileName).to("fileName")
                    .bind(section).to("section")
                    .bind(pageNum).to("pageNum")
                    .bind(content).to("content")
                    .bind(emb).to("embedding")
                    .run();
        }

        return courseDetails(courseId);
    }

    public Map<String, Object> getCourseDetails(String courseId, String facultyId) {
        requireOwnedCourse(courseId, facultyId);
        return courseDetails(courseId);
    }

    private Map<String, Object> courseDetails(String courseId) {
        Map<String, Object> course = neo4jClient.query("""
                MATCH (c:ObeCourse {id: $courseId})
                RETURN c.id AS id, c.name AS name, c.code AS code, c.createdAt AS createdAt,
                       coalesce(c.ownerId, $defaultOwner) AS ownerId
                """)
                .bind(LEGACY_OWNER).to("defaultOwner")
                .bind(courseId).to("courseId")
                .fetch()
                .one()
                .orElse(Map.of());

        List<Map<String, Object>> units = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (c:ObeCourse {id: $courseId})-[:HAS_UNIT]->(u:ObeUnit)
                        OPTIONAL MATCH (m:ObeMaterial)-[rel:COVERS_UNIT]->(u)
                        WITH u,
                             collect(DISTINCT CASE WHEN m IS NOT NULL THEN {
                                 fileName: m.fileName,
                                 section: m.sectionLabel,
                                 pageNumber: m.pageNumber,
                                 similarity: round(rel.similarity * 1000.0) / 1000.0
                             } END) AS coveredBy
                        RETURN u.id AS id,
                               u.unitNumber AS unitNumber,
                               coalesce(u.coCode, 'CO' + toString(u.unitNumber)) AS coCode,
                               u.title AS title,
                               u.content AS content,
                               [x IN coveredBy WHERE x IS NOT NULL] AS coveredBy
                        ORDER BY u.unitNumber ASC
                        """)
                        .bind(courseId).to("courseId")
                        .fetch()
                        .all()
        );

        long coveredCount = units.stream().filter(u -> {
            @SuppressWarnings("unchecked")
            List<Object> cb = (List<Object>) u.get("coveredBy");
            return cb != null && !cb.isEmpty();
        }).count();

        int coveragePct = !units.isEmpty() ? (int) Math.round((coveredCount * 100.0) / units.size()) : 0;

        // Multi-section slide consistency check (different sections covering same unit)
        List<Map<String, Object>> sectionChecks = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (m1:ObeMaterial {courseId: $courseId})-[:COVERS_UNIT]->(u:ObeUnit)<-[:COVERS_UNIT]-(m2:ObeMaterial {courseId: $courseId})
                        WHERE m1.sectionLabel < m2.sectionLabel
                          AND size(m1.embedding) > 0 AND size(m2.embedding) > 0
                        WITH u, m1, m2, vector.similarity.cosine(m1.embedding, m2.embedding) AS sim
                        WHERE sim < 0.72
                        WITH u, m1, m2, sim
                        RETURN u.title AS unitTitle,
                               m1.id AS matAId, m1.sectionLabel AS sectionA, m1.fileName AS fileA, m1.pageNumber AS pageA, left(m1.content, 260) AS snippetA, m1.content AS fullA,
                               m2.id AS matBId, m2.sectionLabel AS sectionB, m2.fileName AS fileB, m2.pageNumber AS pageB, left(m2.content, 260) AS snippetB, m2.content AS fullB,
                               round(sim * 1000.0) / 1000.0 AS similarity
                        ORDER BY similarity ASC
                        LIMIT 10
                        """)
                        .bind(courseId).to("courseId")
                        .fetch()
                        .all()
        );

        List<Map<String, Object>> enrichedConsistency = new ArrayList<>();
        for (Map<String, Object> row : sectionChecks) {
            Map<String, Object> item = new LinkedHashMap<>(row);
            String fullA = String.valueOf(row.get("fullA"));
            String fullB = String.valueOf(row.get("fullB"));
            AiServiceClient.NliResponse nli = aiServiceClient.classifyNli(fullA, fullB);
            item.put("nliLabel", nli != null ? nli.label : "UNAVAILABLE");
            item.put("nliConfidence", nli != null ? nli.confidence : 0.0);
            item.remove("fullA");
            item.remove("fullB");
            enrichedConsistency.add(item);
        }

        List<Map<String, Object>> materialsSummary = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (m:ObeMaterial {courseId: $courseId})
                        RETURN m.fileName AS fileName, m.sectionLabel AS section, count(m) AS slideCount
                        ORDER BY m.sectionLabel ASC, m.fileName ASC
                        """)
                        .bind(courseId).to("courseId")
                        .fetch()
                        .all()
        );

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("course", course);
        result.put("units", units);
        result.put("materials", materialsSummary);
        result.put("coveredUnits", coveredCount);
        result.put("totalUnits", units.size());
        result.put("coveragePct", coveragePct);
        result.put("sectionConsistency", enrichedConsistency);
        return result;
    }

    public ExamAuditReportDto auditQuestionPaper(String courseId, String facultyId, String examText, MultipartFile examFile, Integer minHotPct) throws IOException {
        requireOwnedCourse(courseId, facultyId);
        int targetHotPct = (minHotPct != null && minHotPct >= 0 && minHotPct <= 100) ? minHotPct : 40;
        String rawExam = examText != null ? examText.trim() : "";
        String fileName = "Draft_Exam";
        if (examFile != null && !examFile.isEmpty()) {
            fileName = examFile.getOriginalFilename() != null ? examFile.getOriginalFilename() : "Draft_Exam";
            rawExam = String.join("\n", extractPages(examFile)).trim();
        }
        if (rawExam.isEmpty()) {
            throw new IOException("Exam paper text or file is required.");
        }

        List<String> questions = parseQuestions(rawExam);
        if (questions.isEmpty()) {
            throw new IOException("Could not detect any questions in the uploaded exam paper.");
        }

        List<List<Double>> qEmbeddings = aiServiceClient.generateBatchEmbeddings(questions);

        Map<String, Integer> bloomDistribution = new LinkedHashMap<>();
        for (String lvl : List.of("Remember", "Understand", "Apply", "Analyze", "Evaluate", "Create")) {
            bloomDistribution.put(lvl, 0);
        }
        Map<String, Integer> unitMarks = new LinkedHashMap<>();
        Map<String, Integer> coMarks = new LinkedHashMap<>();
        int totalMarks = 0;
        int hotMarks = 0;
        int inSyllabusCount = 0;
        int outOfSyllabusCount = 0;

        List<ExamAuditReportDto.QuestionAuditItem> auditedQuestions = new ArrayList<>();

        for (int i = 0; i < questions.size(); i++) {
            String qText = questions.get(i);
            List<Double> qEmb = (i < qEmbeddings.size()) ? qEmbeddings.get(i) : List.of();
            int marks = extractMarks(qText);
            String bloom = classifyBloomsLevel(qText);
            bloomDistribution.merge(bloom, 1, Integer::sum);
            totalMarks += marks;
            if (isHigherOrderBloom(bloom)) {
                hotMarks += marks;
            }

            Map<String, Object> bestUnit = null;
            if (!qEmb.isEmpty()) {
                bestUnit = neo4jClient.query("""
                        MATCH (u:ObeUnit {courseId: $courseId})
                        WHERE size(u.embedding) > 0
                        WITH u, vector.similarity.cosine(u.embedding, $qEmb) AS sim
                        ORDER BY sim DESC
                        LIMIT 1
                        RETURN u.unitNumber AS unitNumber,
                               coalesce(u.coCode, 'CO' + toString(u.unitNumber)) AS coCode,
                               u.title AS unitTitle,
                               round(sim * 1000.0) / 1000.0 AS similarity
                        """)
                        .bind(courseId).to("courseId")
                        .bind(qEmb).to("qEmb")
                        .fetch()
                        .one()
                        .orElse(null);
            }

            double unitSim = bestUnit != null && bestUnit.get("similarity") instanceof Number n ? n.doubleValue() : 0.0;
            boolean inSyllabus = isInSyllabus(unitSim);
            if (inSyllabus) {
                inSyllabusCount++;
                String uKey = "Unit " + bestUnit.get("unitNumber") + ": " + bestUnit.get("unitTitle");
                unitMarks.merge(uKey, marks, Integer::sum);
                String coKey = String.valueOf(bestUnit.get("coCode"));
                coMarks.merge(coKey, marks, Integer::sum);
            } else {
                outOfSyllabusCount++;
                unitMarks.merge("Out-of-Syllabus", marks, Integer::sum);
            }

            List<Map<String, Object>> citations = new ArrayList<>();
            if (!qEmb.isEmpty()) {
                citations.addAll(
                        neo4jClient.query("""
                                MATCH (m:ObeMaterial {courseId: $courseId})
                                WHERE size(m.embedding) > 0
                                WITH m, vector.similarity.cosine(m.embedding, $qEmb) AS sim
                                WHERE sim > 0.35
                                WITH m, sim
                                ORDER BY sim DESC
                                LIMIT 2
                                RETURN m.fileName AS fileName,
                                       m.sectionLabel AS section,
                                       m.pageNumber AS pageNumber,
                                       round(sim * 1000.0) / 1000.0 AS similarity,
                                       left(m.content, 240) AS answerExcerpt
                                """)
                                .bind(courseId).to("courseId")
                                .bind(qEmb).to("qEmb")
                                .fetch()
                                .all()
                );
            }

            Integer matchedUnitNum = inSyllabus && bestUnit.get("unitNumber") instanceof Number n ? n.intValue() : null;
            auditedQuestions.add(new ExamAuditReportDto.QuestionAuditItem(
                    i + 1,
                    qText,
                    marks,
                    bloom,
                    inSyllabus ? "IN_SYLLABUS" : "OUT_OF_SYLLABUS",
                    inSyllabus ? String.valueOf(bestUnit.get("unitTitle")) : null,
                    matchedUnitNum,
                    inSyllabus ? String.valueOf(bestUnit.get("coCode")) : null,
                    unitSim,
                    citations
            ));
        }

        int hotPct = totalMarks > 0 ? (int) Math.round((hotMarks * 100.0) / totalMarks) : 0;

        Collection<Map<String, Object>> courseCoRows = neo4jClient.query("""
                MATCH (u:ObeUnit {courseId: $courseId})
                RETURN DISTINCT coalesce(u.coCode, 'CO' + toString(u.unitNumber)) AS coCode
                ORDER BY coCode ASC
                """).bind(courseId).to("courseId").fetch().all();

        List<String> missingCos = new ArrayList<>();
        for (Map<String, Object> r : courseCoRows) {
            String co = String.valueOf(r.get("coCode"));
            if (!coMarks.containsKey(co)) {
                missingCos.add(co);
            }
        }

        List<String> blueprintWarnings = buildBlueprintWarnings(hotPct, targetHotPct, missingCos, outOfSyllabusCount);

        ExamAuditReportDto.AuditSummary summary = new ExamAuditReportDto.AuditSummary(
                fileName,
                auditedQuestions.size(),
                totalMarks,
                inSyllabusCount,
                outOfSyllabusCount,
                Math.round((inSyllabusCount * 100.0) / auditedQuestions.size()),
                hotPct,
                targetHotPct,
                missingCos,
                blueprintWarnings.isEmpty() ? "PASS" : "NEEDS_REVISION",
                blueprintWarnings,
                bloomDistribution,
                unitMarks,
                coMarks
        );

        return new ExamAuditReportDto(summary, auditedQuestions);
    }

    public void deleteCourse(String courseId, String facultyId) {
        requireOwnedCourse(courseId, facultyId);
        neo4jClient.query("""
                MATCH (c:ObeCourse {id: $courseId})
                OPTIONAL MATCH (c)-[:HAS_UNIT]->(u:ObeUnit)
                OPTIONAL MATCH (m:ObeMaterial {courseId: $courseId})
                DETACH DELETE c, u, m
                """)
                .bind(courseId).to("courseId")
                .run();
    }

    public Map<String, Object> deleteCourseMaterial(String courseId, String facultyId, String fileName, String sectionLabel) {
        requireOwnedCourse(courseId, facultyId);
        neo4jClient.query("""
                MATCH (m:ObeMaterial {courseId: $courseId, fileName: $fileName})
                WHERE $section IS NULL OR $section = '' OR m.sectionLabel = $section
                DETACH DELETE m
                """)
                .bind(courseId).to("courseId")
                .bind(fileName).to("fileName")
                .bind(sectionLabel == null ? "" : sectionLabel).to("section")
                .run();
        return courseDetails(courseId);
    }

    private List<String> extractPages(MultipartFile file) throws IOException {
        String name = file.getOriginalFilename() != null ? file.getOriginalFilename().toLowerCase(Locale.ROOT) : "";
        List<String> pages = new ArrayList<>();
        if (name.endsWith(".pdf")) {
            try (InputStream is = file.getInputStream(); PDDocument doc = PDDocument.load(is)) {
                PDFTextStripper stripper = new PDFTextStripper();
                for (int p = 1; p <= doc.getNumberOfPages(); p++) {
                    stripper.setStartPage(p);
                    stripper.setEndPage(p);
                    pages.add(stripper.getText(doc));
                }
            }
        } else if (name.endsWith(".docx")) {
            try (InputStream is = file.getInputStream();
                 XWPFDocument doc = new XWPFDocument(is);
                 XWPFWordExtractor extractor = new XWPFWordExtractor(doc)) {
                pages.add(extractor.getText());
            }
        } else if (name.endsWith(".pptx")) {
            try (InputStream is = file.getInputStream(); XMLSlideShow ppt = new XMLSlideShow(is)) {
                for (XSLFSlide slide : ppt.getSlides()) {
                    StringBuilder sb = new StringBuilder();
                    for (XSLFShape shape : slide.getShapes()) {
                        if (shape instanceof XSLFTextShape ts && ts.getText() != null) {
                            sb.append(ts.getText()).append("\n");
                        }
                    }
                    pages.add(sb.toString());
                }
            }
        } else {
            pages.add(new String(file.getBytes(), StandardCharsets.UTF_8));
        }
        return pages;
    }

    public static boolean isInSyllabus(double unitSimilarity) {
        return unitSimilarity >= 0.86;
    }

    public static boolean isHigherOrderBloom(String bloomLevel) {
        return List.of("Apply", "Analyze", "Evaluate", "Create").contains(bloomLevel);
    }

    public static List<String> buildBlueprintWarnings(
            int hotPct,
            int targetHotPct,
            List<String> missingCos,
            int outOfSyllabusCount) {
        List<String> warnings = new ArrayList<>();
        if (hotPct < targetHotPct) {
            warnings.add("Higher-Order Thinking (Apply/Analyze/Evaluate/Create) is " + hotPct + "%, below the target " + targetHotPct + "%.");
        }
        if (missingCos != null && !missingCos.isEmpty()) {
            warnings.add("Missing Course Outcomes with 0 marks: " + String.join(", ", missingCos) + ".");
        }
        if (outOfSyllabusCount > 0) {
            warnings.add(outOfSyllabusCount + " Out-of-Syllabus question(s) detected.");
        }
        return warnings;
    }

    public static List<String> parseSyllabusUnits(String text) {
        if (text == null || text.isBlank()) return List.of();
        String[] lines = text.split("\\r?\\n");
        List<String> units = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            boolean startsNewUnit = line.matches("(?i)^(unit|module|chapter|co\\d|\\d+[.)]).*");
            if (startsNewUnit && current.length() > 0) {
                units.add(current.toString().trim());
                current = new StringBuilder();
            }
            current.append(line).append(" ");
        }
        if (current.length() > 0) {
            units.add(current.toString().trim());
        }
        if (units.size() == 1 && units.get(0).length() > 300) {
            // Split long single block by sentences into logical topics
            return Arrays.stream(units.get(0).split("(?<=[.!?])\\s+"))
                    .map(String::trim)
                    .filter(s -> s.length() > 15)
                    .toList();
        }
        return units;
    }

    public static List<String> parseQuestions(String text) {
        if (text == null || text.isBlank()) return List.of();
        String[] lines = text.split("\\r?\\n");
        List<String> questions = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.matches("(?i)^(q\\s*\\d+|\\d+[.)]|question\\s+\\d+).*") && cur.length() > 0) {
                questions.add(cur.toString().trim());
                cur = new StringBuilder();
            }
            cur.append(line).append(" ");
        }
        if (cur.length() > 0) {
            questions.add(cur.toString().trim());
        }
        return questions;
    }

    public static int extractMarks(String q) {
        if (q == null || q.isBlank()) return 5;
        Matcher m = Pattern.compile("(?i)(?:\\[|\\(|\\b)(\\d{1,2})\\s*(?:marks?|m)(?:\\]|\\)|\\b)").matcher(q);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return 5;
    }

    private String extractCoCode(String unitText, int fallbackNum) {
        Matcher m = Pattern.compile("(?i)\\b(CO\\s*\\d+)\\b").matcher(unitText);
        if (m.find()) {
            return m.group(1).toUpperCase(Locale.ROOT).replaceAll("\\s+", "");
        }
        return "CO" + fallbackNum;
    }

    public static String classifyBloomsLevel(String q) {
        if (q == null || q.isBlank()) return "Remember";
        String lower = q.toLowerCase(Locale.ROOT);
        if (lower.matches(".*\\b(design|construct|formulate|develop|propose|create|invent)\\b.*")) return "Create";
        if (lower.matches(".*\\b(evaluate|justify|critique|assess|argue|defend|judge)\\b.*")) return "Evaluate";
        if (lower.matches(".*\\b(analyze|compare|contrast|differentiate|examine|distinguish|debug)\\b.*")) return "Analyze";
        if (lower.matches(".*\\b(apply|solve|implement|compute|calculate|demonstrate|trace|write\\s+a|draw)\\b.*")) return "Apply";
        if (lower.matches(".*\\b(explain|describe|summarize|illustrate|discuss|interpret|classify)\\b.*")) return "Understand";
        return "Remember";
    }
}
