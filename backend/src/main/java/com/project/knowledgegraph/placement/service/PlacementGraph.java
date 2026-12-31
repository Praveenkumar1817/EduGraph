package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.intelligence.service.LearningMemoryService;
import com.project.knowledgegraph.learning.dto.ConceptLearningState;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import com.project.knowledgegraph.placement.service.PreparationPlanner.ConceptInfo;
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

    /** id, name and domain of every verified concept */
    public List<Map<String, Object>> verifiedConcepts() {
        return neo4jClient.query("""
                MATCH (c:Concept)
                WHERE coalesce(c.status, 'VERIFIED') = 'VERIFIED' AND trim(coalesce(c.name, '')) <> ''
                RETURN c.id AS id, c.name AS name, coalesce(c.domain, 'General') AS domain
                ORDER BY id LIMIT 2000
                """).fetch().all().stream().map(r -> (Map<String, Object>) new HashMap<>(r)).toList();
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
