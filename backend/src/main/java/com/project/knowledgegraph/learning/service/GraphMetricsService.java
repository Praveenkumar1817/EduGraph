package com.project.knowledgegraph.learning.service;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.time.Instant;

/**
 * Maintains Neo4j schema migrations (ConceptState, PREREQUISITE_OF weights)
 * and caches downstreamUnlockCount & estimatedMinutes on :Concept nodes.
 */
@Service
public class GraphMetricsService {

    public static final String DEFAULT_USER_ID = "default-user";

    private final Neo4jClient neo4jClient;

    public GraphMetricsService(Neo4jClient neo4jClient) {
        this.neo4jClient = neo4jClient;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(2)
    public void initializeSchemaAndMetrics() {
        try {
            migrateSchema();
            refreshGraphMetrics();
        } catch (Exception e) {
            System.err.println("GraphMetricsService startup migration skipped: " + e.getMessage());
        }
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
