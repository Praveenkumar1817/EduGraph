package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.analysis.service.SourceConflicts;
import com.project.knowledgegraph.intelligence.service.LearningMemoryService;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * 3-Stage Knowledge Graph Recommender:
 * Stage 1: Multi-Channel Candidate Recall (ZPD_FRONTIER, FSRS_RETENTION, ROOT_CAUSE_REMEDIATION,
 * PPR_AFFINITY, MISCONCEPTION_REVIEW)
 * Stage 2: Multi-Objective Ranking in [0, 1]
 * Stage 3: FastAPI MMR Diversity Reranking (lambda = 0.75)
 */
@Service
public class RecommendationEngineService {

    private static final double PPR_ALPHA = 0.25;

    // Same thresholds GapDiagnosisService uses to call a prerequisite weak or decaying
    private static final double WEAK_MASTERY = 0.70;
    private static final double LOW_RETRIEVABILITY = 0.80;

    private final Neo4jClient neo4jClient;
    private final AiServiceClient aiServiceClient;
    private final LearningMemoryService memoryService;

    public RecommendationEngineService(
            Neo4jClient neo4jClient, AiServiceClient aiServiceClient, LearningMemoryService memoryService) {
        this.memoryService = memoryService;
        this.neo4jClient = neo4jClient;
        this.aiServiceClient = aiServiceClient;
    }

