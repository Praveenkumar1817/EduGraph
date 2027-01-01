package com.project.knowledgegraph.learning.service;

import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Flagship Feature 3: What-If Learning Simulator.
 * Projects BKT mastery, FSRS retention, prerequisite readiness, and revision schedules
 * across different study strategies without mutating Neo4j state.
 */
@Service
public class WhatIfSimulatorService {

    private final Neo4jClient neo4jClient;

    public WhatIfSimulatorService(Neo4jClient neo4jClient) {
        this.neo4jClient = neo4jClient;
    }

    public static class SimNode {
        public String id;
        public String name;
        public double pMastery;
        public double stability;
        public double difficulty;
        public double daysSinceReview;
        public int estimatedMinutes;
        public int downstreamUnlockCount;
        public List<String> prereqIds;

        public SimNode(
                String id,
                String name,
                double pMastery,
                double stability,
                double difficulty,
                double daysSinceReview,
                int estimatedMinutes,
                int downstreamUnlockCount,
                List<String> prereqIds) {
            this.id = id;
            this.name = name;
            this.pMastery = pMastery;
            this.stability = stability;
            this.difficulty = difficulty;
            this.daysSinceReview = daysSinceReview;
            this.estimatedMinutes = Math.max(5, estimatedMinutes);
            this.downstreamUnlockCount = downstreamUnlockCount;
            this.prereqIds = prereqIds == null ? List.of() : prereqIds;
        }
    }

    public Map<String, Object> simulate(
            String userId,
            String strategy,
            int dailyMinutes,
            int horizonDays,
            String targetConceptId) {
        String uid = (userId == null || userId.isBlank()) ? GraphMetricsService.DEFAULT_USER_ID : userId.trim();

        Collection<Map<String, Object>> rows = neo4jClient.query("""
                MATCH (c:Concept)
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(c)
                OPTIONAL MATCH (pre:Concept)-[:PREREQUISITE_OF]->(c)
                RETURN c.id AS id,
                       c.name AS name,
                       coalesce(c.estimatedMinutes, 10) AS estimatedMinutes,
                       coalesce(c.downstreamUnlockCount, 0) AS downstreamUnlockCount,
                       coalesce(s.pMastery, CASE WHEN $uid = 'default-user' AND c.masteryStatus = 'MASTERED' THEN 0.90 WHEN $uid = 'default-user' AND c.masteryStatus = 'NEEDS_REVIEW' THEN 0.35 ELSE 0.20 END) AS pMastery,
                       coalesce(s.stability, CASE WHEN $uid = 'default-user' AND c.masteryStatus = 'MASTERED' THEN 5.0 ELSE 1.0 END) AS stability,
                       coalesce(s.difficulty, 5.0) AS difficulty,
                       s.lastReviewedAt AS lastReviewedAt,
                       collect(DISTINCT pre.id) AS prereqIds
                """)
                .bind(uid).to("uid")
                .fetch()
                .all();

        Instant now = Instant.now();
        List<SimNode> nodes = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            double days = 0.0;
            if (r.get("lastReviewedAt") != null) {
                try {
                    days = Math.max(0.0, ChronoUnit.HOURS.between(Instant.parse(String.valueOf(r.get("lastReviewedAt"))), now) / 24.0);
                } catch (Exception ignored) {
                }
            }
            @SuppressWarnings("unchecked")
            List<String> preIds = ((List<String>) r.getOrDefault("prereqIds", List.of())).stream()
                    .filter(Objects::nonNull)
                    .toList();

            nodes.add(new SimNode(
                    String.valueOf(r.get("id")),
                    String.valueOf(r.get("name")),
                    ((Number) r.get("pMastery")).doubleValue(),
                    ((Number) r.get("stability")).doubleValue(),
                    ((Number) r.get("difficulty")).doubleValue(),
                    days,
                    ((Number) r.get("estimatedMinutes")).intValue(),
                    ((Number) r.get("downstreamUnlockCount")).intValue(),
                    preIds
            ));
        }

