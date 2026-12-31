package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.placement.domain.*;
import com.project.knowledgegraph.placement.domain.PreparationActivity.Type;
import com.project.knowledgegraph.placement.dto.JobAnalysis;
import com.project.knowledgegraph.placement.dto.JobAnalysis.Classification;
import com.project.knowledgegraph.placement.service.CompetencyEstimator.Observation;
import com.project.knowledgegraph.placement.service.PreparationPlanner.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.project.knowledgegraph.placement.PlacementFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

class PreparationPlannerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 5, 4);

    private static ConceptInfo concept(String id, Double mastery, Double recall, boolean material, int misconceptions, String... prerequisites) {
        return new ConceptInfo(id, "Concept " + id, mastery, recall, material, misconceptions, List.of(prerequisites));
    }

    private static Target target(JobAnalysis.Competency c, List<Observation> observations, ConceptInfo... concepts) {
        return new Target(RequirementPrioritizer.prioritize(analysis(c)).get(0), CompetencyEstimator.estimate(c.dimensions(), observations, null, 0, Level.INTERMEDIATE, Instant.now()), List.of(concepts), List.of("Paging"));
    }

    private static Plan plan(LocalDate date, int minutes, List<InterviewMode> preferred, Set<String> done, Target... targets) {
        Map<String, ConceptInfo> all = Stream.of(targets).flatMap(t -> t.concepts().stream()).collect(Collectors.toMap(ConceptInfo::id, Function.identity(), (a, b) -> a));
        return PreparationPlanner.plan(new Situation(List.of(targets), all, TODAY, date, minutes, preferred, true, done));
    }

    private static List<Type> types(Plan p) {
        return p.activities().stream().map(a -> a.proposal().type()).toList();
    }

    private static JobAnalysis.Competency required(String id) {
        return competency(id, Classification.EXPLICIT_MANDATORY);
    }

    @Test
    void theActivityFollowsFromWhatIsMissing() {
        assertTrue(types(plan(null, 60, List.of(), Set.of(), target(required("os"), List.of(), concept("c1", null, null, true, 0)))).containsAll(List.of(Type.STUDY_CONCEPT, Type.INTERVIEW_QUESTION)));
        assertEquals(Type.REVISIT_MISCONCEPTION, types(plan(null, 60, List.of(), Set.of(), target(required("os"), List.of(), concept("c1", 0.7, 0.9, true, 1)))).get(0));
        assertTrue(types(plan(null, 60, List.of(), Set.of(), target(required("os"), List.of(), concept("c1", 0.8, 0.4, true, 0)))).containsAll(List.of(Type.REVISE_CONCEPT, Type.FEYNMAN_EXPLANATION)));
        assertTrue(types(plan(null, 60, List.of(), Set.of(), target(required("os"), List.of()))).contains(Type.ADD_MATERIAL));
        JobAnalysis.Competency coding = new JobAnalysis.Competency("dsa", "DSA", "A", "d", List.of(Dimension.PROBLEM_SOLVING, Dimension.DEBUGGING), List.of(InterviewMode.DSA, InterviewMode.DEBUGGING), List.of(),
                Classification.EXPLICIT_MANDATORY, 0.9, List.of(), 1, false, false, List.of(), false, List.of(), List.of());
        assertEquals(List.of(Type.CODING_PROBLEM, Type.DEBUGGING), types(plan(null, 60, List.of(), Set.of(), target(coding, List.of()))));
        assertEquals(List.of(Type.DEBUGGING, Type.CODING_PROBLEM), types(plan(null, 60, List.of(InterviewMode.DEBUGGING), Set.of(), target(coding, List.of()))));
    }

    @Test
    void missingMaterialDoesNotHoldUpPractice() {
        assertEquals(List.of(Type.INTERVIEW_QUESTION, Type.ADD_MATERIAL), types(plan(null, 60, List.of(), Set.of(), target(required("os"), List.of()))));
    }

    @Test
    void aWeakPrerequisiteComesFirst() {
        ConceptInfo base = concept("base", 0.2, 0.9, true, 0), top = concept("top", null, null, true, 0, "base");
        List<Proposal> study = plan(null, 60, List.of(), Set.of(), target(required("os"), List.of(), top, base)).activities().stream().map(Scheduled::proposal).filter(p -> p.type() == Type.STUDY_CONCEPT).toList();
        assertEquals(List.of("base", "top"), study.stream().map(Proposal::conceptId).toList());
        assertEquals("Concept base", study.get(1).prerequisite());
    }

    @Test
    void everyActivitySaysWhy() {
        for (Scheduled s : plan(null, 60, List.of(), Set.of(), target(required("os"), List.of(), concept("c1", null, null, true, 0)), target(required("java"), List.of())).activities()) {
            Proposal p = s.proposal();
            for (String text : List.of(p.title(), p.reason(), p.evidence(), p.demonstrates())) assertFalse(text.isBlank());
            assertNotNull(p.importance());
        }
    }

    @Test
    void whatMattersMostComesFirstAndHintsAreIgnored() {
        Plan p = plan(null, 60, List.of(), Set.of(), target(competency("docker", Classification.EXPLICIT_PREFERRED), List.of()), target(required("java"), List.of()), target(competency("ml", Classification.WEAKLY_INFERRED), List.of()));
        assertEquals("java", p.activities().get(0).proposal().competencyId());
        assertTrue(p.activities().stream().noneMatch(a -> "ml".equals(a.proposal().competencyId())));
    }

    @Test
    void whatIsConsistentlyDemonstratedNeedsNothing() {
        List<Observation> strong = KNOWLEDGE.stream().flatMap(d -> Stream.of(0, 1, 2, 3).map(day -> observed(d, Level.INTERMEDIATE, 1, day))).toList();
        assertTrue(plan(null, 60, List.of(), Set.of(), target(required("os"), strong, concept("c1", null, null, true, 0))).activities().stream().allMatch(a -> a.proposal().type() == Type.MOCK_INTERVIEW));
    }

    @Test
    void theScheduleRespectsTheDateAndTheDailyTime() {
        Target[] many = Stream.of("a", "b", "c", "d", "e", "f").map(id -> target(required(id), List.of(), concept("k" + id, null, null, true, 0))).toArray(Target[]::new);
        Plan p = plan(TODAY.plusDays(3), 45, List.of(), Set.of(), many);
        assertTrue(p.leftOut() > 0);
        Map<LocalDate, Integer> perDay = p.activities().stream().filter(a -> a.day() != null).collect(Collectors.groupingBy(Scheduled::day, Collectors.summingInt(a -> a.proposal().minutes())));
        assertTrue(perDay.keySet().stream().allMatch(d -> !d.isBefore(TODAY) && d.isBefore(TODAY.plusDays(3))));
        assertTrue(p.activities().stream().mapToInt(a -> a.proposal().minutes()).sum() <= 3 * 45);
        assertFalse(plan(TODAY, 45, List.of(), Set.of(), many).activities().isEmpty(), "also on the day of the interview");
    }

    @Test
    void whatWasJustDoneIsNotProposedAgain() {
        Target t = target(required("os"), List.of(), concept("c1", null, null, true, 0));
        String key = plan(null, 60, List.of(), Set.of(), t).activities().get(0).proposal().key();
        assertTrue(plan(null, 60, List.of(), Set.of(key), t).activities().stream().noneMatch(a -> a.proposal().key().equals(key)));
    }

    @Test
    void aRehearsalComesOnceThereIsSomethingToRehearse() {
        Target asked = target(required("os"), List.of(observed(Dimension.CONCEPTUAL_UNDERSTANDING, Level.INTERMEDIATE, 1, 0))), open = target(required("java"), List.of());
        assertFalse(types(plan(null, 60, List.of(), Set.of(), open)).contains(Type.MOCK_INTERVIEW));
        assertTrue(types(plan(null, 60, List.of(), Set.of(), asked, open)).contains(Type.MOCK_INTERVIEW));
    }

    @Test
    void theKeyStaysTheSameWhenOnlyTheEvidenceChanges() {
        Target before = target(required("os"), List.of()), after = target(required("os"), List.of(observed(Dimension.CONCEPTUAL_UNDERSTANDING, Level.INTERMEDIATE, 0, 0)));
        Function<Target, Set<String>> practice = t -> plan(null, 60, List.of(), Set.of(), t).activities().stream().map(Scheduled::proposal).filter(p -> p.type() == Type.INTERVIEW_QUESTION).map(Proposal::key).collect(Collectors.toSet());
        assertEquals(practice.apply(before), practice.apply(after));
    }
}
