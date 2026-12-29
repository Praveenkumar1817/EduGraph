package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.intelligence.domain.*;
import com.project.knowledgegraph.intelligence.repository.*;
import com.project.knowledgegraph.learning.service.GapDiagnosisService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Module G: Durable Long-Running Learning Workflow Engine.
 * Manages persistent, recoverable, auditable multi-step workflows in PostgreSQL.
 */
@Service
public class LearningWorkflowEngine {

    private final LearningWorkflowRepository workflowRepo;
    private final WorkflowStepExecutionRepository stepRepo;
    private final KnowledgeDiagnosisRepository diagnosisRepo;
    private final LearningPlanItemRepository planItemRepo;
    private final GapDiagnosisService gapDiagnosisService;
    private final GoalAndPlanningEngine planningEngine;
    private final LearningInterventionEngine interventionEngine;
    private final ProgressEvaluationEngine evaluationEngine;

    public LearningWorkflowEngine(
            LearningWorkflowRepository workflowRepo,
            WorkflowStepExecutionRepository stepRepo,
            KnowledgeDiagnosisRepository diagnosisRepo,
            LearningPlanItemRepository planItemRepo,
            GapDiagnosisService gapDiagnosisService,
            GoalAndPlanningEngine planningEngine,
            LearningInterventionEngine interventionEngine,
            ProgressEvaluationEngine evaluationEngine) {
        this.workflowRepo = workflowRepo;
        this.stepRepo = stepRepo;
        this.diagnosisRepo = diagnosisRepo;
        this.planItemRepo = planItemRepo;
        this.gapDiagnosisService = gapDiagnosisService;
        this.planningEngine = planningEngine;
        this.interventionEngine = interventionEngine;
        this.evaluationEngine = evaluationEngine;
    }

    @Transactional
    public Map<String, Object> startGoalWorkflow(
            String userId,
            String title,
            String description,
            String targetDomain,
            LocalDate targetDate,
            int dailyStudyMinutes,
            String idempotencyKey) {

        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<LearningWorkflow> existing = workflowRepo.findByUserIdAndIdempotencyKey(userId, idempotencyKey.trim());
            if (existing.isPresent()) {
                return getWorkflowView(existing.get());
            }
        }