    public Map<String, Object> recommend(String userId) {
        String uid = (userId == null || userId.isBlank()) ? GraphMetricsService.DEFAULT_USER_ID : userId.trim();
        Instant now = Instant.now();

        // Fetch recent behavior events (excluding pure telemetry impressions/accepts from seed noise)
        Collection<Map<String, Object>> events = neo4jClient.query("""
                MATCH (b:BehaviorEvent)
                RETURN b.actionType AS actionType,
                       b.targetId AS targetId,
                       b.targetName AS targetName,
                       b.queryText AS queryText,
                       b.timestamp AS timestamp
                ORDER BY b.timestamp DESC
                LIMIT 150
                """).fetch().all();

        Map<String, Double> seedWeights = new HashMap<>();
        List<String> recentQueries = new ArrayList<>();
        int behaviorCount = 0;

        for (Map<String, Object> ev : events) {
            String action = String.valueOf(ev.get("actionType"));
            if ("REC_IMPRESSED".equals(action) || "REC_ACCEPTED".equals(action)) continue;
            behaviorCount++;

            String targetId = String.valueOf(ev.get("targetId"));
            String q = String.valueOf(ev.get("queryText"));
            if (q != null && !q.isBlank() && recentQueries.size() < 15) {
                recentQueries.add(q.toLowerCase(Locale.ROOT));
            }

            double days = 0.0;
            try {
                days = Math.max(0.0, ChronoUnit.HOURS.between(Instant.parse(String.valueOf(ev.get("timestamp"))), now) / 24.0);
            } catch (Exception ignored) {
            }
            double decay = Math.exp(-0.1 * days);
            double w = switch (action) {
                case "MARK_NEEDS_REVIEW", "QUIZ_FAIL" -> 4.0;
                case "UPLOAD" -> 3.0;
                case "SEARCH" -> 2.5;
                case "LEARNING_PATH" -> 2.0;
                case "VIEW_CONCEPT", "VIEW_RESOURCE" -> 1.5;
                default -> 1.0;
            };
            if (targetId != null && !targetId.isBlank()) {
                seedWeights.merge(targetId, w * decay, Double::sum);
            }
        }

        // Load all concepts + user's ConceptState + prerequisite readiness + graph neighbors
        Collection<Map<String, Object>> conceptRows = neo4jClient.query("""
                MATCH (c:Concept)
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(c)
                OPTIONAL MATCH (r:Resource)-[:COVERS]->(c)
                OPTIONAL MATCH (pre:Concept)-[:PREREQUISITE_OF]->(c)
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(ps:ConceptState)-[:FOR_CONCEPT]->(pre)
                OPTIONAL MATCH (c)-[:PREREQUISITE_OF|RELATED_TO]-(nbr:Concept)
                WITH c, s,
                     count(DISTINCT r) AS resourceCount,
                     collect(DISTINCT {id: pre.id, name: pre.name, mastery: coalesce(ps.pMastery, CASE WHEN $uid = 'default-user' AND pre.masteryStatus = 'MASTERED' THEN 0.90 ELSE 0.20 END), hasRes: EXISTS { (:Resource)-[:COVERS]->(pre) }}) AS prereqs,
                     collect(DISTINCT nbr.id) AS neighborIds
                RETURN c.id AS id,
                       c.name AS name,
                       coalesce(c.domain, 'General') AS domain,
                       coalesce(c.difficulty, 'Intermediate') AS difficulty,
                       coalesce(c.description, '') AS description,
                       coalesce(c.downstreamUnlockCount, 0) AS downstreamUnlockCount,
                       coalesce(c.estimatedMinutes, 10) AS estimatedMinutes,
                       coalesce(s.pMastery, CASE WHEN $uid = 'default-user' AND c.masteryStatus = 'MASTERED' THEN 0.90 WHEN $uid = 'default-user' AND c.masteryStatus = 'NEEDS_REVIEW' THEN 0.35 ELSE 0.20 END) AS pMastery,
                       coalesce(s.stability, CASE WHEN $uid = 'default-user' AND c.masteryStatus = 'MASTERED' THEN 5.0 ELSE 1.0 END) AS stability,
                       s.lastReviewedAt AS lastReviewedAt,
                       coalesce(s.upstreamDiagnosticFlag, false) AS upstreamDiagnosticFlag,
                       s.diagnosticReason AS diagnosticReason,
                       CASE WHEN $uid = 'default-user' THEN c.masteryStatus END AS masteryStatus,
                       resourceCount,
                       prereqs,
                       neighborIds
                """)
                .bind(uid).to("uid")
                .fetch()
                .all();

        Map<String, String> conflictByConcept = new HashMap<>();
        for (Map<String, Object> conflict : SourceConflicts.open(neo4jClient)) {
            conflictByConcept.putIfAbsent(
                    String.valueOf(conflict.get("conceptId")),
                    "CONTESTED: " + conflict.get("resATitle") + " and " + conflict.get("resBTitle") + " contradict each other"
            );
        }

        // 3-step damped Personalized PageRank (alpha = 0.25) over concept graph
        Map<String, List<String>> adj = new HashMap<>();
        Set<String> allIds = new HashSet<>();
        for (Map<String, Object> row : conceptRows) {
            String id = String.valueOf(row.get("id"));
            allIds.add(id);
            @SuppressWarnings("unchecked")
            List<String> nbrs = (List<String>) row.get("neighborIds");
            adj.put(id, nbrs == null ? List.of() : nbrs.stream().filter(Objects::nonNull).distinct().toList());
        }
        Map<String, Double> ppr = computePpr(allIds, adj, seedWeights);
        double maxPpr = ppr.values().stream().mapToDouble(Double::doubleValue).max().orElse(1.0);
        if (maxPpr <= 0.0) maxPpr = 1.0;

        int maxUnlock = conceptRows.stream()
                .mapToInt(r -> ((Number) r.get("downstreamUnlockCount")).intValue())
                .max().orElse(1);
        if (maxUnlock <= 0) maxUnlock = 1;

        // Prerequisites of struggled concepts; only the weak or decayed ones become ROOT_CAUSE_REMEDIATION below
        Set<String> struggledAncestors = findPrerequisitesOfStruggledConcepts(uid);

        Map<String, Integer> openMisconceptions = memoryService.countOpenMisconceptions(uid);

        // Domain readiness tracking + Stage 1 & Stage 2 candidate scoring
        // [total, mastered, covered, masterySum, developing]
        Map<String, double[]> domainCounts = new HashMap<>();
        List<Map<String, Object>> stage1Candidates = new ArrayList<>();

        for (Map<String, Object> row : conceptRows) {
            String id = String.valueOf(row.get("id"));
            String name = String.valueOf(row.get("name"));
            String domain = String.valueOf(row.get("domain"));
            double pMastery = ((Number) row.get("pMastery")).doubleValue();
            double stability = ((Number) row.get("stability")).doubleValue();
            String lastRev = row.get("lastReviewedAt") != null ? String.valueOf(row.get("lastReviewedAt")) : null;
            double retrievability = CognitiveStateService.computeRetrievability(stability, lastRev);
            long resourceCount = ((Number) row.get("resourceCount")).longValue();
            int unlockCount = ((Number) row.get("downstreamUnlockCount")).intValue();
            int estMinutes = ((Number) row.get("estimatedMinutes")).intValue();
            boolean upstreamFlag = Boolean.TRUE.equals(row.get("upstreamDiagnosticFlag"));
            String diagnosticReason = row.get("diagnosticReason") != null ? String.valueOf(row.get("diagnosticReason")) : null;

            double[] dArr = domainCounts.computeIfAbsent(domain, k -> new double[5]);
            dArr[0] += 1;
            if (pMastery >= 0.85) dArr[1] += 1;
            else if (pMastery >= 0.50) dArr[4] += 1;
            if (resourceCount > 0) dArr[2] += 1;
            dArr[3] += pMastery;

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> prereqs = (List<Map<String, Object>>) row.get("prereqs");
            List<String> satisfiedNames = new ArrayList<>();
            int totalPrereq = 0;
            int readyPrereq = 0;
            if (prereqs != null) {
                for (Map<String, Object> pr : prereqs) {
                    if (pr.get("id") == null) continue;
                    totalPrereq++;
                    double pm = pr.get("mastery") instanceof Number n ? n.doubleValue() : 0.2;
                    boolean hasRes = Boolean.TRUE.equals(pr.get("hasRes"));
                    if (pm >= 0.75 || hasRes) {
                        readyPrereq++;
                        satisfiedNames.add(String.valueOf(pr.get("name")));
                    }
                }
            }
            double zpdReadiness = totalPrereq > 0 ? (readyPrereq * 1.0 / totalPrereq) : 1.0;

            // Stage 1: Multi-Channel Candidate Recall
            String channel = null;
            boolean weakMastery = pMastery < WEAK_MASTERY;
            if ((upstreamFlag && weakMastery)
                    || (struggledAncestors.contains(id) && (weakMastery || retrievability < LOW_RETRIEVABILITY))) {
                channel = "ROOT_CAUSE_REMEDIATION";
            } else if (pMastery >= 0.80 && retrievability < 0.85) {
                channel = "FSRS_RETENTION";
            } else if (pMastery < 0.80 && zpdReadiness >= 0.75) {
                channel = "ZPD_FRONTIER";
            } else if (pMastery < 0.85 && (ppr.getOrDefault(id, 0.0) / maxPpr) >= 0.15) {
                channel = "PPR_AFFINITY";
            }

            // Something the learner has wrong is worth another look, however high the estimated mastery is
            int misconceptions = openMisconceptions.getOrDefault(id, 0);
            if (channel == null && misconceptions > 0) channel = "MISCONCEPTION_REVIEW";

            if (channel == null) continue;

            // Stage 2: Multi-Objective Ranking in [0, 1]
            double forgettingUrgency = 1.0 - retrievability;
            double pprNorm = Math.min(1.0, ppr.getOrDefault(id, 0.0) / maxPpr);
            double queryBoost = recentQueries.stream().anyMatch(q -> q.contains(name.toLowerCase(Locale.ROOT))) ? 0.25 : 0.0;
            double pprAffinity = Math.min(1.0, pprNorm + queryBoost);
            double normUnlock = Math.min(1.0, unlockCount * 1.0 / maxUnlock);
            double corpusConfidence = resourceCount >= 2 ? 1.0 : (resourceCount == 1 ? 0.65 : 0.30);

            double stage2Score = 0.28 * zpdReadiness
                    + 0.24 * forgettingUrgency
                    + 0.22 * pprAffinity
                    + 0.14 * normUnlock
                    + 0.12 * corpusConfidence;
            if ("ROOT_CAUSE_REMEDIATION".equals(channel)) {
                stage2Score = Math.min(1.0, stage2Score + 0.12);
            } else if ("FSRS_RETENTION".equals(channel)) {
                stage2Score = Math.min(1.0, stage2Score + 0.10 * forgettingUrgency);
            }

            if (misconceptions > 0) stage2Score = Math.min(1.0, stage2Score + 0.12);

            List<String> reasons = new ArrayList<>();
            if (misconceptions > 0) {
                reasons.add(misconceptions + (misconceptions == 1 ? " open misconception" : " open misconceptions") + " to clear up");
            }
            if ("ROOT_CAUSE_REMEDIATION".equals(channel)) {
                if (!weakMastery) {
                    reasons.add("Decayed prerequisite of a struggled concept (" + Math.round(retrievability * 100) + "% retrievability)");
                } else {
                    reasons.add(diagnosticReason != null ? diagnosticReason : "Weak prerequisite of a struggled concept");
                }
            } else if ("FSRS_RETENTION".equals(channel)) {
                reasons.add("Memory decay alert (" + Math.round(retrievability * 100) + "% retrievability)");
            } else if ("ZPD_FRONTIER".equals(channel)) {
                reasons.add(totalPrereq > 0 ? readyPrereq + "/" + totalPrereq + " prerequisites ready (ZPD)" : "Foundational concept in ZPD");
            } else if ("PPR_AFFINITY".equals(channel)) {
                reasons.add("High graph affinity to your recent activity");
            }
            if (unlockCount > 0) reasons.add("Unlocks " + unlockCount + " downstream concepts");
            if (resourceCount == 0) reasons.add("Missing from uploaded notes");

            String conflictAlert = conflictByConcept.get(id);
            if (conflictAlert != null) reasons.add(conflictAlert);

            Map<String, Object> cand = new LinkedHashMap<>();
            cand.put("id", id);
            cand.put("name", name);
            cand.put("domain", domain);
            cand.put("difficulty", row.get("difficulty"));
            cand.put("description", row.get("description"));
            cand.put("channel", channel);
            cand.put("stage2Score", Math.round(stage2Score * 1000.0) / 1000.0);
            cand.put("matchPercent", (int) Math.min(99, Math.max(20, Math.round(stage2Score * 100.0))));
            cand.put("masteryPct", (int) Math.round(pMastery * 100.0));
            cand.put("retrievabilityPct", (int) Math.round(retrievability * 100.0));
            cand.put("estimatedMinutes", estMinutes);
            cand.put("downstreamUnlockCount", unlockCount);
            cand.put("coveredPrereqCount", readyPrereq);
            cand.put("totalPrereqCount", totalPrereq);
            cand.put("satisfiedPrerequisites", satisfiedNames);
            cand.put("resourceCount", resourceCount);
            cand.put("conflictAlert", conflictAlert);
            cand.put("reasons", reasons);
            stage1Candidates.add(cand);
        }

        stage1Candidates.sort((a, b) -> Double.compare(
                ((Number) b.get("stage2Score")).doubleValue(),
                ((Number) a.get("stage2Score")).doubleValue()
        ));
        List<Map<String, Object>> top40 = stage1Candidates.size() > 40
                ? new ArrayList<>(stage1Candidates.subList(0, 40))
                : stage1Candidates;

        // Stage 3: MMR Diversity Reranker via FastAPI (lambda = 0.75)
        List<Map<String, Object>> reranked = aiServiceClient.rerankRecommendations(top40, 0.75, 12);
        List<Map<String, Object>> finalRecs = (reranked != null && !reranked.isEmpty())
                ? reranked
                : (top40.size() > 12 ? top40.subList(0, 12) : top40);

        List<String> recIds = finalRecs.stream().map(r -> String.valueOf(r.get("id"))).toList();
        if (!recIds.isEmpty()) {
            Map<String, Map<String, Object>> topSources = new HashMap<>();
            neo4jClient.query("""
                    UNWIND $ids AS cid
                    MATCH (ch:Chunk)-[m:MENTIONS]->(:Concept {id: cid})
                    OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                    WITH cid, r, ch, max(coalesce(m.similarity, 0.0)) AS sim
                    ORDER BY sim DESC, ch.pageNumber ASC
                    WITH cid, collect({resourceId: r.id, resourceTitle: r.title, pageNumber: coalesce(ch.pageNumber, 1)})[0] AS topSrc
                    WHERE topSrc.resourceId IS NOT NULL
                    RETURN cid AS id, topSrc.resourceId AS resourceId, topSrc.resourceTitle AS resourceTitle, topSrc.pageNumber AS pageNumber
                    """)
                    .bind(recIds).to("ids")
                    .fetch().all()
                    .forEach(row -> topSources.put(String.valueOf(row.get("id")), row));
            for (Map<String, Object> rec : finalRecs) {
                Map<String, Object> src = topSources.get(String.valueOf(rec.get("id")));
                if (src != null) {
                    rec.put("topResourceId", src.get("resourceId"));
                    rec.put("topResourceTitle", src.get("resourceTitle"));
                    rec.put("topPageNumber", src.get("pageNumber"));
                }
            }
        }

        // Log REC_IMPRESSED telemetry for top 5 recommendations
        String nowIso = now.toString();
        for (int i = 0; i < Math.min(5, finalRecs.size()); i++) {
            Map<String, Object> rec = finalRecs.get(i);
            neo4jClient.query("""
                    CREATE (b:BehaviorEvent {
                        id: randomUUID(),
                        actionType: 'REC_IMPRESSED',
                        targetId: $tid,
                        targetName: $channel,
                        queryText: $rank,
                        timestamp: $ts
                    })
                    """)
                    .bind(String.valueOf(rec.get("id"))).to("tid")
                    .bind(String.valueOf(rec.get("channel"))).to("channel")
                    .bind(String.valueOf(i + 1)).to("rank")
                    .bind(nowIso).to("ts")
                    .run();
        }

        // Compute topic readiness
        List<Map<String, Object>> topicReadiness = new ArrayList<>();
        for (Map.Entry<String, double[]> entry : domainCounts.entrySet()) {
            double[] arr = entry.getValue();
            int total = (int) arr[0];
            int mastered = (int) arr[1];
            int covered = (int) arr[2];
            double masterySum = arr[3];
            int developing = (int) arr[4];
            int avgMasteryPct = total > 0 ? (int) Math.round((masterySum / total) * 100.0) : 0;
            int readinessPct = total > 0
                    ? (int) Math.round(((masterySum / total) * 0.70 + (covered * 1.0 / total) * 0.30) * 100.0)
                    : 0;
            Map<String, Object> tr = new LinkedHashMap<>();
            tr.put("domain", entry.getKey());
            tr.put("totalConcepts", total);
            tr.put("masteredCount", mastered);
            tr.put("developingCount", developing);
            tr.put("coveredCount", covered);
            tr.put("avgMasteryPct", avgMasteryPct);
            tr.put("readinessPct", Math.min(100, readinessPct));
            topicReadiness.add(tr);
        }
        topicReadiness.sort((a, b) -> Integer.compare((Integer) b.get("readinessPct"), (Integer) a.get("readinessPct")));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("eventCount", behaviorCount);
        result.put("candidatePoolSize", top40.size());
        result.put("recommendations", finalRecs);
        result.put("topicReadiness", topicReadiness);
        return result;
    }

