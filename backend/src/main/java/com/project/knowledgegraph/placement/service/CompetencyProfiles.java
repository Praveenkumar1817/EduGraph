package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.intelligence.domain.FeynmanAttempt;
import com.project.knowledgegraph.intelligence.repository.FeynmanAttemptRepository;
import com.project.knowledgegraph.interview.domain.InterviewQuestion;
import com.project.knowledgegraph.interview.repository.InterviewAttemptRepository;
import com.project.knowledgegraph.placement.domain.CompetencyEvidence;
import com.project.knowledgegraph.placement.domain.Dimension;
import com.project.knowledgegraph.placement.domain.Importance;
import com.project.knowledgegraph.placement.domain.Level;
import com.project.knowledgegraph.placement.domain.PlacementAnalysis;
import com.project.knowledgegraph.placement.domain.PlacementOpportunity;
import com.project.knowledgegraph.placement.dto.JobAnalysis;
import com.project.knowledgegraph.placement.repository.CompetencyEvidenceRepository;
import com.project.knowledgegraph.placement.repository.PlacementAnalysisRepository;
import com.project.knowledgegraph.placement.service.CompetencyEstimator.Estimate;
import com.project.knowledgegraph.placement.service.CompetencyEstimator.Observation;
import com.project.knowledgegraph.placement.service.CompetencyEstimator.Source;
import com.project.knowledgegraph.placement.service.PreparationPlanner.ConceptInfo;
import com.project.knowledgegraph.placement.service.ReadinessPolicy.Readiness;
import com.project.knowledgegraph.placement.service.RequirementPrioritizer.Priority;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * What is known about a student with regard to one job. Everything is computed from the stored evidence when it is
 * needed, so there is no second copy that could be out of date.
 */
@Service
public class CompetencyProfiles {

    private final PlacementAnalysisRepository analyses;
    private final CompetencyEvidenceRepository evidence;
    private final InterviewAttemptRepository drills;
    private final FeynmanAttemptRepository teachBacks;
    private final PlacementGraph graph;

    public CompetencyProfiles(PlacementAnalysisRepository analyses, CompetencyEvidenceRepository evidence, InterviewAttemptRepository drills,
                              FeynmanAttemptRepository teachBacks, PlacementGraph graph) {
        this.analyses = analyses;
        this.evidence = evidence;
        this.drills = drills;
        this.teachBacks = teachBacks;
        this.graph = graph;
    }

    /**
     * @param concepts those of the graph that belong to it, matched by name first
     * @param mastery  average of the concepts that were ever assessed, or null
     */
    public record Entry(Priority priority, Estimate estimate, List<ConceptInfo> concepts, Double mastery) {
        public JobAnalysis.Competency competency() { return priority.competency(); }
        public Importance importance() { return priority.importance(); }
    }

    /** @param entries the most important first */
    public record Profile(PlacementOpportunity opportunity, PlacementAnalysis analysis, List<Entry> entries, Map<String, ConceptInfo> concepts, Readiness readiness) {
        public Optional<Entry> entry(String competencyId) {
            return entries.stream().filter(e -> e.competency().id().equals(competencyId)).findFirst();
        }

        public Level target() { return analysis.getResult().targetLevel(); }
    }

    public Optional<Profile> find(PlacementOpportunity opportunity) {
        return analyses.findFirstByOpportunityIdOrderByVersionDesc(opportunity.getId()).map(a -> build(opportunity, a));
    }

    public Profile require(PlacementOpportunity opportunity) {
        return find(opportunity).orElseThrow(() -> new ConflictException("Analyse the job description first"));
    }

    /** The names of the competencies of a job by id */
    public Map<String, String> names(java.util.UUID opportunityId) {
        return analyses.findFirstByOpportunityIdOrderByVersionDesc(opportunityId).map(a -> a.getResult().competencies().stream()
                .collect(Collectors.toMap(JobAnalysis.Competency::id, JobAnalysis.Competency::name))).orElse(Map.of());
    }

