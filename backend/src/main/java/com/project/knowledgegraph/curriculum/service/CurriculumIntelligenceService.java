package com.project.knowledgegraph.curriculum.service;

import com.project.knowledgegraph.learning.service.GraphMetricsService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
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

/**
 * Flagship Feature 2: Curriculum Intelligence Engine.
 * Imports a full semester syllabus and automatically organizes Subjects, Topics/Units,
 * Course Outcomes (CO1-CO5), Assessments, Prerequisite chains, and matching Resources.
 */
@Service
public class CurriculumIntelligenceService {

    private final Neo4jClient neo4jClient;
    private final GraphMetricsService graphMetricsService;

    public CurriculumIntelligenceService(Neo4jClient neo4jClient, GraphMetricsService graphMetricsService) {
        this.neo4jClient = neo4jClient;
        this.graphMetricsService = graphMetricsService;
    }

    public List<Map<String, Object>> listCurricula() {
        return new ArrayList<>(
                neo4jClient.query("""
                        MATCH (sem:SemesterCurriculum)
                        OPTIONAL MATCH (sem)-[:HAS_SUBJECT]->(sub:CurriculumSubject)
                        OPTIONAL MATCH (sub)-[:HAS_TOPIC]->(top:CurriculumTopic)
                        RETURN sem.id AS id,
                               sem.name AS name,
                               sem.createdAt AS createdAt,
                               count(DISTINCT sub) AS subjectCount,
                               count(DISTINCT top) AS topicCount
                        ORDER BY sem.createdAt DESC
                        """)
                        .fetch()
                        .all()
        );
    }

    public Map<String, Object> getCurriculumDetails(String curriculumId) {
        Optional<Map<String, Object>> semOpt = neo4jClient.query("""
                MATCH (sem:SemesterCurriculum {id: $id})
                RETURN sem.id AS id, sem.name AS name, sem.createdAt AS createdAt
                """)
                .bind(curriculumId).to("id")
                .fetch()
                .one();

        if (semOpt.isEmpty()) {
            return Map.of("error", "Curriculum not found");
        }

        Collection<Map<String, Object>> subjectRows = neo4jClient.query("""
                MATCH (sem:SemesterCurriculum {id: $id})-[:HAS_SUBJECT]->(sub:CurriculumSubject)
                OPTIONAL MATCH (sub)-[:HAS_TOPIC]->(top:CurriculumTopic)
                OPTIONAL MATCH (top)-[:MAPS_CONCEPT]->(c:Concept)
                OPTIONAL MATCH (r:Resource)-[:COVERS]->(c)
                WITH sub, top, c, collect(DISTINCT {id: r.id, title: r.title, topic: coalesce(r.topic, 'General')}) AS resList
                WITH sub, top,
                     collect(DISTINCT CASE WHEN c IS NOT NULL THEN {
                         id: c.id,
                         name: c.name,
                         masteryStatus: c.masteryStatus,
                         resources: [x IN resList WHERE x.id IS NOT NULL]
                     } END) AS concepts
                ORDER BY top.orderIndex ASC
                WITH sub,
                     collect(DISTINCT CASE WHEN top IS NOT NULL THEN {
                         id: top.id,
                         title: top.title,
                         coCode: top.coCode,
                         orderIndex: top.orderIndex,
                         concepts: [x IN concepts WHERE x IS NOT NULL]
                     } END) AS topics
                RETURN sub.id AS id,
                       sub.code AS code,
                       sub.title AS title,
                       sub.assessments AS assessments,
                       sub.courseOutcomes AS courseOutcomes,
                       [t IN topics WHERE t IS NOT NULL] AS topics
                ORDER BY sub.title ASC
                """)
                .bind(curriculumId).to("id")
                .fetch()
                .all();

        Map<String, Object> out = new LinkedHashMap<>(semOpt.get());
        out.put("subjects", new ArrayList<>(subjectRows));
        return out;
    }

