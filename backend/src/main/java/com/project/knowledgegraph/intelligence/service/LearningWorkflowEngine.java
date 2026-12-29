package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.intelligence.domain.*;
import com.project.knowledgegraph.intelligence.repository.*;
import com.project.knowledgegraph.learning.service.AssessmentSubmission;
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

    /** The audit step that proves the student approved the plan. Unlike the state, it survives pausing and replanning. */
    static final String APPROVAL_STEP = "HUMAN_APPROVAL_CHECKPOINT";

    private static final Set<String> FINAL_STATES = Set.of("COMPLETED", "CANCELLED", "FAILED");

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
            List<String> targetConceptIds,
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
            List<Map<String, Object>> gaps = gapDiagnosisService.diagnoseGoalGaps(userId, targetDomain, targetConceptIds);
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
                userId, title, description, targetDomain, targetDate, dailyStudyMinutes, "HIGH", targetConceptIds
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
            if (FINAL_STATES.contains(wf.getCurrentState()) || !isApproved(wf.getId())) {
                throw new ConflictException("Cannot approve a workflow in state " + wf.getCurrentState());
            }
            return getWorkflowView(wf); // approved and running already
        }

        WorkflowStepExecution appStep = startStep(wf.getId(), APPROVAL_STEP, 1);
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
            AssessmentSubmission submission) {
        LearningWorkflow wf = workflowRepo.findByIdAndUserId(workflowId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow not found"));

        if (!"AWAITING_ASSESSMENT".equals(wf.getCurrentState())) {
            throw new ConflictException("Workflow in state " + wf.getCurrentState() + " is not awaiting an assessment");
        }

        wf.setCurrentState("EVALUATING");
        workflowRepo.save(wf);

        WorkflowStepExecution evalStep = startStep(wf.getId(), "EVALUATE_INTERVENTION", 1);
        Map<String, Object> evalResult = evaluationEngine.evaluateIntervention(interventionId, workflowId, userId, submission);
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
        requireApproved(wf);
        List<LearningPlanItem> items = planItemRepo.findByPlanIdOrderByOrderIndexAsc(wf.getPlanId());
        Optional<LearningPlanItem> nextOpt = items.stream()
                // Over-capacity items sort last, so they are only offered once everything scheduled is done.
                .filter(i -> List.of("PENDING", "IN_PROGRESS", GoalAndPlanningEngine.UNSCHEDULED).contains(i.getStatus()))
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
        String state = wf.getCurrentState();
        switch (action.toUpperCase(Locale.ROOT)) {
            case "PAUSE" -> {
                if (!Set.of("AWAITING_APPROVAL", "ACTIVE", "AWAITING_ASSESSMENT").contains(state)) {
                    throw new ConflictException("Cannot pause a workflow in state " + state);
                }
                wf.setCurrentState("PAUSED");
            }
            case "CANCEL" -> {
                if (Set.of("COMPLETED", "CANCELLED").contains(state)) {
                    throw new ConflictException("Cannot cancel a workflow in state " + state);
                }
                wf.setCurrentState("CANCELLED");
            }
            case "RESUME" -> {
                requireApproved(wf);
                if (!"PAUSED".equals(state)) {
                    throw new ConflictException("Cannot resume a workflow in state " + state);
                }
                wf.setCurrentState("ACTIVE");
                workflowRepo.save(wf);
                return triggerNextIntervention(wf);
            }
            default -> throw new IllegalArgumentException("Unsupported workflow action: " + action);
        }
        wf = workflowRepo.save(wf);
        return getWorkflowView(wf);
    }

    /** Sessions may only be executed for the caller's own, approved and unfinished workflow. */
    public void requireExecutableWorkflow(String workflowId, String userId) {
        LearningWorkflow wf = workflowRepo.findByIdAndUserId(workflowId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow not found"));
        requireApproved(wf);
        if (!Set.of("ACTIVE", "AWAITING_ASSESSMENT").contains(wf.getCurrentState())) {
            throw new ConflictException("Cannot execute a session for a workflow in state " + wf.getCurrentState());
        }
    }

    private void requireApproved(LearningWorkflow wf) {
        if (!isApproved(wf.getId())) {
            throw new ConflictException("The learning plan has to be approved first");
        }
    }

    private boolean isApproved(String workflowId) {
        return isApproved(stepRepo.findByWorkflowIdOrderByStartedAtAsc(workflowId));
    }

    private static boolean isApproved(List<WorkflowStepExecution> steps) {
        return steps.stream().anyMatch(s -> APPROVAL_STEP.equals(s.getStepName()) && "SUCCEEDED".equals(s.getStatus()));
    }

    public List<Map<String, Object>> listWorkflows(String userId) {
        return workflowRepo.findByUserIdOrderByUpdatedAtDesc(userId).stream()
                .map(this::getWorkflowView)
                .toList();
    }

    public Map<String, Object> getWorkflowView(LearningWorkflow wf) {
        List<WorkflowStepExecution> steps = stepRepo.findByWorkflowIdOrderByStartedAtAsc(wf.getId());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("workflow", wf);
        view.put("approved", isApproved(steps));
        view.put("steps", steps);
        view.put("planItems", wf.getPlanId() != null
                ? planItemRepo.findByPlanIdOrderByOrderIndexAsc(wf.getPlanId())
                : List.of());
        return view;
    }

    private WorkflowStepExecution startStep(String workflowId, String stepName, int attempt) {
        WorkflowStepExecution step = new WorkflowStepExecution();
        step.setWorkflowId(workflowId);
        step.setStepName(stepName.length() > 80 ? stepName.substring(0, 80) : stepName); // column length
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
