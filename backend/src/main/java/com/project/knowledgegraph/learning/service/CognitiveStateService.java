package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.learning.dto.ConceptStateDto;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Dual-State Cognitive Update Engine combining Bayesian Knowledge Tracing (BKT)
 * and Free Spaced Repetition Scheduler (FSRS) power-law memory dynamics.
 */
@Service
public class CognitiveStateService {

    private static final double P_INIT = 0.20;
    private static final double P_TRANSIT = 0.15;
    private static final double P_SLIP = 0.10;
    private static final double P_GUESS = 0.25;

    private final Neo4jClient neo4jClient;

    public CognitiveStateService(Neo4jClient neo4jClient) {
        this.neo4jClient = neo4jClient;
    }

    public static double computeRetrievability(double stability, String lastReviewedAtIso) {
        double safeS = Math.max(0.2, stability);
        double days = 0.0;
        if (lastReviewedAtIso != null && !lastReviewedAtIso.isBlank()) {
            try {
                days = Math.max(0.0, ChronoUnit.HOURS.between(Instant.parse(lastReviewedAtIso), Instant.now()) / 24.0);
            } catch (Exception ignored) {
            }
        }
        return Math.pow(1.0 + days / (9.0 * safeS), -1.0);
    }

    public record FsrsUpdate(double stability, double difficulty, int lapses) {}

    public static double applyBktUpdate(double pMastery, boolean isCorrect) {
        double clamped = Math.max(0.02, Math.min(0.99, pMastery));
        double pPost;
        if (isCorrect) {
            double num = clamped * (1.0 - P_SLIP);
            double den = num + (1.0 - clamped) * P_GUESS;
            pPost = den > 0 ? num / den : clamped;
        } else {
            double num = clamped * P_SLIP;
            double den = num + (1.0 - clamped) * (1.0 - P_GUESS);
            pPost = den > 0 ? num / den : clamped;
        }
        double next = pPost + (1.0 - pPost) * P_TRANSIT;
        return Math.max(0.02, Math.min(0.99, next));
    }

    public static FsrsUpdate applyFsrsUpdate(
            double stability,
            double difficulty,
            int lapses,
            double retrievability,
            int grade) {
        if (grade <= 1) {
            return new FsrsUpdate(
                    Math.max(0.4, stability * 0.45),
                    Math.min(10.0, difficulty + 0.8),
                    lapses + 1
            );
        }
        double newDifficulty = Math.max(1.0, Math.min(10.0, difficulty - 0.15 * (grade - 3)));
        double gradeFactor = switch (grade) {
            case 2 -> 0.35;
            case 3 -> 0.85;
            case 4 -> 1.45;
            default -> 0.6;
        };
        double difficultyFactor = Math.max(0.25, (11.0 - newDifficulty) / 10.0);
        double newStability = Math.min(180.0, stability * (1.0 + gradeFactor * difficultyFactor * (1.0 + (1.0 - retrievability))));
        return new FsrsUpdate(newStability, newDifficulty, lapses);
    }

