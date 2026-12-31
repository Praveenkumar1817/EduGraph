package com.project.knowledgegraph.concept.service;

import com.project.knowledgegraph.learning.service.GraphMetricsService;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Adds the prerequisites that a document tells of to the graph. Each link keeps the sentence it was read from and the
 * resource, so that it can be shown and goes when the resource goes.
 */
@Service
public class PrerequisiteLinker {

    private static final double STATED = 0.9;
    private static final double DEFINED = 0.75;

    private final Neo4jClient neo4jClient;
    private final GraphMetricsService graphMetricsService;

    public PrerequisiteLinker(Neo4jClient neo4jClient, GraphMetricsService graphMetricsService) {
        this.neo4jClient = neo4jClient;
        this.graphMetricsService = graphMetricsService;
    }

    /** @return the number of links that are new */
    public int learnFrom(String resourceId) {
        List<PrerequisiteFinder.Concept> concepts = List.copyOf(neo4jClient.query("""
                MATCH (c:Concept) WHERE coalesce(c.status, 'VERIFIED') = 'VERIFIED' AND c.name IS NOT NULL
                RETURN c.id AS id, c.name AS name, coalesce(c.domain, '') AS domain ORDER BY c.id
                """).fetchAs(PrerequisiteFinder.Concept.class)
                .mappedBy((types, row) -> new PrerequisiteFinder.Concept(row.get("id").asString(), row.get("name").asString(), row.get("domain").asString()))
                .all());
        List<PrerequisiteFinder.Passage> passages = List.copyOf(neo4jClient.query("""
                MATCH (ch:Chunk {resourceId: $id}) RETURN ch.id AS id, coalesce(ch.content, '') AS text ORDER BY ch.chunkIndex
                """).bind(resourceId).to("id").fetchAs(PrerequisiteFinder.Passage.class)
                .mappedBy((types, row) -> new PrerequisiteFinder.Passage(row.get("id").asString(), row.get("text").asString()))
                .all());
        String title = neo4jClient.query("MATCH (r:Resource {id: $id}) RETURN coalesce(r.title, '')")
                .bind(resourceId).to("id").fetchAs(String.class).one().orElse("");

        List<PrerequisiteFinder.Link> links = withoutKnown(PrerequisiteFinder.find(title, passages, concepts), prerequisites());
        for (PrerequisiteFinder.Link link : links) {
            neo4jClient.query("""
                    MATCH (p:Concept {id: $from}), (c:Concept {id: $to})
                    MERGE (p)-[r:PREREQUISITE_OF]->(c)
                    ON CREATE SET r.weight = 0.85, r.relationConfidence = $confidence, r.source = 'DOCUMENT',
                                  r.resourceId = $resource, r.chunkId = $chunk, r.evidence = $evidence
                    """)
                    .bind(link.prerequisiteId()).to("from").bind(link.dependentId()).to("to")
                    .bind(link.stated() ? STATED : DEFINED).to("confidence")
                    .bind(resourceId).to("resource").bind(link.chunkId()).to("chunk").bind(link.evidence()).to("evidence")
                    .run();
        }
        if (!links.isEmpty()) graphMetricsService.refreshGraphMetrics();
        return links.size();
    }

    /** Learns anew from all material about a concept, for one that was not part of the graph when it was uploaded. */
    public int learnAbout(String conceptId) {
        return neo4jClient.query("MATCH (r:Resource)-[:COVERS]->(:Concept {id: $id}) RETURN r.id")
                .bind(conceptId).to("id").fetchAs(String.class).all().stream().mapToInt(this::learnFrom).sum();
    }

    /** The links that were read from this resource, with the sentences that tell of them. */
    public Collection<Map<String, Object>> learnedFrom(String resourceId) {
        return neo4jClient.query("""
                MATCH (p:Concept)-[r:PREREQUISITE_OF {source: 'DOCUMENT', resourceId: $id}]->(c:Concept)
                RETURN p.id AS prerequisiteId, p.name AS prerequisite, c.id AS dependentId, c.name AS dependent, r.evidence AS evidence
                ORDER BY c.name, p.name
                """).bind(resourceId).to("id").fetch().all();
    }

    /** Removes a link that was read from this resource. Other links are left alone. */
    public boolean remove(String resourceId, String prerequisiteId, String dependentId) {
        long removed = neo4jClient.query("""
                MATCH (:Concept {id: $from})-[r:PREREQUISITE_OF {source: 'DOCUMENT', resourceId: $id}]->(:Concept {id: $to})
                DELETE r
                """).bind(resourceId).to("id").bind(prerequisiteId).to("from").bind(dependentId).to("to")
                .run().counters().relationshipsDeleted();
        if (removed > 0) graphMetricsService.refreshGraphMetrics();
        return removed > 0;
    }

    /** Leaves out what the graph already implies, and what would close a circle. */
    static List<PrerequisiteFinder.Link> withoutKnown(List<PrerequisiteFinder.Link> links, Map<String, Set<String>> prerequisites) {
        return links.stream().filter(link -> {
            if (leads(prerequisites, link.prerequisiteId(), link.dependentId()) || leads(prerequisites, link.dependentId(), link.prerequisiteId())) return false;
            prerequisites.computeIfAbsent(link.prerequisiteId(), k -> new HashSet<>()).add(link.dependentId());
            return true;
        }).toList();
    }

    private Map<String, Set<String>> prerequisites() {
        Map<String, Set<String>> next = new HashMap<>();
        neo4jClient.query("MATCH (p:Concept)-[:PREREQUISITE_OF]->(c:Concept) RETURN p.id AS from, c.id AS to").fetch().all()
                .forEach(row -> next.computeIfAbsent((String) row.get("from"), k -> new HashSet<>()).add((String) row.get("to")));
        return next;
    }

    private static boolean leads(Map<String, Set<String>> next, String from, String to) {
        Deque<String> open = new ArrayDeque<>(List.of(from));
        Set<String> seen = new HashSet<>();
        while (!open.isEmpty()) {
            String at = open.pop();
            if (at.equals(to)) return true;
            if (seen.add(at)) open.addAll(next.getOrDefault(at, Set.of()));
        }
        return false;
    }
}
