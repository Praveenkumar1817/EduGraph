package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.auth.CurrentUser;
import com.project.knowledgegraph.intelligence.domain.LearningWorkflow;
import com.project.knowledgegraph.intelligence.service.LearningWorkflowEngine;
import com.project.knowledgegraph.placement.domain.InterviewMode;
import com.project.knowledgegraph.placement.domain.PlacementOpportunity;
import com.project.knowledgegraph.placement.domain.PlanRevision;
import com.project.knowledgegraph.placement.domain.PreparationActivity;
import com.project.knowledgegraph.placement.domain.PreparationActivity.Status;
import com.project.knowledgegraph.placement.domain.PreparationActivity.Type;
import com.project.knowledgegraph.placement.dto.PlacementViews;
import com.project.knowledgegraph.placement.repository.PlacementOpportunityRepository;
import com.project.knowledgegraph.placement.repository.PlacementProjectRepository;
import com.project.knowledgegraph.placement.repository.PlanRevisionRepository;
import com.project.knowledgegraph.placement.repository.PreparationActivityRepository;
import com.project.knowledgegraph.placement.service.CompetencyProfiles.Profile;
import com.project.knowledgegraph.placement.service.PreparationPlanner.Scheduled;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Keeps the preparation plan of a job. A new plan is compared with the current one: what is still wanted stays, what is
 * done stays done, and only real changes are written down with their reason.
 */
@Service
public class PreparationPlanService {

    /** An activity that was just completed is not proposed again at once, even if it showed too little. */
    private static final Duration PAUSE = Duration.ofDays(2);

    private final PreparationActivityRepository activities;
    private final PlanRevisionRepository revisions;
    private final PlacementOpportunityRepository opportunities;
    private final PlacementProjectRepository projects;
    private final CompetencyProfiles profiles;
    private final LearningWorkflowEngine workflowEngine;
    private final StudentLock lock;

    public PreparationPlanService(PreparationActivityRepository activities, PlanRevisionRepository revisions, PlacementOpportunityRepository opportunities,
                                  PlacementProjectRepository projects, CompetencyProfiles profiles, LearningWorkflowEngine workflowEngine, StudentLock lock) {
        this.activities = activities;
        this.revisions = revisions;
        this.opportunities = opportunities;
        this.projects = projects;
        this.profiles = profiles;
        this.workflowEngine = workflowEngine;
        this.lock = lock;
    }

    public PlacementViews.Plan get(PlacementOpportunity opportunity) {
        List<PreparationActivity> all = activities.findByOpportunityIdOrderByPositionAscCreatedAtAsc(opportunity.getId());
        return new PlacementViews.Plan(opportunity.getId(), opportunity.getInterviewDate(), opportunity.getDailyMinutes(),
                all.stream().filter(a -> a.getStatus() == Status.PLANNED).map(PlacementMapper::activity).toList(),
                all.stream().filter(a -> a.getStatus() != Status.PLANNED).sorted(java.util.Comparator.comparing(PreparationActivity::getClosedAt).reversed()).limit(30).map(PlacementMapper::activity).toList(),
                revisions.findTop20ByOpportunityIdOrderByCreatedAtDesc(opportunity.getId()).stream().map(r -> new PlacementViews.Revision(r.getReason(), r.getChanges(), r.getCreatedAt())).toList(),
                opportunity.getLinkedGoalId());
    }

    public List<PlacementViews.Activity> next(UUID opportunityId, int limit) {
        return activities.findByOpportunityIdOrderByPositionAscCreatedAtAsc(opportunityId).stream().filter(a -> a.getStatus() == Status.PLANNED).limit(limit).map(PlacementMapper::activity).toList();
    }

    @Transactional
    public void refresh(PlacementOpportunity opportunity, String reason) {
        refresh(opportunity, reason, List.of());
    }

