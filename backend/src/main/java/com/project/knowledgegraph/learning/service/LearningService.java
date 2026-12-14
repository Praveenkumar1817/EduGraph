package com.project.knowledgegraph.learning.service;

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

    public LearningService(Neo4jClient neo4jClient, AiServiceClient aiServiceClient) {
        this.neo4jClient = neo4jClient;
        this.aiServiceClient = aiServiceClient;
    }

    public Map<String, Object> getLearningPath(String targetConceptId) {
        recordBehavior("LEARNING_PATH", targetConceptId, null, null);
        // Fetch target + all transitive prerequisites ordered from deepest foundation to target
        List<Map<String, Object>> steps = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (target:Concept {id: $targetId})
                        OPTIONAL MATCH p = (prereq:Concept)-[:PREREQUISITE_OF*1..6]->(target)
                        WITH target, prereq, max(length(p)) AS depth
                        WITH target, collect(DISTINCT CASE WHEN prereq IS NOT NULL THEN {node: prereq, depth: depth} END) AS prereqSteps
                        WITH prereqSteps + [{node: target, depth: 0}] AS rawSteps
                        UNWIND rawSteps AS item
                        WITH item.node AS c, item.depth AS depth
                        WHERE c IS NOT NULL
                        WITH DISTINCT c, max(depth) AS distFromTarget
                        ORDER BY distFromTarget DESC, c.name ASC
                        OPTIONAL MATCH (ch:Chunk)-[:MENTIONS]->(c)
                        OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                        WITH c, distFromTarget,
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
                               distFromTarget,
                               [res IN resources WHERE res IS NOT NULL] AS resources,
                               [sc IN sampleChunks WHERE sc IS NOT NULL] AS sampleChunks
                        ORDER BY distFromTarget DESC, name ASC
                        """)
                        .bind(targetConceptId).to("targetId")
                        .fetch()
                        .all()
        );

        long coveredSteps = steps.stream()
                .filter(s -> {
                    @SuppressWarnings("unchecked")
                    List<Object> res = (List<Object>) s.get("resources");
                    return res != null && !res.isEmpty();
                })
                .count();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("targetConceptId", targetConceptId);
        result.put("totalSteps", steps.size());
        result.put("coveredSteps", coveredSteps);
        result.put("missingSteps", steps.size() - coveredSteps);
        result.put("steps", steps);
        return result;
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

    public Map<String, Object> hybridSearch(String queryText) {
        List<Double> queryEmbedding = aiServiceClient.generateEmbedding(queryText);
        if (queryEmbedding == null || queryEmbedding.isEmpty()) {
            return Map.of("query", queryText, "results", List.of(), "relatedConcepts", List.of());
        }

        List<Map<String, Object>> chunks = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (ch:Chunk)
                        WHERE ch.embedding IS NOT NULL
                        WITH ch, vector.similarity.cosine($embedding, ch.embedding) AS score
                        WHERE score > 0.25
                        WITH ch, score
                        ORDER BY score DESC
                        LIMIT 8
                        OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                        OPTIONAL MATCH (ch)-[:MENTIONS]->(c:Concept)
                        RETURN ch.id AS chunkId,
                               ch.content AS content,
                               ch.pageNumber AS pageNumber,
                               round(score * 1000.0) / 1000.0 AS score,
                               r.id AS resourceId,
                               coalesce(r.title, 'Unknown Resource') AS resourceTitle,
                               coalesce(r.topic, 'General') AS topic,
                               r.url AS resourceUrl,
                               collect(DISTINCT c.name) AS concepts
                        ORDER BY score DESC
                        """)
                        .bind(queryEmbedding).to("embedding")
                        .fetch()
                        .all()
        );

        // 1-hop graph expansion to related concepts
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

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("query", queryText);
        response.put("results", chunks);
        response.put("relatedConcepts", relatedConcepts);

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

    public void recordBehavior(String actionType, String targetId, String targetName, String queryText) {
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
            if ("MARK_MASTERED".equals(actionType)) {
                neo4jClient.query("MATCH (c:Concept {id: $id}) SET c.masteryStatus = 'MASTERED'")
                        .bind(targetId).to("id").run();
            } else if ("MARK_NEEDS_REVIEW".equals(actionType)) {
                neo4jClient.query("MATCH (c:Concept {id: $id}) SET c.masteryStatus = 'NEEDS_REVIEW'")
                        .bind(targetId).to("id").run();
            } else if ("RESET_MASTERY".equals(actionType)) {
                neo4jClient.query("MATCH (c:Concept {id: $id}) REMOVE c.masteryStatus")
                        .bind(targetId).to("id").run();
            }
        }
    }

    public Map<String, Object> getBehaviorRecommendations() {
        Collection<Map<String, Object>> events = neo4jClient.query("""
                MATCH (b:BehaviorEvent)
                RETURN b.actionType AS actionType,
                       b.targetId AS targetId,
                       b.targetName AS targetName,
                       b.queryText AS queryText,
                       b.timestamp AS timestamp
                ORDER BY b.timestamp DESC
                LIMIT 120
                """).fetch().all();

        Map<String, Double> directInterest = new HashMap<>();
        List<String> recentQueries = new ArrayList<>();
        Instant now = Instant.now();

        for (Map<String, Object> ev : events) {
            String action = String.valueOf(ev.get("actionType"));
            String targetId = String.valueOf(ev.get("targetId"));
            String q = String.valueOf(ev.get("queryText"));
            if (q != null && !q.isBlank() && recentQueries.size() < 15) {
                recentQueries.add(q.toLowerCase(Locale.ROOT));
            }

            double days = 0.0;
            try {
                days = Math.max(0.0, ChronoUnit.HOURS.between(Instant.parse(String.valueOf(ev.get("timestamp"))), now) / 24.0);
            } catch (Exception ignored) {
            }
            double decay = Math.exp(-0.1 * days);
            double baseWeight = switch (action) {
                case "MARK_NEEDS_REVIEW" -> 4.0;
                case "SEARCH" -> 2.5;
                case "LEARNING_PATH" -> 2.0;
                case "VIEW_CONCEPT", "VIEW_RESOURCE" -> 1.5;
                case "UPLOAD" -> 3.0;
                default -> 1.0;
            };
            if (targetId != null && !targetId.isBlank()) {
                directInterest.merge(targetId, baseWeight * decay, Double::sum);
            }
        }

        Collection<Map<String, Object>> conceptRows = neo4jClient.query("""
                MATCH (c:Concept)
                OPTIONAL MATCH (r:Resource)-[:COVERS]->(c)
                OPTIONAL MATCH (pre:Concept)-[:PREREQUISITE_OF]->(c)
                OPTIONAL MATCH (c)-[:PREREQUISITE_OF|RELATED_TO]-(nbr:Concept)
                WITH c,
                     count(DISTINCT r) AS resourceCount,
                     collect(DISTINCT pre) AS allPrereqs,
                     collect(DISTINCT nbr.id) AS neighborIds
                WITH c, resourceCount, allPrereqs, neighborIds,
                     [p IN allPrereqs WHERE (:Resource)-[:COVERS]->(p) OR p.masteryStatus = 'MASTERED'] AS readyPrereqs
                RETURN c.id AS id,
                       c.name AS name,
                       coalesce(c.domain, 'General') AS domain,
                       coalesce(c.difficulty, 'Intermediate') AS difficulty,
                       coalesce(c.description, '') AS description,
                       c.masteryStatus AS masteryStatus,
                       resourceCount,
                       size(allPrereqs) AS totalPrereqCount,
                       size(readyPrereqs) AS readyPrereqCount,
                       [p IN readyPrereqs | p.name] AS satisfiedPrerequisites,
                       neighborIds
                """).fetch().all();

        Map<String, Double> domainInterest = new HashMap<>();
        Map<String, int[]> domainCounts = new HashMap<>();
        for (Map<String, Object> row : conceptRows) {
            String cid = String.valueOf(row.get("id"));
            String dom = String.valueOf(row.get("domain"));
            long resCount = ((Number) row.get("resourceCount")).longValue();
            String mastery = row.get("masteryStatus") != null ? String.valueOf(row.get("masteryStatus")) : null;

            domainInterest.merge(dom, directInterest.getOrDefault(cid, 0.0) + (resCount > 0 ? 0.5 : 0.0), Double::sum);
            int[] arr = domainCounts.computeIfAbsent(dom, k -> new int[3]);
            arr[0]++;
            if ("MASTERED".equals(mastery)) arr[1]++;
            if (resCount > 0) arr[2]++;
        }

        List<Map<String, Object>> recommendations = new ArrayList<>();
        for (Map<String, Object> row : conceptRows) {
            String id = String.valueOf(row.get("id"));
            String name = String.valueOf(row.get("name"));
            String domain = String.valueOf(row.get("domain"));
            String mastery = row.get("masteryStatus") != null ? String.valueOf(row.get("masteryStatus")) : null;
            if ("MASTERED".equals(mastery)) continue;

            long resourceCount = ((Number) row.get("resourceCount")).longValue();
            int totalPrereq = ((Number) row.get("totalPrereqCount")).intValue();
            int readyPrereq = ((Number) row.get("readyPrereqCount")).intValue();

            @SuppressWarnings("unchecked")
            List<String> neighborIds = (List<String>) row.get("neighborIds");
            if (neighborIds == null) neighborIds = List.of();

            double neighborScore = 0.0;
            for (String nid : neighborIds) {
                neighborScore += 0.45 * directInterest.getOrDefault(nid, 0.0);
            }
            double queryMatchBoost = recentQueries.stream().anyMatch(q -> q.contains(name.toLowerCase(Locale.ROOT))) ? 2.0 : 0.0;
            double interestAffinity = Math.min(6.0, directInterest.getOrDefault(id, 0.0) + neighborScore + queryMatchBoost + Math.min(1.5, domainInterest.getOrDefault(domain, 0.0) * 0.25));
            double prereqReadiness = totalPrereq > 0 ? (readyPrereq * 1.0 / totalPrereq) * 3.0 : 1.0;
            double gapUrgency = "NEEDS_REVIEW".equals(mastery) ? 3.5 : (resourceCount == 0 ? 2.0 : (resourceCount == 1 ? 1.0 : 0.0));

            double rawScore = interestAffinity + prereqReadiness + gapUrgency;
            int matchPercent = (int) Math.min(99, Math.max(15, Math.round((rawScore / 10.5) * 100.0)));

            List<String> reasons = new ArrayList<>();
            if ("NEEDS_REVIEW".equals(mastery)) reasons.add("Marked as Needs Review");
            if (directInterest.getOrDefault(id, 0.0) > 0 || queryMatchBoost > 0) reasons.add("Matches your recent searches & views");
            else if (neighborScore > 0.3) reasons.add("Connected to topics you recently explored");
            if (totalPrereq > 0 && readyPrereq > 0) reasons.add(readyPrereq + "/" + totalPrereq + " prerequisites ready");
            if (resourceCount == 0) reasons.add("Missing from your uploaded materials");
            else if (resourceCount == 1) reasons.add("Single-source (needs reinforcement)");

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("name", name);
            item.put("domain", domain);
            item.put("difficulty", row.get("difficulty"));
            item.put("description", row.get("description"));
            item.put("masteryStatus", mastery);
            item.put("resourceCount", resourceCount);
            item.put("coveredPrereqCount", readyPrereq);
            item.put("totalPrereqCount", totalPrereq);
            item.put("satisfiedPrerequisites", row.get("satisfiedPrerequisites"));
            item.put("score", Math.round(rawScore * 100.0) / 100.0);
            item.put("matchPercent", matchPercent);
            item.put("reasons", reasons);
            recommendations.add(item);
        }

        recommendations.sort((a, b) -> Double.compare((Double) b.get("score"), (Double) a.get("score")));
        List<Map<String, Object>> topRecs = recommendations.subList(0, Math.min(12, recommendations.size()));

        List<Map<String, Object>> topicReadiness = new ArrayList<>();
        for (Map.Entry<String, int[]> entry : domainCounts.entrySet()) {
            int[] arr = entry.getValue();
            int total = arr[0];
            int mastered = arr[1];
            int covered = arr[2];
            int readinessPct = total > 0 ? (int) Math.round(((mastered * 1.0 + covered * 0.4) / (total * 1.4)) * 100.0) : 0;
            Map<String, Object> tr = new LinkedHashMap<>();
            tr.put("domain", entry.getKey());
            tr.put("totalConcepts", total);
            tr.put("masteredCount", mastered);
            tr.put("coveredCount", covered);
            tr.put("readinessPct", Math.min(100, readinessPct));
            topicReadiness.add(tr);
        }
        topicReadiness.sort((a, b) -> Integer.compare((Integer) b.get("readinessPct"), (Integer) a.get("readinessPct")));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("eventCount", events.size());
        result.put("recommendations", topRecs);
        result.put("topicReadiness", topicReadiness);
        return result;
    }
}
