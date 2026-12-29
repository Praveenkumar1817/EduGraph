package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.common.DomainMatcher;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Flagship Feature 1: Knowledge Gap Diagnosis Engine.
 * Traces low mastery or FSRS memory decay back through upstream PREREQUISITE_OF chains
 * to produce causal, actionable root-cause diagnoses.
 */
@Service
public class GapDiagnosisService {

    private final Neo4jClient neo4jClient;

    public GapDiagnosisService(Neo4jClient neo4jClient) {
        this.neo4jClient = neo4jClient;
    }

    public Map<String, Object> diagnoseConcept(String conceptId, String userId) {
        String uid = (userId == null || userId.isBlank()) ? GraphMetricsService.DEFAULT_USER_ID : userId.trim();

        Optional<Map<String, Object>> targetOpt = neo4jClient.query("""
                MATCH (c:Concept {id: $cid})
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(c)
                RETURN c.id AS id,
                       c.name AS name,
                       coalesce(c.domain, 'General') AS domain,
                       coalesce(s.pMastery, CASE WHEN $uid = 'default-user' AND c.masteryStatus = 'MASTERED' THEN 0.90 WHEN $uid = 'default-user' AND c.masteryStatus = 'NEEDS_REVIEW' THEN 0.35 ELSE 0.20 END) AS pMastery,
                       coalesce(s.stability, CASE WHEN $uid = 'default-user' AND c.masteryStatus = 'MASTERED' THEN 5.0 ELSE 1.0 END) AS stability,
                       s.lastReviewedAt AS lastReviewedAt,
                       coalesce(s.lapses, 0) AS lapses
                """)
                .bind(conceptId).to("cid")
                .bind(uid).to("uid")
                .fetch()
                .one();

        if (targetOpt.isEmpty()) {
            return Map.of("conceptId", conceptId, "diagnosis", "Concept not found.", "rootCauses", List.of());
        }

        Map<String, Object> target = targetOpt.get();
        String targetName = String.valueOf(target.get("name"));
        double tMastery = ((Number) target.get("pMastery")).doubleValue();
        double tStab = ((Number) target.get("stability")).doubleValue();
        String tLastRev = target.get("lastReviewedAt") != null ? String.valueOf(target.get("lastReviewedAt")) : null;
        double tRet = CognitiveStateService.computeRetrievability(tStab, tLastRev);

        int tMasteryPct = (int) Math.round(tMastery * 100.0);
        int tRetPct = (int) Math.round(tRet * 100.0);

        Collection<Map<String, Object>> ancRows = neo4jClient.query("""
                MATCH p = (anc:Concept)-[:PREREQUISITE_OF*1..4]->(c:Concept {id: $cid})
                WITH anc, min(length(p)) AS hopDistance
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(anc)
                OPTIONAL MATCH (r:Resource)-[:COVERS]->(anc)
                RETURN anc.id AS id,
                       anc.name AS name,
                       coalesce(anc.domain, 'General') AS domain,
                       coalesce(anc.estimatedMinutes, 10) AS estimatedMinutes,
                       hopDistance,
                       count(DISTINCT r) AS resourceCount,
                       coalesce(s.pMastery, CASE WHEN $uid = 'default-user' AND anc.masteryStatus = 'MASTERED' THEN 0.90 WHEN $uid = 'default-user' AND anc.masteryStatus = 'NEEDS_REVIEW' THEN 0.35 ELSE 0.20 END) AS pMastery,
                       coalesce(s.stability, CASE WHEN $uid = 'default-user' AND anc.masteryStatus = 'MASTERED' THEN 5.0 ELSE 1.0 END) AS stability,
                       s.lastReviewedAt AS lastReviewedAt
                """)
                .bind(conceptId).to("cid")
                .bind(uid).to("uid")
                .fetch()
                .all();

        List<Map<String, Object>> rootCauses = new ArrayList<>();
        for (Map<String, Object> row : ancRows) {
            double aMastery = ((Number) row.get("pMastery")).doubleValue();
            double aStab = ((Number) row.get("stability")).doubleValue();
            String aLastRev = row.get("lastReviewedAt") != null ? String.valueOf(row.get("lastReviewedAt")) : null;
            double aRet = CognitiveStateService.computeRetrievability(aStab, aLastRev);
            int hops = ((Number) row.get("hopDistance")).intValue();

            boolean isWeak = aMastery < 0.70;
            boolean isDecaying = aRet < 0.80;
            if (!isWeak && !isDecaying) continue;

            double impact = (1.0 - aMastery) * 0.65 + (1.0 - aRet) * 0.25 + (1.0 / Math.max(1, hops)) * 0.10;

            Map<String, Object> rc = new LinkedHashMap<>();
            rc.put("id", row.get("id"));
            rc.put("name", row.get("name"));
            rc.put("domain", row.get("domain"));
            rc.put("hopDistance", hops);
            rc.put("masteryPct", (int) Math.round(aMastery * 100.0));
            rc.put("retrievabilityPct", (int) Math.round(aRet * 100.0));
            rc.put("estimatedMinutes", row.get("estimatedMinutes"));
            rc.put("resourceCount", row.get("resourceCount"));
            rc.put("issueType", isWeak ? "WEAK_MASTERY" : "MEMORY_DECAY");
            rc.put("impactScore", Math.round(impact * 1000.0) / 1000.0);
            rootCauses.add(rc);
        }

        rootCauses.sort((a, b) -> Double.compare(
                ((Number) b.get("impactScore")).doubleValue(),
                ((Number) a.get("impactScore")).doubleValue()
        ));

        String diagnosis = buildCausalMessage(targetName, tMasteryPct, tRetPct, rootCauses);
        String severity = (tMastery < 0.50 && !rootCauses.isEmpty()) ? "CRITICAL"
                : (tMastery < 0.75 || !rootCauses.isEmpty() || tRet < 0.85) ? "MODERATE" : "HEALTHY";

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("conceptId", conceptId);
        out.put("conceptName", targetName);
        out.put("domain", target.get("domain"));
        out.put("masteryPct", tMasteryPct);
        out.put("retrievabilityPct", tRetPct);
        out.put("severity", severity);
        out.put("diagnosis", diagnosis);
        out.put("rootCauses", rootCauses);
        return out;
    }

