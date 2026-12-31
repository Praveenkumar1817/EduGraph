package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.intelligence.service.LearningMemoryService;
import com.project.knowledgegraph.intelligence.service.LearningWorkflowEngine;
import com.project.knowledgegraph.intelligence.repository.FeynmanAttemptRepository;
import com.project.knowledgegraph.interview.repository.InterviewAttemptRepository;
import com.project.knowledgegraph.learning.dto.ConceptStateDto;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import com.project.knowledgegraph.placement.domain.*;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation;
import com.project.knowledgegraph.placement.dto.InterviewTask;
import com.project.knowledgegraph.placement.dto.InterviewTask.Offer;
import com.project.knowledgegraph.placement.dto.JobAnalysis;
import com.project.knowledgegraph.placement.dto.JobAnalysis.Classification;
import com.project.knowledgegraph.placement.repository.*;
import com.project.knowledgegraph.testsupport.StubNeo4jClient;
import jakarta.persistence.EntityManager;
import org.mockito.Mockito;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.project.knowledgegraph.placement.PlacementFixtures.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * The placement services as they are, with repositories that keep their rows in memory. Only the AI service, the
 * knowledge graph and the learning state are stubs; a test changes them where it needs to.
 */
class PlacementStack {

    static final String ANN = "ann";

    final Map<UUID, PlacementOpportunity> opportunityRows = new LinkedHashMap<>();
    final Map<UUID, PlacementAnalysis> analysisRows = new LinkedHashMap<>();
    final Map<UUID, PlacementProject> projectRows = new LinkedHashMap<>();
    final Map<UUID, AdaptiveInterview> interviewRows = new LinkedHashMap<>();
    final Map<UUID, AdaptiveTurn> turnRows = new LinkedHashMap<>();
    final Map<UUID, CompetencyEvidence> evidenceRows = new LinkedHashMap<>();
    final Map<UUID, PreparationActivity> activityRows = new LinkedHashMap<>();
    final Map<UUID, PlanRevision> revisionRows = new LinkedHashMap<>();

    final PlacementOpportunityRepository opportunityRepo = repository(PlacementOpportunityRepository.class, opportunityRows, PlacementOpportunity::getId);
    final PlacementAnalysisRepository analysisRepo = repository(PlacementAnalysisRepository.class, analysisRows, PlacementAnalysis::getId);
    final PlacementProjectRepository projectRepo = repository(PlacementProjectRepository.class, projectRows, PlacementProject::getId);
    final AdaptiveInterviewRepository interviewRepo = repository(AdaptiveInterviewRepository.class, interviewRows, AdaptiveInterview::getId);
    final AdaptiveTurnRepository turnRepo = repository(AdaptiveTurnRepository.class, turnRows, AdaptiveTurn::getId);
    final CompetencyEvidenceRepository evidenceRepo = repository(CompetencyEvidenceRepository.class, evidenceRows, CompetencyEvidence::getId);
    final PreparationActivityRepository activityRepo = repository(PreparationActivityRepository.class, activityRows, PreparationActivity::getId);
    final PlanRevisionRepository revisionRepo = repository(PlanRevisionRepository.class, revisionRows, PlanRevision::getId);

