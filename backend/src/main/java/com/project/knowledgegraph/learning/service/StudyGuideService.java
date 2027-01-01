package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.intelligence.service.SourcePassages;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import com.project.knowledgegraph.resource.service.ArticleImporter;
import com.project.knowledgegraph.resource.service.ArticleImporter.Article;
import com.project.knowledgegraph.resource.service.PdfProcessingService;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Builds an actionable guided study sheet for any concept: cleaned passages grouped by uploaded source document
 * with exact page numbers, key takeaways, prerequisite foundations to check first, and structured engineering
 * study points/probes so students know both what to study and where to read it.
 */
@Service
public class StudyGuideService {

    private final Neo4jClient neo4jClient;
    private final AiServiceClient aiServiceClient;
    private final ArticleImporter articleImporter;

    public StudyGuideService(
            Neo4jClient neo4jClient,
            AiServiceClient aiServiceClient,
            ArticleImporter articleImporter) {
        this.neo4jClient = neo4jClient;
        this.aiServiceClient = aiServiceClient;
        this.articleImporter = articleImporter;
    }

    public Map<String, Object> buildStudyGuide(String userId, String conceptId) {
        Map<String, Object> conceptRow = neo4jClient.query("""
                MATCH (c:Concept {id: $cid})
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(c)
                RETURN c.id AS id,
                       c.name AS name,
                       coalesce(c.domain, 'General') AS domain,
                       coalesce(c.description, '') AS description,
                       coalesce(c.estimatedMinutes, 10) AS estimatedMinutes,
                       coalesce(s.pMastery, CASE WHEN $uid = 'default-user' AND c.masteryStatus = 'MASTERED' THEN 0.90 ELSE 0.20 END) AS pMastery,
                       coalesce(s.stability, 1.0) AS stability,
                       s.lastReviewedAt AS lastReviewedAt
                """)
                .bind(conceptId).to("cid")
                .bind(userId).to("uid")
                .fetch()
                .one()
                .orElseThrow(() -> new ResourceNotFoundException("Concept not found: " + conceptId));

        String cname = String.valueOf(conceptRow.get("name"));
        String domain = String.valueOf(conceptRow.get("domain"));
        String desc = String.valueOf(conceptRow.get("description")).trim();
        double pMastery = ((Number) conceptRow.get("pMastery")).doubleValue();
        double stability = ((Number) conceptRow.get("stability")).doubleValue();
        String lastRev = conceptRow.get("lastReviewedAt") != null ? String.valueOf(conceptRow.get("lastReviewedAt")) : null;
        double retrievability = CognitiveStateService.computeRetrievability(stability, lastRev);

        List<Map<String, Object>> prerequisites = neo4jClient.query("""
                MATCH (pre:Concept)-[:PREREQUISITE_OF]->(:Concept {id: $cid})
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(ps:ConceptState)-[:FOR_CONCEPT]->(pre)
                RETURN pre.id AS id,
                       pre.name AS name,
                       coalesce(pre.domain, 'General') AS domain,
                       coalesce(ps.pMastery, CASE WHEN $uid = 'default-user' AND pre.masteryStatus = 'MASTERED' THEN 0.90 ELSE 0.20 END) AS pMastery,
                       EXISTS { (:Resource)-[:COVERS]->(pre) } AS hasMaterial
                ORDER BY pMastery ASC, pre.name
                """)
                .bind(conceptId).to("cid")
                .bind(userId).to("uid")
                .fetch().all().stream()
                .map(r -> {
                    double m = ((Number) r.get("pMastery")).doubleValue();
                    Map<String, Object> mRow = new LinkedHashMap<>();
                    mRow.put("id", r.get("id"));
                    mRow.put("name", r.get("name"));
                    mRow.put("domain", r.get("domain"));
                    mRow.put("masteryPct", Math.round(m * 100));
                    mRow.put("hasMaterial", Boolean.TRUE.equals(r.get("hasMaterial")));
                    mRow.put("needsWork", m < 0.70);
                    return mRow;
                })
                .toList();

        List<Map<String, Object>> nextUnlocks = neo4jClient.query("""
                MATCH (:Concept {id: $cid})-[:PREREQUISITE_OF]->(nxt:Concept)
                RETURN nxt.id AS id, nxt.name AS name, coalesce(nxt.domain, 'General') AS domain
                ORDER BY nxt.name
                LIMIT 8
                """)
                .bind(conceptId).to("cid")
                .fetch().all().stream()
                .map(r -> Map.<String, Object>of(
                        "id", r.get("id"),
                        "name", r.get("name"),
                        "domain", r.get("domain")))
                .toList();

        List<Map<String, Object>> rawPassages = SourcePassages.findDetailed(neo4jClient, conceptId, 12);
        Map<String, Map<String, Object>> groupedByResource = new LinkedHashMap<>();
        List<String> takeaways = new ArrayList<>();
        Set<String> seenTakeaways = new HashSet<>();

        for (Map<String, Object> row : rawPassages) {
            String resId = row.get("resource_id") != null ? String.valueOf(row.get("resource_id")) : "";
            String resTitle = row.get("resource_title") != null ? String.valueOf(row.get("resource_title")) : "Uploaded Notes";
            String resType = row.get("resource_type") != null ? String.valueOf(row.get("resource_type")) : "PDF";
            String resUrl = row.get("resource_url") != null ? String.valueOf(row.get("resource_url")) : "";
            String secTitle = row.get("section_title") != null ? String.valueOf(row.get("section_title")) : "";
            String chunkId = String.valueOf(row.get("chunk_id"));
            int page = row.get("page_number") instanceof Number n ? Math.max(1, n.intValue()) : 1;

            String cleaned = PdfProcessingService.stripBoilerplate(String.valueOf(row.getOrDefault("content", "")));
            if (cleaned.length() < 35) continue;

            extractKeySentences(cleaned, cname, takeaways, seenTakeaways, 5);

            String key = resId.isBlank() ? resTitle : resId;
            Map<String, Object> resGroup = groupedByResource.computeIfAbsent(key, k -> {
                Map<String, Object> g = new LinkedHashMap<>();
                g.put("resourceId", resId);
                g.put("resourceTitle", resTitle);
                g.put("resourceType", resType);
                g.put("url", resUrl);
                g.put("passages", new ArrayList<Map<String, Object>>());
                return g;
            });
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> plist = (List<Map<String, Object>>) resGroup.get("passages");
            if (plist.size() < 4) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("chunkId", chunkId);
                p.put("pageNumber", page);
                p.put("sectionTitle", secTitle);
                p.put("content", trimCleanPassage(cleaned, 750));
                plist.add(p);
            }
        }

