package com.project.knowledgegraph.learning.controller;

import com.project.knowledgegraph.auth.CurrentUser;
import com.project.knowledgegraph.learning.dto.ConceptStateDto;
import com.project.knowledgegraph.learning.service.AssessmentAttemptService;
import com.project.knowledgegraph.learning.service.AssessmentSubmission;
import com.project.knowledgegraph.learning.service.DiagnosticAssessmentService;
import com.project.knowledgegraph.learning.service.GapDiagnosisService;
import com.project.knowledgegraph.learning.service.LearningService;
import com.project.knowledgegraph.learning.service.StudyGuideService;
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
    private final AssessmentAttemptService attemptService;
    private final StudyGuideService studyGuideService;
    private final CurrentUser currentUser;

    public LearningController(
            LearningService learningService,
            GapDiagnosisService gapDiagnosisService,
            WhatIfSimulatorService simulatorService,
            DiagnosticAssessmentService diagnosticService,
            AssessmentAttemptService attemptService,
            StudyGuideService studyGuideService,
            CurrentUser currentUser) {
        this.learningService = learningService;
        this.gapDiagnosisService = gapDiagnosisService;
        this.simulatorService = simulatorService;
        this.diagnosticService = diagnosticService;
        this.attemptService = attemptService;
        this.studyGuideService = studyGuideService;
        this.currentUser = currentUser;
    }

    @GetMapping("/path/{targetConceptId}")
    public Map<String, Object> getLearningPath(
            @PathVariable String targetConceptId,
            @RequestParam(value = "userId", required = false) String userId,
            @RequestParam(value = "pruneMastered", defaultValue = "true") boolean pruneMastered,
            @RequestParam(value = "maxMinutes", required = false) Integer maxMinutes) {
        return learningService.getLearningPath(targetConceptId, currentUser.id(userId), pruneMastered, maxMinutes);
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
    public ResponseEntity<Map<String, Object>> getCheatSheet(
            @RequestParam(value = "topic", required = false) String topic) {
        String normalized = (topic == null || topic.trim().isEmpty()) ? "ALL" : topic.trim();
        return ResponseEntity.ok(learningService.getTopicCheatSheet(normalized));
    }

    @PostMapping("/behavior")
    public ResponseEntity<Void> recordBehavior(@RequestBody Map<String, String> payload) {
        learningService.recordBehavior(
                currentUser.id(payload.get("userId")),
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
        return learningService.getBehaviorRecommendations(currentUser.id(userId));
    }

    @GetMapping("/recommender-metrics")
    public Map<String, Object> getRecommenderMetrics(
            @RequestParam(value = "userId", required = false) String userId) {
        return learningService.getRecommenderMetrics(currentUser.id(userId));
    }

    @GetMapping("/diagnose/{conceptId}")
    public Map<String, Object> diagnoseConcept(
            @PathVariable String conceptId,
            @RequestParam(value = "userId", required = false) String userId) {
        return gapDiagnosisService.diagnoseConcept(conceptId, currentUser.id(userId));
    }

    @GetMapping("/diagnose")
    public List<Map<String, Object>> diagnoseTopGaps(
            @RequestParam(value = "userId", required = false) String userId) {
        return gapDiagnosisService.diagnoseTopGaps(currentUser.id(userId));
    }

    @PostMapping("/simulate")
    public Map<String, Object> simulateLearning(@RequestBody Map<String, Object> payload) {
        String userId = userId(payload);
        String strategy = payload.get("strategy") != null ? String.valueOf(payload.get("strategy")) : "ROOT_CAUSE_FIRST";
        int dailyMinutes = payload.get("dailyMinutes") instanceof Number n ? n.intValue() : 45;
        int horizonDays = payload.get("horizonDays") instanceof Number n ? n.intValue() : 14;
        String targetConceptId = payload.get("targetConceptId") != null ? String.valueOf(payload.get("targetConceptId")) : null;
        return simulatorService.simulate(userId, strategy, dailyMinutes, horizonDays, targetConceptId);
    }

    @PostMapping("/concepts/{id}/micro-quiz")
    public ResponseEntity<Map<String, Object>> generateMicroQuiz(@PathVariable("id") String conceptId) {
        return ResponseEntity.ok(attemptService.startMicroQuiz(conceptId, currentUser.id()));
    }

    @PostMapping("/concepts/{id}/quiz-submit")
    public ResponseEntity<ConceptStateDto> submitMicroQuiz(
            @PathVariable("id") String conceptId,
            @RequestBody Map<String, Object> payload) {
        String userId = userId(payload);
        String attemptId = payload.get("attemptId") != null ? String.valueOf(payload.get("attemptId")) : null;
        return ResponseEntity.ok(attemptService.submitMicroQuiz(attemptId, conceptId, userId, AssessmentSubmission.from(payload)));
    }

    @PostMapping("/concepts/{id}/verify-explanation")
    public ResponseEntity<Map<String, Object>> verifyExplanation(
            @PathVariable("id") String conceptId,
            @RequestBody Map<String, Object> payload) {
        String userId = userId(payload);
        String explanation = payload.get("explanation") != null ? String.valueOf(payload.get("explanation")) : "";
        if (explanation.trim().length() < 3) {
            return ResponseEntity.badRequest().body(Map.of("error", "Please enter at least a short sentence."));
        }
        return ResponseEntity.ok(diagnosticService.verifyStudentExplanation(conceptId, userId, explanation.trim()));
    }

    @PostMapping("/diagnostic-test/start")
    public Map<String, Object> startDiagnosticTest(@RequestBody(required = false) Map<String, Object> payload) {
        String userId = payload != null ? userId(payload) : currentUser.id();
        String domain = payload != null && payload.get("domain") != null ? String.valueOf(payload.get("domain")) : "ALL";
        return diagnosticService.startDiagnostic(userId, domain);
    }

    @PostMapping("/diagnostic-test/answer")
    public Map<String, Object> submitDiagnosticAnswer(@RequestBody Map<String, Object> payload) {
        String sessionId = String.valueOf(payload.get("sessionId"));
        if (!(payload.get("stepNumber") instanceof Integer stepNumber)) {
            throw new IllegalArgumentException("stepNumber of the answered question is required");
        }
        Object selected = payload.get("selectedIndex");
        if (selected != null) {
            return diagnosticService.submitDiagnosticAnswer(
                    sessionId, userId(payload), stepNumber, AssessmentSubmission.optionIndex(selected, "selectedIndex"));
        }
        if (payload.get("isCorrect") instanceof Boolean isCorrect) {
            return diagnosticService.submitDiagnosticAnswer(sessionId, userId(payload), stepNumber, isCorrect);
        }
        throw new IllegalArgumentException("Either selectedIndex or isCorrect is required");
    }

    private String userId(Map<String, Object> payload) {
        Object requested = payload.get("userId");
        return currentUser.id(requested == null ? null : String.valueOf(requested));
    }

    @GetMapping("/flashcards")
    public Map<String, Object> getFlashcards(
            @RequestParam(value = "topic", required = false) String topic,
            @RequestParam(value = "userId", required = false) String userId) {
        String uid = currentUser.id(userId);
        return attemptService.attachStudyDeckAttempts(uid, learningService.getFlashcardsAndQuiz(topic, uid));
    }

    @PostMapping("/flashcards/review")
    public ResponseEntity<Map<String, Object>> reviewFlashcard(@RequestBody Map<String, Object> payload) {
        String conceptId = String.valueOf(payload.get("conceptId"));
        String uid = userId(payload);
        int grade = payload.get("grade") instanceof Number n ? n.intValue() : 3;
        return ResponseEntity.ok(learningService.reviewFlashcard(conceptId, uid, grade));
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

    @GetMapping("/concepts/{id}/study-guide")
    public ResponseEntity<Map<String, Object>> getConceptStudyGuide(
            @PathVariable("id") String conceptId,
            @RequestParam(value = "userId", required = false) String userId) {
        return ResponseEntity.ok(studyGuideService.buildStudyGuide(currentUser.id(userId), conceptId));
    }

    @PostMapping("/concepts/{id}/fetch-material")
    public ResponseEntity<Map<String, Object>> fetchConceptStudyMaterial(
            @PathVariable("id") String conceptId,
            @RequestParam(value = "userId", required = false) String userId) {
        return ResponseEntity.ok(studyGuideService.fetchAndImportMaterial(currentUser.id(userId), conceptId));
    }

    @GetMapping("/study-guide")
    public ResponseEntity<Map<String, Object>> getTopicStudyGuide(
            @RequestParam(value = "competencyId", required = false) String competencyId,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "domain", required = false) String domain,
            @RequestParam(value = "userId", required = false) String userId) {
        return ResponseEntity.ok(studyGuideService.buildCompetencyStudyGuide(currentUser.id(userId), competencyId, title, domain));
    }
}
