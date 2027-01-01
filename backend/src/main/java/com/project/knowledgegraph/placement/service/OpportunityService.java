package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.auth.CurrentUser;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.placement.domain.AdaptiveInterview;
import com.project.knowledgegraph.placement.domain.AdaptiveTurn;
import com.project.knowledgegraph.placement.domain.CompetencyEvidence;
import com.project.knowledgegraph.placement.domain.InterviewMode;
import com.project.knowledgegraph.placement.domain.PlacementAnalysis;
import com.project.knowledgegraph.placement.domain.PlacementOpportunity;
import com.project.knowledgegraph.placement.dto.JobAnalysis;
import com.project.knowledgegraph.placement.dto.PlacementViews;
import com.project.knowledgegraph.placement.dto.PlacementViews.OpportunityRequest;
import com.project.knowledgegraph.placement.repository.AdaptiveInterviewRepository;
import com.project.knowledgegraph.placement.repository.AdaptiveTurnRepository;
import com.project.knowledgegraph.placement.repository.CompetencyEvidenceRepository;
import com.project.knowledgegraph.placement.repository.PlacementAnalysisRepository;
import com.project.knowledgegraph.placement.repository.PlacementOpportunityRepository;
import com.project.knowledgegraph.placement.service.CompetencyProfiles.Profile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/** The jobs that a student prepares for, and what their descriptions ask for. */
@Service
public class OpportunityService {

    static final int MAX_DESCRIPTION = 30_000;
    private static final int DEFAULT_MINUTES = 60;

    private static final Logger log = LoggerFactory.getLogger(OpportunityService.class);

    private final PlacementOpportunityRepository opportunities;
    private final PlacementAnalysisRepository analyses;
    private final AdaptiveInterviewRepository interviews;
    private final AdaptiveTurnRepository turns;
    private final CompetencyEvidenceRepository evidence;
    private final CompetencyProfiles profiles;
    private final PreparationPlanService planService;
    private final PlacementGraph graph;
    private final PlacementAi ai;
    private final JobPageFetcher pages;
    private final StudentLock lock;
    private final TransactionTemplate transaction;

