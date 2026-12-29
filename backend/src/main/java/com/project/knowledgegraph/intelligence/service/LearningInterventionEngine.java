package com.project.knowledgegraph.intelligence.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.knowledgegraph.intelligence.domain.InterventionOutcome;
import com.project.knowledgegraph.intelligence.domain.LearningIntervention;
import com.project.knowledgegraph.intelligence.repository.InterventionOutcomeRepository;
import com.project.knowledgegraph.intelligence.repository.LearningInterventionRepository;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.learning.service.AnswerKey;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import com.project.knowledgegraph.learning.service.LearningService;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Module E: Autonomous Learning Intervention Engine.
 * Executes grounded explanations, adaptive assessments, targeted revision,
 * and switches to alternative strategies on repeated failure.
 */
@Service
public class LearningInterventionEngine {

    private final Neo4jClient neo4jClient;
    private final LearningService learningService;
    private final LearningInterventionRepository interventionRepo;
    private final InterventionOutcomeRepository outcomeRepo;
    private final ObjectMapper objectMapper;

    public LearningInterventionEngine(
            Neo4jClient neo4jClient,
            LearningService learningService,
            LearningInterventionRepository interventionRepo,
            InterventionOutcomeRepository outcomeRepo,
            ObjectMapper objectMapper) {
        this.neo4jClient = neo4jClient;
        this.learningService = learningService;
        this.interventionRepo = interventionRepo;
        this.outcomeRepo = outcomeRepo;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> executeIntervention(
            String userId,
            String conceptId,
            String requestedType,
            String workflowId,
            String planItemId) {

        Map<String, Object> conceptRow = neo4jClient.query("""
                MATCH (c:Concept {id: $cid})
                OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(c)
                RETURN c.id AS id,
                       c.name AS name,
                       coalesce(c.domain, 'General') AS domain,
                       coalesce(c.description, '') AS description,
                       coalesce(s.pMastery, CASE WHEN $uid = 'default-user' AND c.masteryStatus = 'MASTERED' THEN 0.90 ELSE 0.20 END) AS pMastery,
                       coalesce(s.stability, 1.0) AS stability,
                       s.lastReviewedAt AS lastReviewedAt
                """)
                .bind(conceptId).to("cid")
                .bind(userId).to("uid")
                .fetch()
                .one()
                .orElseThrow(() -> new ResourceNotFoundException("Concept not found: " + conceptId));

        String cname = String.valueOf(conceptRow.get("name"));
        String domain = String.valueOf(conceptRow.get("domain"));
        double baseMastery = ((Number) conceptRow.get("pMastery")).doubleValue();
        double stab = ((Number) conceptRow.get("stability")).doubleValue();
        String lastRev = conceptRow.get("lastReviewedAt") != null ? String.valueOf(conceptRow.get("lastReviewedAt")) : null;
        double baseRet = CognitiveStateService.computeRetrievability(stab, lastRev);

        // Check if previous intervention on this concept failed -> switch to ALTERNATIVE_EXPLANATION
        List<LearningIntervention> prior = interventionRepo.findByUserIdAndConceptIdOrderByCreatedAtDesc(userId, conceptId);
        boolean hadFailure = false;
        for (LearningIntervention prev : prior) {
            List<InterventionOutcome> outs = outcomeRepo.findByInterventionId(prev.getId());
            if (outs.stream().anyMatch(o -> "UNSUCCESSFUL".equals(o.getOutcomeStatus()))) {
                hadFailure = true;
                break;
            }
        }

        String finalType = hadFailure ? "ALTERNATIVE_EXPLANATION"
                : (requestedType != null && !requestedType.isBlank() ? requestedType : "TARGETED_EXPLANATION");

        String query = switch (finalType) {
            case "ALTERNATIVE_EXPLANATION" -> "Practical examples and simplified prerequisite intuition for " + cname;
            case "TARGETED_REVISION" -> "Key formulas, definitions, and review summary for " + cname;
            default -> "Explain " + cname + " with core concepts";
        };

        Map<String, Object> rag = learningService.hybridSearch(query, domain);
        String groundedAnswer = rag.get("answer") != null ? String.valueOf(rag.get("answer")) : "";
        if (groundedAnswer.isBlank()) {
            groundedAnswer = String.valueOf(conceptRow.get("description"));
        }

        Map<String, Object> quiz = learningService.generateConceptMicroQuiz(conceptId);

        LearningIntervention intervention = new LearningIntervention();
        intervention.setUserId(userId);
        intervention.setWorkflowId(workflowId);
        intervention.setPlanItemId(planItemId);
        intervention.setConceptId(conceptId);
        intervention.setConceptName(cname);
        intervention.setInterventionType(finalType);
        intervention.setObjective(String.format(
                "Improve mastery of %s from %d%% to >= 85%% via %s and follow-up assessment.",
                cname, Math.round(baseMastery * 100), finalType.replace('_', ' ').toLowerCase(Locale.ROOT)
        ));
        intervention.setStrategyReason(hadFailure
                ? "Previous intervention was unsuccessful; switched to example-based alternative strategy."
                : "Selected grounded " + finalType + " aligned with current BKT/FSRS state.");
        intervention.setContentSummary(groundedAnswer);
        intervention.setCitationsJson(toJson(rag.getOrDefault("citations", List.of())));
        intervention.setAnswerKeyJson(AnswerKey.ofQuiz(quiz).toJson());
        intervention.setBaselineMastery(baseMastery);
        intervention.setBaselineRetrievability(baseRet);
        intervention.setStatus("EXECUTED");
        intervention.setExecutedAt(Instant.now());
        intervention = interventionRepo.save(intervention);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("intervention", intervention);
        out.put("explanation", groundedAnswer);
        out.put("citations", rag.getOrDefault("citations", List.of()));
        out.put("passages", rag.getOrDefault("results", List.of()));
        out.put("assessment", quiz);
        return out;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize citations", e);
        }
    }

    public List<LearningIntervention> getInterventions(String userId) {
        return interventionRepo.findByUserIdOrderByCreatedAtDesc(userId);
    }
}
