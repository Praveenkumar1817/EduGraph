package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.intelligence.domain.InterventionOutcome;
import com.project.knowledgegraph.intelligence.domain.LearningGoal;
import com.project.knowledgegraph.intelligence.domain.StudentLearningMemory;
import com.project.knowledgegraph.intelligence.repository.InterventionOutcomeRepository;
import com.project.knowledgegraph.intelligence.repository.LearningGoalRepository;
import com.project.knowledgegraph.intelligence.repository.StudentLearningMemoryRepository;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Module A: Persistent Learning Context Manager.
 * Combines Neo4j graph/BKT/FSRS state with PostgreSQL goals, memory, and intervention outcomes.
 */
@Service
public class LearningContextManager {

    private final Neo4jClient neo4jClient;
    private final LearningGoalRepository goalRepo;
    private final StudentLearningMemoryRepository memoryRepo;
    private final InterventionOutcomeRepository outcomeRepo;

    public LearningContextManager(
            Neo4jClient neo4jClient,
            LearningGoalRepository goalRepo,
            StudentLearningMemoryRepository memoryRepo,
            InterventionOutcomeRepository outcomeRepo) {
        this.neo4jClient = neo4jClient;
        this.goalRepo = goalRepo;
        this.memoryRepo = memoryRepo;
        this.outcomeRepo = outcomeRepo;
    }

    public static String classifyKnowledgeState(
            double pMastery,
            double retrievability,
            int lapses,
            String channelSource,
            String legacyStatus) {
        boolean hasObservation = channelSource != null
                && !channelSource.isBlank()
                && !"MIGRATION".equals(channelSource);
        boolean hasLegacySignal = "MASTERED".equals(legacyStatus) || "NEEDS_REVIEW".equals(legacyStatus);

        if (!hasObservation && !hasLegacySignal && Math.abs(pMastery - 0.20) < 0.01 && lapses == 0) {
            return "INSUFFICIENT_EVIDENCE";
        }
        if (pMastery >= 0.85 && retrievability >= 0.85) {
            return "MASTERED";
        }
        if (pMastery < 0.35 && (lapses > 0 || "NEEDS_REVIEW".equals(legacyStatus))) {
            return "AT_RISK";
        }
        if ((pMastery >= 0.70 && retrievability < 0.85) || pMastery < 0.50) {
            return "NEEDS_ATTENTION";
        }
        return "DEVELOPING";
    }

    public Map<String, Object> buildUnifiedContext(String userId) {
        Collection<Map<String, Object>> conceptRows = neo4jClient.query("""
                MATCH (c:Concept)
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(c)
                OPTIONAL MATCH (r:Resource)-[:COVERS]->(c)
                OPTIONAL MATCH (pre:Concept)-[:PREREQUISITE_OF]->(c)
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(ps:ConceptState)-[:FOR_CONCEPT]->(pre)
                WITH c, s,
                     count(DISTINCT r) AS resourceCount,
                     collect(DISTINCT {
                         id: pre.id,
                         name: pre.name,
                         mastery: coalesce(ps.pMastery, CASE WHEN $uid = 'default-user' AND pre.masteryStatus = 'MASTERED' THEN 0.90 ELSE 0.20 END)
                     }) AS prereqs
                RETURN c.id AS id,
                       c.name AS name,
                       coalesce(c.domain, 'General') AS domain,
                       coalesce(c.estimatedMinutes, 10) AS estimatedMinutes,
                       coalesce(c.downstreamUnlockCount, 0) AS downstreamUnlockCount,
                       coalesce(s.pMastery, CASE WHEN $uid = 'default-user' AND c.masteryStatus = 'MASTERED' THEN 0.90 WHEN $uid = 'default-user' AND c.masteryStatus = 'NEEDS_REVIEW' THEN 0.35 ELSE 0.20 END) AS pMastery,
                       coalesce(s.stability, CASE WHEN $uid = 'default-user' AND c.masteryStatus = 'MASTERED' THEN 5.0 ELSE 1.0 END) AS stability,
                       coalesce(s.lapses, 0) AS lapses,
                       s.lastReviewedAt AS lastReviewedAt,
                       s.channelSource AS channelSource,
                       CASE WHEN $uid = 'default-user' THEN c.masteryStatus END AS legacyStatus,
                       coalesce(s.upstreamDiagnosticFlag, false) AS upstreamDiagnosticFlag,
                       resourceCount,
                       prereqs
                """)
                .bind(userId).to("uid")
                .fetch()
                .all();

        Map<String, Integer> stateCounts = new LinkedHashMap<>();
        for (String k : List.of("MASTERED", "DEVELOPING", "NEEDS_ATTENTION", "AT_RISK", "INSUFFICIENT_EVIDENCE")) {
            stateCounts.put(k, 0);
        }

        List<Map<String, Object>> concepts = new ArrayList<>();
        for (Map<String, Object> row : conceptRows) {
            double pM = ((Number) row.get("pMastery")).doubleValue();
            double stab = ((Number) row.get("stability")).doubleValue();
            int lapses = ((Number) row.get("lapses")).intValue();
            String lastRev = row.get("lastReviewedAt") != null ? String.valueOf(row.get("lastReviewedAt")) : null;
            String chSrc = row.get("channelSource") != null ? String.valueOf(row.get("channelSource")) : null;
            String leg = row.get("legacyStatus") != null ? String.valueOf(row.get("legacyStatus")) : null;
            double ret = CognitiveStateService.computeRetrievability(stab, lastRev);

            String stateLabel = classifyKnowledgeState(pM, ret, lapses, chSrc, leg);
            stateCounts.merge(stateLabel, 1, Integer::sum);

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> prereqs = (List<Map<String, Object>>) row.get("prereqs");
            int totalPre = 0;
            int readyPre = 0;
            if (prereqs != null) {
                for (Map<String, Object> pr : prereqs) {
                    if (pr.get("id") == null) continue;
                    totalPre++;
                    double pm = pr.get("mastery") instanceof Number n ? n.doubleValue() : 0.20;
                    if (pm >= 0.75) readyPre++;
                }
            }
            double prereqReadiness = totalPre > 0 ? (readyPre * 1.0 / totalPre) : 1.0;

            Map<String, Object> c = new LinkedHashMap<>(row);
            c.put("retrievability", Math.round(ret * 1000.0) / 1000.0);
            c.put("retrievabilityPct", (int) Math.round(ret * 100.0));
            c.put("masteryPct", (int) Math.round(pM * 100.0));
            c.put("knowledgeState", stateLabel);
            c.put("prereqReadiness", Math.round(prereqReadiness * 1000.0) / 1000.0);
            concepts.add(c);
        }

        List<LearningGoal> activeGoals = goalRepo.findByUserIdOrderByCreatedAtDesc(userId);
        List<StudentLearningMemory> memories = memoryRepo.findByUserIdOrderByConfidenceDesc(userId);
        List<InterventionOutcome> recentOutcomes = outcomeRepo.findByUserIdOrderByEvaluatedAtDesc(userId);

        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("userId", userId);
        ctx.put("stateCounts", stateCounts);
        ctx.put("concepts", concepts);
        ctx.put("goals", activeGoals);
        ctx.put("memories", memories);
        ctx.put("recentOutcomes", recentOutcomes.size() > 10 ? recentOutcomes.subList(0, 10) : recentOutcomes);
        return ctx;
    }
}
