package com.project.knowledgegraph.common;

import com.project.knowledgegraph.analysis.controller.KnowledgeAnalysisController;
import com.project.knowledgegraph.auth.AuthException;
import com.project.knowledgegraph.concept.controller.ConceptController;
import com.project.knowledgegraph.curriculum.controller.CurriculumController;
import com.project.knowledgegraph.governance.controller.ExamGovernanceController;
import com.project.knowledgegraph.intelligence.controller.AutonomousIntelligenceController;
import com.project.knowledgegraph.intelligence.controller.FeynmanController;
import com.project.knowledgegraph.interview.controller.InterviewController;
import com.project.knowledgegraph.learning.controller.LearningController;
import com.project.knowledgegraph.placement.controller.PlacementController;
import com.project.knowledgegraph.resource.controller.ResourceController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.format.DateTimeParseException;
import java.util.Map;

/** Error responses across API controllers. */
@RestControllerAdvice(assignableTypes = {
        AutonomousIntelligenceController.class, LearningController.class, ExamGovernanceController.class,
        FeynmanController.class, InterviewController.class, PlacementController.class,
        KnowledgeAnalysisController.class, ResourceController.class, CurriculumController.class, ConceptController.class})
public class ApiExceptionHandler {

    @ExceptionHandler(ResourceNotFoundException.class)
    ResponseEntity<Map<String, Object>> notFound(ResourceNotFoundException e) {
        return body(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler({IllegalArgumentException.class, DateTimeParseException.class})
    ResponseEntity<Map<String, Object>> badRequest(RuntimeException e) {
        return body(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(ConflictException.class)
    ResponseEntity<Map<String, Object>> conflict(ConflictException e) {
        return body(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(AuthException.class)
    ResponseEntity<Map<String, Object>> denied(AuthException e) {
        return body(e.status(), e.getMessage());
    }

    @ExceptionHandler(DependencyException.class)
    ResponseEntity<Map<String, Object>> dependency(DependencyException e) {
        return body(e.status(), e.getMessage());
    }

    private static ResponseEntity<Map<String, Object>> body(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("status", status.value(), "error", String.valueOf(message)));
    }
}