    /**
     * Brings the plan up to date with what is known now.
     *
     * @param reason for the log of changes
     * @param done   changes that were made just before and belong to the same entry
     */
    @Transactional
    public void refresh(PlacementOpportunity opportunity, String reason, List<String> done) {
        lock.acquire(opportunity.getUserId());
        Profile profile = profiles.require(opportunity);
        List<PreparationActivity> existing = activities.findByOpportunityIdOrderByPositionAscCreatedAtAsc(opportunity.getId());
        Set<String> justCompleted = existing.stream().filter(a -> a.getStatus() == Status.COMPLETED && a.getClosedAt().isAfter(Instant.now().minus(PAUSE)))
                .map(PreparationActivity::getKey).collect(Collectors.toSet());
        PreparationPlanner.Plan plan = PreparationPlanner.plan(new PreparationPlanner.Situation(
                profile.entries().stream().map(e -> new PreparationPlanner.Target(e.priority(), e.estimate(), e.concepts(), e.competency().missingConcepts())).toList(),
                profile.concepts(), LocalDate.now(), opportunity.getInterviewDate(), opportunity.getDailyMinutes(), opportunity.getPreferredModes(),
                projects.countByUserId(opportunity.getUserId()) > 0, justCompleted));

        Map<String, PreparationActivity> current = existing.stream().filter(a -> a.getStatus() == Status.PLANNED)
                .collect(Collectors.toMap(PreparationActivity::getKey, a -> a, (a, b) -> a, LinkedHashMap::new));
        List<String> changes = new ArrayList<>(done);
        Set<String> wanted = new HashSet<>();
        int position = 0;
        for (Scheduled s : plan.activities()) {
            wanted.add(s.proposal().key());
            PreparationActivity activity = current.get(s.proposal().key());
            if (activity == null) {
                activity = new PreparationActivity(opportunity.getId(), s.proposal());
                changes.add("Added: " + s.proposal().title() + ". " + s.proposal().reason());
            } else {
                activity.update(s.proposal());
            }
            activity.schedule(s.day(), position++);
            activities.save(activity);
        }
        for (PreparationActivity a : current.values()) {
            if (wanted.contains(a.getKey())) continue;
            String why = plan.leftOut() > 0 ? "Something more important takes the time until the interview." : "No longer needed after what you have shown since, or because the job or your material changed.";
            a.close(Status.SUPERSEDED, why);
            activities.save(a);
            changes.add("Removed: " + a.getTitle() + ". " + why);
        }
        if (!changes.isEmpty()) {
            if (plan.leftOut() > 0) changes.add(plan.leftOut() + " less important activities do not fit into the time until the interview.");
            revisions.save(new PlanRevision(opportunity.getId(), reason, changes));
        }
    }

    /** What an interview practised is done, whatever its result: whether more is needed follows from the evidence. @return the changes, for the log */
    @Transactional
    public List<String> completedByInterview(PlacementOpportunity opportunity, InterviewMode mode, Collection<String> competencyIds, int answered) {
        lock.acquire(opportunity.getUserId());
        List<String> changes = new ArrayList<>();
        for (PreparationActivity a : activities.findByOpportunityIdOrderByPositionAscCreatedAtAsc(opportunity.getId())) {
            boolean rehearsed = a.getType() == Type.MOCK_INTERVIEW && a.getMode() == mode && answered >= 4;
            if (a.getStatus() == Status.PLANNED && a.getType().practice() && (rehearsed || (a.getMode() == mode && competencyIds.contains(a.getCompetencyId())))) {
                a.close(Status.COMPLETED, "Done in an interview");
                activities.save(a);
                changes.add("Completed: " + a.getTitle() + ".");
            }
        }
        return changes;
    }

    @Transactional
    public PlacementViews.Activity complete(String userId, UUID activityId) {
        PreparationActivity activity = activities.findById(activityId).orElseThrow(() -> new ResourceNotFoundException("Activity not found"));
        PlacementOpportunity opportunity = opportunities.findById(activity.getOpportunityId()).orElseThrow(() -> new ResourceNotFoundException("Activity not found"));
        CurrentUser.requireOwner(opportunity.getUserId(), userId);
        if (activity.getStatus() == Status.SUPERSEDED) throw new ConflictException("This activity is no longer part of the plan");
        if (activity.getStatus() == Status.PLANNED) {
            activity.close(Status.COMPLETED, "Marked as done by you. This is no evidence, so your readiness is unchanged.");
            activities.save(activity);
        }
        return PlacementMapper.activity(activity);
    }

    /** Hands the concepts of the plan over to the existing study planner, which the student approves like any other goal. */
    public PlacementViews.GoalLink toStudyGoal(PlacementOpportunity opportunity) {
        List<String> concepts = activities.findByOpportunityIdOrderByPositionAscCreatedAtAsc(opportunity.getId()).stream()
                .filter(a -> a.getStatus() == Status.PLANNED).map(PreparationActivity::getConceptId).filter(Objects::nonNull).distinct().limit(20).toList();
        if (concepts.isEmpty()) throw new ConflictException("The plan contains no concept to study");
        LocalDate date = opportunity.getInterviewDate() == null || !opportunity.getInterviewDate().isAfter(LocalDate.now()) ? LocalDate.now().plusDays(PreparationPlanner.DAYS_WITHOUT_DATE) : opportunity.getInterviewDate();
        Map<String, Object> view = workflowEngine.startGoalWorkflow(opportunity.getUserId(),
                "Placement: " + opportunity.getTitle() + (opportunity.getCompany() == null ? "" : " at " + opportunity.getCompany()), "Concepts that this job needs, prerequisites first.",
                null, date, Math.max(15, opportunity.getDailyMinutes()), concepts, "placement-" + UUID.nameUUIDFromBytes((opportunity.getId() + String.join(",", concepts)).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        LearningWorkflow workflow = (LearningWorkflow) view.get("workflow");
        if (workflow.getPlanId() == null) throw new DependencyException(HttpStatus.SERVICE_UNAVAILABLE, "The study plan could not be made. Please try again later.");
        PlacementOpportunity current = opportunities.findById(opportunity.getId()).orElseThrow();
        current.setLinkedGoalId(workflow.getGoalId());
        opportunities.save(current);
        return new PlacementViews.GoalLink(workflow.getGoalId(), workflow.getPlanId(), concepts.size());
    }
}
