package com.project.knowledgegraph.analysis.controller;

import com.project.knowledgegraph.analysis.service.KnowledgeAnalysisService;
import com.project.knowledgegraph.concept.service.PrerequisiteLinker;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/analysis")
@CrossOrigin(origins = "*")
public class KnowledgeAnalysisController {

    private final KnowledgeAnalysisService analysisService;
    private final PrerequisiteLinker prerequisiteLinker;

    public KnowledgeAnalysisController(KnowledgeAnalysisService analysisService, PrerequisiteLinker prerequisiteLinker) {
        this.analysisService = analysisService;
        this.prerequisiteLinker = prerequisiteLinker;
    }

    @GetMapping("/overview")
    public Map<String, Object> getOverview() {
        return analysisService.getAnalysisOverview();
    }

    @PostMapping("/links/approve")
    public ResponseEntity<Void> approveLink(@RequestBody Map<String, String> payload) {
        String sourceId = payload.get("sourceId");
        String targetId = payload.get("targetId");
        if (sourceId == null || targetId == null) {
            return ResponseEntity.badRequest().build();
        }
        analysisService.approveRelatedLink(sourceId, targetId);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/prerequisites/approve")
    public ResponseEntity<Map<String, Object>> approvePrerequisite(@RequestBody Map<String, Object> payload) {
        String sourceId = payload.get("sourceId") != null ? String.valueOf(payload.get("sourceId")) : null;
        String targetId = payload.get("targetId") != null ? String.valueOf(payload.get("targetId")) : null;
        Double confidence = payload.get("confidence") instanceof Number n ? n.doubleValue() : 0.85;
        if (sourceId == null || targetId == null || sourceId.equals(targetId)) {
            return ResponseEntity.badRequest().body(Map.of("approved", false, "error", "Invalid source or target"));
        }
        boolean ok = analysisService.approvePrerequisiteLink(sourceId, targetId, confidence);
        if (!ok) {
            return ResponseEntity.status(409).body(Map.of("approved", false, "error", "Cycle Guard blocked this edge (would create a cycle)"));
        }
        return ResponseEntity.ok(Map.of("approved", true));
    }

    @PostMapping("/conflicts/review")
    public ResponseEntity<Void> reviewConflict(@RequestBody Map<String, String> payload) {
        String chunkAId = payload.get("chunkAId");
        String chunkBId = payload.get("chunkBId");
        String status = payload.get("status");
        if (chunkAId == null || chunkBId == null || status == null) {
            return ResponseEntity.badRequest().build();
        }
        analysisService.reviewConflict(chunkAId, chunkBId, status);
        return ResponseEntity.ok().build();
    }

    /** Compares a few more passages of different sources. Call it again as long as any remain. */
    @PostMapping("/conflicts/compare")
    public Map<String, Object> compareSources() {
        return analysisService.compareSources();
    }

    @PostMapping("/conflicts/nli")
    public ResponseEntity<Map<String, Object>> classifyConflictNli(@RequestBody Map<String, String> payload) {
        String chunkAId = payload.get("chunkAId");
        String chunkBId = payload.get("chunkBId");
        if (chunkAId == null || chunkBId == null) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(analysisService.classifyConflictWithNli(chunkAId, chunkBId));
    }

    @GetMapping("/curation")
    public Map<String, Object> getCurationQueue() {
        return analysisService.getCurationQueue();
    }

    @PostMapping("/concepts/{id}/promote")
    public ResponseEntity<Void> promoteConcept(@PathVariable String id, @RequestBody(required = false) Map<String, String> payload) {
        String domain = payload != null ? payload.get("domain") : null;
        analysisService.promoteCandidate(id, domain);
        // Its material was uploaded before it was a concept of the graph
        prerequisiteLinker.learnAbout(id);
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/concepts/{id}")
    public ResponseEntity<Void> deleteConcept(@PathVariable String id) {
        analysisService.deleteConcept(id);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/concepts/merge")
    public ResponseEntity<Void> mergeConcepts(@RequestBody Map<String, String> payload) {
        String keepId = payload.get("keepId");
        String mergeId = payload.get("mergeId");
        if (keepId == null || mergeId == null || keepId.equals(mergeId)) {
            return ResponseEntity.badRequest().build();
        }
        analysisService.mergeConcepts(keepId, mergeId);
        return ResponseEntity.ok().build();
    }

    @GetMapping("/benchmark")
    public Map<String, Object> runBenchmark() {
        return analysisService.runEvaluationBenchmark();
    }
}