    private Profile build(PlacementOpportunity opportunity, PlacementAnalysis analysis) {
        String userId = opportunity.getUserId();
        List<Priority> priorities = RequirementPrioritizer.prioritize(analysis.getResult());
        Map<String, ConceptInfo> concepts = graph.concepts(userId, priorities.stream().flatMap(p -> p.competency().concepts().stream())
                .map(JobAnalysis.Concept::conceptId).distinct().toList());
        Map<String, List<Observation>> interviews = evidence.findByUserIdOrderByObservedAtAsc(userId).stream()
                .collect(Collectors.groupingBy(CompetencyEvidence::getCompetencyId, Collectors.mapping(CompetencyProfiles::observation, Collectors.toList())));
        Map<String, List<Observation>> others = otherActivities(userId);

        Level target = analysis.getResult().targetLevel();
        Instant now = Instant.now();
        List<Entry> entries = priorities.stream().map(p -> {
            // A concept that was only found by its meaning can be shown and studied, but its results are no evidence
            List<JobAnalysis.Concept> mapped = p.competency().concepts();
            List<ConceptInfo> own = mapped.stream().map(c -> concepts.get(c.conceptId())).filter(Objects::nonNull).toList();
            List<ConceptInfo> certain = mapped.stream().filter(c -> !c.uncertain()).map(c -> concepts.get(c.conceptId())).filter(Objects::nonNull).toList();
            List<Double> known = certain.stream().map(ConceptInfo::mastery).filter(Objects::nonNull).toList();
            Double mastery = known.isEmpty() ? null : known.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
            List<Observation> observations = new ArrayList<>(interviews.getOrDefault(p.competency().id(), List.of()));
            certain.forEach(c -> observations.addAll(others.getOrDefault(c.id(), List.of())));
            return new Entry(p, CompetencyEstimator.estimate(p.competency().dimensions(), observations, mastery, certain.stream().mapToInt(ConceptInfo::openMisconceptions).sum(), target, now), own, mastery);
        }).toList();
        return new Profile(opportunity, analysis, entries, concepts, ReadinessPolicy.assess(entries.stream()
                .map(e -> new ReadinessPolicy.Item(e.competency().id(), e.competency().name(), e.importance(), e.estimate())).toList()));
    }

    static Observation observation(CompetencyEvidence e) {
        return new Observation(e.getDimension(), e.getLevel(), e.getScore(), e.getCertainty(), e.isIndependent(), e.getObservedAt(), Source.ADAPTIVE_INTERVIEW);
    }

    /** Role drills and teach-backs, by concept. They are read from their own tables, and only as far as they counted there. */
    private Map<String, List<Observation>> otherActivities(String userId) {
        Map<String, List<Observation>> byConcept = new HashMap<>();
        for (Object[] row : drills.findCounted(userId)) {
            InterviewQuestion.Difficulty difficulty = (InterviewQuestion.Difficulty) row[1];
            Dimension dimension = switch (difficulty) {
                case BASIC -> Dimension.CONCEPTUAL_UNDERSTANDING;
                case INTERMEDIATE -> Dimension.TECHNICAL_EXPLANATION;
                case PRACTICAL -> Dimension.PRACTICAL_APPLICATION;
            };
            byConcept.computeIfAbsent((String) row[0], k -> new ArrayList<>()).add(new Observation(dimension,
                    difficulty == InterviewQuestion.Difficulty.BASIC ? Level.FOUNDATIONAL : Level.INTERMEDIATE, ((Number) row[2]).doubleValue() / 100,
                    EvidencePolicy.OTHER_ACTIVITY_CERTAINTY, true, (Instant) row[3], Source.ROLE_DRILL));
        }
        for (FeynmanAttempt a : teachBacks.findByUserIdAndCountedTrue(userId)) {
            if (a.getEvidenceScore() == null) continue;
            byConcept.computeIfAbsent(a.getConceptId(), k -> new ArrayList<>()).add(new Observation(Dimension.TECHNICAL_EXPLANATION, Level.FOUNDATIONAL,
                    Math.max(0, Math.min(1, a.getEvidenceScore())), EvidencePolicy.OTHER_ACTIVITY_CERTAINTY, true, a.getCreatedAt(), Source.TEACH_BACK));
        }
        return byConcept;
    }
}
