package com.project.knowledgegraph.interview.controller;

import com.project.knowledgegraph.auth.CurrentUser;
import com.project.knowledgegraph.interview.domain.RoleProfile;
import com.project.knowledgegraph.interview.dto.InterviewViews.*;
import com.project.knowledgegraph.interview.dto.RoleReadiness;
import com.project.knowledgegraph.interview.service.InterviewPrepService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** Interview preparation. The user always comes from the authenticated request, never from a parameter. */
@RestController
@RequestMapping("/api/interview")
@CrossOrigin(origins = "*")
public class InterviewController {

    private final InterviewPrepService interviewService;
    private final CurrentUser currentUser;

    public InterviewController(InterviewPrepService interviewService, CurrentUser currentUser) {
        this.interviewService = interviewService;
        this.currentUser = currentUser;
    }

    @GetMapping("/roles")
    public List<RoleProfile> roles() {
        return interviewService.getRoles();
    }

    @GetMapping("/readiness")
    public RoleReadiness readiness(@RequestParam String roleId, @RequestParam(required = false) String targetCompany) {
        return interviewService.getReadiness(currentUser.id(), roleId, targetCompany);
    }

    @GetMapping("/cheat-sheet")
    public java.util.Map<String, Object> cheatSheet(@RequestParam String roleId) {
        return interviewService.getRoleCheatSheet(currentUser.id(), roleId);
    }

    @PostMapping("/sessions")
    public Session start(@RequestBody StartSession request) {
        return interviewService.startSession(currentUser.id(), request);
    }

    @GetMapping("/sessions")
    public List<Session> sessions() {
        return interviewService.listSessions(currentUser.id());
    }

    @GetMapping("/sessions/{sessionId}")
    public Session session(@PathVariable UUID sessionId) {
        return interviewService.getSession(currentUser.id(), sessionId);
    }

    @PostMapping("/sessions/{sessionId}/generate-questions")
    public QuestionSet generateQuestions(
            @PathVariable UUID sessionId, @RequestBody(required = false) GenerateQuestions request) {
        return interviewService.generateQuestions(currentUser.id(), sessionId,
                request == null ? new GenerateQuestions(null, null, null) : request);
    }

    @PostMapping("/sessions/{sessionId}/questions/{questionId}/evaluate")
    public AnswerResult evaluate(@PathVariable UUID sessionId, @PathVariable UUID questionId, @RequestBody SubmitAnswer request) {
        return interviewService.evaluateAnswer(currentUser.id(), sessionId, questionId, request.answer());
    }

    @PostMapping("/sessions/{sessionId}/convert-to-goal")
    public GoalLink convertToGoal(@PathVariable UUID sessionId, @RequestBody(required = false) ConvertToGoal request) {
        return interviewService.convertToGoal(currentUser.id(), sessionId,
                request == null ? new ConvertToGoal(null, null, null) : request);
    }
}