    /** Ids of all 1..2 hop prerequisites of the concepts this user struggles with, whatever their own mastery. */
    Set<String> findPrerequisitesOfStruggledConcepts(String uid) {
        // The WITH matters: a WHERE directly after OPTIONAL MATCH only filters the optional part, never the concepts.
        Collection<Map<String, Object>> rows = neo4jClient.query("""
                MATCH (c:Concept)
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(cs:ConceptState)-[:FOR_CONCEPT]->(c)
                WITH c, cs
                WHERE ($uid = 'default-user' AND c.masteryStatus = 'NEEDS_REVIEW') OR coalesce(cs.lapses, 0) > 0
                MATCH (anc:Concept)-[:PREREQUISITE_OF*1..2]->(c)
                RETURN DISTINCT anc.id AS ancId
                """)
                .bind(uid).to("uid")
                .fetch()
                .all();
        Set<String> ids = new HashSet<>();
        for (Map<String, Object> row : rows) {
            ids.add(String.valueOf(row.get("ancId")));
        }
        return ids;
    }

    private Map<String, Double> computePpr(Set<String> nodes, Map<String, List<String>> adj, Map<String, Double> seedWeights) {
        Map<String, Double> seed = new HashMap<>();
        double totalSeed = seedWeights.values().stream().mapToDouble(Double::doubleValue).sum();
        if (totalSeed <= 0.0 || nodes.isEmpty()) {
            return seed;
        }
        for (String id : nodes) {
            seed.put(id, seedWeights.getOrDefault(id, 0.0) / totalSeed);
        }

        Map<String, Double> rank = new HashMap<>(seed);
        for (int step = 0; step < 3; step++) {
            Map<String, Double> next = new HashMap<>();
            for (String id : nodes) {
                next.put(id, PPR_ALPHA * seed.getOrDefault(id, 0.0));
            }
            for (String u : nodes) {
                double ru = rank.getOrDefault(u, 0.0);
                if (ru <= 0.0) continue;
                List<String> nbrs = adj.getOrDefault(u, List.of());
                if (nbrs.isEmpty()) {
                    next.merge(u, (1.0 - PPR_ALPHA) * ru, Double::sum);
                } else {
                    double share = (1.0 - PPR_ALPHA) * ru / nbrs.size();
                    for (String v : nbrs) {
                        next.merge(v, share, Double::sum);
                    }
                }
            }
            rank = next;
        }
        return rank;
    }