        for (Map<String, Object> g : groupedByResource.values()) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> plist = (List<Map<String, Object>>) g.get("passages");
            plist.sort(Comparator.comparingInt(p -> ((Number) p.get("pageNumber")).intValue()));
        }

        if (takeaways.isEmpty() && !desc.isBlank()) {
            takeaways.add(desc);
        }

        Map<String, Object> referenceGuide = aiServiceClient.fetchPlacementStudyGuide(null, cname, domain);
        List<Map<String, Object>> sources = new ArrayList<>(groupedByResource.values());

        Map<String, Object> conceptInfo = new LinkedHashMap<>();
        conceptInfo.put("id", conceptId);
        conceptInfo.put("name", cname);
        conceptInfo.put("domain", domain);
        conceptInfo.put("description", desc);
        conceptInfo.put("estimatedMinutes", conceptRow.get("estimatedMinutes"));
        conceptInfo.put("masteryPct", Math.round(pMastery * 100));
        conceptInfo.put("retrievabilityPct", Math.round(retrievability * 100));
        conceptInfo.put("hasMaterial", !sources.isEmpty());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("concept", conceptInfo);
        out.put("sources", sources);
        out.put("keyTakeaways", takeaways);
        out.put("prerequisites", prerequisites);
        out.put("nextUnlocks", nextUnlocks);
        out.put("referenceGuide", referenceGuide);
        return out;
    }

    /** Builds guidance for a placement competency or topic even when no Neo4j concept node is mapped yet. */
    public Map<String, Object> buildCompetencyStudyGuide(String userId, String competencyId, String title, String domain) {
        String searchName = (title != null && !title.isBlank()) ? title.trim() : competencyId;
        Map<String, Object> referenceGuide = aiServiceClient.fetchPlacementStudyGuide(competencyId, searchName, domain);

        List<Map<String, Object>> matchingPassages = neo4jClient.query("""
                MATCH (c:Concept)
                WHERE toLower(c.name) CONTAINS toLower($q) OR toLower($q) CONTAINS toLower(c.name)
                WITH c LIMIT 4
                MATCH (ch:Chunk)-[m:MENTIONS]->(c)
                WHERE trim(coalesce(ch.content, '')) <> ''
                OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                WITH c, ch, max(coalesce(m.similarity, 0.0)) AS sim, head(collect(r)) AS r
                ORDER BY sim DESC
                LIMIT 6
                RETURN c.id AS conceptId,
                       c.name AS conceptName,
                       ch.id AS chunk_id,
                       left(ch.content, 20000) AS content,
                       r.id AS resource_id,
                       r.title AS resource_title,
                       coalesce(r.resourceType, 'PDF') AS resource_type,
                       ch.pageNumber AS page_number
                """)
                .bind(searchName).to("q")
                .fetch().all().stream().toList();

        Map<String, Map<String, Object>> grouped = new LinkedHashMap<>();
        List<String> takeaways = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Map<String, Object> row : matchingPassages) {
            String resId = row.get("resource_id") != null ? String.valueOf(row.get("resource_id")) : "";
            String resTitle = row.get("resource_title") != null ? String.valueOf(row.get("resource_title")) : "Uploaded Notes";
            int page = row.get("page_number") instanceof Number n ? Math.max(1, n.intValue()) : 1;
            String cleaned = PdfProcessingService.stripBoilerplate(String.valueOf(row.getOrDefault("content", "")));
            if (cleaned.length() < 35) continue;
            extractKeySentences(cleaned, searchName, takeaways, seen, 5);
            Map<String, Object> g = grouped.computeIfAbsent(resId.isBlank() ? resTitle : resId, k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("resourceId", resId);
                m.put("resourceTitle", resTitle);
                m.put("resourceType", row.getOrDefault("resource_type", "PDF"));
                m.put("passages", new ArrayList<Map<String, Object>>());
                return m;
            });
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> plist = (List<Map<String, Object>>) g.get("passages");
            if (plist.size() < 3) {
                plist.add(Map.of(
                        "chunkId", String.valueOf(row.get("chunk_id")),
                        "pageNumber", page,
                        "sectionTitle", "",
                        "content", trimCleanPassage(cleaned, 700)));
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("concept", Map.of(
                "id", competencyId,
                "name", searchName,
                "domain", domain != null && !domain.isBlank() ? domain : "Engineering",
                "description", "",
                "hasMaterial", !grouped.isEmpty()));
        out.put("sources", new ArrayList<>(grouped.values()));
        out.put("keyTakeaways", takeaways);
        out.put("prerequisites", List.of());
        out.put("nextUnlocks", List.of());
        out.put("referenceGuide", referenceGuide);
        return out;
    }

    /** Looks up open-source study material via the AI service and imports it into the shared library. */
    public Map<String, Object> fetchAndImportMaterial(String userId, String conceptId) {
        Map<String, Object> guide = buildStudyGuide(userId, conceptId);
        @SuppressWarnings("unchecked")
        Map<String, Object> concept = (Map<String, Object>) guide.get("concept");
        String cname = String.valueOf(concept.get("name"));

        List<String> existingUrls = neo4jClient.query("MATCH (r:Resource) WHERE r.url IS NOT NULL RETURN r.url AS url LIMIT 200")
                .fetch().all().stream()
                .map(r -> r.get("url"))
                .filter(Objects::nonNull)
                .map(String::valueOf)
                .toList();

        List<Map<String, Object>> pages = aiServiceClient.fetchStudyPages(cname, List.of(cname), existingUrls, 1);
        if (pages.isEmpty()) {
            guide.put("fetchResult", Map.of("added", false, "message", "No suitable open-source article was found automatically. You can paste your own notes or import a URL below."));
            return guide;
        }

        Map<String, Object> p = pages.get(0);
        String addedId = articleImporter.add(new Article(
                String.valueOf(p.get("title")),
                String.valueOf(p.get("url")),
                p.get("description") != null ? String.valueOf(p.get("description")) : "",
                p.get("source") != null ? String.valueOf(p.get("source")) : "Wikipedia",
                p.get("licence") != null ? String.valueOf(p.get("licence")) : "CC BY-SA",
                String.valueOf(p.get("text")),
                p.get("concept") != null ? String.valueOf(p.get("concept")) : cname));

        Map<String, Object> updated = buildStudyGuide(userId, conceptId);
        updated.put("fetchResult", Map.of(
                "added", true,
                "resourceId", addedId,
                "title", String.valueOf(p.get("title")),
                "message", "Added \"" + p.get("title") + "\" to your library and linked its passages."));
        return updated;
    }

    private static void extractKeySentences(String cleaned, String conceptName, List<String> out, Set<String> seen, int max) {
        if (out.size() >= max) return;
        String lowerC = conceptName.toLowerCase(Locale.ROOT);
        List<String> sentences = Arrays.stream(cleaned.split("(?<=[.!?])\\s+"))
                .map(String::trim)
                .filter(s -> s.length() >= 35 && s.length() <= 240 && Character.isUpperCase(s.charAt(0)))
                .sorted(Comparator.comparing((String s) -> !s.toLowerCase(Locale.ROOT).contains(lowerC)))
                .toList();
        for (String s : sentences) {
            if (out.size() >= max) break;
            String norm = s.toLowerCase(Locale.ROOT);
            if (seen.add(norm)) {
                out.add(s);
            }
        }
    }

    private static String trimCleanPassage(String text, int maxChars) {
        if (text.length() <= maxChars) return text;
        int cut = text.lastIndexOf('.', maxChars);
        if (cut > maxChars / 2) return text.substring(0, cut + 1);
        int space = text.lastIndexOf(' ', maxChars);
        return (space > 0 ? text.substring(0, space) : text.substring(0, maxChars)) + "…";
    }
}
