package com.project.knowledgegraph.placement.controller;

import com.project.knowledgegraph.auth.CurrentUser;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation;
import com.project.knowledgegraph.placement.dto.PlacementViews.*;
import com.project.knowledgegraph.placement.service.AdaptiveInterviewService;
import com.project.knowledgegraph.placement.service.OpportunityService;
import com.project.knowledgegraph.placement.service.PlacementAnalyticsService;
import com.project.knowledgegraph.placement.service.PreparationPlanService;
import com.project.knowledgegraph.placement.service.ProjectService;
import com.project.knowledgegraph.placement.service.StudyMaterialService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

/** Preparation for particular jobs. The user always comes from the authenticated request, never from a parameter. */
@RestController
@RequestMapping("/api/placement")
@CrossOrigin(origins = "*")
public class PlacementController {

    private final OpportunityService opportunities;
    private final AdaptiveInterviewService interviews;
    private final PreparationPlanService plans;
    private final ProjectService projects;
    private final PlacementAnalyticsService analytics;
    private final StudyMaterialService material;
    private final CurrentUser currentUser;

    public PlacementController(OpportunityService opportunities, AdaptiveInterviewService interviews, PreparationPlanService plans, ProjectService projects,
                               PlacementAnalyticsService analytics, StudyMaterialService material, CurrentUser currentUser) {
        this.opportunities = opportunities;
        this.interviews = interviews;
        this.plans = plans;
        this.projects = projects;
        this.analytics = analytics;
        this.material = material;
        this.currentUser = currentUser;
    }

    // --- opportunities ------------------------------------------------------------------------------------

    @PostMapping("/opportunities")
    @ResponseStatus(HttpStatus.CREATED)
    public OpportunityDetail create(@RequestBody OpportunityRequest request) {
        return opportunities.create(currentUser.id(), request);
    }

    @GetMapping("/opportunities")
    public List<Opportunity> list() {
        return opportunities.list(currentUser.id());
    }

    @GetMapping("/opportunities/{id}")
    public OpportunityDetail get(@PathVariable UUID id) {
        return opportunities.get(currentUser.id(), id);
    }

    @PutMapping("/opportunities/{id}")
    public OpportunityDetail update(@PathVariable UUID id, @RequestBody OpportunityRequest request) {
        return opportunities.update(currentUser.id(), id, request);
    }

    @DeleteMapping("/opportunities/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        opportunities.delete(currentUser.id(), id);
    }

    @PostMapping("/opportunities/{id}/analyse")
    public OpportunityDetail analyse(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean force) {
        OpportunityDetail detail = opportunities.analyse(currentUser.id(), id, force);
        material.startForRole(currentUser.id(), id);
        return detail;
    }

    @GetMapping("/opportunities/{id}/material")
    public StudyMaterial material(@PathVariable UUID id) {
        return material.status(currentUser.id(), id);
    }

    /** Looks for texts on what the library has nothing about, in the background */
    @PostMapping("/opportunities/{id}/material")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public StudyMaterial findMaterial(@PathVariable UUID id) {
        return material.start(currentUser.id(), id);
    }

    @GetMapping("/opportunities/{id}/requirements")
    public Requirements requirements(@PathVariable UUID id) {
        return opportunities.requirements(currentUser.id(), id);
    }

    @GetMapping("/opportunities/{id}/competencies")
    public List<Competency> competencies(@PathVariable UUID id) {
        return opportunities.competencies(currentUser.id(), id);
    }

    @GetMapping("/opportunities/{id}/readiness")
    public ReadinessDetail readiness(@PathVariable UUID id) {
        return opportunities.readiness(currentUser.id(), id);
    }

    @GetMapping("/opportunities/{id}/analytics")
    public Analytics analytics(@PathVariable UUID id) {
        return analytics.ofOpportunity(currentUser.id(), id);
    }

    @GetMapping("/competencies/{competencyId}/evidence")
    public List<EvidenceItem> evidence(@PathVariable String competencyId) {
        return opportunities.evidence(currentUser.id(), competencyId);
    }

    @GetMapping("/analytics")
    public Analytics analytics() {
        return analytics.overall(currentUser.id());
    }

    // --- plan ---------------------------------------------------------------------------------------------

    @GetMapping("/opportunities/{id}/plan")
    public Plan plan(@PathVariable UUID id) {
        return opportunities.plan(currentUser.id(), id);
    }

    @PostMapping("/opportunities/{id}/plan/generate")
    public Plan generatePlan(@PathVariable UUID id) {
        return opportunities.refreshPlan(currentUser.id(), id);
    }

    @PostMapping("/opportunities/{id}/plan/study-goal")
    public GoalLink studyGoal(@PathVariable UUID id) {
        return opportunities.studyGoal(currentUser.id(), id);
    }

    @PostMapping("/activities/{id}/complete")
    public Activity completeActivity(@PathVariable UUID id) {
        return plans.complete(currentUser.id(), id);
    }

    // --- interviews ---------------------------------------------------------------------------------------

    @PostMapping("/opportunities/{id}/interviews")
    @ResponseStatus(HttpStatus.CREATED)
    public Interview start(@PathVariable UUID id, @RequestBody StartInterview request) {
        return interviews.start(currentUser.id(), id, request);
    }

    @GetMapping("/opportunities/{id}/interviews")
    public List<InterviewSummary> interviews(@PathVariable UUID id) {
        return interviews.list(currentUser.id(), id);
    }

    @GetMapping("/interviews/{id}")
    public Interview interview(@PathVariable UUID id) {
        return interviews.get(currentUser.id(), id);
    }

    @PostMapping("/interviews/{id}/answer")
    public Interview answer(@PathVariable UUID id, @RequestBody Answer request) {
        return interviews.answer(currentUser.id(), id, request);
    }

    /** Asks for the next question again, if it could not be found right after the last answer */
    @PostMapping("/interviews/{id}/continue")
    public Interview proceed(@PathVariable UUID id) {
        return interviews.proceed(currentUser.id(), id);
    }

    @PostMapping("/interviews/{id}/run")
    public AnswerEvaluation.Execution run(@PathVariable UUID id, @RequestBody RunCode request) {
        return interviews.run(currentUser.id(), id, request);
    }

    @PostMapping("/interviews/{id}/complete")
    public Interview complete(@PathVariable UUID id) {
        return interviews.complete(currentUser.id(), id);
    }

    @GetMapping("/interviews/{id}/evaluation")
    public Report evaluation(@PathVariable UUID id) {
        return interviews.report(currentUser.id(), id);
    }

    // --- projects -----------------------------------------------------------------------------------------

    @GetMapping("/projects")
    public List<Project> projects() {
        return projects.list(currentUser.id());
    }

    @PostMapping("/projects")
    @ResponseStatus(HttpStatus.CREATED)
    public Project createProject(@RequestBody ProjectRequest request) {
        return projects.create(currentUser.id(), request);
    }

    @PutMapping("/projects/{id}")
    public Project updateProject(@PathVariable UUID id, @RequestBody ProjectRequest request) {
        return projects.update(currentUser.id(), id, request);
    }

    @PostMapping(path = "/projects/{id}/document", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Project uploadDocument(@PathVariable UUID id, @RequestParam MultipartFile file) {
        return projects.upload(currentUser.id(), id, file);
    }

    @DeleteMapping("/projects/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteProject(@PathVariable UUID id) {
        projects.delete(currentUser.id(), id);
    }
}
