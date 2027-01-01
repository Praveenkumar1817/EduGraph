package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.DomainMatcher;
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

    /** Status of plan items that do not fit into the study time left before the deadline (scheduledDay 0). */
    static final String UNSCHEDULED = "UNSCHEDULED";

    private static final int MAX_HORIZON_DAYS = 365;

    private record PlannedConcept(String id, String name, int minutes, String actionType, String rationale) {}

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
            String priority,
            List<String> targetConceptIds) {
        requireKnownConcepts(targetConceptIds);

        LearningGoal goal = new LearningGoal();
        goal.setUserId(userId);
        goal.setTitle(title);
        goal.setDescription(description);
        goal.setTargetDomain(targetDomain);
        goal.setTargetConceptIdsCsv(targetConceptIds.isEmpty() ? null : String.join(",", targetConceptIds));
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

        // Each version lists only what was still open, so completed work has to be collected from all of them.
        List<LearningPlan> previousPlans = planRepo.findByGoalIdOrderByVersionDesc(goalId);
        Set<String> completedConceptIds = new HashSet<>();
        for (LearningPlan previous : previousPlans) {
            for (LearningPlanItem it : itemRepo.findByPlanIdOrderByOrderIndexAsc(previous.getId())) {
                if ("COMPLETED".equals(it.getStatus())) {
                    completedConceptIds.add(it.getConceptId());
                }
            }
        }
        // Replanning adapts an approved plan; it does not approve one the student has not accepted yet.
        boolean approved = previousPlans.stream().anyMatch(p -> "APPROVED".equals(p.getStatus()));
        int nextVersion = 1;
        if (!previousPlans.isEmpty()) {
            LearningPlan prev = previousPlans.get(0);
            nextVersion = prev.getVersion() + 1;
            prev.setStatus("SUPERSEDED");
            planRepo.save(prev);
        }

        String rationale = "Incremental replan (v" + nextVersion + "): "
                + (reason != null && !reason.isBlank() ? reason : "Adapted to latest BKT/FSRS state and progress.");
        LearningPlan newPlan = buildPlanForGoal(goal, nextVersion, completedConceptIds, rationale);
        if (approved) {
            newPlan.setStatus("APPROVED");
            newPlan = planRepo.save(newPlan);
        }

        return assembleGoalView(goal, newPlan);
    }

    /** Completes the item's concept: the assessment covers the whole concept, so its other parts are done as well. */
    @Transactional
    public void markPlanItemCompleted(String planItemId) {
        itemRepo.findById(planItemId).ifPresent(item -> {
            List<LearningPlanItem> parts = itemRepo.findByPlanIdOrderByOrderIndexAsc(item.getPlanId()).stream()
                    .filter(i -> i.getConceptId().equals(item.getConceptId()) && !"COMPLETED".equals(i.getStatus()))
                    .toList();
            for (LearningPlanItem part : parts) {
                part.setStatus("COMPLETED");
                part.setCompletedAt(Instant.now());
            }
            itemRepo.saveAll(parts);
            refreshGoalProgress(item.getPlanId());
        });
    }

    /**
     * Rejects plan items that belong to another user (or do not exist) with the same 404, and items of a plan
     * the student has not approved.
     */
    public void requireExecutablePlanItem(String planItemId, String userId) {
        LearningPlan plan = itemRepo.findById(planItemId)
                .flatMap(item -> planRepo.findByIdAndUserId(item.getPlanId(), userId))
                .orElseThrow(() -> new ResourceNotFoundException("Plan item not found"));
        if (!"APPROVED".equals(plan.getStatus())) {
            throw new ConflictException("The learning plan is not approved (status " + plan.getStatus() + ")");
        }
    }

    private void requireKnownConcepts(List<String> conceptIds) {
        if (conceptIds.isEmpty()) return;
        Set<String> unknown = new LinkedHashSet<>(conceptIds);
        neo4jClient.query("MATCH (c:Concept) WHERE c.id IN $ids RETURN c.id AS id")
                .bind(conceptIds).to("ids")
                .fetch()
                .all()
                .forEach(row -> unknown.remove(String.valueOf(row.get("id"))));
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("Unknown target concepts: " + String.join(", ", unknown));
        }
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
        List<String> targetIds = goal.getTargetConceptIdsCsv() == null || goal.getTargetConceptIdsCsv().isBlank()
                ? List.of()
                : java.util.Arrays.stream(goal.getTargetConceptIdsCsv().split(","))
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .toList();

        Collection<Map<String, Object>> rows = neo4jClient.query("""
                MATCH (c:Concept)
                WHERE (size($targetIds) > 0 AND EXISTS { MATCH (c)-[:PREREQUISITE_OF*0..6]->(target:Concept) WHERE target.id IN $targetIds })
                   OR (size($targetIds) = 0 AND ($domainPattern = '' OR coalesce(c.domain, 'General') =~ $domainPattern))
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
                .bind(DomainMatcher.pattern(goal.getTargetDomain())).to("domainPattern")
                .bind(targetIds).to("targetIds")
                .bind(goal.getUserId()).to("uid")
                .fetch()
                .all();

        int horizonDays = goal.getTargetDate() != null
                ? (int) Math.max(1, Math.min(MAX_HORIZON_DAYS, ChronoUnit.DAYS.between(LocalDate.now(), goal.getTargetDate())))
                : 7;
        int dailyBudget = Math.max(15, goal.getDailyStudyMinutes());

        LearningPlan plan = new LearningPlan();
        plan.setGoalId(goal.getId());
        plan.setUserId(goal.getUserId());
        plan.setVersion(version);
        plan.setStatus("DRAFT");
        plan.setRationale(rationale);
        plan = planRepo.save(plan);

        List<PlannedConcept> concepts = new ArrayList<>();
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

            String actionType = (pM >= 0.70 && ret < 0.85) ? "TARGETED_REVISION"
                    : (depth == 0 ? "TARGETED_EXPLANATION" : "ADAPTIVE_ASSESSMENT");

            concepts.add(new PlannedConcept(cid, cname, estMin, actionType,
                    String.format("Depth %d • Mastery %d%% • Ret %d%%", depth, Math.round(pM * 100), Math.round(ret * 100))));
        }

        List<LearningPlanItem> items = new ArrayList<>();
        int totalMin = 0;
        int unscheduledMin = 0;
        for (StudyPlanScheduler.StudyBlock block : StudyPlanScheduler.schedule(
                concepts.stream().map(PlannedConcept::minutes).toList(), horizonDays, dailyBudget)) {
            PlannedConcept concept = concepts.get(block.conceptIndex());
            totalMin += block.minutes();
            if (!block.scheduled()) unscheduledMin += block.minutes();

            LearningPlanItem item = new LearningPlanItem();
            item.setPlanId(plan.getId());
            item.setConceptId(concept.id());
            item.setConceptName(block.partCount() > 1
                    ? concept.name() + " (Part " + block.part() + "/" + block.partCount() + ")"
                    : concept.name());
            item.setOrderIndex(items.size() + 1);
            item.setScheduledDay(block.day());
            item.setActionType(concept.actionType());
            item.setEstimatedMinutes(block.minutes());
            item.setStatus(block.scheduled() ? "PENDING" : UNSCHEDULED);
            item.setRationale(block.scheduled()
                    ? concept.rationale()
                    : "Over capacity: does not fit before the deadline • " + concept.rationale());
            items.add(item);
        }

        itemRepo.saveAll(items);
        plan.setTotalEstimatedMinutes(totalMin);
        if (unscheduledMin > 0) {
            plan.setRationale(rationale + String.format(
                    " Over capacity: %d min needed, %d min available before the deadline, %d min unscheduled.",
                    totalMin, horizonDays * dailyBudget, unscheduledMin));
        }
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
