package com.project.knowledgegraph.analysis.service;

import com.project.knowledgegraph.resource.service.AiServiceClient;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class KnowledgeAnalysisService {

    private final Neo4jClient neo4jClient;
    private final AiServiceClient aiServiceClient;

    public KnowledgeAnalysisService(Neo4jClient neo4jClient, AiServiceClient aiServiceClient) {
        this.neo4jClient = neo4jClient;
        this.aiServiceClient = aiServiceClient;
    }

    public Map<String, Object> getAnalysisOverview() {
        List<Map<String, Object>> conceptRows = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (c:Concept)
                        OPTIONAL MATCH (ch:Chunk)-[:MENTIONS]->(c)
                        OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                        OPTIONAL MATCH (c)-[:PREREQUISITE_OF|RELATED_TO|PART_OF|SIMILAR_TO]-(peer:Concept)
                        WITH c,
                             collect(DISTINCT CASE WHEN r IS NOT NULL THEN {id: r.id, title: r.title, topic: coalesce(r.topic, 'General')} END) AS sources,
                             count(DISTINCT ch) AS chunkCount,
                             count(DISTINCT peer) AS conceptDegree
                        RETURN c.id AS id,
                               c.name AS name,
                               coalesce(c.domain, 'General') AS domain,
                               coalesce(c.status, 'VERIFIED') AS status,
                               chunkCount,
                               conceptDegree,
                               [s IN sources WHERE s IS NOT NULL] AS sources
                        ORDER BY size([s IN sources WHERE s IS NOT NULL]) DESC, chunkCount DESC, c.name ASC
                        """)
                        .fetch()
                        .all()
        );

        Map<String, Double> avgSimByConcept = new HashMap<>();
        Collection<Map<String, Object>> simRows = neo4jClient.query("""
                MATCH (ch1:Chunk)-[:MENTIONS]->(c:Concept)<-[:MENTIONS]-(ch2:Chunk)
                WHERE ch1.resourceId < ch2.resourceId
                  AND ch1.embedding IS NOT NULL
                  AND ch2.embedding IS NOT NULL
                WITH c.id AS conceptId,
                     avg(vector.similarity.cosine(ch1.embedding, ch2.embedding)) AS avgSim
                RETURN conceptId, avgSim
                """)
                .fetch()
                .all();
        for (Map<String, Object> row : simRows) {
            String cid = String.valueOf(row.get("conceptId"));
            Object simObj = row.get("avgSim");
            if (simObj instanceof Number n) {
                avgSimByConcept.put(cid, Math.round(n.doubleValue() * 1000.0) / 1000.0);
            }
        }

        int highCount = 0;
        int singleSourceCount = 0;
        int contestedCount = 0;
        int orphanCount = 0;

        List<Map<String, Object>> enrichedConcepts = new ArrayList<>();
        List<Map<String, Object>> crossTopicBridges = new ArrayList<>();
        List<Map<String, Object>> knowledgeGaps = new ArrayList<>();
        List<Map<String, Object>> weaklyConnected = new ArrayList<>();

        for (Map<String, Object> row : conceptRows) {
            String id = String.valueOf(row.get("id"));
            String name = String.valueOf(row.get("name"));
            String domain = String.valueOf(row.get("domain"));
            String status = String.valueOf(row.get("status"));
            long chunkCount = ((Number) row.get("chunkCount")).longValue();
            long conceptDegree = ((Number) row.get("conceptDegree")).longValue();

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> sources = (List<Map<String, Object>>) row.get("sources");
            if (sources == null) sources = List.of();
            int resourceCount = sources.size();

            Double avgSim = avgSimByConcept.get(id);
            String confidenceLevel;
            if (resourceCount == 0) {
                confidenceLevel = "ORPHAN";
                orphanCount++;
            } else if (resourceCount == 1) {
                confidenceLevel = "SINGLE_SOURCE";
                singleSourceCount++;
            } else if (avgSim != null && avgSim < 0.55) {
                confidenceLevel = "CONTESTED";
                contestedCount++;
            } else {
                confidenceLevel = "HIGH";
                highCount++;
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("name", name);
            item.put("domain", domain);
            item.put("status", status);
            item.put("resourceCount", resourceCount);
            item.put("chunkCount", chunkCount);
            item.put("conceptDegree", conceptDegree);
            item.put("avgCrossResourceSimilarity", avgSim);
            item.put("confidenceLevel", confidenceLevel);
            item.put("sources", sources);
            enrichedConcepts.add(item);

            Set<String> topics = new LinkedHashSet<>();
            for (Map<String, Object> s : sources) {
                Object t = s.get("topic");
                if (t != null) topics.add(String.valueOf(t));
            }
            if (topics.size() >= 2) {
                Map<String, Object> bridge = new LinkedHashMap<>();
                bridge.put("id", id);
                bridge.put("name", name);
                bridge.put("domain", domain);
                bridge.put("topics", new ArrayList<>(topics));
                bridge.put("resourceCount", resourceCount);
                crossTopicBridges.add(bridge);
            }

            if (resourceCount == 0) {
                Map<String, Object> gap = new LinkedHashMap<>();
                gap.put("id", id);
                gap.put("name", name);
                gap.put("domain", domain);
                gap.put("reason", "No uploaded resource covers this concept yet");
                knowledgeGaps.add(gap);
            } else if (chunkCount == 1 || conceptDegree == 0) {
                Map<String, Object> weak = new LinkedHashMap<>();
                weak.put("id", id);
                weak.put("name", name);
                weak.put("domain", domain);
                weak.put("chunkCount", chunkCount);
                weak.put("conceptDegree", conceptDegree);
                weak.put("reason", conceptDegree == 0 ? "Isolated from other concepts" : "Supported by only 1 chunk");
                weaklyConnected.add(weak);
            }
        }

        // Cross-source semantic deviations / potential conflicts + expert review status
        List<Map<String, Object>> conflicts = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (ch1:Chunk)-[:MENTIONS]->(c:Concept)<-[:MENTIONS]-(ch2:Chunk)
                        WHERE ch1.resourceId < ch2.resourceId
                          AND ch1.embedding IS NOT NULL
                          AND ch2.embedding IS NOT NULL
                        WITH c, ch1, ch2, vector.similarity.cosine(ch1.embedding, ch2.embedding) AS similarity
                        WHERE similarity < 0.55
                        MATCH (r1:Resource {id: ch1.resourceId}), (r2:Resource {id: ch2.resourceId})
                        OPTIONAL MATCH (ch1)-[rev:REVIEWED_DEVIATION]-(ch2)
                        RETURN c.name AS conceptName,
                               round(similarity * 1000.0) / 1000.0 AS similarity,
                               coalesce(rev.status, 'UNREVIEWED') AS reviewStatus,
                               rev.nliLabel AS nliLabel,
                               rev.nliConfidence AS nliConfidence,
                               ch1.id AS chunkAId, r1.id AS resAId, r1.title AS resATitle, coalesce(r1.topic, 'General') AS resATopic,
                               ch1.pageNumber AS pageA, left(ch1.content, 240) AS snippetA,
                               ch2.id AS chunkBId, r2.id AS resBId, r2.title AS resBTitle, coalesce(r2.topic, 'General') AS resBTopic,
                               ch2.pageNumber AS pageB, left(ch2.content, 240) AS snippetB
                        ORDER BY similarity ASC
                        LIMIT 20
                        """)
                        .fetch()
                        .all()
        );

        // Pillar 2: Missing relationship suggestions based on chunk co-occurrence
        List<Map<String, Object>> missingLinks = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (c1:Concept)<-[:MENTIONS]-(ch:Chunk)-[:MENTIONS]->(c2:Concept)
                        WHERE c1.id < c2.id
                          AND NOT (c1)-[:PREREQUISITE_OF|RELATED_TO|PART_OF|SIMILAR_TO]-(c2)
                        WITH c1, c2, count(DISTINCT ch) AS coOccurrences
                        WHERE coOccurrences >= 2
                        RETURN c1.id AS sourceId, c1.name AS sourceName,
                               c2.id AS targetId, c2.name AS targetName,
                               coOccurrences
                        ORDER BY coOccurrences DESC
                        LIMIT 15
                        """)
                        .fetch()
                        .all()
        );

        Map<String, Object> countsRow = neo4jClient.query("""
                OPTIONAL MATCH (r:Resource)
                WITH count(DISTINCT r) AS totalResources
                OPTIONAL MATCH (ch:Chunk)
                RETURN totalResources, count(DISTINCT ch) AS totalChunks
                """)
                .fetch()
                .one()
                .orElse(Map.of("totalResources", 0L, "totalChunks", 0L));

        int multiSourceTotal = highCount + contestedCount;
        int consistencyIndex = multiSourceTotal > 0
                ? (int) Math.round((highCount * 100.0) / multiSourceTotal)
                : (singleSourceCount > 0 ? 100 : 0);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalResources", countsRow.get("totalResources"));
        summary.put("totalChunks", countsRow.get("totalChunks"));
        summary.put("totalConcepts", enrichedConcepts.size());
        summary.put("globalConsistencyIndex", consistencyIndex);
        summary.put("highConfidenceCount", highCount);
        summary.put("singleSourceCount", singleSourceCount);
        summary.put("contestedCount", contestedCount);
        summary.put("orphanCount", orphanCount);
        summary.put("missingLinksCount", missingLinks.size());
        summary.put("weaklyConnectedCount", weaklyConnected.size());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("summary", summary);
        result.put("concepts", enrichedConcepts);
        result.put("conflicts", conflicts);
        result.put("crossTopicBridges", crossTopicBridges);
        result.put("knowledgeGaps", knowledgeGaps);
        result.put("weaklyConnected", weaklyConnected);
        result.put("missingLinks", missingLinks);
        return result;
    }

    public void approveRelatedLink(String sourceId, String targetId) {
        neo4jClient.query("""
                MATCH (c1:Concept {id: $sourceId}), (c2:Concept {id: $targetId})
                MERGE (c1)-[r:RELATED_TO]->(c2)
                SET r.source = 'CO_OCCURRENCE_APPROVED'
                """)
                .bind(sourceId).to("sourceId")
                .bind(targetId).to("targetId")
                .run();
    }

    public void reviewConflict(String chunkAId, String chunkBId, String status) {
        neo4jClient.query("""
                MATCH (ch1:Chunk {id: $chunkAId}), (ch2:Chunk {id: $chunkBId})
                MERGE (ch1)-[rev:REVIEWED_DEVIATION]->(ch2)
                SET rev.status = $status
                """)
                .bind(chunkAId).to("chunkAId")
                .bind(chunkBId).to("chunkBId")
                .bind(status).to("status")
                .run();
    }

    public Map<String, Object> classifyConflictWithNli(String chunkAId, String chunkBId) {
        Map<String, Object> row = neo4jClient.query("""
                MATCH (ch1:Chunk {id: $chunkAId}), (ch2:Chunk {id: $chunkBId})
                RETURN ch1.content AS textA, ch2.content AS textB
                """)
                .bind(chunkAId).to("chunkAId")
                .bind(chunkBId).to("chunkBId")
                .fetch()
                .one()
                .orElse(null);

        if (row == null) {
            return Map.of("label", "UNAVAILABLE", "confidence", 0.0);
        }

        AiServiceClient.NliResponse nli = aiServiceClient.classifyNli(
                String.valueOf(row.get("textA")),
                String.valueOf(row.get("textB"))
        );
        if (nli == null) {
            return Map.of("label", "UNAVAILABLE", "confidence", 0.0);
        }

        neo4jClient.query("""
                MATCH (ch1:Chunk {id: $chunkAId}), (ch2:Chunk {id: $chunkBId})
                MERGE (ch1)-[rev:REVIEWED_DEVIATION]->(ch2)
                SET rev.nliLabel = $label, rev.nliConfidence = $conf
                """)
                .bind(chunkAId).to("chunkAId")
                .bind(chunkBId).to("chunkBId")
                .bind(nli.label).to("label")
                .bind(nli.confidence).to("conf")
                .run();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("label", nli.label);
        out.put("confidence", nli.confidence);
        out.put("scores", nli.scores);
        return out;
    }

    public Map<String, Object> getCurationQueue() {
        List<Map<String, Object>> candidates = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (c:Concept)
                        WHERE c.status = 'CANDIDATE'
                        OPTIONAL MATCH (ch:Chunk)-[:MENTIONS]->(c)
                        OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                        RETURN c.id AS id,
                               c.name AS name,
                               coalesce(c.domain, 'Suggested') AS domain,
                               count(DISTINCT ch) AS chunkCount,
                               collect(DISTINCT r.title) AS resourceTitles
                        ORDER BY chunkCount DESC, c.name ASC
                        """)
                        .fetch()
                        .all()
        );

        List<Map<String, Object>> duplicates = new ArrayList<>(
                neo4jClient.query("""
                        MATCH (c1:Concept), (c2:Concept)
                        WHERE c1.id < c2.id
                          AND c1.embedding IS NOT NULL
                          AND c2.embedding IS NOT NULL
                        WITH c1, c2, vector.similarity.cosine(c1.embedding, c2.embedding) AS similarity
                        WHERE similarity >= 0.82
                        RETURN c1.id AS keepId, c1.name AS keepName, coalesce(c1.status, 'VERIFIED') AS keepStatus,
                               c2.id AS mergeId, c2.name AS mergeName, coalesce(c2.status, 'VERIFIED') AS mergeStatus,
                               round(similarity * 1000.0) / 1000.0 AS similarity
                        ORDER BY similarity DESC
                        LIMIT 20
                        """)
                        .fetch()
                        .all()
        );

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("candidates", candidates);
        res.put("duplicates", duplicates);
        return res;
    }

    public void promoteCandidate(String conceptId, String domain) {
        neo4jClient.query("""
                MATCH (c:Concept {id: $id})
                SET c.status = 'VERIFIED',
                    c.domain = CASE WHEN $domain IS NOT NULL AND $domain <> '' THEN $domain ELSE coalesce(c.domain, 'General') END
                """)
                .bind(conceptId).to("id")
                .bind(domain == null ? "" : domain).to("domain")
                .run();
    }

    public void deleteConcept(String conceptId) {
        neo4jClient.query("MATCH (c:Concept {id: $id}) DETACH DELETE c")
                .bind(conceptId).to("id")
                .run();
    }

    public void mergeConcepts(String keepId, String mergeId) {
        neo4jClient.query("""
                MATCH (keep:Concept {id: $keepId}), (dup:Concept {id: $mergeId})
                OPTIONAL MATCH (ch:Chunk)-[m:MENTIONS]->(dup)
                FOREACH (_ IN CASE WHEN ch IS NOT NULL THEN [1] ELSE [] END |
                    MERGE (ch)-[nm:MENTIONS]->(keep)
                    ON CREATE SET nm.similarity = coalesce(m.similarity, 0.8)
                )
                WITH keep, dup
                OPTIONAL MATCH (r:Resource)-[:COVERS]->(dup)
                FOREACH (_ IN CASE WHEN r IS NOT NULL THEN [1] ELSE [] END |
                    MERGE (r)-[:COVERS]->(keep)
                )
                WITH dup
                DETACH DELETE dup
                """)
                .bind(keepId).to("keepId")
                .bind(mergeId).to("mergeId")
                .run();
    }

    public Map<String, Object> runEvaluationBenchmark() {
        List<Map<String, String>> cases = List.of(
                Map.of(
                        "topic", "OS / Mutex",
                        "expected", "CONTRADICTION",
                        "claimA", "A mutex allows multiple threads to enter the critical section simultaneously.",
                        "claimB", "A mutex enforces mutual exclusion so only one thread enters the critical section at a time."
                ),
                Map.of(
                        "topic", "SQL / JOIN",
                        "expected", "ENTAILMENT",
                        "claimA", "SQL INNER JOIN returns only rows that have matching values in both tables.",
                        "claimB", "An inner join in SQL outputs records with matching keys present in both joined tables."
                ),
                Map.of(
                        "topic", "OS / Deadlock",
                        "expected", "CONTRADICTION",
                        "claimA", "Deadlock occurs when no process holds any resources and all processes are running.",
                        "claimB", "Deadlock happens when processes hold resources while waiting indefinitely for resources held by others."
                ),
                Map.of(
                        "topic", "DB / Indexing",
                        "expected", "ENTAILMENT",
                        "claimA", "Indexing a database column speeds up SELECT lookups at the cost of extra write overhead.",
                        "claimB", "Database indexes accelerate read queries while adding maintenance cost during inserts and updates."
                ),
                Map.of(
                        "topic", "Networks / UDP",
                        "expected", "CONTRADICTION",
                        "claimA", "UDP guarantees reliable, ordered delivery of every packet with retransmission.",
                        "claimB", "UDP is a connectionless protocol that does not guarantee packet delivery or ordering."
                ),
                Map.of(
                        "topic", "DB / Transactions",
                        "expected", "ENTAILMENT",
                        "claimA", "Transactions guarantee ACID properties: atomicity, consistency, isolation, and durability.",
                        "claimB", "Database transactions ensure atomic, consistent, isolated, and durable execution."
                )
        );

        int tp = 0, fp = 0, fn = 0, tn = 0;
        List<Map<String, Object>> results = new ArrayList<>();

        for (Map<String, String> tc : cases) {
            AiServiceClient.NliResponse nli = aiServiceClient.classifyNli(tc.get("claimA"), tc.get("claimB"));
            String predicted = (nli != null && nli.label != null) ? nli.label : "UNAVAILABLE";
            double confidence = (nli != null && nli.confidence != null) ? nli.confidence : 0.0;
            String expected = tc.get("expected");

            boolean isPositiveExpected = "CONTRADICTION".equals(expected);
            boolean isPositivePredicted = "CONTRADICTION".equals(predicted);
            if (isPositiveExpected && isPositivePredicted) tp++;
            else if (!isPositiveExpected && isPositivePredicted) fp++;
            else if (isPositiveExpected && !isPositivePredicted) fn++;
            else if (!"UNAVAILABLE".equals(predicted)) tn++;

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("topic", tc.get("topic"));
            row.put("expected", expected);
            row.put("predicted", predicted);
            row.put("confidence", confidence);
            row.put("passed", expected.equals(predicted));
            results.add(row);
        }

        int total = results.size();
        int correct = tp + tn;
        double accuracy = total > 0 ? Math.round((correct * 1000.0) / total) / 10.0 : 0.0;
        double precision = (tp + fp) > 0 ? Math.round((tp * 1000.0) / (tp + fp)) / 10.0 : 0.0;
        double recall = (tp + fn) > 0 ? Math.round((tp * 1000.0) / (tp + fn)) / 10.0 : 0.0;
        double f1 = (precision + recall) > 0 ? Math.round((2 * precision * recall / (precision + recall)) * 10.0) / 10.0 : 0.0;

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("totalCases", total);
        metrics.put("passedCases", correct);
        metrics.put("accuracy", accuracy);
        metrics.put("precision", precision);
        metrics.put("recall", recall);
        metrics.put("f1", f1);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("metrics", metrics);
        out.put("results", results);
        return out;
    }
}
