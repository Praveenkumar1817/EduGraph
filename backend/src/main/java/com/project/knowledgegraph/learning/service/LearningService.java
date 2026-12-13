package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.resource.service.AiServiceClient;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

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
}
