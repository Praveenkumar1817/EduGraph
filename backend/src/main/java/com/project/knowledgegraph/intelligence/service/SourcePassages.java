package com.project.knowledgegraph.intelligence.service;

import org.springframework.data.neo4j.core.Neo4jClient;

import java.util.*;
import java.util.stream.Collectors;

/** The passages of the uploaded material that a student's own words are checked against. */
public final class SourcePassages {

    /** Shorter matches with the material can be coincidence: "SQL is a declarative language." */
    private static final int MIN_COPIED_WORDS = 7;

    private SourcePassages() {}

    /** The passages that match the concept best: chunk_id, content, resource_id, resource_title and page_number. */
    public static List<Map<String, Object>> find(Neo4jClient neo4jClient, String conceptId, int limit) {
        return findDetailed(neo4jClient, conceptId, limit);
    }

    /** Passages ordered by relevance, enriched with resource type, URL, and section title for guided study. */
    public static List<Map<String, Object>> findDetailed(Neo4jClient neo4jClient, String conceptId, int limit) {
        return neo4jClient.query("""
                MATCH (ch:Chunk)-[m:MENTIONS]->(:Concept {id: $cid})
                WHERE trim(coalesce(ch.content, '')) <> ''
                  AND ch.content CONTAINS '.'
                WITH ch, max(coalesce(m.similarity, 0.0)) AS similarity
                ORDER BY similarity DESC, ch.id
                LIMIT $limit
                OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                OPTIONAL MATCH (sec:Section)-[:HAS_CHUNK]->(ch)
                WITH ch, similarity, head(collect(r)) AS r, head(collect(sec)) AS sec
                RETURN ch.id AS chunk_id,
                       left(ch.content, 20000) AS content,
                       r.id AS resource_id,
                       r.title AS resource_title,
                       coalesce(r.resourceType, 'PDF') AS resource_type,
                       coalesce(r.url, '') AS resource_url,
                       coalesce(sec.title, '') AS section_title,
                       ch.pageNumber AS page_number
                ORDER BY similarity DESC, chunk_id
                """)
                .bind(conceptId).to("cid")
                .bind(limit).to("limit")
                .fetch().all()
                .stream().toList();
    }

    /** The sentences that appear word for word in what the student could read. */
    public static Set<String> copied(Collection<String> sentences, Collection<String> shown) {
        List<String> sources = shown.stream().map(SourcePassages::words).toList();
        return sentences.stream()
                .filter(s -> words(s).trim().split(" ").length >= MIN_COPIED_WORDS
                        && sources.stream().anyMatch(t -> t.contains(words(s))))
                .collect(Collectors.toSet());
    }

    /** The words with a space around each, without citation markers and punctuation. */
    private static String words(String text) {
        return " " + text.toLowerCase(Locale.ROOT).replaceAll("\\[\\d+]", " ").replaceAll("[^\\p{L}\\p{N}]+", " ").trim() + " ";
    }
}
