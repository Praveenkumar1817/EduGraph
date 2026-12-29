package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.learning.dto.ConceptStateDto;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class LearningService {

    private final Neo4jClient neo4jClient;
    private final AiServiceClient aiServiceClient;
    private final CognitiveStateService cognitiveStateService;
    private final RecommendationEngineService recommendationEngineService;

    public LearningService(
            Neo4jClient neo4jClient,
            AiServiceClient aiServiceClient,
            CognitiveStateService cognitiveStateService,
            RecommendationEngineService recommendationEngineService) {
        this.neo4jClient = neo4jClient;
        this.aiServiceClient = aiServiceClient;
        this.cognitiveStateService = cognitiveStateService;
        this.recommendationEngineService = recommendationEngineService;
    }

    public Map<String, Object> getLearningPath(String targetConceptId) {
        return getLearningPath(targetConceptId, GraphMetricsService.DEFAULT_USER_ID, true, null);
    }

    public Map<String, Object> getLearningPath(
            String targetConceptId,
            String userId,
            boolean pruneMastered,
            Integer maxMinutes) {
        String uid = (userId == null || userId.isBlank()) ? GraphMetricsService.DEFAULT_USER_ID : userId.trim();
        recordBehavior("LEARNING_PATH", targetConceptId, null, null);

        // Fetch target + all transitive prerequisites + ConceptState + cached metrics
        List<Map<String, Object>> rawNodes = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (target:Concept {id: $targetId})
                        OPTIONAL MATCH (prereq:Concept)-[:PREREQUISITE_OF*1..6]->(target)
                        WITH target, collect(DISTINCT prereq) AS prereqs
                        WITH prereqs + [target] AS nodeList
                        UNWIND nodeList AS c
                        WITH DISTINCT c
                        WHERE c IS NOT NULL
                        OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(c)
                        OPTIONAL MATCH (ch:Chunk)-[:MENTIONS]->(c)
                        OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                        WITH c, s,
                             collect(DISTINCT CASE WHEN r IS NOT NULL THEN {id: r.id, title: r.title, topic: coalesce(r.topic, 'General')} END) AS resources,
                             collect(DISTINCT CASE WHEN ch IS NOT NULL AND r IS NOT NULL THEN {
                                 chunkId: ch.id,
                                 resourceId: r.id,
                                 resourceTitle: r.title,
                                 pageNumber: ch.pageNumber,
                                 snippet: left(ch.content, 220)
                             } END)[0..2] AS sampleChunks
                        RETURN c.id AS id,
                               c.name AS name,
                               coalesce(c.domain, 'General') AS domain,
                               coalesce(c.difficulty, 'Intermediate') AS difficulty,
                               coalesce(c.description, '') AS description,
                               coalesce(c.downstreamUnlockCount, 0) AS downstreamUnlockCount,
                               coalesce(c.estimatedMinutes, 10) AS estimatedMinutes,
                               coalesce(s.pMastery, CASE WHEN c.masteryStatus = 'MASTERED' THEN 0.90 WHEN c.masteryStatus = 'NEEDS_REVIEW' THEN 0.35 ELSE 0.20 END) AS pMastery,
                               coalesce(s.stability, CASE WHEN c.masteryStatus = 'MASTERED' THEN 5.0 ELSE 1.0 END) AS stability,
                               s.lastReviewedAt AS lastReviewedAt,
                               coalesce(s.upstreamDiagnosticFlag, false) AS upstreamDiagnosticFlag,
                               [res IN resources WHERE res IS NOT NULL] AS resources,
                               [sc IN sampleChunks WHERE sc IS NOT NULL] AS sampleChunks
                        """)
                        .bind(targetConceptId).to("targetId")
                        .bind(uid).to("uid")
                        .fetch()
                        .all()
        );

        Map<String, Map<String, Object>> nodeById = new LinkedHashMap<>();
        for (Map<String, Object> n : rawNodes) {
            Map<String, Object> copy = new LinkedHashMap<>(n);
            double pM = copy.get("pMastery") instanceof Number num ? num.doubleValue() : 0.20;
            double stab = copy.get("stability") instanceof Number num ? num.doubleValue() : 1.0;
            String lastRev = copy.get("lastReviewedAt") != null ? String.valueOf(copy.get("lastReviewedAt")) : null;
            double ret = CognitiveStateService.computeRetrievability(stab, lastRev);
            copy.put("masteryPct", (int) Math.round(pM * 100.0));
            copy.put("retrievabilityPct", (int) Math.round(ret * 100.0));
            copy.put("isMasteredAndFresh", pM >= 0.85 && ret >= 0.85);
            nodeById.put(String.valueOf(copy.get("id")), copy);
        }

        // Fetch induced prerequisite edges with relationConfidence
        List<String> ids = new ArrayList<>(nodeById.keySet());
        List<Map<String, Object>> rawEdges = ids.isEmpty() ? List.of() : new ArrayList<>(
                neo4jClient.query("""
                        MATCH (u:Concept)-[r:PREREQUISITE_OF]->(v:Concept)
                        WHERE u.id IN $ids AND v.id IN $ids
                        RETURN u.id AS src, v.id AS dst, coalesce(r.relationConfidence, 0.9) AS conf
                        """)
                        .bind(ids).to("ids")
                        .fetch()
                        .all()
        );

        // Cycle detection & breaking lowest-confidence edge
        List<Map<String, Object>> activeEdges = new ArrayList<>(rawEdges);
        int cyclesBroken = 0;
        while (true) {
            List<Map<String, Object>> cycle = findCycleEdges(nodeById.keySet(), activeEdges);
            if (cycle.isEmpty()) break;
            Map<String, Object> weakest = cycle.stream()
                    .min(Comparator.comparingDouble(e -> ((Number) e.get("conf")).doubleValue()))
                    .orElse(cycle.get(0));
            activeEdges.remove(weakest);
            cyclesBroken++;
        }

        // Topological sort with sibling tie-break: downstreamUnlockCount DESC, estimatedMinutes ASC
        Map<String, List<String>> outEdges = new HashMap<>();
        Map<String, Integer> inDegree = new HashMap<>();
        for (String id : nodeById.keySet()) {
            outEdges.put(id, new ArrayList<>());
            inDegree.put(id, 0);
        }
        for (Map<String, Object> e : activeEdges) {
            String u = String.valueOf(e.get("src"));
            String v = String.valueOf(e.get("dst"));
            if (nodeById.containsKey(u) && nodeById.containsKey(v)) {
                outEdges.get(u).add(v);
                inDegree.put(v, inDegree.get(v) + 1);
            }
        }

        Comparator<String> siblingComparator = (a, b) -> {
            if (a.equals(targetConceptId) && !b.equals(targetConceptId)) return 1;
            if (b.equals(targetConceptId) && !a.equals(targetConceptId)) return -1;
            int uA = ((Number) nodeById.get(a).get("downstreamUnlockCount")).intValue();
            int uB = ((Number) nodeById.get(b).get("downstreamUnlockCount")).intValue();
            if (uA != uB) return Integer.compare(uB, uA);
            int mA = ((Number) nodeById.get(a).get("estimatedMinutes")).intValue();
            int mB = ((Number) nodeById.get(b).get("estimatedMinutes")).intValue();
            return Integer.compare(mA, mB);
        };

        PriorityQueue<String> pq = new PriorityQueue<>(siblingComparator);
        for (Map.Entry<String, Integer> ent : inDegree.entrySet()) {
            if (ent.getValue() == 0) pq.add(ent.getKey());
        }

        List<Map<String, Object>> ordered = new ArrayList<>();
        while (!pq.isEmpty()) {
            String u = pq.poll();
            ordered.add(nodeById.get(u));
            for (String v : outEdges.getOrDefault(u, List.of())) {
                int nd = inDegree.get(v) - 1;
                inDegree.put(v, nd);
                if (nd == 0) pq.add(v);
            }
        }

        // Partition into active ZPD frontier steps vs skippedMasteredSteps
        List<Map<String, Object>> activeSteps = new ArrayList<>();
        List<Map<String, Object>> skippedMasteredSteps = new ArrayList<>();
        int totalMinutes = 0;

        for (Map<String, Object> step : ordered) {
            String sid = String.valueOf(step.get("id"));
            boolean isTarget = sid.equals(targetConceptId);
            boolean masteredFresh = Boolean.TRUE.equals(step.get("isMasteredAndFresh"));
            if (pruneMastered && !isTarget && masteredFresh) {
                skippedMasteredSteps.add(step);
            } else {
                int mins = ((Number) step.get("estimatedMinutes")).intValue();
                totalMinutes += mins;
                if (maxMinutes != null && maxMinutes > 0) {
                    step.put("withinBudget", totalMinutes <= maxMinutes);
                }
                activeSteps.add(step);
            }
        }

        long coveredSteps = activeSteps.stream()
                .filter(s -> {
                    @SuppressWarnings("unchecked")
                    List<Object> res = (List<Object>) s.get("resources");
                    return res != null && !res.isEmpty();
                })
                .count();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("targetConceptId", targetConceptId);
        result.put("totalSteps", activeSteps.size());
        result.put("coveredSteps", coveredSteps);
        result.put("missingSteps", activeSteps.size() - coveredSteps);
        result.put("totalMinutes", totalMinutes);
        result.put("maxMinutes", maxMinutes);
        result.put("pruneMastered", pruneMastered);
        result.put("cyclesBroken", cyclesBroken);
        result.put("skippedMasteredSteps", skippedMasteredSteps);
        result.put("steps", activeSteps);
        return result;
    }

    private List<Map<String, Object>> findCycleEdges(Set<String> nodes, List<Map<String, Object>> edges) {
        Map<String, List<Map<String, Object>>> adj = new HashMap<>();
        for (Map<String, Object> e : edges) {
            adj.computeIfAbsent(String.valueOf(e.get("src")), k -> new ArrayList<>()).add(e);
        }
        Map<String, Integer> color = new HashMap<>(); // 0=unvisited, 1=visiting, 2=done
        Map<String, Map<String, Object>> parentEdge = new HashMap<>();
        for (String n : nodes) {
            if (color.getOrDefault(n, 0) == 0) {
                List<Map<String, Object>> found = dfsCycle(n, adj, color, parentEdge);
                if (!found.isEmpty()) return found;
            }
        }
        return List.of();
    }

    private List<Map<String, Object>> dfsCycle(
            String u,
            Map<String, List<Map<String, Object>>> adj,
            Map<String, Integer> color,
            Map<String, Map<String, Object>> parentEdge) {
        color.put(u, 1);
        for (Map<String, Object> e : adj.getOrDefault(u, List.of())) {
            String v = String.valueOf(e.get("dst"));
            int c = color.getOrDefault(v, 0);
            if (c == 1) {
                List<Map<String, Object>> cycle = new ArrayList<>();
                cycle.add(e);
                String cur = u;
                while (!cur.equals(v) && parentEdge.containsKey(cur)) {
                    Map<String, Object> pe = parentEdge.get(cur);
                    cycle.add(pe);
                    cur = String.valueOf(pe.get("src"));
                }
                return cycle;
            } else if (c == 0) {
                parentEdge.put(v, e);
                List<Map<String, Object>> found = dfsCycle(v, adj, color, parentEdge);
                if (!found.isEmpty()) return found;
            }
        }
        color.put(u, 2);
        return List.of();
    }

    public List<Map<String, Object>> getRecommendations() {
        return new ArrayList<>(
                neo4jClient.query("""
                        MATCH (next:Concept)
                        WHERE NOT (:Resource)-[:COVERS]->(next)
                        OPTIONAL MATCH (pre:Concept)-[:PREREQUISITE_OF]->(next)
                        WITH next, collect(DISTINCT pre) AS allPrereqs
                        WITH next,
                             allPrereqs,
                             [p IN allPrereqs WHERE (:Resource)-[:COVERS]->(p)] AS coveredPrereqs
                        WHERE size(coveredPrereqs) > 0
                        RETURN next.id AS id,
                               next.name AS name,
                               coalesce(next.domain, 'General') AS domain,
                               coalesce(next.difficulty, 'Intermediate') AS difficulty,
                               coalesce(next.description, '') AS description,
                               size(coveredPrereqs) AS coveredPrereqCount,
                               size(allPrereqs) AS totalPrereqCount,
                               [p IN coveredPrereqs | p.name] AS satisfiedPrerequisites
                        ORDER BY (size(coveredPrereqs) * 1.0 / size(allPrereqs)) DESC, size(coveredPrereqs) DESC, next.name ASC
                        LIMIT 12
                        """)
                        .fetch()
                        .all()
        );
    }

    private static final Set<String> QUERY_STOPWORDS = Set.of(
            "what", "is", "are", "was", "were", "the", "a", "an", "in", "on", "of", "to",
            "for", "and", "or", "how", "why", "when", "where", "which", "who", "whom",
            "does", "do", "did", "can", "could", "would", "should", "explain", "define",
            "describe", "between", "difference", "about", "with", "from", "by", "this", "that"
    );

    private List<String> extractQueryTokens(String queryText) {
        if (queryText == null) return List.of();
        String[] parts = queryText.toLowerCase().split("[^a-z0-9]+");
        List<String> tokens = new ArrayList<>();
        for (String p : parts) {
            if (!p.isEmpty() && !QUERY_STOPWORDS.contains(p) && (p.length() > 1 || Character.isDigit(p.charAt(0)))) {
                if (!tokens.contains(p)) tokens.add(p);
            }
        }
        return tokens;
    }

    public Map<String, Object> hybridSearch(String queryText) {
        return hybridSearch(queryText, null);
    }

    public Map<String, Object> hybridSearch(String queryText, String topic) {
        String topicFilter = (topic == null || topic.trim().isEmpty() || "ALL".equalsIgnoreCase(topic.trim()))
                ? ""
                : topic.trim();

        List<Double> queryEmbedding = aiServiceClient.generateEmbedding(queryText);
        if (queryEmbedding == null || queryEmbedding.isEmpty()) {
            Map<String, Object> emptyRes = new LinkedHashMap<>();
            emptyRes.put("query", queryText);
            emptyRes.put("answer", "AI service is unavailable to process this query.");
            emptyRes.put("keyPoints", List.of());
            emptyRes.put("grounded", false);
            emptyRes.put("nliVerified", false);
            emptyRes.put("nliScore", 0.0);
            emptyRes.put("confidence", 0.0);
            emptyRes.put("citations", List.of());
            emptyRes.put("followUpQuestions", List.of());
            emptyRes.put("results", List.of());
            emptyRes.put("relatedConcepts", List.of());
            return emptyRes;
        }

        List<String> queryTokens = extractQueryTokens(queryText);
        String lowerQuery = queryText.toLowerCase();

        // 1. Vector retrieval (top 20 candidates, optionally scoped by topic)
        List<Map<String, Object>> vectorCandidates = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (ch:Chunk)
                        WHERE ch.embedding IS NOT NULL
                        WITH ch, vector.similarity.cosine($embedding, ch.embedding) AS semScore
                        WHERE semScore > 0.25
                        OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                        WHERE $topic = '' OR coalesce(r.topic, 'General') = $topic
                        WITH ch, semScore, r
                        WHERE $topic = '' OR r IS NOT NULL
                        ORDER BY semScore DESC
                        LIMIT 20
                        OPTIONAL MATCH (ch)-[:MENTIONS]->(c:Concept)
                        RETURN ch.id AS chunkId,
                               ch.content AS content,
                               ch.pageNumber AS pageNumber,
                               semScore AS semScore,
                               r.id AS resourceId,
                               coalesce(r.title, 'Unknown Resource') AS resourceTitle,
                               coalesce(r.topic, 'General') AS topic,
                               r.url AS resourceUrl,
                               collect(DISTINCT c.name) AS concepts
                        """)
                        .bind(queryEmbedding).to("embedding")
                        .bind(topicFilter).to("topic")
                        .fetch()
                        .all()
        );

        // 2. Lexical + Graph Concept retrieval for exact technical terms (e.g., 2PL, B-Tree, ACID)
        List<Map<String, Object>> lexicalCandidates = queryTokens.isEmpty() ? List.of() : new ArrayList<>(
                neo4jClient.query("""
                        MATCH (ch:Chunk)
                        OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                        WHERE $topic = '' OR coalesce(r.topic, 'General') = $topic
                        WITH ch, r
                        WHERE $topic = '' OR r IS NOT NULL
                        OPTIONAL MATCH (ch)-[:MENTIONS]->(c:Concept)
                        WITH ch, r, collect(DISTINCT c.name) AS concepts
                        WHERE any(tok IN $tokens WHERE toLower(coalesce(ch.content, '')) CONTAINS tok
                               OR any(cn IN concepts WHERE toLower(cn) CONTAINS tok))
                        RETURN ch.id AS chunkId,
                               ch.content AS content,
                               ch.pageNumber AS pageNumber,
                               CASE WHEN ch.embedding IS NOT NULL
                                    THEN vector.similarity.cosine($embedding, ch.embedding)
                                    ELSE 0.0 END AS semScore,
                               r.id AS resourceId,
                               coalesce(r.title, 'Unknown Resource') AS resourceTitle,
                               coalesce(r.topic, 'General') AS topic,
                               r.url AS resourceUrl,
                               concepts
                        LIMIT 12
                        """)
                        .bind(queryTokens).to("tokens")
                        .bind(queryEmbedding).to("embedding")
                        .bind(topicFilter).to("topic")
                        .fetch()
                        .all()
        );

        // 3. Merge and compute hybrid score (semantic + lexical + graph concept boost)
        Map<String, Map<String, Object>> merged = new LinkedHashMap<>();
        for (Map<String, Object> row : vectorCandidates) {
            merged.put(String.valueOf(row.get("chunkId")), new LinkedHashMap<>(row));
        }
        for (Map<String, Object> row : lexicalCandidates) {
            merged.putIfAbsent(String.valueOf(row.get("chunkId")), new LinkedHashMap<>(row));
        }

        List<Map<String, Object>> rankedChunks = new ArrayList<>();
        for (Map<String, Object> row : merged.values()) {
            double semScore = row.get("semScore") instanceof Number n ? n.doubleValue() : 0.0;
            String contentLower = String.valueOf(row.getOrDefault("content", "")).toLowerCase();

            double lexOverlap = 0.0;
            if (!queryTokens.isEmpty()) {
                long hits = queryTokens.stream().filter(contentLower::contains).count();
                lexOverlap = (double) hits / queryTokens.size();
            }

            @SuppressWarnings("unchecked")
            List<String> concepts = (List<String>) row.getOrDefault("concepts", List.of());
            boolean conceptMatch = concepts != null && concepts.stream()
                    .filter(Objects::nonNull)
                    .map(String::toLowerCase)
                    .anyMatch(cn -> lowerQuery.contains(cn) || queryTokens.stream().anyMatch(cn::contains));

            double hybridScore = 0.60 * semScore + 0.25 * lexOverlap + (conceptMatch ? 0.15 : 0.0);
            if (hybridScore < 0.26) continue;

            row.put("score", Math.round(hybridScore * 1000.0) / 1000.0);
            row.remove("semScore");
            rankedChunks.add(row);
        }

        rankedChunks.sort((a, b) -> Double.compare(
                ((Number) b.get("score")).doubleValue(),
                ((Number) a.get("score")).doubleValue()
        ));
        List<Map<String, Object>> chunks = rankedChunks.size() > 6 ? rankedChunks.subList(0, 6) : rankedChunks;

        // 4. 1-hop graph expansion to related concepts
        List<Map<String, Object>> relatedConcepts = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (ch:Chunk)
                        WHERE ch.embedding IS NOT NULL
                        WITH ch, vector.similarity.cosine($embedding, ch.embedding) AS score
                        ORDER BY score DESC
                        LIMIT 5
                        MATCH (ch)-[:MENTIONS]->(c:Concept)
                        OPTIONAL MATCH (c)-[:PREREQUISITE_OF|RELATED_TO]-(neighbor:Concept)
                        RETURN DISTINCT c.id AS id,
                               c.name AS name,
                               coalesce(c.domain, 'General') AS domain,
                               collect(DISTINCT neighbor.name)[0..4] AS neighbors
                        LIMIT 10
                        """)
                        .bind(queryEmbedding).to("embedding")
                        .fetch()
                        .all()
        );

        // 5. Synthesize strictly grounded, NLI-verified cited answer
        Map<String, Object> synthesized = aiServiceClient.answerQuery(queryText, chunks);

        // 6. Generate graph-guided follow-up questions
        List<String> followUpQuestions = new ArrayList<>();
        for (Map<String, Object> rc : relatedConcepts) {
            if (followUpQuestions.size() >= 3) break;
            String cname = String.valueOf(rc.getOrDefault("name", "")).trim();
            if (cname.isEmpty()) continue;
            @SuppressWarnings("unchecked")
            List<String> neighbors = (List<String>) rc.getOrDefault("neighbors", List.of());
            if (neighbors != null && !neighbors.isEmpty()) {
                followUpQuestions.add("How does " + cname + " relate to " + neighbors.get(0) + "?");
            } else {
                followUpQuestions.add("Explain " + cname + " with examples from my notes");
            }
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("query", queryText);
        response.put("topic", topicFilter);
        response.put("results", chunks);
        response.put("relatedConcepts", relatedConcepts);
        response.put("followUpQuestions", followUpQuestions);
        if (synthesized != null) {
            response.put("answer", synthesized.getOrDefault("answer", ""));
            response.put("keyPoints", synthesized.getOrDefault("keyPoints", List.of()));
            response.put("grounded", synthesized.getOrDefault("grounded", false));
            response.put("nliVerified", synthesized.getOrDefault("nliVerified", false));
            response.put("nliScore", synthesized.getOrDefault("nliScore", 0.0));
            response.put("confidence", synthesized.getOrDefault("confidence", 0.0));
            response.put("answerMode", synthesized.getOrDefault("mode", "extractive-grounded"));
            response.put("citations", synthesized.getOrDefault("citations", List.of()));
        } else {
            response.put("answer", chunks.isEmpty()
                    ? "No matching passages found in your uploaded materials."
                    : "Retrieved matching passages below.");
            response.put("keyPoints", List.of());
            response.put("grounded", !chunks.isEmpty());
            response.put("nliVerified", false);
            response.put("nliScore", 0.0);
            response.put("confidence", chunks.isEmpty() ? 0.0 : chunks.get(0).get("score"));
            response.put("answerMode", "fallback");
            response.put("citations", List.of());
        }

        for (Map<String, Object> rc : relatedConcepts) {
            recordBehavior("SEARCH", String.valueOf(rc.get("id")), String.valueOf(rc.get("name")), queryText);
        }
        if (relatedConcepts.isEmpty()) {
            recordBehavior("SEARCH", null, null, queryText);
        }

        return response;
    }

    public Map<String, Object> getTopicCheatSheet(String topic) {
        List<Map<String, Object>> resources = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (r:Resource)
                        WHERE coalesce(r.topic, 'General') = $topic
                        RETURN r.id AS id, r.title AS title, r.resourceType AS type, r.url AS url
                        ORDER BY r.title ASC
                        """)
                        .bind(topic).to("topic")
                        .fetch()
                        .all()
        );

        List<Map<String, Object>> concepts = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (r:Resource)-[:COVERS]->(c:Concept)
                        WHERE coalesce(r.topic, 'General') = $topic
                        WITH DISTINCT c
                        OPTIONAL MATCH (ch:Chunk)-[:MENTIONS]->(c)
                        OPTIONAL MATCH (res:Resource {id: ch.resourceId})
                        WHERE res IS NULL OR coalesce(res.topic, 'General') = $topic
                        WITH c,
                             collect(DISTINCT CASE WHEN ch IS NOT NULL AND res IS NOT NULL THEN {
                                 resourceTitle: res.title,
                                 pageNumber: ch.pageNumber,
                                 excerpt: left(ch.content, 260)
                             } END)[0..2] AS excerpts
                        RETURN c.id AS id,
                               c.name AS name,
                               coalesce(c.domain, 'General') AS domain,
                               coalesce(c.difficulty, 'Intermediate') AS difficulty,
                               coalesce(c.description, '') AS description,
                               [e IN excerpts WHERE e IS NOT NULL] AS excerpts
                        ORDER BY c.name ASC
                        """)
                        .bind(topic).to("topic")
                        .fetch()
                        .all()
        );

        List<Map<String, Object>> warnings = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (ch1:Chunk)-[:MENTIONS]->(c:Concept)<-[:MENTIONS]-(ch2:Chunk)
                        WHERE ch1.resourceId < ch2.resourceId
                          AND ch1.embedding IS NOT NULL AND ch2.embedding IS NOT NULL
                        WITH c, ch1, ch2, vector.similarity.cosine(ch1.embedding, ch2.embedding) AS sim
                        WHERE sim < 0.55
                        MATCH (r1:Resource {id: ch1.resourceId}), (r2:Resource {id: ch2.resourceId})
                        WHERE coalesce(r1.topic, 'General') = $topic OR coalesce(r2.topic, 'General') = $topic
                        RETURN c.name AS conceptName,
                               r1.title AS sourceA,
                               r2.title AS sourceB,
                               round(sim * 1000.0) / 1000.0 AS similarity
                        LIMIT 10
                        """)
                        .bind(topic).to("topic")
                        .fetch()
                        .all()
        );

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("topic", topic);
        out.put("resources", resources);
        out.put("concepts", concepts);
        out.put("warnings", warnings);
        return out;
    }

    /** Telemetry that does not touch anyone's mastery. */
    private void recordBehavior(String actionType, String targetId, String targetName, String queryText) {
        recordBehavior(GraphMetricsService.DEFAULT_USER_ID, actionType, targetId, targetName, queryText);
    }

    public void recordBehavior(String userId, String actionType, String targetId, String targetName, String queryText) {
        if (actionType == null || actionType.isBlank()) return;
        String now = Instant.now().toString();
        neo4jClient.query("""
                CREATE (b:BehaviorEvent {
                    id: randomUUID(),
                    actionType: $actionType,
                    targetId: $targetId,
                    targetName: $targetName,
                    queryText: $queryText,
                    timestamp: $ts
                })
                """)
                .bind(actionType).to("actionType")
                .bind(targetId == null ? "" : targetId).to("targetId")
                .bind(targetName == null ? "" : targetName).to("targetName")
                .bind(queryText == null ? "" : queryText).to("queryText")
                .bind(now).to("ts")
                .run();

        if (targetId != null && !targetId.isBlank()) {
            if ("MARK_MASTERED".equals(actionType)
                    || "MARK_NEEDS_REVIEW".equals(actionType)
                    || "RESOURCE_COMPLETED".equals(actionType)) {
                cognitiveStateService.updateFromObservation(
                        userId,
                        targetId,
                        actionType,
                        null
                );
            } else if ("RESET_MASTERY".equals(actionType) && !GraphMetricsService.DEFAULT_USER_ID.equals(userId)) {
                // Concept.masteryStatus mirrors the default user, so anyone else resets only their own state
                neo4jClient.query("MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(:Concept {id: $id}) DETACH DELETE s")
                        .bind(userId).to("uid")
                        .bind(targetId).to("id").run();
            } else if ("RESET_MASTERY".equals(actionType)) {
                neo4jClient.query("MATCH (c:Concept {id: $id}) REMOVE c.masteryStatus")
                        .bind(targetId).to("id").run();
            }
        }
    }

    public Map<String, Object> getBehaviorRecommendations() {
        return getBehaviorRecommendations(GraphMetricsService.DEFAULT_USER_ID);
    }

    public Map<String, Object> getBehaviorRecommendations(String userId) {
        return recommendationEngineService.recommend(userId);
    }

    public Map<String, Object> getRecommenderMetrics(String userId) {
        return recommendationEngineService.getRecommenderMetrics(userId);
    }

    public Map<String, Object> generateConceptMicroQuiz(String conceptId) {
        Optional<Map<String, Object>> conceptOpt = neo4jClient.query("""
                MATCH (c:Concept {id: $cid})
                OPTIONAL MATCH (ch:Chunk)-[:MENTIONS]->(c)
                OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                RETURN c.id AS id,
                       c.name AS name,
                       coalesce(c.domain, 'General') AS domain,
                       collect(DISTINCT CASE WHEN ch IS NOT NULL THEN {
                           chunkId: ch.id,
                           resourceId: r.id,
                           resourceTitle: coalesce(r.title, 'Uploaded Notes'),
                           pageNumber: coalesce(ch.pageNumber, 1),
                           content: ch.content
                       } END)[0..6] AS chunks
                """)
                .bind(conceptId).to("cid")
                .fetch()
                .one();

        if (conceptOpt.isEmpty()) {
            return Map.of("conceptId", conceptId, "conceptName", "Concept", "questions", List.of());
        }
        Map<String, Object> row = conceptOpt.get();
        String name = String.valueOf(row.getOrDefault("name", "Concept"));
        String domain = String.valueOf(row.getOrDefault("domain", "General"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> chunks = (List<Map<String, Object>>) row.getOrDefault("chunks", List.of());
        List<Map<String, Object>> validChunks = chunks.stream().filter(Objects::nonNull).toList();
        if (validChunks.isEmpty()) {
            return Map.of("conceptId", conceptId, "conceptName", name, "questions", List.of());
        }
        Map<String, Object> quiz = aiServiceClient.generateMicroQuiz(conceptId, name, domain, validChunks);
        return quiz != null ? quiz : Map.of("conceptId", conceptId, "conceptName", name, "questions", List.of());
    }

    public ConceptStateDto submitConceptQuiz(String conceptId, String userId, double score) {
        recordBehavior(score >= 0.6 ? "QUIZ_PASS" : "QUIZ_FAIL", conceptId, null, String.valueOf(score));
        return cognitiveStateService.updateFromObservation(userId, conceptId, "QUIZ_ANSWER", score);
    }

    public Map<String, Object> getFlashcardsAndQuiz(String topic) {
        return getFlashcardsAndQuiz(topic, GraphMetricsService.DEFAULT_USER_ID);
    }

    public Map<String, Object> getFlashcardsAndQuiz(String topic, String userId) {
        String uid = (userId == null || userId.isBlank()) ? GraphMetricsService.DEFAULT_USER_ID : userId.trim();
        String filterTopic = (topic != null && !topic.isBlank() && !"ALL".equalsIgnoreCase(topic.trim()))
                ? topic.trim()
                : null;

        Collection<Map<String, Object>> rows = neo4jClient.query("""
                MATCH (r:Resource)-[:COVERS]->(c:Concept)
                WHERE $topic IS NULL OR coalesce(r.topic, 'General') = $topic
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(c)
                OPTIONAL MATCH (ch:Chunk {resourceId: r.id})-[rel:MENTIONS]->(c)
                WITH c, r, s, ch, coalesce(rel.similarity, 0.5) AS sim
                ORDER BY sim DESC
                WITH c, r, s, collect(DISTINCT CASE WHEN ch IS NOT NULL THEN {
                    content: ch.content,
                    pageNumber: ch.pageNumber
                } END)[0] AS bestChunk
                WHERE bestChunk IS NOT NULL
                RETURN c.id AS conceptId,
                       c.name AS conceptName,
                       coalesce(c.domain, 'General') AS domain,
                       coalesce(c.description, '') AS description,
                       c.masteryStatus AS masteryStatus,
                       coalesce(s.pMastery, CASE WHEN c.masteryStatus = 'MASTERED' THEN 0.90 ELSE 0.20 END) AS pMastery,
                       coalesce(s.stability, CASE WHEN c.masteryStatus = 'MASTERED' THEN 5.0 ELSE 1.0 END) AS stability,
                       s.lastReviewedAt AS lastReviewedAt,
                       r.id AS resourceId,
                       r.title AS resourceTitle,
                       coalesce(r.topic, 'General') AS topic,
                       bestChunk.pageNumber AS pageNumber,
                       bestChunk.content AS rawContent
                LIMIT 24
                """)
                .bind(filterTopic).to("topic")
                .bind(uid).to("uid")
                .fetch()
                .all();

        List<Map<String, Object>> deckInputs = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            double pM = ((Number) r.get("pMastery")).doubleValue();
            double stab = ((Number) r.get("stability")).doubleValue();
            String lastRev = r.get("lastReviewedAt") != null ? String.valueOf(r.get("lastReviewedAt")) : null;
            double ret = CognitiveStateService.computeRetrievability(stab, lastRev);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("conceptId", String.valueOf(r.get("conceptId")));
            item.put("conceptName", String.valueOf(r.get("conceptName")));
            item.put("domain", String.valueOf(r.get("domain")));
            item.put("description", String.valueOf(r.get("description")));
            item.put("content", cleanStudyExcerpt(String.valueOf(r.get("rawContent")), String.valueOf(r.get("conceptName"))));
            item.put("resourceId", String.valueOf(r.get("resourceId")));
            item.put("resourceTitle", String.valueOf(r.get("resourceTitle")));
            item.put("pageNumber", r.get("pageNumber") instanceof Number n ? n.intValue() : 1);
            item.put("masteryPct", (int) Math.round(pM * 100.0));
            item.put("retrievabilityPct", (int) Math.round(ret * 100.0));
            deckInputs.add(item);
        }

        // Order by FSRS forgetting urgency first (lowest retrievability, then lowest mastery)
        deckInputs.sort((a, b) -> {
            int retCmp = Integer.compare((Integer) a.get("retrievabilityPct"), (Integer) b.get("retrievabilityPct"));
            if (retCmp != 0) return retCmp;
            return Integer.compare((Integer) a.get("masteryPct"), (Integer) b.get("masteryPct"));
        });

        Map<String, Object> aiDeck = aiServiceClient.buildStudyDeck(deckInputs);
        if (aiDeck != null && aiDeck.get("flashcards") != null && aiDeck.get("quiz") != null) {
            return aiDeck;
        }

        Map<String, List<String>> namesByDomain = new HashMap<>();
        List<String> allNames = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            String n = String.valueOf(r.get("conceptName"));
            String dom = String.valueOf(r.get("domain"));
            if (!allNames.contains(n)) allNames.add(n);
            namesByDomain.computeIfAbsent(dom, k -> new ArrayList<>());
            if (!namesByDomain.get(dom).contains(n)) namesByDomain.get(dom).add(n);
        }
        for (String fallback : List.of("Normalization", "Deadlock", "Indexing", "Semaphore", "Transactions", "Virtual Memory", "Subquery", "Mutex")) {
            if (allNames.size() >= 10) break;
            if (!allNames.contains(fallback)) allNames.add(fallback);
        }

        List<Map<String, Object>> flashcards = new ArrayList<>();
        List<Map<String, Object>> quiz = new ArrayList<>();
        Random rng = new Random(42);
        int idx = 0;

        for (Map<String, Object> row : rows) {
            String conceptId = String.valueOf(row.get("conceptId"));
            String conceptName = String.valueOf(row.get("conceptName"));
            String domain = String.valueOf(row.get("domain"));
            String description = String.valueOf(row.get("description")).trim();
            String cleanedExcerpt = cleanStudyExcerpt(String.valueOf(row.get("rawContent")), conceptName);

            Map<String, Object> card = new LinkedHashMap<>();
            card.put("id", conceptId);
            card.put("front", conceptName);
            card.put("domain", domain);
            card.put("back", !description.isBlank() ? description : cleanedExcerpt);
            card.put("excerpt", cleanedExcerpt);
            card.put("resourceId", row.get("resourceId"));
            card.put("resourceTitle", row.get("resourceTitle"));
            card.put("pageNumber", row.get("pageNumber"));
            card.put("masteryStatus", row.get("masteryStatus"));
            flashcards.add(card);

            // Pick same-domain distractors first so MCQs are genuinely challenging
            List<String> domainPool = new ArrayList<>(namesByDomain.getOrDefault(domain, List.of()));
            domainPool.remove(conceptName);
            List<String> otherPool = new ArrayList<>(allNames);
            otherPool.remove(conceptName);
            otherPool.removeAll(domainPool);
            Collections.shuffle(domainPool, rng);
            Collections.shuffle(otherPool, rng);

            List<String> options = new ArrayList<>();
            options.add(conceptName);
            for (String d : domainPool) {
                if (options.size() >= 4) break;
                options.add(d);
            }
            for (String d : otherPool) {
                if (options.size() >= 4) break;
                options.add(d);
            }
            Collections.shuffle(options, rng);

            String prompt;
            if (!description.isBlank() && (idx % 2 == 0 || cleanedExcerpt.length() < 40)) {
                String maskedDesc = description.replaceAll("(?i)\\b" + java.util.regex.Pattern.quote(conceptName) + "\\b", "_____");
                prompt = "Which " + domain + " concept is defined as:\n\"" + maskedDesc + "\"";
            } else {
                String maskedEx = cleanedExcerpt.replaceAll("(?i)\\b" + java.util.regex.Pattern.quote(conceptName) + "\\b", "_____");
                prompt = "From " + row.get("resourceTitle") + " (Page " + row.get("pageNumber") + "), which " + domain + " concept does this apply to?\n\"" + maskedEx + "\"";
            }

            Map<String, Object> q = new LinkedHashMap<>();
            q.put("id", "q-" + conceptId);
            q.put("conceptId", conceptId);
            q.put("prompt", prompt);
            q.put("options", options);
            q.put("answer", conceptName);
            q.put("resourceId", row.get("resourceId"));
            q.put("resourceTitle", row.get("resourceTitle"));
            q.put("pageNumber", row.get("pageNumber"));
            quiz.add(q);
            idx++;
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("flashcards", flashcards);
        out.put("quiz", quiz);
        return out;
    }

    public Map<String, Object> reviewFlashcard(String conceptId, String userId, int grade) {
        int clampedGrade = Math.max(1, Math.min(4, grade));
        recordBehavior(clampedGrade == 1 ? "MARK_NEEDS_REVIEW" : "FLASHCARD_REVIEW", conceptId, null, String.valueOf(clampedGrade));
        ConceptStateDto updated = cognitiveStateService.updateFromObservation(userId, conceptId, "QUIZ_ANSWER", (double) clampedGrade);
        int nextDays = Math.max(0, (int) Math.round(1.588 * updated.stability()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("state", updated);
        out.put("nextReviewInDays", nextDays);
        return out;
    }

    private String cleanStudyExcerpt(String raw, String conceptName) {
        if (raw == null) return "";
        String cleaned = raw
                // Strip URLs, @handles, spaced watermarks, and non-ASCII emoji symbols
                .replaceAll("(?i)https?://\\S+", " ")
                .replaceAll("(?i)www\\.\\S+", " ")
                .replaceAll("(?i)ww\\s*w\\.[a-z0-9\\s.]+com", " ")
                .replaceAll("@[A-Za-z0-9_]+", " ")
                .replaceAll("[^\\x20-\\x7E]", " ")
                .replaceAll("\\s+", " ")
                .trim();

        // Pick the best 1-2 sentences (preferring ones that mention the concept or have real prose)
        String[] sentences = cleaned.split("(?<=[.!?])\\s+");
        StringBuilder chosen = new StringBuilder();
        for (String s : sentences) {
            String st = s.trim();
            if (st.length() < 25) continue;
            if (st.toLowerCase(Locale.ROOT).contains(conceptName.toLowerCase(Locale.ROOT)) || chosen.length() == 0) {
                if (chosen.length() + st.length() > 260 && chosen.length() > 0) break;
                if (chosen.length() > 0) chosen.append(" ");
                chosen.append(st);
                if (chosen.length() >= 180) break;
            }
        }
        String res = chosen.length() > 0 ? chosen.toString() : cleaned;
        if (res.length() > 260) {
            res = res.substring(0, 260).replaceAll("\\s+\\S*$", "") + "...";
        }
        return res;
    }

    public Map<String, Object> compareNotes(String referenceId, String notesId) {
        Collection<Map<String, Object>> refConcepts = neo4jClient.query("""
                MATCH (r:Resource {id: $refId})-[:COVERS]->(c:Concept)
                RETURN DISTINCT c.id AS id, c.name AS name, coalesce(c.domain, 'General') AS domain
                ORDER BY c.name ASC
                """).bind(referenceId).to("refId").fetch().all();

        Collection<Map<String, Object>> notesConcepts = neo4jClient.query("""
                MATCH (r:Resource {id: $notesId})-[:COVERS]->(c:Concept)
                RETURN DISTINCT c.id AS id, c.name AS name, coalesce(c.domain, 'General') AS domain
                ORDER BY c.name ASC
                """).bind(notesId).to("notesId").fetch().all();

        Set<String> notesIds = new HashSet<>();
        for (Map<String, Object> c : notesConcepts) notesIds.add(String.valueOf(c.get("id")));

        List<Map<String, Object>> covered = new ArrayList<>();
        List<Map<String, Object>> missing = new ArrayList<>();
        for (Map<String, Object> rc : refConcepts) {
            if (notesIds.contains(String.valueOf(rc.get("id")))) {
                covered.add(rc);
            } else {
                missing.add(rc);
            }
        }

        int totalRef = refConcepts.size();
        int coveragePct = totalRef > 0 ? (int) Math.round((covered.size() * 100.0) / totalRef) : 0;

        // Check shared concepts for conflicting statements using vector divergence + DeBERTa NLI
        Collection<Map<String, Object>> divergingPairs = neo4jClient.query("""
                MATCH (chRef:Chunk {resourceId: $refId})-[:MENTIONS]->(c:Concept)<-[:MENTIONS]-(chNote:Chunk {resourceId: $notesId})
                WHERE chRef.embedding IS NOT NULL AND chNote.embedding IS NOT NULL
                WITH c, chRef, chNote, vector.similarity.cosine(chRef.embedding, chNote.embedding) AS sim
                WHERE sim < 0.65
                RETURN c.name AS conceptName,
                       chRef.pageNumber AS refPage,
                       left(chRef.content, 240) AS refSnippet,
                       chRef.content AS refFull,
                       chNote.pageNumber AS notesPage,
                       left(chNote.content, 240) AS notesSnippet,
                       chNote.content AS notesFull,
                       round(sim * 1000.0) / 1000.0 AS similarity
                ORDER BY sim ASC
                LIMIT 6
                """)
                .bind(referenceId).to("refId")
                .bind(notesId).to("notesId")
                .fetch()
                .all();

        List<Map<String, Object>> contradictions = new ArrayList<>();
        for (Map<String, Object> pair : divergingPairs) {
            AiServiceClient.NliResponse nli = aiServiceClient.classifyNli(
                    String.valueOf(pair.get("refFull")),
                    String.valueOf(pair.get("notesFull"))
            );
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("conceptName", pair.get("conceptName"));
            item.put("refPage", pair.get("refPage"));
            item.put("refSnippet", pair.get("refSnippet"));
            item.put("notesPage", pair.get("notesPage"));
            item.put("notesSnippet", pair.get("notesSnippet"));
            item.put("similarity", pair.get("similarity"));
            item.put("nliLabel", nli != null ? nli.label : "DIVERGENT");
            item.put("nliConfidence", nli != null ? nli.confidence : 0.0);
            contradictions.add(item);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("coveragePct", coveragePct);
        result.put("coveredCount", covered.size());
        result.put("missingCount", missing.size());
        result.put("covered", covered);
        result.put("missing", missing);
        result.put("contradictions", contradictions);
        return result;
    }
}
