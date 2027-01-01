package com.project.knowledgegraph.resource.repository;
import com.project.knowledgegraph.resource.domain.Resource;
import org.springframework.data.neo4j.repository.Neo4jRepository;
import org.springframework.data.neo4j.repository.query.Query;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Set;

@Repository
public interface ResourceRepository extends Neo4jRepository<Resource, String> {
    @Query("MATCH (:Resource)-[:COVERS]->(c:Concept) RETURN DISTINCT c.id")
    Set<String> findCoveredConceptIds();

    @Query("MATCH (r:Resource)-[:COVERS]->(c:Concept) WHERE c.id = $id RETURN r")
    List<Resource> findByConceptId(String id);

    @Query("MATCH (r:Resource {id: $id}) " +
           "OPTIONAL MATCH (s:Section {resourceId: $id}) " +
           "OPTIONAL MATCH (c:Chunk {resourceId: $id}) " +
           "WITH collect(DISTINCT r) + collect(DISTINCT s) + collect(DISTINCT c) AS nodes " +
           "FOREACH (n IN nodes | DETACH DELETE n) " +
           "WITH 1 AS done " +
           "MATCH ()-[p:PREREQUISITE_OF {source: 'DOCUMENT', resourceId: $id}]->() DELETE p")
    void deleteResourceWithCascade(String id);

    @Query("MATCH (r:Resource {id: $resourceId})-[:COVERS]->(c:Concept) " +
           "WHERE c.domain IS NOT NULL AND c.domain <> 'Suggested' " +
           "WITH c.domain AS domain, count(*) AS cnt " +
           "ORDER BY cnt DESC LIMIT 1 " +
           "RETURN domain")
    String findDominantDomainForResource(String resourceId);

    @Query("MATCH (r:Resource {id: $resourceId}) " +
           "SET r.topic = $topic, r.url = $url")
    void updateResourceTopicAndUrl(String resourceId, String topic, String url);
}