    public OpportunityService(PlacementOpportunityRepository opportunities, PlacementAnalysisRepository analyses, AdaptiveInterviewRepository interviews, AdaptiveTurnRepository turns,
                              CompetencyEvidenceRepository evidence, CompetencyProfiles profiles, PreparationPlanService planService, PlacementGraph graph, PlacementAi ai,
                              JobPageFetcher pages, StudentLock lock, PlatformTransactionManager transactionManager) {
        this.opportunities = opportunities;
        this.analyses = analyses;
        this.interviews = interviews;
        this.turns = turns;
        this.evidence = evidence;
        this.profiles = profiles;
        this.planService = planService;
        this.graph = graph;
        this.ai = ai;
        this.pages = pages;
        this.lock = lock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    // --- opportunities ------------------------------------------------------------------------------------

    public PlacementViews.OpportunityDetail create(String userId, OpportunityRequest request) {
        PlacementOpportunity opportunity = new PlacementOpportunity(userId);
        apply(opportunity, request);
        return detail(opportunities.save(opportunity));
    }

    /** Fields that are null stay as they are; an empty text clears an optional one. */
    public PlacementViews.OpportunityDetail update(String userId, UUID id, OpportunityRequest request) {
        PlacementOpportunity opportunity = require(userId, id);
        LocalDate date = opportunity.getInterviewDate();
        int minutes = opportunity.getDailyMinutes();
        List<InterviewMode> modes = opportunity.getPreferredModes();
        apply(opportunity, request);
        if (request.status() != null) opportunity.setStatus(request.status());
        PlacementOpportunity saved = opportunities.save(opportunity);
        boolean rescheduled = !java.util.Objects.equals(date, saved.getInterviewDate()) || minutes != saved.getDailyMinutes() || !modes.equals(saved.getPreferredModes());
        if (rescheduled && analyses.findFirstByOpportunityIdOrderByVersionDesc(id).isPresent()) planService.refresh(saved, "You changed your schedule or preferences");
        return detail(saved);
    }

    private void apply(PlacementOpportunity o, OpportunityRequest r) {
        String title = r.title() == null ? o.getTitle() : line(r.title(), 200, "title");
        if (title == null || title.length() < 2) throw new IllegalArgumentException("title is required");
        String url = r.jobUrl() == null ? o.getJobUrl() : line(r.jobUrl(), 2000, "jobUrl");
        String description = r.jobDescription() == null || r.jobDescription().isBlank() ? null : text(r.jobDescription(), MAX_DESCRIPTION, "jobDescription");
        boolean otherPage = url != null && !url.equals(o.getJobUrl());
        if (description == null) {
            if (otherPage) {
                String page = pages.fetch(url);
                description = page.substring(0, Math.min(page.length(), MAX_DESCRIPTION));
            } else {
                description = o.getJobDescription();
            }
        }
        if (Boolean.TRUE.equals(r.forRole())) {
            if (r.jobDescription() != null && !r.jobDescription().isBlank() || r.jobUrl() != null && !r.jobUrl().isBlank()) throw new IllegalArgumentException("A role has no jobDescription and no jobUrl");
            description = url = null;
        } else if (description == null && !(r.forRole() == null && o.getTitle() != null && o.isForRole())) {
            throw new IllegalArgumentException("jobDescription or jobUrl is required");
        }
        if (r.interviewDate() != null && !r.interviewDate().equals(o.getInterviewDate()) && r.interviewDate().isBefore(LocalDate.now())) throw new IllegalArgumentException("interviewDate is in the past");
        o.describe(r.company() == null ? o.getCompany() : line(r.company(), 120, "company"), title, description, url,
                r.extraContext() == null ? o.getExtraContext() : text(r.extraContext(), 5000, "extraContext"));
        int minutes = r.dailyMinutes() != null ? r.dailyMinutes() : o.getDailyMinutes() > 0 ? o.getDailyMinutes() : DEFAULT_MINUTES;
        if (minutes < 15 || minutes > 480) throw new IllegalArgumentException("dailyMinutes has to be between 15 and 480");
        o.schedule(r.interviewDate() == null ? o.getInterviewDate() : r.interviewDate(), minutes,
                r.preferredModes() != null ? r.preferredModes().stream().filter(java.util.Objects::nonNull).distinct().toList() : o.getPreferredModes() == null ? List.of() : o.getPreferredModes());
    }

    public void delete(String userId, UUID id) {
        opportunities.delete(require(userId, id)); // the database removes what belongs to it
    }

    public List<PlacementViews.Opportunity> list(String userId) {
        return opportunities.findTop50ByUserIdOrderByCreatedAtDesc(userId).stream().map(o -> summary(o, profiles.find(o).orElse(null))).toList();
    }

    public PlacementViews.OpportunityDetail get(String userId, UUID id) {
        return detail(require(userId, id));
    }

    public PlacementOpportunity require(String userId, UUID id) {
        PlacementOpportunity opportunity = opportunities.findById(id).orElseThrow(() -> new ResourceNotFoundException("Opportunity not found"));
        CurrentUser.requireOwner(opportunity.getUserId(), userId);
        return opportunity;
    }

    // --- analysis -----------------------------------------------------------------------------------------

    /** Reads the description and makes a plan from it. An unchanged one is not analysed again, unless {@code force} asks for it, for example after new material was added. */
    public PlacementViews.OpportunityDetail analyse(String userId, UUID id, boolean force) {
        return analyse(userId, id, force, null);
    }

    /** @param reason why the plan changes, or null for the usual one */
    PlacementViews.OpportunityDetail analyse(String userId, UUID id, boolean force, String reason) {
        PlacementOpportunity opportunity = require(userId, id);
        String hash = sourceHash(opportunity);
        boolean current = analyses.findFirstByOpportunityIdOrderByVersionDesc(id).filter(a -> a.getSourceHash().equals(hash)).isPresent();
        if (current && !force) return detail(opportunity);

        JobAnalysis result = opportunity.isForRole() ? ai.analyseRole(opportunity.getTitle(), graph.verifiedConcepts())
                : ai.analyse(opportunity.getTitle(), opportunity.getJobDescription(), graph.verifiedConcepts());
        PlacementAnalysis stored = transaction.execute(tx -> {
            lock.acquire(userId); // versions are counted one after the other
            Optional<PlacementAnalysis> last = analyses.findFirstByOpportunityIdOrderByVersionDesc(id);
            if (last.isPresent() && last.get().getSourceHash().equals(hash) && last.get().getResult().equals(result)) return last.get();
            return analyses.save(new PlacementAnalysis(id, last.map(PlacementAnalysis::getVersion).orElse(0) + 1, hash, result));
        });
        log.info("Opportunity {} analysed: version {}, {} competencies", id, stored.getVersion(), result.competencies().size());
        planService.refresh(opportunity, reason != null ? reason : stored.getVersion() == 1 ? opportunity.isForRole() ? "First plan for this role" : "First plan for this job"
                : opportunity.isForRole() ? "The role was researched again" : "The job description was analysed again");
        return detail(opportunity);
    }

    private static String sourceHash(PlacementOpportunity o) {
        return AdaptiveInterviewRecorder.hash(o.getTitle() + "\n" + o.getJobDescription());
    }

    public PlacementViews.Requirements requirements(String userId, UUID id) {
        return PlacementMapper.requirements(profiles.require(require(userId, id)).analysis());
    }

    public List<PlacementViews.Competency> competencies(String userId, UUID id) {
        return profiles.require(require(userId, id)).entries().stream().map(PlacementMapper::competency).toList();
    }

    public PlacementViews.ReadinessDetail readiness(String userId, UUID id) {
        return PlacementMapper.readinessDetail(profiles.require(require(userId, id)));
    }

    public PlacementViews.Plan plan(String userId, UUID id) {
        return planService.get(require(userId, id));
    }

    public PlacementViews.Plan refreshPlan(String userId, UUID id) {
        planService.refresh(require(userId, id), "You asked for an update");
        return plan(userId, id);
    }

    public PlacementViews.GoalLink studyGoal(String userId, UUID id) {
        return planService.toStudyGoal(require(userId, id));
    }

    /** Every observation of a competency with the question and the answer that it comes from, the latest first */
    public List<PlacementViews.EvidenceItem> evidence(String userId, String competencyId) {
        List<CompetencyEvidence> rows = evidence.findByUserIdAndCompetencyIdOrderByObservedAtDesc(userId, competencyId).stream().limit(200).toList();
        Map<UUID, List<AdaptiveTurn>> threads = turns.findByInterviewIdInOrderByAskedAtAsc(rows.stream().map(CompetencyEvidence::getInterviewId).distinct().toList()).stream()
                .filter(AdaptiveTurn::answered).collect(Collectors.groupingBy(AdaptiveTurn::getThreadId));
        return rows.stream().map(e -> PlacementMapper.evidence(e, threads.getOrDefault(e.getThreadId(), List.of()))).toList();
    }

    // --- views --------------------------------------------------------------------------------------------

    private PlacementViews.OpportunityDetail detail(PlacementOpportunity o) {
        List<PlacementAnalysis> versions = analyses.findByOpportunityIdOrderByVersionDesc(o.getId());
        PlacementAnalysis latest = versions.isEmpty() ? null : versions.get(0);
        return new PlacementViews.OpportunityDetail(summary(o, profiles.find(o).orElse(null)), o.getJobDescription(), o.getJobUrl(), o.getExtraContext(), o.getLinkedGoalId(),
                latest == null ? null : PlacementMapper.requirements(latest), latest != null && !latest.getSourceHash().equals(sourceHash(o)),
                versions.stream().map(a -> new PlacementViews.AnalysisVersion(a.getVersion(), a.getCreatedAt(), a.getResult().competencies().size(), a.getResult().requirements().size())).toList());
    }

    private PlacementViews.Opportunity summary(PlacementOpportunity o, Profile profile) {
        List<PlacementViews.Activity> next = new ArrayList<>(profile == null ? List.of() : planService.next(o.getId(), 1));
        return new PlacementViews.Opportunity(o.getId(), o.getCompany(), o.getTitle(), o.getInterviewDate(),
                o.getInterviewDate() == null ? null : ChronoUnit.DAYS.between(LocalDate.now(), o.getInterviewDate()), o.getDailyMinutes(), o.getPreferredModes(), o.getStatus(), o.getCreatedAt(),
                profile != null, profile == null ? null : PlacementMapper.readiness(profile.readiness()), next.isEmpty() ? null : next.get(0),
                interviews.findFirstByOpportunityIdAndStatus(o.getId(), AdaptiveInterview.Status.ACTIVE).map(AdaptiveInterview::getId).orElse(null), o.isForRole());
    }

    static String line(String value, int max, String name) {
        String clean = text(value, max, name);
        return clean == null ? null : clean.replaceAll("\\s+", " ");
    }

    /** Null if there is nothing in it */
    static String text(String value, int max, String name) {
        if (value == null || value.isBlank()) return null;
        if (value.length() > max) throw new IllegalArgumentException(name + " is longer than " + max + " characters");
        if (value.indexOf('\0') >= 0) throw new IllegalArgumentException(name + " contains invalid characters");
        return value.trim();
    }
}
