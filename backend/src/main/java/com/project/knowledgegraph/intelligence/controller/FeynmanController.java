package com.project.knowledgegraph.intelligence.controller;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.project.knowledgegraph.auth.CurrentUser;
import com.project.knowledgegraph.intelligence.dto.FeynmanResult;
import com.project.knowledgegraph.intelligence.service.FeynmanTeachBackService;
import org.springframework.web.bind.annotation.*;

/** "Explain in your own words" for an active learning session. */
@RestController
@RequestMapping("/api/learning/sessions")
@CrossOrigin(origins = "*")
public class FeynmanController {

    private final FeynmanTeachBackService teachBackService;
    private final CurrentUser currentUser;

    public FeynmanController(FeynmanTeachBackService teachBackService, CurrentUser currentUser) {
        this.teachBackService = teachBackService;
        this.currentUser = currentUser;
    }

    public record Submission(@JsonAlias("student_explanation") String explanation, String conceptId) {}

    @PostMapping("/{sessionId}/feynman")
    public FeynmanResult explain(@PathVariable String sessionId, @RequestBody Submission submission) {
        return teachBackService.evaluate(sessionId, currentUser.id(), submission.conceptId(), submission.explanation());
    }
}
