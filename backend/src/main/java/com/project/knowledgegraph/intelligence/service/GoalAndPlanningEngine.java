package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.intelligence.domain.LearningGoal;
import com.project.knowledgegraph.intelligence.domain.LearningPlan;
import com.project.knowledgegraph.intelligence.domain.LearningPlanItem;
import com.project.knowledgegraph.intelligence.repository.LearningGoalRepository;
import com.project.knowledgegraph.intelligence.repository.LearningPlanItemRepository;
import com.project.knowledgegraph.intelligence.repository.LearningPlanRepository;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Module D: Goal-Driven Learning Planner & Incremental Replanning Engine.
 */
@Service
public class GoalAndPlanningEngine {

    private final Neo4jClient neo4jClient;
    private final LearningGoalRepository goalRepo;
    private final LearningPlanRepository planRepo;
    private final LearningPlanItemRepository itemRepo;

    public GoalAndPlanningEngine(
            Neo4jClient neo4jClient,
            LearningGoalRepository goalRepo,
            LearningPlanRepository planRepo,
            LearningPlanItemRepository itemRepo) {
        this.neo4jClient = neo4jClient;
        this.goalRepo = goalRepo;
        this.planRepo = planRepo;
        this.itemRepo = itemRepo;
    }

    @Transactional
    public Map<String, Object> createGoalAndPlan(
            String userId,
            String title,
            String description,
            String targetDomain,
            LocalDate targetDate,
            int dailyStudyMinutes,
            String priority) {

        LearningGoal goal = new LearningGoal();
        goal.setUserId(userId);
        goal.setTitle(title);
        goal.setDescription(description);
        goal.setTargetDomain(targetDomain);
        goal.setTargetDate(targetDate != null ? targetDate : LocalDate.now().plusDays(7));
        goal.setDailyStudyMinutes(Math.max(15, dailyStudyMinutes));
        goal.setPriority(priority != null && !priority.isBlank() ? priority : "HIGH");
        goal.setStatus("ACTIVE");
        goal = goalRepo.save(goal);

        LearningPlan plan = buildPlanForGoal(goal, 1, Set.of(), "Initial goal-driven DAG schedule.");
        return assembleGoalView(goal, plan);
    }

