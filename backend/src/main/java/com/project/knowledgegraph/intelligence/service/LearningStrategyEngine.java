package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.intelligence.domain.LearningDecision;
import com.project.knowledgegraph.intelligence.domain.LearningGoal;
import com.project.knowledgegraph.intelligence.repository.LearningDecisionRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Module C: Intelligent Learning Strategy Engine.
 * Selects the highest-expected-value learning action with full educational explainability.
 */
@Service
public class LearningStrategyEngine {

    private final LearningContextManager contextManager;
    private final LearningDecisionRepository decisionRepo;

    public LearningStrategyEngine(
            LearningContextManager contextManager,
            LearningDecisionRepository decisionRepo) {
        this.contextManager = contextManager;
        this.decisionRepo = decisionRepo;
    }

    public record ActionCandidate(
            String conceptId,
            String conceptName,
            String domain,
            String knowledgeState,
            String selectedAction,
            double expectedValueScore,
            int estimatedMinutes,
            String whyThisAction,
            String whyNow,
            String supportingEvidence,
            String expectedBenefit
    ) {}

    public Map<String, Object> recommendNextAction(String userId, boolean persistDecision) {
        Map<String, Object> ctx = contextManager.buildUnifiedContext(userId);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> concepts = (List<Map<String, Object>>) ctx.get("concepts");
        @SuppressWarnings("unchecked")
        List<LearningGoal> goals = (List<LearningGoal>) ctx.get("goals");

        // Compute goal urgency & target domain/concept boosts
        Set<String> goalDomains = new HashSet<>();
        Set<String> goalConceptIds = new HashSet<>();
        double deadlineUrgency = 0.0;
        for (LearningGoal g : goals) {
            if (!"ACTIVE".equals(g.getStatus())) continue;
            if (g.getTargetDomain() != null && !g.getTargetDomain().isBlank()) {
                goalDomains.add(g.getTargetDomain().toLowerCase(Locale.ROOT));
            }
            if (g.getTargetConceptIdsCsv() != null && !g.getTargetConceptIdsCsv().isBlank()) {
                for (String cid : g.getTargetConceptIdsCsv().split(",")) {
                    if (!cid.isBlank()) goalConceptIds.add(cid.trim());
                }
            }
            if (g.getTargetDate() != null) {
                long daysLeft = Math.max(1, ChronoUnit.DAYS.between(LocalDate.now(), g.getTargetDate()));
                deadlineUrgency = Math.max(deadlineUrgency, Math.min(1.0, 7.0 / daysLeft));
            }
        }

        List<ActionCandidate> scored = new ArrayList<>();
        for (Map<String, Object> c : concepts) {
            String id = String.valueOf(c.get("id"));
            String name = String.valueOf(c.get("name"));
            String domain = String.valueOf(c.get("domain"));
            String kState = String.valueOf(c.get("knowledgeState"));
            double pMastery = ((Number) c.get("pMastery")).doubleValue();
            double ret = ((Number) c.get("retrievability")).doubleValue();
            double prereqReady = ((Number) c.get("prereqReadiness")).doubleValue();
            int estMin = ((Number) c.get("estimatedMinutes")).intValue();
            int unlock = ((Number) c.get("downstreamUnlockCount")).intValue();
            long resCount = ((Number) c.get("resourceCount")).longValue();
            boolean upstreamFlag = Boolean.TRUE.equals(c.get("upstreamDiagnosticFlag"));

            if ("MASTERED".equals(kState)) continue;

            ActionCandidate cand = evaluateConceptAction(
                    id, name, domain, kState, pMastery, ret, prereqReady,
                    estMin, unlock, resCount, upstreamFlag,
                    goalDomains.contains(domain.toLowerCase(Locale.ROOT)) || goalConceptIds.contains(id),
                    deadlineUrgency
            );
            scored.add(cand);
        }

        scored.sort((a, b) -> Double.compare(b.expectedValueScore(), a.expectedValueScore()));
        ActionCandidate best = scored.isEmpty() ? null : scored.get(0);

        if (best != null && persistDecision) {
            LearningDecision d = new LearningDecision();
            d.setUserId(userId);
            d.setConceptId(best.conceptId());
            d.setConceptName(best.conceptName());
            d.setSelectedAction(best.selectedAction());
            d.setExpectedValueScore(best.expectedValueScore());
            d.setWhyThisAction(best.whyThisAction());
            d.setWhyNow(best.whyNow());
            d.setSupportingEvidence(best.supportingEvidence());
            d.setExpectedBenefit(best.expectedBenefit());
            decisionRepo.save(d);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bestAction", best);
        out.put("alternatives", scored.size() > 1 ? scored.subList(1, Math.min(5, scored.size())) : List.of());
        out.put("stateCounts", ctx.get("stateCounts"));
        return out;
    }

    public static ActionCandidate evaluateConceptAction(
            String id,
            String name,
            String domain,
            String kState,
            double pMastery,
            double retrievability,
            double prereqReadiness,
            int estMin,
            int unlockCount,
            long resourceCount,
            boolean upstreamFlag,
            boolean inActiveGoal,
            double deadlineUrgency) {

        double uncertainty = 1.0 - Math.abs(2.0 * pMastery - 1.0); // highest near 0.50
        double forgettingUrgency = 1.0 - retrievability;
        double goalBoost = inActiveGoal ? (0.18 + 0.12 * deadlineUrgency) : 0.0;
        double unlockBoost = Math.min(0.15, unlockCount * 0.03);

        String action;
        double ev;
        String whyAction;
        String whyNow;
        String evidence;
        String benefit;

        if (upstreamFlag || ("AT_RISK".equals(kState) && unlockCount > 0)) {
            action = "STRENGTHEN_PREREQUISITE";
            ev = 0.72 + goalBoost + unlockBoost;
            whyAction = "Strengthening this foundational prerequisite resolves downstream bottlenecks.";
            whyNow = "Downstream concepts are blocked until " + name + " mastery rises above 70%.";
            evidence = String.format("Mastery %d%%, unlocks %d downstream concept(s).", Math.round(pMastery * 100), unlockCount);
            benefit = "Unlocks downstream concepts and prevents repeated quiz failures.";
        } else if ("INSUFFICIENT_EVIDENCE".equals(kState)) {
            action = "ATTEMPT_DIAGNOSTIC_ASSESSMENT";
            ev = 0.55 + 0.20 * uncertainty + goalBoost + unlockBoost;
            whyAction = "Run a quick diagnostic check to calibrate actual knowledge without assuming a gap.";
            whyNow = "No direct assessment evidence exists yet for " + name + ".";
            evidence = "Prior mastery is uncalibrated (20% default, 0 observations).";
            benefit = "Eliminates cold-start uncertainty and skips unnecessary review if already known.";
        } else if (pMastery >= 0.70 && retrievability < 0.85) {
            action = "REVIEW_EXISTING_CONCEPT";
            ev = 0.65 + 0.30 * forgettingUrgency + goalBoost;
            whyAction = "Targeted FSRS spaced-repetition review to prevent memory decay.";
            whyNow = String.format("Retrievability has dropped to %d%%.", Math.round(retrievability * 100));
            evidence = String.format("Mastery %d%%, FSRS retrievability %d%%.", Math.round(pMastery * 100), Math.round(retrievability * 100));
            benefit = "Restores memory stability and keeps concept in MASTERED state.";
        } else if (prereqReadiness >= 0.75 && pMastery < 0.80) {
            action = resourceCount > 0 ? "LEARN_NEW_CONCEPT" : "READ_RESOURCE_SECTION";
            ev = 0.62 + 0.22 * (1.0 - pMastery) + goalBoost + unlockBoost;
            whyAction = resourceCount > 0
                    ? "Study grounded material and complete a micro-assessment in your ZPD."
                    : "Review or upload focused material for this ZPD concept.";
            whyNow = String.format("Prerequisites are %.0f%% ready, placing %s in your Zone of Proximal Development.", prereqReadiness * 100, name);
            evidence = String.format("Mastery %d%%, %d linked resource(s).", Math.round(pMastery * 100), resourceCount);
            benefit = "High expected mastery gain (~+15-25% BKT posterior).";
        } else {
            action = "PRACTICE_APPLICATION";
            ev = 0.48 + 0.20 * uncertainty + goalBoost;
            whyAction = "Practice application & Explain-It-Back verification to solidify understanding.";
            whyNow = "Partial mastery needs active recall to cross the 85% mastery threshold.";
            evidence = String.format("Current mastery %d%%, retrievability %d%%.", Math.round(pMastery * 100), Math.round(retrievability * 100));
            benefit = "Validates conceptual transfer and reduces future forgetting.";
        }

        return new ActionCandidate(
                id, name, domain, kState, action,
                Math.round(Math.min(0.99, ev) * 1000.0) / 1000.0,
                estMin, whyAction, whyNow, evidence, benefit
        );
    }
}