        LearningWorkflow wf = new LearningWorkflow();
        wf.setUserId(userId);
        wf.setGoalId("PENDING");
        wf.setCurrentState("DIAGNOSING");
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            wf.setIdempotencyKey(idempotencyKey.trim());
        }
        wf = workflowRepo.save(wf);

        // Step 1: Diagnose knowledge gaps & persist in PostgreSQL
        WorkflowStepExecution diagStep = startStep(wf.getId(), "DIAGNOSE_KNOWLEDGE_GAPS", 1);
        try {
            List<Map<String, Object>> gaps = gapDiagnosisService.diagnoseTopGaps(userId);
            for (Map<String, Object> g : gaps) {
                KnowledgeDiagnosis kd = new KnowledgeDiagnosis();
                kd.setUserId(userId);
                kd.setConceptId(String.valueOf(g.get("conceptId")));
                kd.setConceptName(String.valueOf(g.get("conceptName")));
                kd.setSeverity(String.valueOf(g.get("severity")));
                kd.setDiagnosisMessage(String.valueOf(g.get("diagnosis")));
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> roots = (List<Map<String, Object>>) g.getOrDefault("rootCauses", List.of());
                kd.setRootCausesSummary(roots.stream().map(r -> String.valueOf(r.get("name"))).toList().toString());
                kd.setConfidence(0.82);
                kd.setEvidenceCount(roots.size() + 1);
                diagnosisRepo.save(kd);
            }
            finishStep(diagStep, "SUCCEEDED", "Diagnosed " + gaps.size() + " gap(s).");
        } catch (Exception e) {
            finishStep(diagStep, "FAILED", e.getMessage());
            wf.setCurrentState("FAILED");
            wf.setLastError(e.getMessage());
            wf.setRetryCount(wf.getRetryCount() + 1);
            workflowRepo.save(wf);
            return getWorkflowView(wf);
        }

        // Step 2: Generate Goal & Plan -> AWAITING_APPROVAL
        WorkflowStepExecution planStep = startStep(wf.getId(), "GENERATE_LEARNING_PLAN", 1);
        Map<String, Object> goalPlan = planningEngine.createGoalAndPlan(
                userId, title, description, targetDomain, targetDate, dailyStudyMinutes, "HIGH"
        );
        LearningGoal goal = (LearningGoal) goalPlan.get("goal");
        LearningPlan plan = (LearningPlan) goalPlan.get("plan");
        wf.setGoalId(goal.getId());
        wf.setPlanId(plan.getId());
        wf.setCurrentState("AWAITING_APPROVAL");
        wf = workflowRepo.save(wf);
        finishStep(planStep, "SUCCEEDED", "Generated Plan v" + plan.getVersion() + " awaiting student approval.");

        return getWorkflowView(wf);
    }

    @Transactional
    public Map<String, Object> approveAndStartSession(String workflowId, String userId) {
        LearningWorkflow wf = workflowRepo.findByIdAndUserId(workflowId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow not found"));

        if (!"AWAITING_APPROVAL".equals(wf.getCurrentState()) && !"PAUSED".equals(wf.getCurrentState())) {
            return getWorkflowView(wf);
        }

        WorkflowStepExecution appStep = startStep(wf.getId(), "HUMAN_APPROVAL_CHECKPOINT", 1);
        planningEngine.approvePlan(wf.getPlanId(), userId);
        wf.setCurrentState("ACTIVE");
        wf = workflowRepo.save(wf);
        finishStep(appStep, "SUCCEEDED", "Plan approved by student.");

        return triggerNextIntervention(wf);
    }

    @Transactional
    public Map<String, Object> submitAssessmentAndAdapt(
            String workflowId,
            String userId,
            String interventionId,
            double score) {
        LearningWorkflow wf = workflowRepo.findByIdAndUserId(workflowId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow not found"));

        wf.setCurrentState("EVALUATING");
        workflowRepo.save(wf);

        WorkflowStepExecution evalStep = startStep(wf.getId(), "EVALUATE_INTERVENTION", 1);
        Map<String, Object> evalResult = evaluationEngine.evaluateIntervention(interventionId, userId, score);
        InterventionOutcome outcome = (InterventionOutcome) evalResult.get("outcome");
        finishStep(evalStep, "SUCCEEDED", outcome.getEvaluationSummary());

        // Adapt plan if intervention failed
        if ("UNSUCCESSFUL".equals(outcome.getOutcomeStatus())) {
            wf.setCurrentState("ADAPTING");
            workflowRepo.save(wf);
            WorkflowStepExecution adaptStep = startStep(wf.getId(), "INCREMENTAL_REPLAN", 1);
            Map<String, Object> replanned = planningEngine.replanGoal(
                    wf.getGoalId(), userId, "Adapted after unsuccessful intervention on " + outcome.getConceptId()
            );
            LearningPlan newPlan = (LearningPlan) replanned.get("plan");
            wf.setPlanId(newPlan.getId());
            finishStep(adaptStep, "SUCCEEDED", "Replanned to v" + newPlan.getVersion());
        }

        Map<String, Object> nextView = triggerNextIntervention(wf);
        nextView.put("lastEvaluation", evalResult);
        return nextView;
    }

    private Map<String, Object> triggerNextIntervention(LearningWorkflow wf) {
        List<LearningPlanItem> items = planItemRepo.findByPlanIdOrderByOrderIndexAsc(wf.getPlanId());
        Optional<LearningPlanItem> nextOpt = items.stream()
                .filter(i -> "PENDING".equals(i.getStatus()) || "IN_PROGRESS".equals(i.getStatus()))
                .findFirst();

        if (nextOpt.isEmpty()) {
            wf.setCurrentState("COMPLETED");
            wf = workflowRepo.save(wf);
            return getWorkflowView(wf);
        }

        LearningPlanItem nextItem = nextOpt.get();
        nextItem.setStatus("IN_PROGRESS");
        planItemRepo.save(nextItem);

        WorkflowStepExecution execStep = startStep(wf.getId(), "EXECUTE_INTERVENTION:" + nextItem.getConceptName(), 1);
        Map<String, Object> interventionPayload = interventionEngine.executeIntervention(
                wf.getUserId(),
                nextItem.getConceptId(),
                nextItem.getActionType(),
                wf.getId(),
                nextItem.getId()
        );
        wf.setCurrentState("AWAITING_ASSESSMENT");
        wf = workflowRepo.save(wf);
        finishStep(execStep, "SUCCEEDED", "Executed intervention for " + nextItem.getConceptName());

        Map<String, Object> view = getWorkflowView(wf);
        view.put("activeSession", interventionPayload);
        return view;
    }

    @Transactional
    public Map<String, Object> transitionControl(String workflowId, String userId, String action) {
        LearningWorkflow wf = workflowRepo.findByIdAndUserId(workflowId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow not found"));
        switch (action.toUpperCase(Locale.ROOT)) {
            case "PAUSE" -> wf.setCurrentState("PAUSED");
            case "CANCEL" -> wf.setCurrentState("CANCELLED");
            case "RESUME" -> {
                wf.setCurrentState("ACTIVE");
                workflowRepo.save(wf);
                return triggerNextIntervention(wf);
            }
            default -> throw new IllegalArgumentException("Unsupported workflow action: " + action);
        }
        wf = workflowRepo.save(wf);
        return getWorkflowView(wf);
    }

    public void requireOwnedWorkflow(String workflowId, String userId) {
        workflowRepo.findByIdAndUserId(workflowId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow not found"));
    }

    public List<Map<String, Object>> listWorkflows(String userId) {
        return workflowRepo.findByUserIdOrderByUpdatedAtDesc(userId).stream()
                .map(this::getWorkflowView)
                .toList();
    }

    public Map<String, Object> getWorkflowView(LearningWorkflow wf) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("workflow", wf);
        view.put("steps", stepRepo.findByWorkflowIdOrderByStartedAtAsc(wf.getId()));
        view.put("planItems", wf.getPlanId() != null
                ? planItemRepo.findByPlanIdOrderByOrderIndexAsc(wf.getPlanId())
                : List.of());
        return view;
    }

    private WorkflowStepExecution startStep(String workflowId, String stepName, int attempt) {
        WorkflowStepExecution step = new WorkflowStepExecution();
        step.setWorkflowId(workflowId);
        step.setStepName(stepName);
        step.setStatus("STARTED");
        step.setAttemptNumber(attempt);
        return stepRepo.save(step);
    }

    private void finishStep(WorkflowStepExecution step, String status, String details) {
        step.setStatus(status);
        step.setDetails(details);
        step.setFinishedAt(Instant.now());
        stepRepo.save(step);
    }
}
