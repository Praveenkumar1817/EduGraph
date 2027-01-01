package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import com.project.knowledgegraph.placement.domain.AdaptiveInterview;
import com.project.knowledgegraph.placement.domain.AdaptiveTurn;
import com.project.knowledgegraph.placement.domain.CompetencyEvidence;
import com.project.knowledgegraph.placement.domain.CompetencyState;
import com.project.knowledgegraph.placement.domain.Dimension;
import com.project.knowledgegraph.placement.domain.PlacementAnalysis;
import com.project.knowledgegraph.placement.domain.PlacementProject;
import com.project.knowledgegraph.placement.domain.PreparationActivity;
import com.project.knowledgegraph.placement.dto.InterviewTask;
import com.project.knowledgegraph.placement.dto.JobAnalysis;
import com.project.knowledgegraph.placement.dto.PlacementViews;
import com.project.knowledgegraph.placement.service.CompetencyEstimator.Estimate;
import com.project.knowledgegraph.placement.service.CompetencyProfiles.Entry;
import com.project.knowledgegraph.placement.service.CompetencyProfiles.Profile;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Turns what is stored or computed into responses. What would give an answer away is left out here. */
final class PlacementMapper {

    static final String READINESS_NOTE = "This says what you have demonstrated so far. It is not a chance of passing the interview.";

    private PlacementMapper() {}

    static Integer pct(Double share) {
        return share == null ? null : (int) Math.round(share * 100);
    }

    static PlacementViews.Requirements requirements(PlacementAnalysis a) {
        JobAnalysis r = a.getResult();
        return new PlacementViews.Requirements(a.getVersion(), a.getCreatedAt(), r.targetLevel(), r.targetLevelReason(), r.experience(), r.extractor(), r.requirements(), r.research());
    }

    static PlacementViews.Competency competency(Entry entry) {
        JobAnalysis.Competency c = entry.competency();
        Estimate e = entry.estimate();
        Map<String, Boolean> uncertain = c.concepts().stream().collect(Collectors.toMap(JobAnalysis.Concept::conceptId, JobAnalysis.Concept::uncertain, (a, b) -> a));
        return new PlacementViews.Competency(c.id(), c.name(), c.area(), c.description(), c.classification(), entry.importance(), entry.priority().reasons(), c.standing(),
                c.namedAs(), c.requirementIds(), c.modes(), c.buildsOn(),
                entry.concepts().stream().map(k -> new PlacementViews.Concept(k.id(), k.name(), uncertain.getOrDefault(k.id(), false), pct(k.mastery()), pct(k.recall()), k.hasMaterial(), k.openMisconceptions())).toList(),
                c.missingConcepts(), pct(entry.mastery()), e.state(), e.reason(), pct(e.ability()), pct(e.confidence()), e.observations(), e.practice(), e.lastObservedAt(),
                e.dimensions().stream().map(d -> new PlacementViews.DimensionState(d.dimension(), d.dimension().label(), d.state(), pct(d.ability()), pct(d.confidence()), d.observations(), d.shownAt(), d.required())).toList());
    }

    static PlacementViews.Readiness readiness(ReadinessPolicy.Readiness r) {
        return new PlacementViews.Readiness(r.state(), r.reason(), r.demonstrated(), r.assessed(), r.required(), r.open());
    }

    static PlacementViews.ReadinessDetail readinessDetail(Profile p) {
        List<PlacementViews.DimensionReadiness> dimensions = new ArrayList<>();
        for (Dimension d : Dimension.values()) {
            List<CompetencyState> states = p.entries().stream().filter(e -> e.importance().required()).map(e -> e.estimate().dimension(d))
                    .filter(java.util.Objects::nonNull).map(CompetencyEstimator.DimensionEstimate::state).toList();
            if (states.isEmpty()) continue;
            int demonstrated = (int) states.stream().filter(CompetencyState::demonstrated).count();
            int developing = (int) states.stream().filter(s -> s == CompetencyState.DEVELOPING).count();
            dimensions.add(new PlacementViews.DimensionReadiness(d, d.label(), demonstrated, developing, states.size() - demonstrated - developing));
        }
        return new PlacementViews.ReadinessDetail(readiness(p.readiness()), dimensions, READINESS_NOTE);
    }

