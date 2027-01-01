package com.project.knowledgegraph.intelligence.controller;

import com.project.knowledgegraph.intelligence.repository.KnowledgeDiagnosisRepository;
import com.project.knowledgegraph.intelligence.service.*;
import com.project.knowledgegraph.learning.service.AssessmentSubmission;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/intelligence")
@CrossOrigin(origins = "*")
public class AutonomousIntelligenceController {

    private final UserContextResolver userResolver;
    private final LearningContextManager contextManager;
    private final LearningStrategyEngine strategyEngine;
    private final GoalAndPlanningEngine planningEngine;
    private final LearningWorkflowEngine workflowEngine;
    private final LearningInterventionEngine interventionEngine;
    private final ProgressEvaluationEngine evaluationEngine;
    private final LearningMemoryService memoryService;
    private final KnowledgeDiagnosisRepository diagnosisRepo;

    public AutonomousIntelligenceController(
            UserContextResolver userResolver,
            LearningContextManager contextManager,
            LearningStrategyEngine strategyEngine,
            GoalAndPlanningEngine planningEngine,
            LearningWorkflowEngine workflowEngine,
            LearningInterventionEngine interventionEngine,
            ProgressEvaluationEngine evaluationEngine,
            LearningMemoryService memoryService,
            KnowledgeDiagnosisRepository diagnosisRepo) {
        this.userResolver = userResolver;
        this.contextManager = contextManager;
        this.strategyEngine = strategyEngine;
        this.planningEngine = planningEngine;
        this.workflowEngine = workflowEngine;
        this.interventionEngine = interventionEngine;
        this.evaluationEngine = evaluationEngine;
        this.memoryService = memoryService;
        this.diagnosisRepo = diagnosisRepo;
    }

    @GetMapping("/context")
    public Map<String, Object> getContext(@RequestHeader(value = "X-User-Id", required = false) String userId) {
        return contextManager.buildUnifiedContext(userResolver.resolveUserId(userId));
    }

    @GetMapping("/strategy")
    public Map<String, Object> getStrategy(
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @RequestParam(value = "persist", defaultValue = "false") boolean persist) {
        return strategyEngine.recommendNextAction(userResolver.resolveUserId(userId), persist);
    }

    @GetMapping("/goals")
    public List<Map<String, Object>> listGoals(@RequestHeader(value = "X-User-Id", required = false) String userId) {
        return planningEngine.listGoalsWithPlans(userResolver.resolveUserId(userId));
    }

    @PostMapping("/goals")
    public Map<String, Object> createGoal(
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @RequestBody Map<String, Object> payload) {
        String uid = userResolver.resolveUserId(userId);
        String title = String.valueOf(payload.getOrDefault("title", "Master Course Concepts"));
        String desc = payload.get("description") != null ? String.valueOf(payload.get("description")) : "";
        String domain = payload.get("targetDomain") != null ? String.valueOf(payload.get("targetDomain")) : "ALL";
        LocalDate targetDate = payload.get("targetDate") != null
                ? LocalDate.parse(String.valueOf(payload.get("targetDate")))
                : LocalDate.now().plusDays(7);
        int dailyMin = payload.get("dailyStudyMinutes") instanceof Number n ? n.intValue() : 60;
        String priority = payload.get("priority") != null ? String.valueOf(payload.get("priority")) : "HIGH";
        return planningEngine.createGoalAndPlan(uid, title, desc, domain, targetDate, dailyMin, priority, targetConceptIds(payload));
    }

    @PostMapping("/plans/{planId}/approve")
    public Map<String, Object> approvePlan(
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @PathVariable String planId) {
        return planningEngine.approvePlan(planId, userResolver.resolveUserId(userId));
    }

    @PostMapping("/goals/{goalId}/replan")
    public Map<String, Object> replanGoal(
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @PathVariable String goalId,
            @RequestBody(required = false) Map<String, String> payload) {
        String reason = payload != null ? payload.get("reason") : null;
        return planningEngine.replanGoal(goalId, userResolver.resolveUserId(userId), reason);
    }

    @GetMapping("/workflows")
    public List<Map<String, Object>> listWorkflows(@RequestHeader(value = "X-User-Id", required = false) String userId) {
        return workflowEngine.listWorkflows(userResolver.resolveUserId(userId));
    }

    @PostMapping("/workflows/start")
    public Map<String, Object> startWorkflow(
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @RequestBody Map<String, Object> payload) {
        String uid = userResolver.resolveUserId(userId);
        String title = String.valueOf(payload.getOrDefault("title", "Prepare for Exam"));
        String desc = payload.get("description") != null ? String.valueOf(payload.get("description")) : "";
        String domain = payload.get("targetDomain") != null ? String.valueOf(payload.get("targetDomain")) : "ALL";
        LocalDate targetDate = payload.get("targetDate") != null
                ? LocalDate.parse(String.valueOf(payload.get("targetDate")))
                : LocalDate.now().plusDays(7);
        int dailyMin = payload.get("dailyStudyMinutes") instanceof Number n ? n.intValue() : 120;
        String idemp = payload.get("idempotencyKey") != null ? String.valueOf(payload.get("idempotencyKey")) : null;
        return workflowEngine.startGoalWorkflow(uid, title, desc, domain, targetDate, dailyMin, targetConceptIds(payload), idemp);
    }

    @PostMapping("/workflows/{id}/approve")
    public Map<String, Object> approveWorkflow(
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @PathVariable String id) {
        return workflowEngine.approveAndStartSession(id, userResolver.resolveUserId(userId));
    }

    @PostMapping("/workflows/{id}/assess")
    public Map<String, Object> assessWorkflow(
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @PathVariable String id,
            @RequestBody Map<String, Object> payload) {
        String interventionId = String.valueOf(payload.get("interventionId"));
        return workflowEngine.submitAssessmentAndAdapt(
                id, userResolver.resolveUserId(userId), interventionId, AssessmentSubmission.from(payload));
    }

