package com.project.knowledgegraph.chunk.service;

import com.project.knowledgegraph.learning.service.GraphMetricsService;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/** Links passages to the concepts they are about, and their resource to the same concepts. */
@Service
public class ChunkTagger {

    private final Neo4jClient neo4jClient;
    private final TransactionTemplate transaction;
    private final AiServiceClient aiServiceClient;
    private final GraphMetricsService graphMetricsService;

    /** For concepts that all have an embedding already. */
    public ChunkTagger(Neo4jClient neo4jClient, @Qualifier("neo4jTransactionManager") PlatformTransactionManager transactionManager) {
        this(neo4jClient, transactionManager, null, null);
    }

    public ChunkTagger(Neo4jClient neo4jClient, @Qualifier("neo4jTransactionManager") PlatformTransactionManager transactionManager,
                       AiServiceClient aiServiceClient) {
        this(neo4jClient, transactionManager, aiServiceClient, null);
    }

    @Autowired
    public ChunkTagger(
            Neo4jClient neo4jClient,
            @Qualifier("neo4jTransactionManager") PlatformTransactionManager transactionManager,
            AiServiceClient aiServiceClient,
            GraphMetricsService graphMetricsService) {
        this.neo4jClient = neo4jClient;
        this.transaction = new TransactionTemplate(transactionManager);
        this.aiServiceClient = aiServiceClient;
        this.graphMetricsService = graphMetricsService;
    }

    /** @return how many concepts the stored passage was linked to */
    public int tag(String chunkId) {
        embedNewConcepts();
        Map<String, Object> chunk = neo4jClient.query("MATCH (ch:Chunk {id: $id}) RETURN ch.content AS content")
                .bind(chunkId).to("id").fetch().one().orElse(Map.of());
        List<ConceptMatcher.Candidate> matches = ConceptMatcher.match((String) chunk.get("content"), candidates(chunkId));
        // Neo4j's cosine runs from 0 to 1, with 0.5 for unrelated vectors. The plain one is stored.
        neo4jClient.query("""
                MATCH (ch:Chunk {id: $id})
                UNWIND $matches AS m
                MATCH (c:Concept {id: m.id})
                MERGE (ch)-[r:MENTIONS]->(c)
                SET r.similarity = m.cosine
                WITH ch, c
                MATCH (res:Resource {id: ch.resourceId})
                MERGE (res)-[:COVERS]->(c)
                """)
                .bind(chunkId).to("id")
                .bind(matches.stream().map(m -> Map.<String, Object>of("id", m.id(), "cosine", m.cosine())).toList()).to("matches")
                .run();
        return matches.size();
    }

    /**
     * Tags all passages of a resource anew, for instance after the concepts changed. Suggested concepts that wait for a
     * review stay linked. The resource no longer covers a concept once its last passage about it is gone.
     *
     * @return number of passages, and of links before and after
     */
    public Map<String, Object> retagResource(String resourceId) {
        return transaction.execute(status -> {
            Collection<String> chunkIds = neo4jClient.query("""
                    MATCH (ch:Chunk {resourceId: $id}) WHERE ch.embedding IS NOT NULL RETURN ch.id AS id
                    """).bind(resourceId).to("id").fetchAs(String.class).all();
            Collection<String> before = neo4jClient.query("""
                    MATCH (ch:Chunk {resourceId: $id})-[r:MENTIONS]->(c:Concept)
                    WHERE ch.embedding IS NOT NULL AND coalesce(c.status, 'VERIFIED') = 'VERIFIED'
                    WITH r, c.id AS conceptId
                    DELETE r
                    RETURN conceptId
                    """).bind(resourceId).to("id").fetchAs(String.class).all();
            int after = chunkIds.stream().mapToInt(this::tag).sum();
            neo4jClient.query("""
                    MATCH (res:Resource {id: $id})-[r:COVERS]->(c:Concept)
                    WHERE c.id IN $before AND NOT EXISTS { (:Chunk {resourceId: $id})-[:MENTIONS]->(c) }
                    DELETE r
                    """).bind(resourceId).to("id").bind(before.stream().distinct().toList()).to("before").run();
            return Map.<String, Object>of("chunks", chunkIds.size(), "linksBefore", before.size(), "linksAfter", after);
        });
    }

    /**
     * Concepts from the seed or added by hand have no embedding, and without one no passage is ever linked to them.
     * They get it here and not when they are created, because the AI service may not run then.
     */
    private void embedNewConcepts() {
        if (aiServiceClient == null) return;
        List<Map<String, Object>> missing = List.copyOf(neo4jClient.query("""
                MATCH (c:Concept)
                WHERE c.embedding IS NULL AND c.name IS NOT NULL AND coalesce(c.status, 'VERIFIED') = 'VERIFIED'
                RETURN c.id AS id, c.name + CASE WHEN trim(coalesce(c.description, '')) = '' THEN '' ELSE ': ' + c.description END AS text
                LIMIT 200
                """).fetch().all());
        if (missing.isEmpty()) return;
        List<List<Double>> embeddings = aiServiceClient.generateBatchEmbeddings(missing.stream().map(c -> (String) c.get("text")).toList());
        if (embeddings.size() != missing.size()) return;
        neo4jClient.query("""
                UNWIND $concepts AS new
                MATCH (c:Concept {id: new.id})
                SET c.embedding = new.embedding
                """)
                .bind(IntStream.range(0, missing.size())
                        .mapToObj(i -> Map.of("id", missing.get(i).get("id"), "embedding", embeddings.get(i))).toList()).to("concepts")
                .run();
    }

    private List<ConceptMatcher.Candidate> candidates(String chunkId) {
        if (graphMetricsService != null) {
            Long missingCount = neo4jClient.query("""
                    MATCH (c:Concept)
                    WHERE c.embedding IS NULL AND coalesce(c.status, 'VERIFIED') = 'VERIFIED'
                    RETURN count(c)
                    """).fetchAs(Long.class).one().orElse(0L);
            if (missingCount > 0) {
                graphMetricsService.ensureConceptEmbeddings();
            }
        }
        return List.copyOf(neo4jClient.query("""
                MATCH (ch:Chunk {id: $id}), (c:Concept)
                WHERE ch.embedding IS NOT NULL AND c.embedding IS NOT NULL AND coalesce(c.status, 'VERIFIED') = 'VERIFIED'
                RETURN c.id AS id, c.name AS name, c.domain AS domain,
                       2 * vector.similarity.cosine(ch.embedding, c.embedding) - 1 AS cosine
                """)
                .bind(chunkId).to("id")
                .fetchAs(ConceptMatcher.Candidate.class)
                .mappedBy((types, row) -> new ConceptMatcher.Candidate(row.get("id").asString(), row.get("name").asString(),
                        row.get("domain").asString(""), row.get("cosine").asDouble()))
                .all());
    }
}