    public static String buildCausalMessage(
            String targetName,
            int targetMasteryPct,
            int targetRetPct,
            List<Map<String, Object>> rootCauses) {
        if (targetMasteryPct < 75 && rootCauses != null && !rootCauses.isEmpty()) {
            List<String> topNames = new ArrayList<>();
            for (int i = 0; i < Math.min(2, rootCauses.size()); i++) {
                Map<String, Object> rc = rootCauses.get(i);
                topNames.add(rc.get("name") + " (" + rc.get("masteryPct") + "%)");
            }
            return "Your " + targetName + " understanding (" + targetMasteryPct + "%) is affected by weak mastery of "
                    + String.join(" and ", topNames) + ". Strengthen these concepts first.";
        }
        if (targetMasteryPct < 75) {
            return "Your " + targetName + " understanding (" + targetMasteryPct
                    + "%) is low, though its prerequisites are solid. Practice a grounded micro-quiz or review its linked notes.";
        }
        if (targetRetPct < 85) {
            return "Your " + targetName + " mastery is strong (" + targetMasteryPct
                    + "%), but memory retrievability has decayed to " + targetRetPct + "%. A quick FSRS review will lock it in.";
        }
        return "Your " + targetName + " understanding (" + targetMasteryPct + "%) and upstream prerequisites are healthy.";
    }

    public List<Map<String, Object>> diagnoseTopGaps(String userId) {
        String uid = (userId == null || userId.isBlank()) ? GraphMetricsService.DEFAULT_USER_ID : userId.trim();
        Collection<Map<String, Object>> candidates = neo4jClient.query("""
                MATCH (pre:Concept)-[:PREREQUISITE_OF]->(c:Concept)
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(c)
                WITH DISTINCT c,
                     coalesce(s.pMastery, CASE WHEN $uid = 'default-user' AND c.masteryStatus = 'MASTERED' THEN 0.90 WHEN $uid = 'default-user' AND c.masteryStatus = 'NEEDS_REVIEW' THEN 0.35 ELSE 0.20 END) AS pm
                WHERE pm < 0.80
                RETURN c.id AS id
                ORDER BY pm ASC
                LIMIT 5
                """)
                .bind(uid).to("uid")
                .fetch()
                .all();
        return diagnoseAll(candidates, uid);
    }

    /**
     * Top gaps for one learning goal. Candidates come only from the goal's target concepts, the concepts of
     * its domain, and the PREREQUISITE_OF ancestors of either. The domain filter is the one the goal planner
     * uses, so diagnoses and plan cover the same topic. A goal without any scope ("ALL") is diagnosed globally.
     */
    public List<Map<String, Object>> diagnoseGoalGaps(String userId, String targetDomain, Collection<String> targetConceptIds) {
        String domainPattern = DomainMatcher.pattern(targetDomain);
        List<String> targetIds = targetConceptIds == null ? List.of() : List.copyOf(targetConceptIds);
        if (domainPattern.isEmpty() && targetIds.isEmpty()) {
            return diagnoseTopGaps(userId);
        }

        String uid = (userId == null || userId.isBlank()) ? GraphMetricsService.DEFAULT_USER_ID : userId.trim();
        Collection<Map<String, Object>> candidates = neo4jClient.query("""
                MATCH (target:Concept)
                WHERE target.id IN $targetIds
                   OR ($domainPattern <> '' AND coalesce(target.domain, 'General') =~ $domainPattern)
                MATCH (c:Concept)-[:PREREQUISITE_OF*0..6]->(target)
                WITH c, max(CASE WHEN c = target THEN 1 ELSE 0 END) AS isTarget
                WHERE EXISTS { (:Concept)-[:PREREQUISITE_OF]->(c) }
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(c)
                WITH c, isTarget,
                     coalesce(s.pMastery, CASE WHEN $uid = 'default-user' AND c.masteryStatus = 'MASTERED' THEN 0.90 WHEN $uid = 'default-user' AND c.masteryStatus = 'NEEDS_REVIEW' THEN 0.35 ELSE 0.20 END) AS pm
                WHERE pm < 0.80
                RETURN c.id AS id
                ORDER BY pm ASC, isTarget DESC, c.name ASC
                LIMIT 5
                """)
                .bind(targetIds).to("targetIds")
                .bind(domainPattern).to("domainPattern")
                .bind(uid).to("uid")
                .fetch()
                .all();
        return diagnoseAll(candidates, uid);
    }

    private List<Map<String, Object>> diagnoseAll(Collection<Map<String, Object>> candidates, String uid) {
        List<Map<String, Object>> reports = new ArrayList<>();
        for (Map<String, Object> row : candidates) {
            reports.add(diagnoseConcept(String.valueOf(row.get("id")), uid));
        }
        return reports;
    }
}
