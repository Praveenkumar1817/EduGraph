package com.project.knowledgegraph.analysis.service;

import com.project.knowledgegraph.learning.service.GraphMetricsService;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class KnowledgeAnalysisService {

    /** Passages less similar than this, on Neo4j's scale from 0 to 1, have hardly a sentence about the same thing. */
    static final double COMPARABLE = 0.85;
    /** Comparing two passages takes the NLI model about a third of a second. */
    static final int COMPARISONS_PER_CALL = 10;
    private static final String COMPARABLE_PAIRS = """
            MATCH (ch1:Chunk)-[:MENTIONS]->(:Concept)<-[:MENTIONS]-(ch2:Chunk)
            WHERE ch1.resourceId < ch2.resourceId
              AND ch1.embedding IS NOT NULL
              AND ch2.embedding IS NOT NULL
              AND ch1.content <> ch2.content
            WITH DISTINCT ch1, ch2
            WHERE NOT EXISTS { MATCH (ch1)-[done:REVIEWED_DEVIATION]-(ch2) WHERE done.comparedAt IS NOT NULL }
            WITH ch1, ch2, vector.similarity.cosine(ch1.embedding, ch2.embedding) AS similarity
            WHERE similarity >= $comparable
            """;

    private final Neo4jClient neo4jClient;
    private final AiServiceClient aiServiceClient;
    private final GraphMetricsService graphMetricsService;

    public KnowledgeAnalysisService(
            Neo4jClient neo4jClient,
            AiServiceClient aiServiceClient,
            GraphMetricsService graphMetricsService) {
        this.neo4jClient = neo4jClient;
        this.aiServiceClient = aiServiceClient;
        this.graphMetricsService = graphMetricsService;
    }

    public Map<String, Object> getAnalysisOverview() {
        List<Map<String, Object>> conceptRows = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (c:Concept)
                        OPTIONAL MATCH (ch:Chunk)-[:MENTIONS]->(c)
                        OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                        OPTIONAL MATCH (c)-[:PREREQUISITE_OF|RELATED_TO|PART_OF|SIMILAR_TO]-(peer:Concept)
                        WITH c,
                             collect(DISTINCT CASE WHEN r IS NOT NULL THEN {id: r.id, title: r.title, topic: coalesce(r.topic, 'General')} END) AS sources,
                             count(DISTINCT ch) AS chunkCount,
                             count(DISTINCT peer) AS conceptDegree
                        RETURN c.id AS id,
                               c.name AS name,
                               coalesce(c.domain, 'General') AS domain,
                               coalesce(c.status, 'VERIFIED') AS status,
                               chunkCount,
                               conceptDegree,
                               [s IN sources WHERE s IS NOT NULL] AS sources
                        ORDER BY size([s IN sources WHERE s IS NOT NULL]) DESC, chunkCount DESC, c.name ASC
                        """)
                        .fetch()
                        .all()
        );

        Map<String, Double> avgSimByConcept = new HashMap<>();
        Collection<Map<String, Object>> simRows = neo4jClient.query("""
                MATCH (ch1:Chunk)-[:MENTIONS]->(c:Concept)<-[:MENTIONS]-(ch2:Chunk)
                WHERE ch1.resourceId < ch2.resourceId
                  AND ch1.embedding IS NOT NULL
                  AND ch2.embedding IS NOT NULL
                WITH c.id AS conceptId,
                     avg(vector.similarity.cosine(ch1.embedding, ch2.embedding)) AS avgSim
                RETURN conceptId, avgSim
                """)
                .fetch()
                .all();
        for (Map<String, Object> row : simRows) {
            String cid = String.valueOf(row.get("conceptId"));
            Object simObj = row.get("avgSim");
            if (simObj instanceof Number n) {
                avgSimByConcept.put(cid, Math.round(n.doubleValue() * 1000.0) / 1000.0);
            }
        }

        List<Map<String, Object>> conflicts = SourceConflicts.list(neo4jClient);
        Set<Object> contestedIds = new HashSet<>();
        for (Map<String, Object> conflict : conflicts) {
            if (!"ALTERNATIVE_EXPLANATION".equals(conflict.get("reviewStatus"))) contestedIds.add(conflict.get("conceptId"));
        }

        int highCount = 0;
        int singleSourceCount = 0;
        int contestedCount = 0;
        int orphanCount = 0;

        List<Map<String, Object>> enrichedConcepts = new ArrayList<>();
        List<Map<String, Object>> crossTopicBridges = new ArrayList<>();
        List<Map<String, Object>> knowledgeGaps = new ArrayList<>();
        List<Map<String, Object>> weaklyConnected = new ArrayList<>();

        for (Map<String, Object> row : conceptRows) {
            String id = String.valueOf(row.get("id"));
            String name = String.valueOf(row.get("name"));
            String domain = String.valueOf(row.get("domain"));
            String status = String.valueOf(row.get("status"));
            long chunkCount = ((Number) row.get("chunkCount")).longValue();
            long conceptDegree = ((Number) row.get("conceptDegree")).longValue();

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> sources = (List<Map<String, Object>>) row.get("sources");
            if (sources == null) sources = List.of();
            int resourceCount = sources.size();

            Double avgSim = avgSimByConcept.get(id);
            String confidenceLevel;
            if (resourceCount == 0) {
                confidenceLevel = "ORPHAN";
                orphanCount++;
            } else if (resourceCount == 1) {
                confidenceLevel = "SINGLE_SOURCE";
                singleSourceCount++;
            } else if (contestedIds.contains(id)) {
                confidenceLevel = "CONTESTED";
                contestedCount++;
            } else {
                confidenceLevel = "HIGH";
                highCount++;
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("name", name);
            item.put("domain", domain);
            item.put("status", status);
            item.put("resourceCount", resourceCount);
            item.put("chunkCount", chunkCount);
            item.put("conceptDegree", conceptDegree);
            item.put("avgCrossResourceSimilarity", avgSim);
            item.put("confidenceLevel", confidenceLevel);
            item.put("sources", sources);
            enrichedConcepts.add(item);

            Set<String> topics = new LinkedHashSet<>();
            for (Map<String, Object> s : sources) {
                Object t = s.get("topic");
                if (t != null) topics.add(String.valueOf(t));
            }
            if (topics.size() >= 2) {
                Map<String, Object> bridge = new LinkedHashMap<>();
                bridge.put("id", id);
                bridge.put("name", name);
                bridge.put("domain", domain);
                bridge.put("topics", new ArrayList<>(topics));
                bridge.put("resourceCount", resourceCount);
                crossTopicBridges.add(bridge);
            }

            if (resourceCount == 0) {
                Map<String, Object> gap = new LinkedHashMap<>();
                gap.put("id", id);
                gap.put("name", name);
                gap.put("domain", domain);
                gap.put("reason", "No uploaded resource covers this concept yet");
                knowledgeGaps.add(gap);
            } else if (chunkCount == 1 || conceptDegree == 0) {
                Map<String, Object> weak = new LinkedHashMap<>();
                weak.put("id", id);
                weak.put("name", name);
                weak.put("domain", domain);
                weak.put("chunkCount", chunkCount);
                weak.put("conceptDegree", conceptDegree);
                weak.put("reason", conceptDegree == 0 ? "Isolated from other concepts" : "Supported by only 1 chunk");
                weaklyConnected.add(weak);
            }
        }

        // Pillar 2: Missing relationship suggestions based on chunk co-occurrence
        List<Map<String, Object>> missingLinks = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (c1:Concept)<-[:MENTIONS]-(ch:Chunk)-[:MENTIONS]->(c2:Concept)
                        WHERE c1.id < c2.id
                          AND NOT (c1)-[:PREREQUISITE_OF|RELATED_TO|PART_OF|SIMILAR_TO]-(c2)
                        WITH c1, c2, count(DISTINCT ch) AS coOccurrences
                        WHERE coOccurrences >= 2
                        RETURN c1.id AS sourceId, c1.name AS sourceName,
                               c2.id AS targetId, c2.name AS targetName,
                               coOccurrences
                        ORDER BY coOccurrences DESC
                        LIMIT 15
                        """)
                        .fetch()
                        .all()
        );

        Map<String, Object> countsRow = neo4jClient.query("""
                OPTIONAL MATCH (r:Resource)
                WITH count(DISTINCT r) AS totalResources
                OPTIONAL MATCH (ch:Chunk)
                RETURN totalResources, count(DISTINCT ch) AS totalChunks
                """)
                .fetch()
                .one()
                .orElse(Map.of("totalResources", 0L, "totalChunks", 0L));

        int multiSourceTotal = highCount + contestedCount;
        int consistencyIndex = multiSourceTotal > 0
                ? (int) Math.round((highCount * 100.0) / multiSourceTotal)
                : (singleSourceCount > 0 ? 100 : 0);

        List<Map<String, Object>> suggestedPrerequisites = inferDirectedPrerequisites();

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalResources", countsRow.get("totalResources"));
        summary.put("totalChunks", countsRow.get("totalChunks"));
        summary.put("totalConcepts", enrichedConcepts.size());
        summary.put("globalConsistencyIndex", consistencyIndex);
        summary.put("highConfidenceCount", highCount);
        summary.put("singleSourceCount", singleSourceCount);
        summary.put("contestedCount", contestedCount);
        summary.put("pendingComparisons", pendingComparisons());
        summary.put("orphanCount", orphanCount);
        summary.put("missingLinksCount", missingLinks.size());
        summary.put("suggestedPrerequisitesCount", suggestedPrerequisites.size());
        summary.put("weaklyConnectedCount", weaklyConnected.size());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("summary", summary);
        result.put("concepts", enrichedConcepts);
        result.put("conflicts", conflicts);
        result.put("crossTopicBridges", crossTopicBridges);
        result.put("knowledgeGaps", knowledgeGaps);
        result.put("weaklyConnected", weaklyConnected);
        result.put("missingLinks", missingLinks);
        result.put("suggestedPrerequisites", suggestedPrerequisites);
        return result;
    }

    /**
     * Multi-Criteria Directed Prerequisite Inference (CourseMapper / IJCKG 2025):
     * Combines Textbook Order Asymmetry + Definitional Asymmetry + Co-occurrence,
     * filtered by a DFS Cycle Guard to guarantee a valid DAG.
     */
    public List<Map<String, Object>> inferDirectedPrerequisites() {
        Collection<Map<String, Object>> mentionRows = neo4jClient.query("""
                MATCH (ch:Chunk)-[:MENTIONS]->(c:Concept)
                RETURN ch.id AS chunkId,
                       ch.resourceId AS resourceId,
                       coalesce(ch.pageNumber, 1) AS pageNumber,
                       coalesce(ch.content, '') AS content,
                       c.id AS conceptId,
                       c.name AS conceptName
                """).fetch().all();

        // Related concepts, such as Deadlock and Deadlock Prevention, can still have an order
        Collection<Map<String, Object>> existingEdges = neo4jClient.query("""
                MATCH (u:Concept)-[r:PREREQUISITE_OF|PART_OF|SIMILAR_TO]->(v:Concept)
                RETURN u.id AS src, v.id AS dst, type(r) AS relType
                """).fetch().all();

        Set<String> connectedPairs = new HashSet<>();
        Map<String, Set<String>> prereqAdj = new HashMap<>();
        for (Map<String, Object> e : existingEdges) {
            String u = String.valueOf(e.get("src"));
            String v = String.valueOf(e.get("dst"));
            String relType = String.valueOf(e.get("relType"));
            connectedPairs.add(u + "->" + v);
            connectedPairs.add(v + "->" + u);
            if ("PREREQUISITE_OF".equals(relType)) {
                prereqAdj.computeIfAbsent(u, k -> new HashSet<>()).add(v);
            }
        }

        // Index mentions by resource and by chunk
        Map<String, String> conceptNames = new HashMap<>();
        // resourceId -> conceptId -> minPage
        Map<String, Map<String, Integer>> minPageByRes = new HashMap<>();
        // chunkId -> set of conceptIds
        Map<String, Set<String>> conceptsInChunk = new HashMap<>();
        // chunkId -> text
        Map<String, String> chunkText = new HashMap<>();

        for (Map<String, Object> r : mentionRows) {
            String cid = String.valueOf(r.get("conceptId"));
            String cname = String.valueOf(r.get("conceptName"));
            String resId = r.get("resourceId") != null ? String.valueOf(r.get("resourceId")) : "";
            String chunkId = String.valueOf(r.get("chunkId"));
            int page = r.get("pageNumber") instanceof Number n ? n.intValue() : 1;
            String content = String.valueOf(r.get("content"));

            conceptNames.put(cid, cname);
            chunkText.put(chunkId, content);
            conceptsInChunk.computeIfAbsent(chunkId, k -> new HashSet<>()).add(cid);
            if (!resId.isEmpty()) {
                minPageByRes.computeIfAbsent(resId, k -> new HashMap<>())
                        .merge(cid, page, Math::min);
            }
        }

        // Pairwise directional statistics
        // key: "A->B"
        Map<String, Integer> orderWins = new HashMap<>();
        Map<String, Integer> sharedResCount = new HashMap<>();
        for (Map<String, Integer> resConcepts : minPageByRes.values()) {
            List<String> cids = new ArrayList<>(resConcepts.keySet());
            for (int i = 0; i < cids.size(); i++) {
                for (int j = i + 1; j < cids.size(); j++) {
                    String a = cids.get(i);
                    String b = cids.get(j);
                    if (connectedPairs.contains(a + "->" + b)) continue;
                    int pa = resConcepts.get(a);
                    int pb = resConcepts.get(b);
                    sharedResCount.merge(a + "->" + b, 1, Integer::sum);
                    sharedResCount.merge(b + "->" + a, 1, Integer::sum);
                    if (pa < pb) {
                        orderWins.merge(a + "->" + b, 1, Integer::sum);
                    } else if (pb < pa) {
                        orderWins.merge(b + "->" + a, 1, Integer::sum);
                    }
                }
            }
        }

        // Definitional asymmetry & co-occurrence
        Map<String, Integer> defCitations = new HashMap<>(); // "A->B" means B's definition cites A
        Map<String, Integer> coOccCount = new HashMap<>();
        for (Map.Entry<String, Set<String>> entry : conceptsInChunk.entrySet()) {
            List<String> cids = new ArrayList<>(entry.getValue());
            if (cids.size() < 2) continue;
            String lower = chunkText.getOrDefault(entry.getKey(), "").toLowerCase(Locale.ROOT);
            boolean hasDefCue = lower.contains("is a ") || lower.contains("is an ")
                    || lower.contains("defined as") || lower.contains("refers to")
                    || lower.contains("consists of") || lower.contains("depends on")
                    || lower.contains("requires ") || lower.contains("uses ");

            for (int i = 0; i < cids.size(); i++) {
                for (int j = 0; j < cids.size(); j++) {
                    if (i == j) continue;
                    String a = cids.get(i);
                    String b = cids.get(j);
                    if (connectedPairs.contains(a + "->" + b)) continue;
                    coOccCount.merge(a + "->" + b, 1, Integer::sum);
                    if (hasDefCue) {
                        String bName = conceptNames.getOrDefault(b, "").toLowerCase(Locale.ROOT);
                        int posB = !bName.isEmpty() ? lower.indexOf(bName) : -1;
                        if (posB >= 0 && posB < 140) {
                            defCitations.merge(a + "->" + b, 1, Integer::sum);
                        }
                    }
                }
            }
        }

        Set<String> candidateKeys = new HashSet<>();
        candidateKeys.addAll(sharedResCount.keySet());
        candidateKeys.addAll(coOccCount.keySet());

        List<Map<String, Object>> scored = new ArrayList<>();
        Set<String> seenUndirected = new HashSet<>();
        for (String key : candidateKeys) {
            String[] parts = key.split("->");
            if (parts.length != 2) continue;
            String a = parts[0];
            String b = parts[1];
            String undir = a.compareTo(b) < 0 ? a + "|" + b : b + "|" + a;
            if (!seenUndirected.add(undir)) continue;

            double sAB = scoreDirection(a, b, orderWins, sharedResCount, defCitations, coOccCount);
            double sBA = scoreDirection(b, a, orderWins, sharedResCount, defCitations, coOccCount);

            String src = sAB >= sBA ? a : b;
            String dst = sAB >= sBA ? b : a;
            double bestScore = Math.max(sAB, sBA);
            double oppScore = Math.min(sAB, sBA);

            if (bestScore < 0.35 || (bestScore - oppScore) < 0.08) continue;

            String fwd = src + "->" + dst;
            String rev = dst + "->" + src;
            int ordW = orderWins.getOrDefault(fwd, 0);
            int ordOpp = orderWins.getOrDefault(rev, 0);
            int shRes = Math.max(1, sharedResCount.getOrDefault(fwd, 0));
            int defW = defCitations.getOrDefault(fwd, 0);
            int defOpp = defCitations.getOrDefault(rev, 0);
            int coOcc = coOccCount.getOrDefault(fwd, 0);

            Map<String, Object> cand = new LinkedHashMap<>();
            cand.put("sourceId", src);
            cand.put("sourceName", conceptNames.getOrDefault(src, src));
            cand.put("targetId", dst);
            cand.put("targetName", conceptNames.getOrDefault(dst, dst));
            cand.put("confidence", Math.round(bestScore * 1000.0) / 1000.0);
            cand.put("confidencePct", (int) Math.min(99, Math.round(bestScore * 100.0)));
            cand.put("earlierPageDocs", ordW);
            cand.put("laterPageDocs", ordOpp);
            cand.put("sharedResources", shRes);
            cand.put("definitionalRefs", defW);
            cand.put("reverseDefinitionalRefs", defOpp);
            cand.put("coOccurrences", coOcc);
            cand.put("rationale", String.format(
                    "Order asymmetry (%d/%d docs earlier) • Definitional refs (%d vs %d)",
                    ordW, shRes, defW, defOpp
            ));
            scored.add(cand);
        }

        scored.sort((x, y) -> Double.compare(
                ((Number) y.get("confidence")).doubleValue(),
                ((Number) x.get("confidence")).doubleValue()
        ));

        // Cycle Guard (DFS): only keep edges that preserve a valid DAG
        List<Map<String, Object>> dagSafe = new ArrayList<>();
        for (Map<String, Object> cand : scored) {
            String src = String.valueOf(cand.get("sourceId"));
            String dst = String.valueOf(cand.get("targetId"));
            if (!hasDirectedPath(dst, src, prereqAdj)) {
                prereqAdj.computeIfAbsent(src, k -> new HashSet<>()).add(dst);
                dagSafe.add(cand);
                if (dagSafe.size() >= 12) break;
            }
        }
        return dagSafe;
    }

    private double scoreDirection(
            String a,
            String b,
            Map<String, Integer> orderWins,
            Map<String, Integer> sharedResCount,
            Map<String, Integer> defCitations,
            Map<String, Integer> coOccCount) {
        String fwd = a + "->" + b;
        String rev = b + "->" + a;
        int shRes = Math.max(1, sharedResCount.getOrDefault(fwd, 0));
        double orderAsym = Math.max(0.0, (orderWins.getOrDefault(fwd, 0) - orderWins.getOrDefault(rev, 0)) / (double) shRes);

        int dFwd = defCitations.getOrDefault(fwd, 0);
        int dRev = defCitations.getOrDefault(rev, 0);
        double defAsym = (dFwd + dRev) > 0 ? Math.max(0.0, (dFwd - dRev) / (double) (dFwd + dRev)) : 0.0;

        double coOccSupport = Math.min(1.0, coOccCount.getOrDefault(fwd, 0) / 3.0);
        return 0.45 * orderAsym + 0.35 * defAsym + 0.20 * coOccSupport;
    }

    public boolean hasDirectedPath(String start, String target, Map<String, Set<String>> adj) {
        if (start.equals(target)) return true;
        Set<String> visited = new HashSet<>();
        Deque<String> stack = new ArrayDeque<>();
        stack.push(start);
        while (!stack.isEmpty()) {
            String cur = stack.pop();
            if (!visited.add(cur)) continue;
            for (String nxt : adj.getOrDefault(cur, Set.of())) {
                if (nxt.equals(target)) return true;
                if (!visited.contains(nxt)) stack.push(nxt);
            }
        }
        return false;
    }

    public boolean approvePrerequisiteLink(String sourceId, String targetId, Double confidence) {
        if (sourceId == null || targetId == null || sourceId.equals(targetId)) return false;

        // Server-side Cycle Guard check against current Neo4j PREREQUISITE_OF graph
        Collection<Map<String, Object>> edges = neo4jClient.query("""
                MATCH (u:Concept)-[:PREREQUISITE_OF]->(v:Concept)
                RETURN u.id AS src, v.id AS dst
                """).fetch().all();
        Map<String, Set<String>> adj = new HashMap<>();
        for (Map<String, Object> e : edges) {
            adj.computeIfAbsent(String.valueOf(e.get("src")), k -> new HashSet<>())
                    .add(String.valueOf(e.get("dst")));
        }
        if (hasDirectedPath(targetId, sourceId, adj)) {
            return false;
        }

        double conf = confidence != null ? Math.max(0.1, Math.min(1.0, confidence)) : 0.85;
        neo4jClient.query("""
                MATCH (c1:Concept {id: $sourceId}), (c2:Concept {id: $targetId})
                MERGE (c1)-[r:PREREQUISITE_OF]->(c2)
                SET r.weight = 1.0,
                    r.relationConfidence = $conf,
                    r.source = 'MULTI_CRITERIA_INFERRED'
                """)
                .bind(sourceId).to("sourceId")
                .bind(targetId).to("targetId")
                .bind(conf).to("conf")
                .run();

        graphMetricsService.refreshGraphMetrics();
        return true;
    }

    public void approveRelatedLink(String sourceId, String targetId) {
        neo4jClient.query("""
                MATCH (c1:Concept {id: $sourceId}), (c2:Concept {id: $targetId})
                MERGE (c1)-[r:RELATED_TO]->(c2)
                SET r.source = 'CO_OCCURRENCE_APPROVED'
                """)
                .bind(sourceId).to("sourceId")
                .bind(targetId).to("targetId")
                .run();
    }

    public void reviewConflict(String chunkAId, String chunkBId, String status) {
        neo4jClient.query("""
                MATCH (ch1:Chunk {id: $chunkAId}), (ch2:Chunk {id: $chunkBId})
                MERGE (ch1)-[rev:REVIEWED_DEVIATION]->(ch2)
                SET rev.status = $status
                """)
                .bind(chunkAId).to("chunkAId")
                .bind(chunkBId).to("chunkBId")
                .bind(status).to("status")
                .run();
    }

    /**
     * Compares the next passages of different sources about the same concept, the most similar ones first.
     *
     * @return how many were compared and hold a contradiction, how many are left, and whether the AI service answered
     */
    public Map<String, Object> compareSources() {
        Collection<Map<String, Object>> pairs = neo4jClient.query(COMPARABLE_PAIRS + """
                RETURN ch1.id AS a, ch2.id AS b ORDER BY similarity DESC, a, b LIMIT $limit
                """)
                .bind(COMPARABLE).to("comparable").bind(COMPARISONS_PER_CALL).to("limit").fetch().all();
        int compared = 0;
        int found = 0;
        for (Map<String, Object> pair : pairs) {
            Object label = classifyConflictWithNli((String) pair.get("a"), (String) pair.get("b")).get("label");
            if ("UNAVAILABLE".equals(label)) break;
            compared++;
            if ("CONTRADICTION".equals(label)) found++;
        }
        return Map.of("compared", compared, "found", found, "remaining", pendingComparisons(),
                "available", compared == pairs.size());
    }

    private long pendingComparisons() {
        return neo4jClient.query(COMPARABLE_PAIRS + "RETURN count(*) AS pairs")
                .bind(COMPARABLE).to("comparable").fetchAs(Long.class).one().orElse(0L);
    }

    /** Compares the sentences of two passages and remembers the result. */
    public Map<String, Object> classifyConflictWithNli(String chunkAId, String chunkBId) {
        Map<String, Object> row = neo4jClient.query("""
                MATCH (ch1:Chunk {id: $chunkAId}), (ch2:Chunk {id: $chunkBId})
                RETURN ch1.content AS textA, ch2.content AS textB
                """)
                .bind(chunkAId).to("chunkAId")
                .bind(chunkBId).to("chunkBId")
                .fetch()
                .one()
                .orElse(null);
        AiServiceClient.Contradiction result = row == null ? null
                : aiServiceClient.findContradiction(String.valueOf(row.get("textA")), String.valueOf(row.get("textB")));
        if (result == null) {
            return Map.of("label", "UNAVAILABLE", "confidence", 0.0);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("label", result.label());
        out.put("confidence", result.confidence());
        out.put("sentenceA", result.sentenceA());
        out.put("sentenceB", result.sentenceB());
        // Setting a property to null removes it, so a pair that no longer conflicts leaves the list
        neo4jClient.query("""
                MATCH (ch1:Chunk {id: $chunkAId}), (ch2:Chunk {id: $chunkBId})
                MERGE (ch1)-[rev:REVIEWED_DEVIATION]->(ch2)
                SET rev.nliLabel = $result.label, rev.nliConfidence = $result.confidence,
                    rev.sentenceA = $result.sentenceA, rev.sentenceB = $result.sentenceB, rev.comparedAt = datetime()
                """)
                .bind(chunkAId).to("chunkAId")
                .bind(chunkBId).to("chunkBId")
                .bind(out).to("result")
                .run();
        return out;
    }

    public Map<String, Object> getCurationQueue() {
        List<Map<String, Object>> candidates = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (c:Concept)
                        WHERE c.status = 'CANDIDATE'
                        OPTIONAL MATCH (ch:Chunk)-[:MENTIONS]->(c)
                        OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                        RETURN c.id AS id,
                               c.name AS name,
                               coalesce(c.domain, 'Suggested') AS domain,
                               count(DISTINCT ch) AS chunkCount,
                               collect(DISTINCT r.title) AS resourceTitles
                        ORDER BY chunkCount DESC, c.name ASC
                        """)
                        .fetch()
                        .all()
        );

        List<Map<String, Object>> duplicates = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (c1:Concept), (c2:Concept)
                        WHERE c1.id < c2.id
                          AND c1.embedding IS NOT NULL
                          AND c2.embedding IS NOT NULL
                        WITH c1, c2, vector.similarity.cosine(c1.embedding, c2.embedding) AS similarity
                        WHERE similarity >= 0.82
                        RETURN c1.id AS keepId, c1.name AS keepName, coalesce(c1.status, 'VERIFIED') AS keepStatus,
                               c2.id AS mergeId, c2.name AS mergeName, coalesce(c2.status, 'VERIFIED') AS mergeStatus,
                               round(similarity * 1000.0) / 1000.0 AS similarity
                        ORDER BY similarity DESC
                        LIMIT 20
                        """)
                        .fetch()
                        .all()
        );

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("candidates", candidates);
        res.put("duplicates", duplicates);
        return res;
    }

    public void promoteCandidate(String conceptId, String domain) {
        neo4jClient.query("""
                MATCH (c:Concept {id: $id})
                SET c.status = 'VERIFIED',
                    c.domain = CASE WHEN $domain IS NOT NULL AND $domain <> '' THEN $domain ELSE coalesce(c.domain, 'General') END
                """)
                .bind(conceptId).to("id")
                .bind(domain == null ? "" : domain).to("domain")
                .run();
    }

    public void deleteConcept(String conceptId) {
        neo4jClient.query("MATCH (c:Concept {id: $id}) DETACH DELETE c")
                .bind(conceptId).to("id")
                .run();
    }

    public void mergeConcepts(String keepId, String mergeId) {
        neo4jClient.query("""
                MATCH (keep:Concept {id: $keepId}), (dup:Concept {id: $mergeId})
                OPTIONAL MATCH (ch:Chunk)-[m:MENTIONS]->(dup)
                FOREACH (_ IN CASE WHEN ch IS NOT NULL THEN [1] ELSE [] END |
                    MERGE (ch)-[nm:MENTIONS]->(keep)
                    ON CREATE SET nm.similarity = coalesce(m.similarity, 0.8)
                )
                WITH keep, dup
                OPTIONAL MATCH (r:Resource)-[:COVERS]->(dup)
                FOREACH (_ IN CASE WHEN r IS NOT NULL THEN [1] ELSE [] END |
                    MERGE (r)-[:COVERS]->(keep)
                )
                WITH dup
                DETACH DELETE dup
                """)
                .bind(keepId).to("keepId")
                .bind(mergeId).to("mergeId")
                .run();
    }

    public Map<String, Object> runEvaluationBenchmark() {
        List<Map<String, String>> cases = List.of(
                Map.of(
                        "topic", "OS / Mutex",
                        "expected", "CONTRADICTION",
                        "claimA", "A mutex allows multiple threads to enter the critical section simultaneously.",
                        "claimB", "A mutex enforces mutual exclusion so only one thread enters the critical section at a time."
                ),
                Map.of(
                        "topic", "SQL / JOIN",
                        "expected", "ENTAILMENT",
                        "claimA", "SQL INNER JOIN returns only rows that have matching values in both tables.",
                        "claimB", "An inner join in SQL outputs records with matching keys present in both joined tables."
                ),
                Map.of(
                        "topic", "OS / Deadlock",
                        "expected", "CONTRADICTION",
                        "claimA", "Deadlock occurs when no process holds any resources and all processes are running.",
                        "claimB", "Deadlock happens when processes hold resources while waiting indefinitely for resources held by others."
                ),
                Map.of(
                        "topic", "DB / Indexing",
                        "expected", "ENTAILMENT",
                        "claimA", "Indexing a database column speeds up SELECT lookups at the cost of extra write overhead.",
                        "claimB", "Database indexes accelerate read queries while adding maintenance cost during inserts and updates."
                ),
                Map.of(
                        "topic", "Networks / UDP",
                        "expected", "CONTRADICTION",
                        "claimA", "UDP guarantees reliable, ordered delivery of every packet with retransmission.",
                        "claimB", "UDP is a connectionless protocol that does not guarantee packet delivery or ordering."
                ),
                Map.of(
                        "topic", "DB / Transactions",
                        "expected", "ENTAILMENT",
                        "claimA", "Transactions guarantee ACID properties: atomicity, consistency, isolation, and durability.",
                        "claimB", "Database transactions ensure atomic, consistent, isolated, and durable execution."
                )
        );

        int tp = 0, fp = 0, fn = 0, tn = 0;
        List<Map<String, Object>> results = new ArrayList<>();

        for (Map<String, String> tc : cases) {
            AiServiceClient.NliResponse nli = aiServiceClient.classifyNli(tc.get("claimA"), tc.get("claimB"));
            String predicted = (nli != null && nli.label != null) ? nli.label : "UNAVAILABLE";
            double confidence = (nli != null && nli.confidence != null) ? nli.confidence : 0.0;
            String expected = tc.get("expected");

            boolean isPositiveExpected = "CONTRADICTION".equals(expected);
            boolean isPositivePredicted = "CONTRADICTION".equals(predicted);
            if (isPositiveExpected && isPositivePredicted) tp++;
            else if (!isPositiveExpected && isPositivePredicted) fp++;
            else if (isPositiveExpected && !isPositivePredicted) fn++;
            else if (!"UNAVAILABLE".equals(predicted)) tn++;

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("topic", tc.get("topic"));
            row.put("expected", expected);
            row.put("predicted", predicted);
            row.put("confidence", confidence);
            row.put("passed", expected.equals(predicted));
            results.add(row);
        }

        int total = results.size();
        int correct = tp + tn;
        double accuracy = total > 0 ? Math.round((correct * 1000.0) / total) / 10.0 : 0.0;
        double precision = (tp + fp) > 0 ? Math.round((tp * 1000.0) / (tp + fp)) / 10.0 : 0.0;
        double recall = (tp + fn) > 0 ? Math.round((tp * 1000.0) / (tp + fn)) / 10.0 : 0.0;
        double f1 = (precision + recall) > 0 ? Math.round((2 * precision * recall / (precision + recall)) * 10.0) / 10.0 : 0.0;

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("totalCases", total);
        metrics.put("passedCases", correct);
        metrics.put("accuracy", accuracy);
        metrics.put("precision", precision);
        metrics.put("recall", recall);
        metrics.put("f1", f1);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("metrics", metrics);
        out.put("results", results);
        return out;
    }
}
