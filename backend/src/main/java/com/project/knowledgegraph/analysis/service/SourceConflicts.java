package com.project.knowledgegraph.analysis.service;

import org.springframework.data.neo4j.core.Neo4jClient;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Passages of two sources that hold sentences which cannot both be true, or that a person confirmed as a conflict.
 * How similar two passages are does not tell: those that contradict each other are about the same thing, and therefore
 * among the most similar ones. {@link KnowledgeAnalysisService#compareSources()} compares their sentences.
 */
public final class SourceConflicts {

    private SourceConflicts() {}

    /** One row for each pair of passages, under the concept that both are most about. */
    public static List<Map<String, Object>> list(Neo4jClient client) {
        Collection<Map<String, Object>> rows = client.query("""
                MATCH (ch1:Chunk)-[rev:REVIEWED_DEVIATION]->(ch2:Chunk)
                WHERE rev.sentenceA IS NOT NULL OR rev.status = 'CONFIRMED_CONFLICT'
                MATCH (r1:Resource {id: ch1.resourceId}), (r2:Resource {id: ch2.resourceId})
                MATCH (ch1)-[m1:MENTIONS]->(c:Concept)<-[m2:MENTIONS]-(ch2)
                WITH ch1, ch2, rev, r1, r2, c ORDER BY coalesce(m1.similarity, 0) + coalesce(m2.similarity, 0) DESC, c.id
                WITH ch1, ch2, rev, r1, r2, head(collect(c)) AS c
                RETURN c.id AS conceptId,
                       c.name AS conceptName,
                       round(vector.similarity.cosine(ch1.embedding, ch2.embedding) * 1000.0) / 1000.0 AS similarity,
                       coalesce(rev.status, 'UNREVIEWED') AS reviewStatus,
                       rev.nliLabel AS nliLabel,
                       rev.nliConfidence AS nliConfidence,
                       rev.sentenceA AS sentenceA, rev.sentenceB AS sentenceB,
                       ch1.id AS chunkAId, r1.id AS resAId, r1.title AS resATitle, coalesce(r1.topic, 'General') AS resATopic,
                       ch1.pageNumber AS pageA, left(ch1.content, 240) AS snippetA,
                       ch2.id AS chunkBId, r2.id AS resBId, r2.title AS resBTitle, coalesce(r2.topic, 'General') AS resBTopic,
                       ch2.pageNumber AS pageB, left(ch2.content, 240) AS snippetB
                ORDER BY reviewStatus = 'ALTERNATIVE_EXPLANATION', coalesce(rev.nliConfidence, 0) DESC, chunkAId, chunkBId
                LIMIT 50
                """).fetch().all();
        return List.copyOf(rows);
    }

    /** The conflicts that nobody has explained as two valid views of the same thing. */
    public static List<Map<String, Object>> open(Neo4jClient client) {
        return list(client).stream().filter(row -> !"ALTERNATIVE_EXPLANATION".equals(row.get("reviewStatus"))).toList();
    }
}
