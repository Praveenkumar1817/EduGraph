package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.resource.service.AiServiceClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Maintains Neo4j schema migrations (ConceptState, PREREQUISITE_OF weights),
 * ensures concept embeddings exist for chunk tagging,
 * and caches downstreamUnlockCount & estimatedMinutes on :Concept nodes.
 */
@Service
public class GraphMetricsService {

    public static final String DEFAULT_USER_ID = "default-user";

    private final Neo4jClient neo4jClient;
    private final AiServiceClient aiServiceClient;

    public GraphMetricsService(Neo4jClient neo4jClient) {
        this(neo4jClient, null);
    }

    @Autowired
    public GraphMetricsService(Neo4jClient neo4jClient, AiServiceClient aiServiceClient) {
        this.neo4jClient = neo4jClient;
        this.aiServiceClient = aiServiceClient;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(2)
    public void initializeSchemaAndMetrics() {
        try {
            migrateSchema();
            ensureConceptEmbeddings();
            refreshGraphMetrics();
        } catch (Exception e) {
            System.err.println("GraphMetricsService startup migration skipped: " + e.getMessage());
        }
    }

    /** Backfills 384-d embeddings on any :Concept node missing them so ChunkTagger can link uploaded materials. */
    public int ensureConceptEmbeddings() {
        if (aiServiceClient == null) return 0;
        Collection<Map<String, Object>> missing = neo4jClient.query("""
                MATCH (c:Concept)
                WHERE c.embedding IS NULL AND trim(coalesce(c.name, '')) <> ''
                RETURN c.id AS id, c.name AS name, coalesce(c.description, '') AS description
                ORDER BY c.id
                """).fetch().all();
        if (missing.isEmpty()) return 0;

        List<String> ids = new ArrayList<>(missing.size());
        List<String> texts = new ArrayList<>(missing.size());
        for (Map<String, Object> row : missing) {
            String name = String.valueOf(row.get("name")).trim();
            String desc = String.valueOf(row.get("description")).trim();
            ids.add(String.valueOf(row.get("id")));
            texts.add(desc.isEmpty() ? name : name + ": " + desc);
        }

        List<List<Double>> vectors = aiServiceClient.generateBatchEmbeddings(texts);
        if (vectors == null || vectors.size() != ids.size()) return 0;

        List<Map<String, Object>> updates = new ArrayList<>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            List<Double> vec = vectors.get(i);
            if (vec != null && !vec.isEmpty()) {
                updates.add(Map.of("id", ids.get(i), "embedding", vec));
            }
        }
        if (updates.isEmpty()) return 0;

        neo4jClient.query("""
                UNWIND $updates AS u
                MATCH (c:Concept {id: u.id})
                SET c.embedding = u.embedding
                """)
                .bind(updates).to("updates")
                .run();
        return updates.size();
    }

    public void migrateSchema() {
        String now = Instant.now().toString();

        // 1. Ensure default user node
        neo4jClient.query("MERGE (u:User {id: $uid}) ON CREATE SET u.name = 'Default Learner'")
                .bind(DEFAULT_USER_ID).to("uid")
                .run();

        // 2. Ensure weight and relationConfidence on [:PREREQUISITE_OF] edges
        neo4jClient.query("""
                MATCH ()-[r:PREREQUISITE_OF]->()
                SET r.weight = coalesce(r.weight, 1.0),
                    r.relationConfidence = coalesce(r.relationConfidence, 0.9)
                """)
                .run();

        // 3. Migrate existing concepts to ConceptState nodes for default-user
        neo4jClient.query("""
                MATCH (u:User {id: $uid}), (c:Concept)
                WHERE NOT (u)-[:HAS_STATE]->(:ConceptState)-[:FOR_CONCEPT]->(c)
                CREATE (s:ConceptState {
                    id: randomUUID(),
                    userId: $uid,
                    conceptId: c.id,
                    pMastery: CASE WHEN c.masteryStatus = 'MASTERED' THEN 0.90
                                   WHEN c.masteryStatus = 'NEEDS_REVIEW' THEN 0.35
                                   ELSE 0.20 END,
                    stability: CASE WHEN c.masteryStatus = 'MASTERED' THEN 5.0 ELSE 1.0 END,
                    difficulty: 5.0,
                    lapses: 0,
                    lastReviewedAt: $now,
                    channelSource: 'MIGRATION',
                    upstreamDiagnosticFlag: false
                })
                MERGE (u)-[:HAS_STATE]->(s)
                MERGE (s)-[:FOR_CONCEPT]->(c)
                """)
                .bind(DEFAULT_USER_ID).to("uid")
                .bind(now).to("now")
                .run();

        // 4. Sanitize known web-chrome prefixes/footers from previously ingested chunks, removing pure nav dumps
        for (var row : neo4jClient.query("""
                MATCH (ch:Chunk)
                WHERE ch.content CONTAINS 'Whiteboard Practice Code'
                   OR ch.content CONTAINS 'Print Page Previous Next'
                   OR ch.content CONTAINS 'Quick Guide Resources Discussion'
                   OR ch.content CONTAINS 'Selected Reading'
                RETURN ch.id AS id, ch.content AS content
                """).fetch().all()) {
            String cid = String.valueOf(row.get("id"));
            String raw = String.valueOf(row.get("content"));
            String cleaned = com.project.knowledgegraph.resource.service.PdfProcessingService.stripBoilerplate(raw);
            if (cleaned.length() < 35) {
                neo4jClient.query("MATCH (ch:Chunk {id: $id}) DETACH DELETE ch")
                        .bind(cid).to("id").run();
            } else if (!cleaned.equals(raw)) {
                neo4jClient.query("MATCH (ch:Chunk {id: $id}) SET ch.content = $content")
                        .bind(cid).to("id").bind(cleaned).to("content").run();
            }
        }
    }

    public void refreshGraphMetrics() {
        // Compute downstreamUnlockCount (up to 4 hops) and estimatedMinutes from linked chunk word counts
        neo4jClient.query("""
                MATCH (c:Concept)
                OPTIONAL MATCH (c)-[:PREREQUISITE_OF*1..4]->(down:Concept)
                WITH c, count(DISTINCT down) AS unlockCount
                OPTIONAL MATCH (ch:Chunk)-[:MENTIONS]->(c)
                WITH c, unlockCount, collect(DISTINCT ch.content) AS texts
                WITH c, unlockCount,
                     reduce(words = 0, t IN texts | words + size(split(coalesce(t, ''), ' '))) AS totalWords
                SET c.downstreamUnlockCount = unlockCount,
                    c.estimatedMinutes = CASE
                        WHEN totalWords <= 0 THEN 10
                        WHEN toInteger(round(totalWords / 130.0)) < 5 THEN 5
                        ELSE toInteger(round(totalWords / 130.0))
                    END
                """)
                .run();
    }
}