    public Map<String, Object> getRecommenderMetrics(String userId) {
        String uid = (userId == null || userId.isBlank()) ? GraphMetricsService.DEFAULT_USER_ID : userId.trim();

        Collection<Map<String, Object>> telemetry = neo4jClient.query("""
                MATCH (b:BehaviorEvent)
                WHERE b.actionType IN ['REC_IMPRESSED', 'REC_ACCEPTED']
                RETURN b.actionType AS actionType,
                       b.targetId AS targetId,
                       b.targetName AS channel,
                       b.queryText AS rankStr
                ORDER BY b.timestamp DESC
                LIMIT 300
                """).fetch().all();

        Map<String, long[]> channelCounts = new LinkedHashMap<>();
        Set<String> acceptedIds = new HashSet<>();
        List<Integer> acceptedRanks = new ArrayList<>();

        for (Map<String, Object> row : telemetry) {
            String action = String.valueOf(row.get("actionType"));
            String channel = String.valueOf(row.getOrDefault("channel", "ZPD_FRONTIER"));
            String tid = String.valueOf(row.get("targetId"));
            long[] counts = channelCounts.computeIfAbsent(channel, k -> new long[2]); // [impressed, accepted]
            if ("REC_IMPRESSED".equals(action)) {
                counts[0]++;
            } else if ("REC_ACCEPTED".equals(action)) {
                counts[1]++;
                acceptedIds.add(tid);
                try {
                    int r = Integer.parseInt(String.valueOf(row.get("rankStr")));
                    if (r >= 1 && r <= 5) acceptedRanks.add(r);
                } catch (Exception ignored) {
                }
            }
        }

        Map<String, Double> channelCtr = new LinkedHashMap<>();
        long totalImp = 0;
        long totalAcc = 0;
        for (Map.Entry<String, long[]> e : channelCounts.entrySet()) {
            long imp = e.getValue()[0];
            long acc = e.getValue()[1];
            totalImp += imp;
            totalAcc += acc;
            double ctr = imp > 0 ? Math.min(1.0, (double) acc / imp) : 0.0;
            channelCtr.put(e.getKey(), Math.round(ctr * 1000.0) / 10.0); // percentage
        }

        // Compute NDCG@5 approximation from accepted ranks (or impressed->accepted overlap)
        double dcg = 0.0;
        for (int r : acceptedRanks) {
            dcg += 1.0 / (Math.log(r + 1) / Math.log(2));
        }
        double idcg = 0.0;
        int k = Math.min(5, Math.max(1, acceptedRanks.size()));
        for (int i = 1; i <= k; i++) {
            idcg += 1.0 / (Math.log(i + 1) / Math.log(2));
        }
        double ndcgAt5 = acceptedRanks.isEmpty() ? 0.0 : Math.min(1.0, dcg / idcg);

        // Compute average mastery velocity and retention health from ConceptState
        Collection<Map<String, Object>> states = neo4jClient.query("""
                MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)
                RETURN s.pMastery AS pMastery,
                       s.stability AS stability,
                       s.lastReviewedAt AS lastReviewedAt
                """)
                .bind(uid).to("uid")
                .fetch()
                .all();

        double sumMastery = 0.0;
        double sumRet = 0.0;
        int count = 0;
        for (Map<String, Object> st : states) {
            double pm = st.get("pMastery") instanceof Number n ? n.doubleValue() : 0.20;
            double stab = st.get("stability") instanceof Number n ? n.doubleValue() : 1.0;
            String lastRev = st.get("lastReviewedAt") != null ? String.valueOf(st.get("lastReviewedAt")) : null;
            sumMastery += pm;
            sumRet += CognitiveStateService.computeRetrievability(stab, lastRev);
            count++;
        }

        double avgMasteryPct = count > 0 ? (sumMastery / count) * 100.0 : 20.0;
        double retentionHealthPct = count > 0 ? (sumRet / count) * 100.0 : 100.0;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalImpressions", totalImp);
        out.put("totalAccepted", totalAcc);
        out.put("overallCtrPct", totalImp > 0 ? Math.round((totalAcc * 1000.0) / totalImp) / 10.0 : 0.0);
        out.put("channelCtr", channelCtr);
        out.put("ndcgAt5", Math.round(ndcgAt5 * 1000.0) / 1000.0);
        out.put("avgMasteryPct", Math.round(avgMasteryPct * 10.0) / 10.0);
        out.put("retentionHealthPct", Math.round(retentionHealthPct * 10.0) / 10.0);
        out.put("trackedConcepts", count);
        return out;
    }
}
