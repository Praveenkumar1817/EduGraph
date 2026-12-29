package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.intelligence.domain.InterventionOutcome;
import com.project.knowledgegraph.intelligence.domain.LearningIntervention;
import com.project.knowledgegraph.intelligence.repository.InterventionOutcomeRepository;
import com.project.knowledgegraph.intelligence.repository.LearningInterventionRepository;
import com.project.knowledgegraph.learning.dto.ConceptStateDto;
import com.project.knowledgegraph.learning.service.AnswerKey;
import com.project.knowledgegraph.learning.service.AssessmentSubmission;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Module F: Closed-Loop Progress Evaluation Engine.
 * Compares post-intervention BKT+FSRS state against baseline to classify outcomes
 * and update persistent learning memory.
 */
@Service
public class ProgressEvaluationEngine {

    private final LearningInterventionRepository interventionRepo;
    private final InterventionOutcomeRepository outcomeRepo;
    private final CognitiveStateService cognitiveStateService;
    private final LearningMemoryService memoryService;
    private final GoalAndPlanningEngine planningEngine;

    public ProgressEvaluationEngine(
            LearningInterventionRepository interventionRepo,
            InterventionOutcomeRepository outcomeRepo,
            CognitiveStateService cognitiveStateService,
            LearningMemoryService memoryService,
            GoalAndPlanningEngine planningEngine) {
        this.interventionRepo = interventionRepo;
        this.outcomeRepo = outcomeRepo;
        this.cognitiveStateService = cognitiveStateService;
        this.memoryService = memoryService;
        this.planningEngine = planningEngine;
    }

    public static String classifyOutcome(double assessmentScore, double masteryDelta, double postMastery) {
        if ((assessmentScore >= 0.70 && masteryDelta > 0.02) || postMastery >= 0.85) {
            return "SUCCESSFUL";
        }
        if (assessmentScore >= 0.50 || masteryDelta > 0.0) {
            return "PARTIALLY_SUCCESSFUL";
        }
        if (assessmentScore < 0.50 && masteryDelta <= 0.0) {
            return "UNSUCCESSFUL";
        }
        return "INCONCLUSIVE";
    }

    /**
     * Grades an intervention's assessment, once.
     *
     * @param workflowId the workflow it is submitted through, null for a stand-alone session
     */
    @Transactional
    public Map<String, Object> evaluateIntervention(
            String interventionId, String workflowId, String userId, AssessmentSubmission submission) {
        LearningIntervention intervention = interventionRepo.findByIdAndUserId(interventionId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Intervention not found"));
        if (!Objects.equals(intervention.getWorkflowId(), workflowId)) {
            throw new ConflictException(intervention.getWorkflowId() == null
                    ? "This session is not part of the workflow"
                    : "This session must be assessed through its own workflow");
        }
        double assessmentScore = submission.grade(AnswerKey.fromJson(intervention.getAnswerKeyJson()));
        if (interventionRepo.claimForEvaluation(interventionId) == 0) {
            throw new ConflictException("This assessment was already submitted");
        }

        ConceptStateDto postState = cognitiveStateService.updateFromObservation(
                userId,
                intervention.getConceptId(),
                "QUIZ_ANSWER",
                assessmentScore
        );

        double postMastery = postState.pMastery();
        double postRet = postState.retrievabilityPct() / 100.0;
        double delta = Math.round((postMastery - intervention.getBaselineMastery()) * 1000.0) / 1000.0;
        String outcomeStatus = classifyOutcome(assessmentScore, delta, postMastery);

        String nextAction = switch (outcomeStatus) {
            case "SUCCESSFUL" -> "ADVANCE_TO_NEXT_CONCEPT";
            case "PARTIALLY_SUCCESSFUL" -> "PRACTICE_APPLICATION";
            case "UNSUCCESSFUL" -> "SWITCH_TO_ALTERNATIVE_INTERVENTION";
            default -> "COLLECT_MORE_EVIDENCE";
        };

        String summary = String.format(
                "Assessment %.0f%% | Mastery %d%% -> %d%% (%+.1f%%) | Outcome: %s",
                assessmentScore * 100,
                Math.round(intervention.getBaselineMastery() * 100),
                postState.masteryPct(),
                delta * 100,
                outcomeStatus
        );

        InterventionOutcome outcome = new InterventionOutcome();
        outcome.setInterventionId(intervention.getId());
        outcome.setUserId(userId);
        outcome.setConceptId(intervention.getConceptId());
        outcome.setPostMastery(postMastery);
        outcome.setPostRetrievability(postRet);
        outcome.setAssessmentScore(assessmentScore);
        outcome.setMasteryDelta(delta);
        outcome.setOutcomeStatus(outcomeStatus);
        outcome.setEvaluationSummary(summary);
        outcome.setNextActionRecommended(nextAction);
        outcome = outcomeRepo.save(outcome);

        intervention.setStatus("EVALUATED");
        interventionRepo.save(intervention);

        if ("SUCCESSFUL".equals(outcomeStatus) && intervention.getPlanItemId() != null) {
            planningEngine.markPlanItemCompleted(intervention.getPlanItemId());
        }

        boolean positive = "SUCCESSFUL".equals(outcomeStatus) || "PARTIALLY_SUCCESSFUL".equals(outcomeStatus);
        memoryService.recordEvidence(
                userId,
                intervention.getInterventionType() + ":" + intervention.getConceptId(),
                positive ? "EFFECTIVE_STRATEGY" : "STRUGGLE_PATTERN",
                intervention.getConceptId(),
                intervention.getInterventionType() + " on " + intervention.getConceptName() + " -> " + outcomeStatus,
                positive
        );

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("outcome", outcome);
        out.put("updatedState", postState);
        return out;
    }

    public List<InterventionOutcome> getOutcomes(String userId) {
        return outcomeRepo.findByUserIdOrderByEvaluatedAtDesc(userId);
    }
}
