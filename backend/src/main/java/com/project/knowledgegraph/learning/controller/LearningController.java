package com.project.knowledgegraph.learning.controller;

import com.project.knowledgegraph.learning.dto.ConceptStateDto;
import com.project.knowledgegraph.learning.service.DiagnosticAssessmentService;
import com.project.knowledgegraph.learning.service.GapDiagnosisService;
import com.project.knowledgegraph.learning.service.LearningService;
import com.project.knowledgegraph.learning.service.WhatIfSimulatorService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/learning")
@CrossOrigin(origins = "*")
public class LearningController {

    private final LearningService learningService;
    private final GapDiagnosisService gapDiagnosisService;
    private final WhatIfSimulatorService simulatorService;
    private final DiagnosticAssessmentService diagnosticService;

    public LearningController(
            LearningService learningService,
            GapDiagnosisService gapDiagnosisService,
            WhatIfSimulatorService simulatorService,
            DiagnosticAssessmentService diagnosticService) {
        this.learningService = learningService;
        this.gapDiagnosisService = gapDiagnosisService;
        this.simulatorService = simulatorService;
        this.diagnosticService = diagnosticService;
    }

    @GetMapping("/path/{targetConceptId}")
    public Map<String, Object> getLearningPath(
            @PathVariable String targetConceptId,
            @RequestParam(value = "userId", required = false) String userId,
            @RequestParam(value = "pruneMastered", defaultValue = "true") boolean pruneMastered,
            @RequestParam(value = "maxMinutes", required = false) Integer maxMinutes) {
        return learningService.getLearningPath(targetConceptId, userId, pruneMastered, maxMinutes);
    }

    @GetMapping("/recommendations")
    public List<Map<String, Object>> getRecommendations() {
        return learningService.getRecommendations();
    }

    @GetMapping("/search")
    public ResponseEntity<Map<String, Object>> hybridSearch(
            @RequestParam("q") String query,
            @RequestParam(value = "topic", required = false) String topic) {
        if (query == null || query.trim().isEmpty()) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(learningService.hybridSearch(query.trim(), topic));
    }

    @GetMapping("/cheat-sheet")
    public ResponseEntity<Map<String, Object>> getCheatSheet(@RequestParam("topic") String topic) {
        if (topic == null || topic.trim().isEmpty()) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(learningService.getTopicCheatSheet(topic.trim()));
    }

    @PostMapping("/behavior")
    public ResponseEntity<Void> recordBehavior(@RequestBody Map<String, String> payload) {
        learningService.recordBehavior(
                payload.get("actionType"),
                payload.get("targetId"),
                payload.get("targetName"),
                payload.get("queryText")
        );
        return ResponseEntity.ok().build();
    }

    @GetMapping("/behavior-recommendations")
    public Map<String, Object> getBehaviorRecommendations(
            @RequestParam(value = "userId", required = false) String userId) {
        return learningService.getBehaviorRecommendations(userId);
    }

    @GetMapping("/recommender-metrics")
    public Map<String, Object> getRecommenderMetrics(
            @RequestParam(value = "userId", required = false) String userId) {
        return learningService.getRecommenderMetrics(userId);
    }

    @GetMapping("/diagnose/{conceptId}")
    public Map<String, Object> diagnoseConcept(
            @PathVariable String conceptId,
            @RequestParam(value = "userId", required = false) String userId) {
        return gapDiagnosisService.diagnoseConcept(conceptId, userId);
    }

    @GetMapping("/diagnose")
    public List<Map<String, Object>> diagnoseTopGaps(
            @RequestParam(value = "userId", required = false) String userId) {
        return gapDiagnosisService.diagnoseTopGaps(userId);
    }

    @PostMapping("/simulate")
    public Map<String, Object> simulateLearning(@RequestBody Map<String, Object> payload) {
        String userId = payload.get("userId") != null ? String.valueOf(payload.get("userId")) : null;
        String strategy = payload.get("strategy") != null ? String.valueOf(payload.get("strategy")) : "ROOT_CAUSE_FIRST";
        int dailyMinutes = payload.get("dailyMinutes") instanceof Number n ? n.intValue() : 45;
        int horizonDays = payload.get("horizonDays") instanceof Number n ? n.intValue() : 14;
        String targetConceptId = payload.get("targetConceptId") != null ? String.valueOf(payload.get("targetConceptId")) : null;
        return simulatorService.simulate(userId, strategy, dailyMinutes, horizonDays, targetConceptId);
    }

    @PostMapping("/concepts/{id}/micro-quiz")
    public ResponseEntity<Map<String, Object>> generateMicroQuiz(@PathVariable("id") String conceptId) {
        return ResponseEntity.ok(learningService.generateConceptMicroQuiz(conceptId));
    }

    @PostMapping("/concepts/{id}/quiz-submit")
    public ResponseEntity<ConceptStateDto> submitMicroQuiz(
            @PathVariable("id") String conceptId,
            @RequestBody Map<String, Object> payload) {
        String userId = payload.get("userId") != null ? String.valueOf(payload.get("userId")) : null;
        double score = payload.get("score") instanceof Number n ? n.doubleValue() : 0.0;
        return ResponseEntity.ok(learningService.submitConceptQuiz(conceptId, userId, score));
    }

    @PostMapping("/concepts/{id}/verify-explanation")
    public ResponseEntity<Map<String, Object>> verifyExplanation(
            @PathVariable("id") String conceptId,
            @RequestBody Map<String, Object> payload) {
        String userId = payload.get("userId") != null ? String.valueOf(payload.get("userId")) : null;
        String explanation = payload.get("explanation") != null ? String.valueOf(payload.get("explanation")) : "";
        if (explanation.trim().length() < 3) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please enter at least a short sentence."));
        }
        return ResponseEntity.ok(diagnosticService.verifyStudentExplanation(conceptId, userId, explanation.trim()));
    }

    @PostMapping("/diagnostic-test/start")
    public Map<String, Object> startDiagnosticTest(@RequestBody(required = false) Map<String, Object> payload) {
        String userId = payload != null && payload.get("userId") != null ? String.valueOf(payload.get("userId")) : null;
        String domain = payload != null && payload.get("domain") != null ? String.valueOf(payload.get("domain")) : "ALL";
        return diagnosticService.startDiagnostic(userId, domain);
    }

    @PostMapping("/diagnostic-test/answer")
    public Map<String, Object> submitDiagnosticAnswer(@RequestBody Map<String, Object> payload) {
        String sessionId = String.valueOf(payload.get("sessionId"));
        boolean isCorrect = Boolean.TRUE.equals(payload.get("isCorrect"));
        return diagnosticService.submitDiagnosticAnswer(sessionId, isCorrect);
    }

    @GetMapping("/flashcards")
    public Map<String, Object> getFlashcards(@RequestParam(value = "topic", required = false) String topic) {
        return learningService.getFlashcardsAndQuiz(topic);
    }

    @PostMapping("/compare-notes")
    public ResponseEntity<Map<String, Object>> compareNotes(@RequestBody Map<String, String> payload) {
        String referenceId = payload.get("referenceId");
        String notesId = payload.get("notesId");
        if (referenceId == null || notesId == null || referenceId.equals(notesId)) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(learningService.compareNotes(referenceId, notesId));
    }
}