    public ConceptStateDto updateFromObservation(
            String userId,
            String conceptId,
            String observationType,
            Double scoreOrGrade) {

        String uid = (userId == null || userId.isBlank()) ? GraphMetricsService.DEFAULT_USER_ID : userId.trim();
        String now = Instant.now().toString();

        // Ensure User and ConceptState exist
        neo4jClient.query("""
                MERGE (u:User {id: $uid})
                WITH u
                MATCH (c:Concept {id: $cid})
                OPTIONAL MATCH (u)-[:HAS_STATE]->(existing:ConceptState)-[:FOR_CONCEPT]->(c)
                WITH u, c, existing
                WHERE existing IS NULL
                CREATE (s:ConceptState {
                    id: randomUUID(),
                    userId: $uid,
                    conceptId: $cid,
                    pMastery: $pInit,
                    stability: 1.0,
                    difficulty: 5.0,
                    lapses: 0,
                    lastReviewedAt: $now,
                    channelSource: $obsType,
                    upstreamDiagnosticFlag: false
                })
                MERGE (u)-[:HAS_STATE]->(s)
                MERGE (s)-[:FOR_CONCEPT]->(c)
                """)
                .bind(uid).to("uid")
                .bind(conceptId).to("cid")
                .bind(P_INIT).to("pInit")
                .bind(now).to("now")
                .bind(observationType == null ? "OBSERVATION" : observationType).to("obsType")
                .run();

        Optional<Map<String, Object>> stateOpt = neo4jClient.query("""
                MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(c:Concept {id: $cid})
                RETURN s.pMastery AS pMastery,
                       s.stability AS stability,
                       s.difficulty AS difficulty,
                       s.lapses AS lapses,
                       s.lastReviewedAt AS lastReviewedAt,
                       c.name AS conceptName
                LIMIT 1
                """)
                .bind(uid).to("uid")
                .bind(conceptId).to("cid")
                .fetch()
                .one();

        if (stateOpt.isEmpty()) {
            return new ConceptStateDto(false, uid, conceptId, conceptId, P_INIT, 20, 1.0, 5.0, 0, 100, 3, null, List.of());
        }

        Map<String, Object> cur = stateOpt.get();
        double pMastery = cur.get("pMastery") instanceof Number n ? n.doubleValue() : P_INIT;
        double stability = cur.get("stability") instanceof Number n ? n.doubleValue() : 1.0;
        double difficulty = cur.get("difficulty") instanceof Number n ? n.doubleValue() : 5.0;
        int lapses = cur.get("lapses") instanceof Number n ? n.intValue() : 0;
        String lastReviewedAt = cur.get("lastReviewedAt") != null ? String.valueOf(cur.get("lastReviewedAt")) : now;
        String conceptName = String.valueOf(cur.getOrDefault("conceptName", conceptId));

        // Interpret observation into correctness + FSRS grade (1=Again, 2=Hard, 3=Good, 4=Easy)
        boolean isCorrect;
        int grade;
        String obs = observationType == null ? "QUIZ_ANSWER" : observationType.toUpperCase(Locale.ROOT);
        double val = scoreOrGrade != null ? scoreOrGrade : 0.0;

        switch (obs) {
            case "MARK_MASTERED" -> {
                isCorrect = true;
                grade = 4;
            }
            case "MARK_NEEDS_REVIEW" -> {
                isCorrect = false;
                grade = 1;
            }
            case "RESOURCE_COMPLETED" -> {
                isCorrect = true;
                grade = 3;
            }
            default -> {
                // QUIZ_ANSWER: supports [0,1] score or {1,2,3,4} grade
                if (val > 1.0) {
                    grade = Math.max(1, Math.min(4, (int) Math.round(val)));
                    isCorrect = grade >= 3;
                } else {
                    isCorrect = val >= 0.6;
                    if (val >= 0.90) grade = 4;
                    else if (val >= 0.65) grade = 3;
                    else if (val >= 0.40) grade = 2;
                    else grade = 1;
                }
            }
        }

        // 1. Bayesian Knowledge Tracing (BKT) posterior + transition update
        double newMastery = applyBktUpdate(pMastery, isCorrect);
        if ("MARK_MASTERED".equals(obs)) {
            newMastery = Math.max(newMastery, 0.88);
        } else if ("MARK_NEEDS_REVIEW".equals(obs)) {
            newMastery = Math.min(newMastery, 0.40);
        }
        newMastery = Math.max(0.02, Math.min(0.99, newMastery));

        // 2. FSRS power-law retrievability & stability/difficulty update
        double retrievability = computeRetrievability(stability, lastReviewedAt);
        FsrsUpdate fsrs = applyFsrsUpdate(stability, difficulty, lapses, retrievability, grade);
        double newDifficulty = fsrs.difficulty();
        double newStability = fsrs.stability();
        int newLapses = fsrs.lapses();

        boolean isFailure = grade == 1 || "MARK_NEEDS_REVIEW".equals(obs);
        String legacyStatus = newMastery >= 0.85 ? "MASTERED" : (isFailure ? "NEEDS_REVIEW" : null);

        neo4jClient.query("""
                MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(c:Concept {id: $cid})
                SET s.pMastery = $pMastery,
                    s.stability = $stability,
                    s.difficulty = $difficulty,
                    s.lapses = $lapses,
                    s.lastReviewedAt = $now,
                    s.channelSource = $obsType,
                    s.upstreamDiagnosticFlag = CASE WHEN $isFailure THEN s.upstreamDiagnosticFlag ELSE false END
                WITH c
                FOREACH (_ IN CASE WHEN $mirrorLegacy AND $legacyStatus IS NOT NULL THEN [1] ELSE [] END |
                    SET c.masteryStatus = $legacyStatus
                )
                FOREACH (_ IN CASE WHEN $mirrorLegacy AND $legacyStatus IS NULL THEN [1] ELSE [] END |
                    REMOVE c.masteryStatus
                )
                """)
                .bind(uid).to("uid")
                .bind(conceptId).to("cid")
                .bind(Math.round(newMastery * 10000.0) / 10000.0).to("pMastery")
                .bind(Math.round(newStability * 1000.0) / 1000.0).to("stability")
                .bind(Math.round(newDifficulty * 100.0) / 100.0).to("difficulty")
                .bind(newLapses).to("lapses")
                .bind(now).to("now")
                .bind(obs).to("obsType")
                .bind(isFailure).to("isFailure")
                .bind(legacyStatus).to("legacyStatus")
                // Concept.masteryStatus is shared by all users, so only the default user may mirror into it
                .bind(GraphMetricsService.DEFAULT_USER_ID.equals(uid)).to("mirrorLegacy")
                .run();

        // 3. Propagate upstream diagnostic flag along 1..2 hop prerequisite ancestors on failure
        List<String> flaggedAncestors = List.of();
        if (isFailure) {
            Collection<Map<String, Object>> ancRows = neo4jClient.query("""
                    MATCH (anc:Concept)-[:PREREQUISITE_OF*1..2]->(c:Concept {id: $cid})
                    WITH DISTINCT anc
                    OPTIONAL MATCH (u:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(anc)
                    WITH anc, s
                    WHERE s IS NULL OR s.pMastery < 0.75
                    MERGE (u2:User {id: $uid})
                    FOREACH (_ IN CASE WHEN s IS NULL THEN [1] ELSE [] END |
                        CREATE (ns:ConceptState {
                            id: randomUUID(),
                            userId: $uid,
                            conceptId: anc.id,
                            pMastery: 0.25,
                            stability: 1.0,
                            difficulty: 5.0,
                            lapses: 0,
                            lastReviewedAt: $now,
                            channelSource: 'UPSTREAM_DIAGNOSTIC',
                            upstreamDiagnosticFlag: true,
                            diagnosticReason: $reason
                        })
                        MERGE (u2)-[:HAS_STATE]->(ns)
                        MERGE (ns)-[:FOR_CONCEPT]->(anc)
                    )
                    FOREACH (_ IN CASE WHEN s IS NOT NULL THEN [1] ELSE [] END |
                        SET s.upstreamDiagnosticFlag = true,
                            s.diagnosticReason = $reason
                    )
                    RETURN anc.name AS name
                    """)
                    .bind(conceptId).to("cid")
                    .bind(uid).to("uid")
                    .bind(now).to("now")
                    .bind("Prerequisite for struggled concept: " + conceptName).to("reason")
                    .fetch()
                    .all();
            flaggedAncestors = ancRows.stream().map(r -> String.valueOf(r.get("name"))).toList();
        }

        double newR = computeRetrievability(newStability, now);
        return new ConceptStateDto(
                true,
                uid,
                conceptId,
                conceptName,
                Math.round(newMastery * 1000.0) / 1000.0,
                (int) Math.round(newMastery * 100.0),
                Math.round(newStability * 100.0) / 100.0,
                Math.round(newDifficulty * 100.0) / 100.0,
                newLapses,
                (int) Math.round(newR * 100.0),
                grade,
                legacyStatus,
                flaggedAncestors
        );
    }
}