    @Transactional
    public Map<String, Object> approvePlan(String planId, String userId) {
        LearningPlan plan = planRepo.findByIdAndUserId(planId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Plan not found"));
        plan.setStatus("APPROVED");
        plan = planRepo.save(plan);
        LearningGoal goal = goalRepo.findByIdAndUserId(plan.getGoalId(), userId)
                .orElseThrow(() -> new ResourceNotFoundException("Goal not found"));
        return assembleGoalView(goal, plan);
    }

    @Transactional
    public Map<String, Object> replanGoal(String goalId, String userId, String reason) {
        LearningGoal goal = goalRepo.findByIdAndUserId(goalId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Goal not found"));

        Optional<LearningPlan> prevOpt = planRepo.findFirstByGoalIdOrderByVersionDesc(goalId);
        Set<String> completedConceptIds = new HashSet<>();
        int nextVersion = 1;
        if (prevOpt.isPresent()) {
            LearningPlan prev = prevOpt.get();
            nextVersion = prev.getVersion() + 1;
            List<LearningPlanItem> prevItems = itemRepo.findByPlanIdOrderByOrderIndexAsc(prev.getId());
            for (LearningPlanItem it : prevItems) {
                if ("COMPLETED".equals(it.getStatus())) {
                    completedConceptIds.add(it.getConceptId());
                }
            }
            prev.setStatus("SUPERSEDED");
            planRepo.save(prev);
        }

        String rationale = "Incremental replan (v" + nextVersion + "): "
                + (reason != null && !reason.isBlank() ? reason : "Adapted to latest BKT/FSRS state and progress.");
        LearningPlan newPlan = buildPlanForGoal(goal, nextVersion, completedConceptIds, rationale);
        newPlan.setStatus("APPROVED");
        newPlan = planRepo.save(newPlan);

        return assembleGoalView(goal, newPlan);
    }

    @Transactional
    public void markPlanItemCompleted(String planItemId) {
        itemRepo.findById(planItemId).ifPresent(item -> {
            item.setStatus("COMPLETED");
            item.setCompletedAt(Instant.now());
            itemRepo.save(item);
            refreshGoalProgress(item.getPlanId());
        });
    }

    /** Rejects plan items that belong to another user (or do not exist) with the same 404. */
    public void requireOwnedPlanItem(String planItemId, String userId) {
        itemRepo.findById(planItemId)
                .flatMap(item -> planRepo.findByIdAndUserId(item.getPlanId(), userId))
                .orElseThrow(() -> new ResourceNotFoundException("Plan item not found"));
    }

    private void refreshGoalProgress(String planId) {
        planRepo.findById(planId).ifPresent(plan -> {
            List<LearningPlanItem> items = itemRepo.findByPlanIdOrderByOrderIndexAsc(planId);
            if (items.isEmpty()) return;
            long done = items.stream().filter(i -> "COMPLETED".equals(i.getStatus())).count();
            int pct = (int) Math.round((done * 100.0) / items.size());
            goalRepo.findById(plan.getGoalId()).ifPresent(g -> {
                g.setProgressPct(pct);
                if (pct >= 100) g.setStatus("COMPLETED");
                goalRepo.save(g);
            });
        });
    }

    private LearningPlan buildPlanForGoal(
            LearningGoal goal,
            int version,
            Set<String> alreadyCompletedConceptIds,
            String rationale) {
        String dom = goal.getTargetDomain() != null && !goal.getTargetDomain().isBlank() && !"ALL".equalsIgnoreCase(goal.getTargetDomain())
                ? goal.getTargetDomain().trim()
                : "";

        Collection<Map<String, Object>> rows = neo4jClient.query("""
                MATCH (c:Concept)
                WHERE $dom = '' OR toLower(coalesce(c.domain, 'General')) CONTAINS toLower($dom)
                OPTIONAL MATCH p = (pre:Concept)-[:PREREQUISITE_OF*1..6]->(c)
                WITH c, max(coalesce(length(p), 0)) AS topoDepth
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(c)
                RETURN c.id AS id,
                       c.name AS name,
                       coalesce(c.domain, 'General') AS domain,
                       coalesce(c.estimatedMinutes, 15) AS estimatedMinutes,
                       coalesce(c.downstreamUnlockCount, 0) AS unlockCount,
                       topoDepth,
                       coalesce(s.pMastery, CASE WHEN $uid = 'default-user' AND c.masteryStatus = 'MASTERED' THEN 0.90 ELSE 0.20 END) AS pMastery,
                       coalesce(s.stability, 1.0) AS stability,
                       s.lastReviewedAt AS lastReviewedAt
                ORDER BY topoDepth ASC, unlockCount DESC, c.name ASC
                LIMIT 25
                """)
                .bind(dom).to("dom")
                .bind(goal.getUserId()).to("uid")
                .fetch()
                .all();

        int horizonDays = goal.getTargetDate() != null
                ? (int) Math.max(1, Math.min(30, ChronoUnit.DAYS.between(LocalDate.now(), goal.getTargetDate())))
                : 7;
        int dailyBudget = Math.max(15, goal.getDailyStudyMinutes());

        LearningPlan plan = new LearningPlan();
        plan.setGoalId(goal.getId());
        plan.setUserId(goal.getUserId());
        plan.setVersion(version);
        plan.setStatus("DRAFT");
        plan.setRationale(rationale);
        plan = planRepo.save(plan);

        List<LearningPlanItem> items = new ArrayList<>();
        int curDay = 1;
        int dayMinutesUsed = 0;
        int totalMin = 0;
        int order = 1;

        for (Map<String, Object> r : rows) {
            String cid = String.valueOf(r.get("id"));
            String cname = String.valueOf(r.get("name"));
            double pM = ((Number) r.get("pMastery")).doubleValue();
            double stab = ((Number) r.get("stability")).doubleValue();
            String lastRev = r.get("lastReviewedAt") != null ? String.valueOf(r.get("lastReviewedAt")) : null;
            double ret = CognitiveStateService.computeRetrievability(stab, lastRev);
            int estMin = Math.max(10, ((Number) r.get("estimatedMinutes")).intValue());
            int depth = ((Number) r.get("topoDepth")).intValue();

            if (alreadyCompletedConceptIds.contains(cid) || (pM >= 0.85 && ret >= 0.85)) {
                continue;
            }

            if (dayMinutesUsed + estMin > dailyBudget && curDay < horizonDays) {
                curDay++;
                dayMinutesUsed = 0;
            }
            dayMinutesUsed += estMin;
            totalMin += estMin;

            String actionType = (pM >= 0.70 && ret < 0.85) ? "TARGETED_REVISION"
                    : (depth == 0 ? "TARGETED_EXPLANATION" : "ADAPTIVE_ASSESSMENT");

            LearningPlanItem item = new LearningPlanItem();
            item.setPlanId(plan.getId());
            item.setConceptId(cid);
            item.setConceptName(cname);
            item.setOrderIndex(order++);
            item.setScheduledDay(curDay);
            item.setActionType(actionType);
            item.setEstimatedMinutes(estMin);
            item.setStatus("PENDING");
            item.setRationale(String.format("Depth %d • Mastery %d%% • Ret %d%%", depth, Math.round(pM * 100), Math.round(ret * 100)));
            items.add(item);
        }

        itemRepo.saveAll(items);
        plan.setTotalEstimatedMinutes(totalMin);
        return planRepo.save(plan);
    }

    public List<Map<String, Object>> listGoalsWithPlans(String userId) {
        List<LearningGoal> goals = goalRepo.findByUserIdOrderByCreatedAtDesc(userId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (LearningGoal g : goals) {
            LearningPlan plan = planRepo.findFirstByGoalIdOrderByVersionDesc(g.getId()).orElse(null);
            out.add(assembleGoalView(g, plan));
        }
        return out;
    }

    public Map<String, Object> assembleGoalView(LearningGoal goal, LearningPlan plan) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("goal", goal);
        out.put("plan", plan);
        out.put("items", plan != null ? itemRepo.findByPlanIdOrderByOrderIndexAsc(plan.getId()) : List.of());
        return out;
    }
}