    public Map<String, Object> importSemesterCurriculum(
            String semesterName,
            String syllabusText,
            MultipartFile file) throws IOException {
        String raw = syllabusText != null ? syllabusText.trim() : "";
        if (file != null && !file.isEmpty()) {
            raw = extractText(file).trim();
        }
        if (raw.isEmpty()) {
            throw new IOException("Semester syllabus text or file is required.");
        }

        String semTitle = (semesterName != null && !semesterName.isBlank())
                ? semesterName.trim()
                : "Semester Curriculum " + Instant.now().toString().substring(0, 10);
        String semId = UUID.randomUUID().toString();
        String now = Instant.now().toString();

        neo4jClient.query("""
                CREATE (sem:SemesterCurriculum {
                    id: $id,
                    name: $name,
                    createdAt: $now
                })
                """)
                .bind(semId).to("id")
                .bind(semTitle).to("name")
                .bind(now).to("now")
                .run();

        List<ParsedSubject> parsedSubjects = parseSemesterSubjects(raw);
        for (ParsedSubject sub : parsedSubjects) {
            String subId = UUID.randomUUID().toString();
            neo4jClient.query("""
                    MATCH (sem:SemesterCurriculum {id: $semId})
                    CREATE (sub:CurriculumSubject {
                        id: $subId,
                        code: $code,
                        title: $title,
                        assessments: $assessments,
                        courseOutcomes: $cos
                    })
                    MERGE (sem)-[:HAS_SUBJECT]->(sub)
                    """)
                    .bind(semId).to("semId")
                    .bind(subId).to("subId")
                    .bind(sub.code()).to("code")
                    .bind(sub.title()).to("title")
                    .bind(sub.assessments()).to("assessments")
                    .bind(sub.courseOutcomes()).to("cos")
                    .run();

            String prevLeadConceptId = null;
            int idx = 1;
            for (ParsedTopic top : sub.topics()) {
                String topId = UUID.randomUUID().toString();
                neo4jClient.query("""
                        MATCH (sub:CurriculumSubject {id: $subId})
                        CREATE (t:CurriculumTopic {
                            id: $topId,
                            title: $title,
                            coCode: $coCode,
                            orderIndex: $orderIdx
                        })
                        MERGE (sub)-[:HAS_TOPIC]->(t)
                        """)
                        .bind(subId).to("subId")
                        .bind(topId).to("topId")
                        .bind(top.title()).to("title")
                        .bind(top.coCode()).to("coCode")
                        .bind(idx++).to("orderIdx")
                        .run();

                // Map or create Concept node for this topic & chain prerequisite order
                String conceptName = cleanTopicToConceptName(top.title());
                String conceptId = ensureConceptNode(conceptName, sub.title(), top.title());

                neo4jClient.query("""
                        MATCH (t:CurriculumTopic {id: $topId}), (c:Concept {id: $cid})
                        MERGE (t)-[:MAPS_CONCEPT]->(c)
                        """)
                        .bind(topId).to("topId")
                        .bind(conceptId).to("cid")
                        .run();

                // Link any matching existing resources by title/topic keyword
                neo4jClient.query("""
                        MATCH (r:Resource), (c:Concept {id: $cid})
                        WHERE toLower(coalesce(r.topic, '')) CONTAINS toLower($subTitle)
                           OR toLower(coalesce(r.title, '')) CONTAINS toLower($cName)
                        MERGE (r)-[:COVERS]->(c)
                        """)
                        .bind(conceptId).to("cid")
                        .bind(sub.title()).to("subTitle")
                        .bind(conceptName).to("cName")
                        .run();

                if (prevLeadConceptId != null && !prevLeadConceptId.equals(conceptId)) {
                    neo4jClient.query("""
                            MATCH (p:Concept {id: $prevId}), (c:Concept {id: $curId})
                            WHERE NOT (c)-[:PREREQUISITE_OF*1..6]->(p)
                            MERGE (p)-[rel:PREREQUISITE_OF]->(c)
                            ON CREATE SET rel.weight = 0.85,
                                          rel.relationConfidence = 0.85,
                                          rel.source = 'CURRICULUM_SEQUENCE'
                            """)
                            .bind(prevLeadConceptId).to("prevId")
                            .bind(conceptId).to("curId")
                            .run();
                }
                prevLeadConceptId = conceptId;
            }
        }

        graphMetricsService.migrateSchema();
        graphMetricsService.refreshGraphMetrics();
        return getCurriculumDetails(semId);
    }

    public void deleteCurriculum(String curriculumId) {
        neo4jClient.query("""
                MATCH (sem:SemesterCurriculum {id: $id})
                OPTIONAL MATCH (sem)-[:HAS_SUBJECT]->(sub:CurriculumSubject)
                OPTIONAL MATCH (sub)-[:HAS_TOPIC]->(top:CurriculumTopic)
                DETACH DELETE sem, sub, top
                """)
                .bind(curriculumId).to("id")
                .run();
    }

    public record ParsedTopic(String title, String coCode) {}
    public record ParsedSubject(String code, String title, List<ParsedTopic> topics, List<String> courseOutcomes, List<String> assessments) {}

