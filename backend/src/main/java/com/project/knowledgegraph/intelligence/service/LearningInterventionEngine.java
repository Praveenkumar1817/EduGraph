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
import com.project.knowledgegraph.learning.service.StudyGuideService;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final StudyGuideService studyGuideService;

    public LearningInterventionEngine(
            Neo4jClient neo4jClient,
            LearningService learningService,
            LearningInterventionRepository interventionRepo,
            InterventionOutcomeRepository outcomeRepo,
            ObjectMapper objectMapper) {
        this(neo4jClient, learningService, interventionRepo, outcomeRepo, objectMapper, null);
    }

    @Autowired
    public LearningInterventionEngine(
            Neo4jClient neo4jClient,
            LearningService learningService,
            LearningInterventionRepository interventionRepo,
            InterventionOutcomeRepository outcomeRepo,
            ObjectMapper objectMapper,
            StudyGuideService studyGuideService) {
        this.neo4jClient = neo4jClient;
        this.learningService = learningService;
        this.interventionRepo = interventionRepo;
        this.outcomeRepo = outcomeRepo;
        this.objectMapper = objectMapper;
        this.studyGuideService = studyGuideService;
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
            case "ALTERNATIVE_EXPLANATION" -> "What is " + cname + ", how does " + cname + " work, and what problems does it solve";
            case "TARGETED_REVISION" -> "Core definition, properties, and key principles of " + cname;
            default -> "What is " + cname + " and how does it work";
        };

        Map<String, Object> rag = learningService.hybridSearch(query, domain);
        String groundedAnswer = rag.get("answer") != null ? String.valueOf(rag.get("answer")) : "";
        String desc = conceptRow.get("description") != null ? String.valueOf(conceptRow.get("description")).trim() : "";
        boolean weakRag = !Boolean.TRUE.equals(rag.get("grounded"))
                || groundedAnswer.isBlank()
                || !groundedAnswer.toLowerCase(Locale.ROOT).contains(cname.toLowerCase(Locale.ROOT))
                || groundedAnswer.toLowerCase(Locale.ROOT).startsWith("examples include");
        if (weakRag) {
            List<Map<String, Object>> directPassages = SourcePassages.find(neo4jClient, conceptId, 4);
            if (!directPassages.isEmpty()) {
                for (Map<String, Object> dp : directPassages) {
                    String content = com.project.knowledgegraph.resource.service.PdfProcessingService.stripBoilerplate(
                            String.valueOf(dp.getOrDefault("content", "")));
                    for (String sent : content.split("(?<=[.!?])\\s+")) {
                        String st = sent.trim();
                        if (st.length() >= 35 && Character.isUpperCase(st.charAt(0))
                                && st.toLowerCase(Locale.ROOT).contains(cname.toLowerCase(Locale.ROOT))) {
                            groundedAnswer = st;
                            break;
                        }
                    }
                    if (!groundedAnswer.isBlank() && groundedAnswer.toLowerCase(Locale.ROOT).contains(cname.toLowerCase(Locale.ROOT))) {
                        break;
                    }
                }
            }
            if (!desc.isBlank() && (groundedAnswer.isBlank() || !groundedAnswer.toLowerCase(Locale.ROOT).contains(cname.toLowerCase(Locale.ROOT)))) {
                groundedAnswer = desc;
            } else if (!desc.isBlank() && !groundedAnswer.isBlank() && !groundedAnswer.contains(desc)) {
                groundedAnswer = desc + "\n\n" + groundedAnswer;
            }
        }

        Map<String, Object> quiz = learningService.generateConceptMicroQuiz(conceptId);
        if (AnswerKey.ofQuiz(quiz).questions().isEmpty()) {
            quiz = buildConceptFallbackQuiz(conceptId, cname, domain, String.valueOf(conceptRow.get("description")));
        }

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
        if (studyGuideService != null) {
            out.put("studyGuide", studyGuideService.buildStudyGuide(userId, conceptId));
        }
        return out;
    }

    private Map<String, Object> buildConceptFallbackQuiz(String conceptId, String conceptName, String domain, String description) {
        List<String> distractors = new ArrayList<>();
        for (Map<String, Object> row : neo4jClient.query("""
                MATCH (other:Concept)
                WHERE other.id <> $cid AND trim(coalesce(other.name, '')) <> ''
                RETURN other.name AS name
                ORDER BY CASE WHEN coalesce(other.domain, 'General') = $dom THEN 0 ELSE 1 END, other.name ASC
                LIMIT 3
                """)
                .bind(conceptId).to("cid")
                .bind(domain).to("dom")
                .fetch()
                .all()) {
            if (row.get("name") != null) {
                distractors.add(String.valueOf(row.get("name")));
            }
        }
        while (distractors.size() < 3) {
            distractors.add("Unrelated Concept " + (distractors.size() + 1));
        }

        int correctIdx = Math.abs(conceptName.hashCode()) % 4;
        List<String> options = new ArrayList<>(distractors);
        options.add(correctIdx, conceptName);

        String cleanDesc = (description != null && !description.isBlank())
                ? description.replaceAll("(?i)\\b" + java.util.regex.Pattern.quote(conceptName) + "\\b", "_____")
                : "a core topic in " + domain;

        Map<String, Object> question = new LinkedHashMap<>();
        question.put("question", "Which " + domain + " concept is described as: \"" + cleanDesc + "\"?");
        question.put("options", options);
        question.put("correctIndex", correctIdx);
        question.put("explanation", conceptName + ": " + (description != null && !description.isBlank() ? description : domain));

        Map<String, Object> quiz = new LinkedHashMap<>();
        quiz.put("conceptId", conceptId);
        quiz.put("conceptName", conceptName);
        quiz.put("questions", List.of(question));
        return quiz;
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
