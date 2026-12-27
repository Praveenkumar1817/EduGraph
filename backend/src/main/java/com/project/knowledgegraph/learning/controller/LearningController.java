package com.project.knowledgegraph.learning.controller;

import com.project.knowledgegraph.learning.service.LearningService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/learning")
@CrossOrigin(origins = "*")
public class LearningController {

    private final LearningService learningService;

    public LearningController(LearningService learningService) {
        this.learningService = learningService;
    }

    @GetMapping("/path/{targetConceptId}")
    public Map<String, Object> getLearningPath(@PathVariable String targetConceptId) {
        return learningService.getLearningPath(targetConceptId);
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
    public Map<String, Object> getBehaviorRecommendations() {
        return learningService.getBehaviorRecommendations();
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