        return simulateOnState(nodes, strategy, dailyMinutes, horizonDays, targetConceptId);
    }

    public static Map<String, Object> simulateOnState(
            List<SimNode> inputNodes,
            String strategy,
            int dailyMinutes,
            int horizonDays,
            String targetConceptId) {
        String strat = (strategy == null || strategy.isBlank()) ? "ROOT_CAUSE_FIRST" : strategy.trim().toUpperCase(Locale.ROOT);
        int budget = Math.max(15, Math.min(360, dailyMinutes));
        int days = Math.max(1, Math.min(60, horizonDays));

        // Deep-copy simulation state so caller's list is untouched
        Map<String, SimNode> byId = new LinkedHashMap<>();
        for (SimNode n : inputNodes) {
            byId.put(n.id, new SimNode(
                    n.id, n.name, n.pMastery, n.stability, n.difficulty,
                    n.daysSinceReview, n.estimatedMinutes, n.downstreamUnlockCount, n.prereqIds
            ));
        }

        double baselineMastery = avgMasteryPct(byId.values());
        double baselineRet = avgRetrievabilityPct(byId.values());
        double baselineReadiness = avgPrereqReadinessPct(byId);

        List<Map<String, Object>> trajectory = new ArrayList<>();
        trajectory.add(Map.of(
                "day", 0,
                "masteryPct", Math.round(baselineMastery),
                "retrievabilityPct", Math.round(baselineRet),
                "prereqReadinessPct", Math.round(baselineReadiness)
        ));

        for (int d = 1; d <= days; d++) {
            List<SimNode> ordered = new ArrayList<>(byId.values());
            ordered.sort((a, b) -> Double.compare(
                    scoreForStrategy(b, byId, strat, targetConceptId),
                    scoreForStrategy(a, byId, strat, targetConceptId)
            ));

            int remainingMin = budget;
            Set<String> studiedToday = new HashSet<>();
            for (SimNode node : ordered) {
                if (remainingMin < Math.min(10, node.estimatedMinutes)) break;
                if (node.pMastery >= 0.94 && retrievability(node) >= 0.90) continue;

                remainingMin -= Math.min(remainingMin, node.estimatedMinutes);
                studiedToday.add(node.id);

                double ret = retrievability(node);
                // If cramming with weak prerequisites, BKT gain is penalized (higher slip/struggle)
                double prereqReady = prereqReadiness(node, byId);
                boolean effectiveSuccess = !("EXAM_CRAM".equals(strat) && prereqReady < 0.50);
                node.pMastery = CognitiveStateService.applyBktUpdate(node.pMastery, effectiveSuccess);

                CognitiveStateService.FsrsUpdate upd = CognitiveStateService.applyFsrsUpdate(
                        node.stability, node.difficulty, 0, ret, effectiveSuccess ? 3 : 2
                );
                node.stability = upd.stability();
                node.difficulty = upd.difficulty();
                node.daysSinceReview = 0.0;
            }

            // Unstudied concepts decay by 1 day
            for (SimNode node : byId.values()) {
                if (!studiedToday.contains(node.id)) {
                    node.daysSinceReview += 1.0;
                }
            }

            trajectory.add(Map.of(
                    "day", d,
                    "masteryPct", Math.round(avgMasteryPct(byId.values())),
                    "retrievabilityPct", Math.round(avgRetrievabilityPct(byId.values())),
                    "prereqReadinessPct", Math.round(avgPrereqReadinessPct(byId))
            ));
        }

        List<Map<String, Object>> revisionSchedule = new ArrayList<>();
        List<SimNode> sortedSchedule = new ArrayList<>(byId.values());
        sortedSchedule.sort(Comparator.comparingDouble(WhatIfSimulatorService::retrievability));

        int masteredCount = 0;
        for (SimNode n : sortedSchedule) {
            if (n.pMastery >= 0.85) masteredCount++;
            if (revisionSchedule.size() < 8) {
                double r = retrievability(n);
                // Days until R(t, S) drops to 0.85: t = 9 * S * (1/0.85 - 1) ≈ 1.588 * S
                int nextReviewDays = Math.max(0, (int) Math.round(1.588 * n.stability - n.daysSinceReview));
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", n.id);
                item.put("name", n.name);
                item.put("projectedMasteryPct", (int) Math.round(n.pMastery * 100.0));
                item.put("projectedRetrievabilityPct", (int) Math.round(r * 100.0));
                item.put("nextReviewInDays", nextReviewDays);
                item.put("action", n.pMastery < 0.70 ? "Learn / Practice" : (r < 0.85 ? "Review Now" : "Scheduled in " + nextReviewDays + "d"));
                revisionSchedule.add(item);
            }
        }

        double finalMastery = avgMasteryPct(byId.values());
        double finalRet = avgRetrievabilityPct(byId.values());
        double finalReadiness = avgPrereqReadinessPct(byId);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("strategy", strat);
        out.put("dailyMinutes", budget);
        out.put("horizonDays", days);
        out.put("baselineMasteryPct", Math.round(baselineMastery));
        out.put("projectedMasteryPct", Math.round(finalMastery));
        out.put("masteryGainPct", Math.round(finalMastery - baselineMastery));
        out.put("projectedRetrievabilityPct", Math.round(finalRet));
        out.put("projectedPrereqReadinessPct", Math.round(finalReadiness));
        out.put("conceptsMasteredCount", masteredCount);
        out.put("totalConcepts", byId.size());
        out.put("trajectory", trajectory);
        out.put("revisionSchedule", revisionSchedule);
        return out;
    }

    private static double scoreForStrategy(SimNode n, Map<String, SimNode> byId, String strat, String targetId) {
        double ret = retrievability(n);
        double ready = prereqReadiness(n, byId);
        double need = 1.0 - n.pMastery;
        return switch (strat) {
            case "FSRS_RETENTION_FOCUS" -> (1.0 - ret) * 2.0 + need * 0.5;
            case "ZPD_FRONTIER" -> (ready >= 0.75 ? 1.5 : 0.2) + need + n.downstreamUnlockCount * 0.05;
            case "EXAM_CRAM" -> (n.id.equals(targetId) ? 5.0 : 0.0) + (n.prereqIds.isEmpty() ? 0.1 : 1.0) + need;
            default -> // ROOT_CAUSE_FIRST
                    (n.downstreamUnlockCount * 0.25) + need * 1.2 + ready * 0.6 + (1.0 - ret) * 0.4;
        };
    }

    private static double retrievability(SimNode n) {
        return Math.pow(1.0 + Math.max(0.0, n.daysSinceReview) / (9.0 * Math.max(0.2, n.stability)), -1.0);
    }

    private static double prereqReadiness(SimNode n, Map<String, SimNode> byId) {
        if (n.prereqIds == null || n.prereqIds.isEmpty()) return 1.0;
        long ready = n.prereqIds.stream()
                .map(byId::get)
                .filter(Objects::nonNull)
                .filter(p -> p.pMastery >= 0.75)
                .count();
        return (double) ready / n.prereqIds.size();
    }

    private static double avgMasteryPct(Collection<SimNode> nodes) {
        if (nodes.isEmpty()) return 0.0;
        return nodes.stream().mapToDouble(n -> n.pMastery * 100.0).average().orElse(0.0);
    }

    private static double avgRetrievabilityPct(Collection<SimNode> nodes) {
        if (nodes.isEmpty()) return 100.0;
        return nodes.stream().mapToDouble(n -> retrievability(n) * 100.0).average().orElse(100.0);
    }

    private static double avgPrereqReadinessPct(Map<String, SimNode> byId) {
        if (byId.isEmpty()) return 100.0;
        return byId.values().stream().mapToDouble(n -> prereqReadiness(n, byId) * 100.0).average().orElse(100.0);
    }
}
