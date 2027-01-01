package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.intelligence.service.LearningMemoryService;
import com.project.knowledgegraph.learning.dto.ConceptLearningState;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import com.project.knowledgegraph.placement.service.PreparationPlanner.ConceptInfo;
import com.project.knowledgegraph.resource.service.ArticleImporter;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads what placement needs from the knowledge graph. It never writes to it: a keyword of a job is no concept. */
@Component
public class PlacementGraph {

    private final Neo4jClient neo4jClient;
    private final CognitiveStateService cognitiveStateService;
    private final LearningMemoryService memoryService;

    public PlacementGraph(Neo4jClient neo4jClient, CognitiveStateService cognitiveStateService, LearningMemoryService memoryService) {
        this.neo4jClient = neo4jClient;
        this.cognitiveStateService = cognitiveStateService;
        this.memoryService = memoryService;
    }

    /** id, name and domain of every verified concept, and of those that study material was found for when a role was researched */
    public List<Map<String, Object>> verifiedConcepts() {
        return neo4jClient.query("""
                MATCH (c:Concept)
                WHERE (coalesce(c.status, 'VERIFIED') = 'VERIFIED' OR c.origin = $origin) AND trim(coalesce(c.name, '')) <> ''
                RETURN c.id AS id, c.name AS name, coalesce(c.domain, 'General') AS domain
                ORDER BY id LIMIT 2000
                """).bind(ArticleImporter.ORIGIN).to("origin").fetch().all().stream().map(r -> (Map<String, Object>) new HashMap<>(r)).toList();
    }

    /** The pages that were looked up on the web about these concepts: conceptId, resourceId, title, url, source and licence */
    public List<Map<String, Object>> studyPages(Collection<String> conceptIds) {
        if (conceptIds.isEmpty()) return List.of();
        return neo4jClient.query("""
                MATCH (r:Resource {origin: $origin})-[:ABOUT]->(c:Concept) WHERE c.id IN $ids
                RETURN c.id AS conceptId, r.id AS resourceId, r.title AS title, r.url AS url, r.source AS source, r.licence AS licence
                ORDER BY title
                """).bind(ArticleImporter.ORIGIN).to("origin").bind(List.copyOf(conceptIds)).to("ids").fetch().all().stream().map(r -> (Map<String, Object>) new HashMap<>(r)).toList();
    }

    /** The given concepts and their direct prerequisites, with what is known about the student. */
    public Map<String, ConceptInfo> concepts(String userId, Collection<String> ids) {
        if (ids.isEmpty()) return Map.of();
        Collection<Map<String, Object>> rows = neo4jClient.query("""
                MATCH (c:Concept) WHERE c.id IN $ids
                OPTIONAL MATCH (p:Concept)-[:PREREQUISITE_OF]->(c)
                WITH collect(DISTINCT c) + collect(DISTINCT p) AS concepts
                UNWIND concepts AS c
                WITH DISTINCT c
                RETURN c.id AS id, c.name AS name,
                       EXISTS { (ch:Chunk)-[:MENTIONS]->(c) WHERE trim(coalesce(ch.content, '')) <> '' } AS material,
                       COLLECT { MATCH (p:Concept)-[:PREREQUISITE_OF]->(c) RETURN DISTINCT p.id } AS prerequisites
                ORDER BY id
                """).bind(List.copyOf(ids)).to("ids").fetch().all();
        Map<String, ConceptLearningState> states = cognitiveStateService.findStates(userId);
        Map<String, Integer> misconceptions = memoryService.countOpenMisconceptions(userId);
        Map<String, ConceptInfo> concepts = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String id = String.valueOf(row.get("id"));
            ConceptLearningState state = states.getOrDefault(id, ConceptLearningState.UNKNOWN);
            boolean reviewed = state.learningState() == ConceptLearningState.Status.REVIEWED && state.pMastery() != null;
            concepts.put(id, new ConceptInfo(id, String.valueOf(row.get("name")), reviewed ? state.pMastery() : null,
                    reviewed && state.stability() != null ? CognitiveStateService.computeRetrievability(state.stability(), state.lastReviewedAt()) : null,
                    Boolean.TRUE.equals(row.get("material")), misconceptions.getOrDefault(id, 0),
                    row.get("prerequisites") instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of()));
        }
        return concepts;
    }
}