    @PostMapping("/workflows/{id}/{action}")
    public ResponseEntity<Map<String, Object>> controlWorkflow(
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @PathVariable String id,
            @PathVariable String action) {
        return ResponseEntity.ok(workflowEngine.transitionControl(id, userResolver.resolveUserId(userId), action));
    }

    @PostMapping("/interventions/execute")
    public Map<String, Object> executeIntervention(
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @RequestBody Map<String, String> payload) {
        String uid = userResolver.resolveUserId(userId);
        if (payload.get("workflowId") != null) workflowEngine.requireExecutableWorkflow(payload.get("workflowId"), uid);
        if (payload.get("planItemId") != null) planningEngine.requireExecutablePlanItem(payload.get("planItemId"), uid);
        return interventionEngine.executeIntervention(
                uid,
                payload.get("conceptId"),
                payload.get("interventionType"),
                payload.get("workflowId"),
                payload.get("planItemId")
        );
    }

    @PostMapping("/interventions/{id}/evaluate")
    public Map<String, Object> evaluateIntervention(
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @PathVariable String id,
            @RequestBody Map<String, Object> payload) {
        return evaluationEngine.evaluateIntervention(
                id, null, userResolver.resolveUserId(userId), AssessmentSubmission.from(payload));
    }

    @GetMapping("/interventions")
    public List<Map<String, Object>> listInterventionsAndOutcomes(@RequestHeader(value = "X-User-Id", required = false) String userId) {
        String uid = userResolver.resolveUserId(userId);
        return interventionEngine.getInterventions(uid).stream().map(i -> {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("intervention", i);
            m.put("outcomes", evaluationEngine.getOutcomes(uid).stream()
                    .filter(o -> o.getInterventionId().equals(i.getId()))
                    .toList());
            return m;
        }).toList();
    }

    /** Optional list of concept ids a goal aims at, in addition to its domain. */
    private static List<String> targetConceptIds(Map<String, Object> payload) {
        Object value = payload.get("targetConceptIds");
        if (value == null) return List.of();
        if (!(value instanceof List<?> ids) || !ids.stream().allMatch(
                id -> id instanceof String s && !s.isBlank() && !s.contains(","))) { // stored comma-separated
            throw new IllegalArgumentException("targetConceptIds must be a list of concept ids");
        }
        return ids.stream().map(id -> ((String) id).trim()).distinct().toList();
    }

    @GetMapping("/memory")
    public Object getMemory(@RequestHeader(value = "X-User-Id", required = false) String userId) {
        return memoryService.getMemories(userResolver.resolveUserId(userId));
    }

    @GetMapping("/diagnoses")
    public Object getDiagnoses(@RequestHeader(value = "X-User-Id", required = false) String userId) {
        String uid = userResolver.resolveUserId(userId);
        var stored = diagnosisRepo.findByUserIdOrderByDiagnosedAtDesc(uid);
        if (stored.isEmpty()) return stored;

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> liveConcepts = (List<Map<String, Object>>) contextManager.buildUnifiedContext(uid).get("concepts");
        Map<String, Map<String, Object>> byId = new java.util.HashMap<>();
        Map<String, Integer> masteryByName = new java.util.HashMap<>();
        if (liveConcepts != null) {
            for (Map<String, Object> c : liveConcepts) {
                byId.put(String.valueOf(c.get("id")), c);
                if (c.get("name") != null && c.get("masteryPct") instanceof Number mn) {
                    masteryByName.put(String.valueOf(c.get("name")), mn.intValue());
                }
            }
        }

        return stored.stream().map(d -> {
            Map<String, Object> live = byId.get(d.getConceptId());
            if (live == null) return d;
            int livePct = live.get("masteryPct") instanceof Number n ? n.intValue() : -1;
            String kState = String.valueOf(live.getOrDefault("knowledgeState", ""));
            if (livePct < 0) return d;

            Map<String, Object> out = new java.util.LinkedHashMap<>();
            out.put("id", d.getId());
            out.put("userId", d.getUserId());
            out.put("conceptId", d.getConceptId());
            out.put("conceptName", d.getConceptName());
            out.put("severity", "MASTERED".equals(kState) ? "COMPLETED"
                    : (livePct >= 75 ? "MODERATE" : d.getSeverity()));
            String msg = d.getDiagnosisMessage();
            if (livePct >= 75) {
                msg = "Your " + d.getConceptName() + " understanding is now at " + livePct + "% mastery ("
                        + ("MASTERED".equals(kState) ? "Mastered" : "Developing") + ").";
            } else {
                msg = msg.replaceFirst(
                        java.util.regex.Pattern.quote(d.getConceptName()) + "\\s+understanding\\s*\\(\\d+%\\)",
                        java.util.regex.Matcher.quoteReplacement(d.getConceptName() + " understanding (" + livePct + "%)"));
                for (var entry : masteryByName.entrySet()) {
                    if (entry.getKey().equals(d.getConceptName())) continue;
                    msg = msg.replaceAll(
                            java.util.regex.Pattern.quote(entry.getKey()) + "\\s*\\(\\d+%\\)",
                            java.util.regex.Matcher.quoteReplacement(entry.getKey() + " (" + entry.getValue() + "%)"));
                }
            }
            out.put("diagnosisMessage", msg);
            out.put("rootCausesSummary", d.getRootCausesSummary());
            out.put("confidence", d.getConfidence());
            out.put("evidenceCount", d.getEvidenceCount());
            out.put("diagnosedAt", d.getDiagnosedAt());
            out.put("currentMasteryPct", livePct);
            return out;
        }).toList();
    }
}