    public static List<ParsedSubject> parseSemesterSubjects(String rawText) {
        String[] lines = rawText.split("\\r?\\n");
        List<ParsedSubject> subjects = new ArrayList<>();

        String curCode = "SUB101";
        String curTitle = "Core Subject";
        List<ParsedTopic> curTopics = new ArrayList<>();
        Set<String> curCos = new LinkedHashSet<>();
        Set<String> curAssessments = new LinkedHashSet<>();

        Pattern subjectPat = Pattern.compile("(?i)^(?:subject|course)\\s*[:\\-]\\s*(.+)$|^([A-Z]{2,4}\\s*\\d{3,4})\\s*[-:]?\\s*(.+)$");
        Pattern unitPat = Pattern.compile("(?i)^(?:unit|module|chapter|topic)\\s*[-–:\\d.]*\\s*[:\\-]?\\s*(.+)$");
        Pattern coPat = Pattern.compile("(?i)\\b(CO\\s*\\d+)\\b");

        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;

            Matcher sm = subjectPat.matcher(line);
            if (sm.matches()) {
                if (!curTopics.isEmpty()) {
                    subjects.add(new ParsedSubject(curCode, curTitle, curTopics, new ArrayList<>(curCos), new ArrayList<>(curAssessments)));
                    curTopics = new ArrayList<>();
                    curCos = new LinkedHashSet<>();
                    curAssessments = new LinkedHashSet<>();
                }
                if (sm.group(1) != null) {
                    curTitle = sm.group(1).trim();
                    curCode = "SUB-" + (subjects.size() + 1);
                } else {
                    curCode = sm.group(2).replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
                    curTitle = sm.group(3).trim();
                }
                continue;
            }

            Matcher cm = coPat.matcher(line);
            String detectedCo = null;
            while (cm.find()) {
                String co = cm.group(1).toUpperCase(Locale.ROOT).replaceAll("\\s+", "");
                curCos.add(co);
                if (detectedCo == null) detectedCo = co;
            }

            String lower = line.toLowerCase(Locale.ROOT);
            if (lower.contains("assessment") || lower.contains("internal") || lower.contains("midterm")
                    || lower.contains("end-sem") || lower.contains("quiz") || lower.contains("lab") || lower.contains("viva")) {
                curAssessments.add(line.length() > 90 ? line.substring(0, 90) + "..." : line);
                if (lower.startsWith("assessment") || lower.startsWith("grading")) continue;
            }

            Matcher um = unitPat.matcher(line);
            if (um.matches()) {
                String topicTitle = um.group(1).trim();
                String co = detectedCo != null ? detectedCo : ("CO" + Math.min(5, curTopics.size() + 1));
                curCos.add(co);
                curTopics.add(new ParsedTopic(topicTitle, co));
            } else if (!line.matches("(?i)^CO\\d+.*") && line.length() > 8 && line.length() < 120 && curTopics.isEmpty()) {
                // Fallback if syllabus lists plain lines
                String co = detectedCo != null ? detectedCo : ("CO" + Math.min(5, curTopics.size() + 1));
                curCos.add(co);
                curTopics.add(new ParsedTopic(line, co));
            }
        }

        if (!curTopics.isEmpty()) {
            if (curAssessments.isEmpty()) {
                curAssessments.add("2 Internals + End-Semester Exam");
            }
            subjects.add(new ParsedSubject(curCode, curTitle, curTopics, new ArrayList<>(curCos), new ArrayList<>(curAssessments)));
        }
        return subjects;
    }

    private String cleanTopicToConceptName(String topicTitle) {
        String cleaned = topicTitle.replaceAll("(?i)\\bCO\\s*\\d+\\b", "")
                .replaceAll("[:|\\-–].*$", "")
                .trim();
        if (cleaned.length() < 3) cleaned = topicTitle.trim();
        return cleaned.length() > 50 ? cleaned.substring(0, 50).trim() : cleaned;
    }

    private String ensureConceptNode(String name, String domain, String description) {
        Optional<String> existing = neo4jClient.query("""
                MATCH (c:Concept)
                WHERE toLower(c.name) = toLower($name)
                RETURN c.id AS id
                LIMIT 1
                """)
                .bind(name).to("name")
                .fetchAs(String.class)
                .one();

        if (existing.isPresent()) return existing.get();

        String id = UUID.randomUUID().toString();
        neo4jClient.query("""
                CREATE (c:Concept {
                    id: $id,
                    name: $name,
                    domain: $domain,
                    difficulty: 'Intermediate',
                    description: $desc,
                    status: 'VERIFIED'
                })
                """)
                .bind(id).to("id")
                .bind(name).to("name")
                .bind(domain).to("domain")
                .bind(description).to("desc")
                .run();
        return id;
    }

    private String extractText(MultipartFile file) throws IOException {
        String name = file.getOriginalFilename() != null ? file.getOriginalFilename().toLowerCase(Locale.ROOT) : "";
        if (name.endsWith(".pdf")) {
            try (InputStream is = file.getInputStream(); PDDocument doc = PDDocument.load(is)) {
                return new PDFTextStripper().getText(doc);
            }
        } else if (name.endsWith(".docx")) {
            try (InputStream is = file.getInputStream();
                 XWPFDocument doc = new XWPFDocument(is);
                 XWPFWordExtractor ex = new XWPFWordExtractor(doc)) {
                return ex.getText();
            }
        }
        return new String(file.getBytes(), StandardCharsets.UTF_8);
    }
}