    final InterviewAttemptRepository drills = mock(InterviewAttemptRepository.class);
    final FeynmanAttemptRepository teachBacks = mock(FeynmanAttemptRepository.class);
    final LearningMemoryService memory = mock(LearningMemoryService.class);
    final CognitiveStateService states = mock(CognitiveStateService.class);
    final PlacementGraph graph = mock(PlacementGraph.class);
    final PlacementAi ai = mock(PlacementAi.class);
    final JobPageFetcher pages = mock(JobPageFetcher.class);
    final LearningWorkflowEngine workflows = mock(LearningWorkflowEngine.class);
    final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);

    final StudentLock lock = new StudentLock(drills, mock(EntityManager.class));

    final CompetencyProfiles profiles = new CompetencyProfiles(analysisRepo, evidenceRepo, drills, teachBacks, graph);
    final PreparationPlanService plans = new PreparationPlanService(activityRepo, revisionRepo, opportunityRepo, projectRepo, profiles, workflows, lock);
    final OpportunityService opportunities = new OpportunityService(opportunityRepo, analysisRepo, interviewRepo, turnRepo, evidenceRepo, profiles, plans, graph, ai, pages, lock, transactions);
    final ProjectService projects = new ProjectService(projectRepo);
    final AdaptiveInterviewRecorder recorder = spy(new AdaptiveInterviewRecorder(interviewRepo, turnRepo, evidenceRepo, lock, memory, states, transactions));
    final AdaptiveInterviewService interviews = new AdaptiveInterviewService(opportunities, projects, profiles, interviewRepo, turnRepo, evidenceRepo, recorder, plans, ai, memory,
            StubNeo4jClient.answering((q, p) -> List.of()));

    final AtomicInteger tasks = new AtomicInteger();
    final Set<String> receipts = new HashSet<>();

    PlacementStack() {
        when(transactions.getTransaction(any())).thenAnswer(c -> new SimpleTransactionStatus());
        when(opportunityRepo.findTop50ByUserIdOrderByCreatedAtDesc(any())).thenAnswer(c -> newest(opportunityRows.values().stream().filter(o -> o.getUserId().equals(c.getArgument(0)))));
        when(analysisRepo.findByOpportunityIdOrderByVersionDesc(any())).thenAnswer(c -> versions(c.getArgument(0)));
        when(analysisRepo.findFirstByOpportunityIdOrderByVersionDesc(any())).thenAnswer(c -> versions(c.getArgument(0)).stream().findFirst());
        when(projectRepo.findTop50ByUserIdOrderByCreatedAtDesc(any())).thenAnswer(c -> newest(projectRows.values().stream().filter(p -> p.getUserId().equals(c.getArgument(0)))));
        when(projectRepo.countByUserId(any())).thenAnswer(c -> projectRows.values().stream().filter(p -> p.getUserId().equals(c.getArgument(0))).count());
        when(interviewRepo.findFirstByOpportunityIdAndStatus(any(), any())).thenAnswer(c -> interviewRows.values().stream()
                .filter(i -> i.getOpportunityId().equals(c.getArgument(0)) && i.getStatus() == c.getArgument(1)).findFirst());
        when(interviewRepo.findByOpportunityIdOrderByStartedAtDesc(any())).thenAnswer(c -> newest(interviewRows.values().stream().filter(i -> i.getOpportunityId().equals(c.getArgument(0)))));
        when(interviewRepo.findTop200ByUserIdOrderByStartedAtDesc(any())).thenAnswer(c -> newest(interviewRows.values().stream().filter(i -> i.getUserId().equals(c.getArgument(0)))));
        when(turnRepo.findByInterviewIdOrderByPositionAsc(any())).thenAnswer(c -> turnsOf(c.getArgument(0)));
        when(turnRepo.findByInterviewIdInOrderByAskedAtAsc(any())).thenAnswer(c -> turnRows.values().stream().filter(t -> c.<Collection<UUID>>getArgument(0).contains(t.getInterviewId())).toList());
        when(turnRepo.findTop400ByUserIdOrderByAskedAtDesc(any())).thenAnswer(c -> newest(turnRows.values().stream().filter(t -> t.getUserId().equals(c.getArgument(0)))));
        when(evidenceRepo.findByUserIdOrderByObservedAtAsc(any())).thenAnswer(c -> evidenceRows.values().stream().filter(e -> e.getUserId().equals(c.getArgument(0))).toList());
        when(evidenceRepo.findByUserIdAndCompetencyIdOrderByObservedAtDesc(any(), any())).thenAnswer(c -> newest(evidenceRows.values().stream()
                .filter(e -> e.getUserId().equals(c.getArgument(0)) && e.getCompetencyId().equals(c.getArgument(1)))));
        when(evidenceRepo.existsByUserIdAndTaskKeyAndThreadIdNot(any(), any(), any())).thenAnswer(c -> evidenceRows.values().stream()
                .anyMatch(e -> e.getUserId().equals(c.getArgument(0)) && e.getTaskKey().equals(c.getArgument(1)) && !e.getThreadId().equals(c.getArgument(2))));
        when(evidenceRepo.existsByUserIdAndCompetencyIdAndAnswerHashAndThreadIdNot(any(), any(), any(), any())).thenAnswer(c -> evidenceRows.values().stream()
                .anyMatch(e -> e.getUserId().equals(c.getArgument(0)) && e.getCompetencyId().equals(c.getArgument(1)) && e.getAnswerHash().equals(c.getArgument(2)) && !e.getThreadId().equals(c.getArgument(3))));
        when(activityRepo.findByOpportunityIdOrderByPositionAscCreatedAtAsc(any())).thenAnswer(c -> activityRows.values().stream()
                .filter(a -> a.getOpportunityId().equals(c.getArgument(0))).sorted(Comparator.comparing(PreparationActivity::getPosition)).toList());
        when(revisionRepo.findTop20ByOpportunityIdOrderByCreatedAtDesc(any())).thenAnswer(c -> newest(revisionRows.values().stream().filter(r -> ReflectionTestUtils.getField(r, "opportunityId").equals(c.getArgument(0)))));

        when(graph.verifiedConcepts()).thenReturn(List.of(Map.of("id", "c1", "name", "Concept c1", "domain", "OS")));
        when(graph.concepts(any(), any())).thenReturn(Map.of("c1", new PreparationPlanner.ConceptInfo("c1", "Concept c1", null, null, false, 0, List.of())));
        when(states.findAppliedEvaluation(any(), any(), any())).thenAnswer(c -> receipts.contains(c.<String>getArgument(2)) ? Optional.of("done") : Optional.empty());
        doAnswer(c -> receipts.add(c.getArgument(2))).when(states).markEvaluationApplied(any(), any(), any(), any());
        when(states.updateFromObservation(any(), any(), any(), anyDouble())).thenAnswer(c -> STATE.apply(c.getArgument(0)));

        analysed(competency("java", Classification.EXPLICIT_MANDATORY, 1, true, List.of(), List.of(InterviewMode.FUNDAMENTALS), "c1"), competency("dbms", Classification.EXPLICIT_MANDATORY));
        when(ai.nextTask(any(), any())).thenAnswer(c -> {
            Map<String, Object> request = c.getArgument(0);
            String competency = (String) request.get("competencyId");
            return new Offer(task("t" + tasks.incrementAndGet(), competency, (Level) request.get("difficulty"), competency.equals("java") ? "c1" : null), null, false);
        });
        when(ai.followUp(any(), any(), any(), any(), any(), any())).thenThrow(new DependencyException(HttpStatus.SERVICE_UNAVAILABLE, "down"));
    }

    static final Function<String, ConceptStateDto> STATE = user -> {
        ConceptStateDto dto = mock(ConceptStateDto.class);
        when(dto.updated()).thenReturn(true);
        when(dto.pMastery()).thenReturn(0.5);
        return dto;
    };

    void analysed(JobAnalysis.Competency... competencies) {
        when(ai.analyse(any(), any(), any())).thenReturn(analysis(competencies));
    }

    void answersAre(AnswerEvaluation first, AnswerEvaluation... more) {
        when(ai.evaluate(any(), any(), any(), any())).thenReturn(first, more);
    }

    /** An analysed job of ann */
    PlacementOpportunity job() {
        PlacementOpportunity o = opportunity(ANN);
        opportunityRows.put(o.getId(), o);
        opportunities.analyse(ANN, o.getId(), false);
        return o;
    }

    List<AdaptiveTurn> turnsOf(UUID interview) {
        return turnRows.values().stream().filter(t -> t.getInterviewId().equals(interview)).sorted(Comparator.comparingInt(AdaptiveTurn::getPosition)).toList();
    }

    private List<PlacementAnalysis> versions(UUID opportunity) {
        return analysisRows.values().stream().filter(a -> a.getOpportunityId().equals(opportunity)).sorted(Comparator.comparingInt(PlacementAnalysis::getVersion).reversed()).toList();
    }

    /** Rows are kept in the order in which they were stored */
    private static <T> List<T> newest(Stream<T> rows) {
        List<T> all = new ArrayList<>(rows.toList());
        Collections.reverse(all);
        return all;
    }

    private static <T, R extends JpaRepository<T, UUID>> R repository(Class<R> type, Map<UUID, T> rows, Function<T, UUID> id) {
        R repository = Mockito.mock(type);
        when(repository.save(any())).thenAnswer(c -> store(rows, id, c.getArgument(0)));
        when(repository.saveAndFlush(any())).thenAnswer(c -> store(rows, id, c.getArgument(0)));
        when(repository.findById(any())).thenAnswer(c -> Optional.ofNullable(rows.get(c.<UUID>getArgument(0))));
        doAnswer(c -> rows.remove(id.apply(c.getArgument(0)))).when(repository).delete(any());
        return repository;
    }

    private static <T> T store(Map<UUID, T> rows, Function<T, UUID> id, T row) {
        rows.put(id.apply(row), row);
        return row;
    }
}