    static PlacementViews.Activity activity(PreparationActivity a) {
        boolean planned = a.getStatus() == PreparationActivity.Status.PLANNED;
        return new PlacementViews.Activity(a.getId(), a.getType(), a.getTitle(), a.getCompetencyId(), a.getCompetencyName(), a.getDimension(), a.getMode(), a.getConceptId(), a.getConceptName(),
                a.getImportance(), a.getReason(), a.getEvidence(), a.getPrerequisite(), a.getDemonstrates(), a.getMinutes(), a.getScheduledFor(),
                planned && a.getScheduledFor() != null && a.getScheduledFor().isBefore(LocalDate.now()), a.getStatus(), a.getStatusReason(), a.getClosedAt());
    }

    static PlacementViews.Project project(PlacementProject p) {
        return new PlacementViews.Project(p.getId(), p.getName(), p.getSummary(), p.getContribution(), p.getTechnologies(), p.getDocumentation(), p.getDocumentName(), p.getUpdatedAt());
    }

    /** @param names of the competencies by id */
    static PlacementViews.Turn turn(AdaptiveTurn t, Map<String, String> names) {
        InterviewTask k = t.getTask();
        var e = t.getEvaluation();
        return new PlacementViews.Turn(t.getId(), t.getPosition(), t.getThreadId(), t.getAction(), t.getFollowUpType(), t.getPrompt(), t.getReason(), t.isRevisit(),
                k.competencyId(), names.getOrDefault(k.competencyId(), k.competencyId()), k.conceptName(), k.difficulty(), k.title(), k.kind(), k.grounding(), sources(k.citations()),
                k.code(), k.codeLanguage(), k.log(), k.coding(), k.minutes(), t.getAskedAt(), t.getAnsweredAt(), t.getAnswer(), t.getCode(), t.getLanguage(),
                e == null ? null : e.verdict(), e == null ? null : e.feedback(), e == null ? null : e.execution());
    }

    private static List<Evidence> sources(List<Evidence> citations) {
        return citations.stream().map(e -> new Evidence(e.chunkId(), e.resourceId(), e.resourceTitle(), e.pageNumber(), null, null)).distinct().toList();
    }

    static PlacementViews.Interview interview(AdaptiveInterview i, List<AdaptiveTurn> turns, Map<String, String> names, String notice) {
        boolean pending = i.getStatus() == AdaptiveInterview.Status.ACTIVE && !turns.isEmpty() && turns.get(turns.size() - 1).answered();
        return new PlacementViews.Interview(i.getId(), i.getOpportunityId(), i.getMode(), i.getMode().label(), i.getStatus(), i.getTargetLevel(), i.getMinutes(), i.getMaxTurns(),
                i.getStartedAt(), i.deadline(), i.getEndedAt(), i.getEndReason(), turns.stream().map(t -> turn(t, names)).toList(), pending, notice);
    }

    static PlacementViews.EvidenceItem evidence(CompetencyEvidence e, List<AdaptiveTurn> thread) {
        AdaptiveTurn opening = thread.isEmpty() ? null : thread.get(0);
        return new PlacementViews.EvidenceItem(e.getInterviewId(), e.getThreadId(), e.getDimension(), e.getLevel(), e.getMode(), pct(e.getScore()), pct(e.getCertainty()), e.isIndependent(),
                e.getNote(), e.getObservedAt(), opening == null ? null : opening.getPrompt(), opening == null ? null : opening.getAnswer(), Math.max(0, thread.size() - 1));
    }
}
