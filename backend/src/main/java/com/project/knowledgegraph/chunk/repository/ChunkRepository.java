package com.project.knowledgegraph.chunk.repository;
import com.project.knowledgegraph.chunk.domain.Chunk;
import org.springframework.data.neo4j.repository.Neo4jRepository;
import org.springframework.stereotype.Repository;
import java.util.List;

import org.springframework.data.neo4j.repository.query.Query;

@Repository
public interface ChunkRepository extends Neo4jRepository<Chunk, String> {
    List<Chunk> findBySectionId(String sectionId);

    @Query("MATCH (chunk:Chunk {id: $chunkId}) " +
           "MATCH (c:Concept) WHERE c.embedding IS NOT NULL AND (c.status IS NULL OR c.status = 'VERIFIED') " +
           "WITH chunk, c, vector.similarity.cosine($embedding, c.embedding) AS score " +
           "WHERE score > 0.55 " +
           "WITH chunk, c, score ORDER BY score DESC LIMIT 3 " +
           "MERGE (chunk)-[r:MENTIONS]->(c) " +
           "SET r.similarity = score " +
           "WITH chunk, c, r " +
           "OPTIONAL MATCH (res:Resource {id: chunk.resourceId}) " +
           "FOREACH (_ IN CASE WHEN res IS NOT NULL THEN [1] ELSE [] END | MERGE (res)-[:COVERS]->(c)) " +
           "RETURN count(r)")
    int linkChunkToConcepts(String chunkId, List<Double> embedding);

    @Query("MATCH (chunk:Chunk {id: $chunkId}) " +
           "MERGE (c:Concept {name: $conceptName}) " +
           "ON CREATE SET c.id = randomUUID(), c.embedding = $conceptEmbedding, c.status = 'CANDIDATE', c.domain = 'Suggested' " +
           "MERGE (chunk)-[r:MENTIONS]->(c) " +
           "SET r.similarity = 1.0 " +
           "WITH chunk, c, r " +
           "OPTIONAL MATCH (res:Resource {id: chunk.resourceId}) " +
           "FOREACH (_ IN CASE WHEN res IS NOT NULL THEN [1] ELSE [] END | MERGE (res)-[:COVERS]->(c)) " +
           "RETURN count(r)")
    int linkDynamicConcept(String chunkId, String conceptName, List<Double> conceptEmbedding);
}
