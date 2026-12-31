package com.project.knowledgegraph.interview.service;

import com.project.knowledgegraph.intelligence.service.LearningMemoryService;
import com.project.knowledgegraph.interview.domain.RoleProfileRegistry;
import com.project.knowledgegraph.interview.dto.RoleReadiness;
import com.project.knowledgegraph.interview.dto.RoleReadiness.*;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import com.project.knowledgegraph.testsupport.StubNeo4jClient;
import org.junit.jupiter.api.Test;
import org.springframework.data.neo4j.core.Neo4jClient;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Readiness on a graph of rows, with the real state reading, forgetting curve and prerequisite order. */
class InterviewReadinessServiceTest {

    private final List<Map<String, Object>> concepts = new ArrayList<>();
    private final List<Map<String, Object>> states = new ArrayList<>();
    private final List<Map<String, Object>> edges = new ArrayList<>();
    private final LearningMemoryService memory = mock(LearningMemoryService.class);

    private final Neo4jClient graph = StubNeo4jClient.answering((cypher, params) -> {
        if (cypher.contains("RETURN DISTINCT c.domain")) {
            return concepts.stream().map(c -> c.get("domain")).distinct().map(d -> Map.of("domain", d)).toList();
        }
        if (cypher.contains("AS passages")) {
            Collection<?> wanted = (Collection<?>) params.get("domains");
            return concepts.stream().filter(c -> wanted.contains(c.get("domain")) || Boolean.TRUE.equals(c.get("upstream"))).toList();
        }
        if (cypher.contains(":HAS_STATE")) return "ann".equals(params.get("uid")) ? states : List.of();
        if (cypher.contains("AS src")) return edges;
        throw new AssertionError(cypher);
    });
    private final InterviewReadinessService service = new InterviewReadinessService(
            new RoleProfileRegistry(), new CognitiveStateService(graph), memory, graph);

    private void concept(String id, String domain, int passages) {
        concepts.add(new HashMap<>(Map.of("id", id, "name", id.toUpperCase(Locale.ROOT), "domain", domain, "passages", passages,
                "coveredBy", List.of(), "mentionedIn", passages > 0 ? List.of("notes-" + domain) : List.of())));
    }

    /** @param daysAgo since the last review; 0 gives a recall of 100%, and 9 with a stability of 1 gives 50% */
    private void state(String id, double mastery, int daysAgo) {
        states.add(Map.of("conceptId", id, "pMastery", mastery, "stability", 1.0, "channelSource", "QUIZ_ANSWER",
                "lastReviewedAt", Instant.now().minus(daysAgo, ChronoUnit.DAYS).toString()));
    }

    private void requires(String dependent, String prerequisite) {
        edges.add(Map.of("src", prerequisite, "dst", dependent, "conf", 0.9));
    }

    private RoleReadiness backend() {
        return service.assess("ann", "backend-developer", null);
    }

    private static Domain domain(RoleReadiness r, String name) {
        return r.domains().stream().filter(d -> d.domain().equals(name)).findFirst().orElseThrow();
    }

    private static List<String> gapIds(RoleReadiness r) {
        return r.gaps().stream().map(Gap::conceptId).toList();
    }

    @Test
    void readinessCombinesMasteryAndRecallAndWeighsTheAssessedDomains() {
        concept("sql", "DBMS", 2);
        concept("joins", "DBMS", 1);
        state("sql", 0.90, 0);   // 0.7 * 0.9 + 0.3 * 1.0 = 0.93
        state("joins", 0.80, 9); // 0.7 * 0.8 + 0.3 * 0.5 = 0.71
        concept("process", "OS", 1);
        state("process", 0.50, 0); // 0.65
        RoleReadiness r = backend();

        Domain dbms = domain(r, "DBMS");
        assertEquals(82.0, dbms.readinessPct());
        assertEquals(List.of(85.0, 75.0), List.of(dbms.masteryPct(), dbms.recallPct()));
        assertEquals(List.of(1, 0, 0, 1), List.of(dbms.mastered(), dbms.developing(), dbms.weak(), dbms.fading()));
        assertEquals(FloorStatus.MET, dbms.floorStatus());
        assertEquals(List.of("OS"), domain(r, "Operating Systems").graphDomains());
        assertEquals(65.0, domain(r, "Operating Systems").readinessPct());
        // (0.25 * 82 + 0.20 * 65) / 0.45; domains without anything to assess do not count as 0
        assertEquals(74.4, r.overallReadinessPct());
        assertEquals(45.0, r.assessedWeightPct());
        assertEquals(45.0, r.corpusCoveragePct());
        assertEquals(List.of(), r.knockouts());
    }

    @Test
    void aMustHaveDomainBelowItsFloorIsAKnockoutButAnotherDomainIsNot() {
        concept("sql", "DBMS", 1);
        state("sql", 0.40, 0); // 0.58
        concept("process", "OS", 1);
        state("process", 0.10, 0);
        RoleReadiness r = backend();
        assertEquals(FloorStatus.BELOW_FLOOR, domain(r, "DBMS").floorStatus());
        assertEquals(60.0, domain(r, "DBMS").floorPct());
        assertEquals(FloorStatus.NONE, domain(r, "Operating Systems").floorStatus());
        assertEquals(List.of("DBMS"), r.knockouts());
        assertTrue(r.gaps().stream().filter(g -> g.conceptId().equals("sql")).findFirst().orElseThrow()
                .reasons().contains("must-have domain below 60% floor"));

        states.clear();
        state("sql", 0.45, 0); // 0.615
        assertEquals(FloorStatus.MET, domain(backend(), "DBMS").floorStatus());
    }

    @Test
    void aDomainWithoutConceptsOrMaterialHasNoReadinessInsteadOfZero() {
        concept("tree", "DSA", 0); // a concept, but nothing uploaded
        RoleReadiness r = backend();
        for (String name : List.of("DSA", "DBMS")) {
            Domain d = domain(r, name);
            assertEquals(DomainStatus.NO_MATERIAL_YET, d.status());
            assertNull(d.readinessPct());
            assertEquals(FloorStatus.NOT_ASSESSED, d.floorStatus());
        }
        assertEquals(1, domain(r, "DSA").uncovered());
        assertNull(r.overallReadinessPct());
        assertEquals(0.0, r.corpusCoveragePct());
        assertEquals(List.of(), r.knockouts());

        state("tree", 0.90, 0); // known from a quiz: still no material, but no reason to hide the result
        assertEquals(DomainStatus.NO_MATERIAL_YET, domain(backend(), "DSA").status());
        assertEquals(93.0, backend().overallReadinessPct());
    }

    @Test
    void whatWasNeverTestedCountsLittleAndIsNotCalledWeak() {
        concept("sql", "DBMS", 1);
        concept("joins", "DBMS", 1);
        states.add(Map.of("conceptId", "joins", "pMastery", 0.9, "stability", 5.0, "channelSource", "MIGRATION",
                "lastReviewedAt", Instant.now().toString())); // an assumption, not an answer
        Domain d = domain(backend(), "DBMS");
        assertEquals(DomainStatus.INSUFFICIENT_EVIDENCE, d.status());
        assertEquals(14.0, d.readinessPct());
        assertEquals(List.of(2, 0), List.of(d.insufficientEvidence(), d.weak()));
        assertNull(d.masteryPct());
        Gap gap = backend().gaps().get(0);
        assertEquals(ConceptStatus.INSUFFICIENT_EVIDENCE, gap.status());
        assertNull(gap.masteryPct());
        assertTrue(gap.priorityReason().contains("ot tested yet"), gap.priorityReason());
    }

    @Test
    void prerequisitesComeBeforeWhatDependsOnThemWhateverTheirMastery() {
        for (String id : List.of("graphs", "traversal", "trees", "sorting")) concept(id, "DSA", 1);
        requires("graphs", "traversal");
        requires("traversal", "trees");
        state("graphs", 0.05, 0);
        state("traversal", 0.30, 0);
        state("trees", 0.32, 0);
        state("sorting", 0.01, 0);
        RoleReadiness r = service.assess("ann", "dsa-sde1", null);
        assertEquals(List.of("trees", "traversal", "sorting", "graphs"), gapIds(r));
        Gap trees = r.gaps().get(0);
        assertEquals(1, trees.order());
        assertEquals(Position.FOUNDATION, trees.position());
        assertEquals(2, trees.unlockCount());
        assertEquals("Blocks 2 downstream DSA-Focused SDE-1 concepts (TRAVERSAL, GRAPHS); mastery 32%; "
                + "must-have domain below 60% floor", trees.priorityReason());
        assertEquals(List.of("TRAVERSAL", "TREES"), r.gaps().get(3).waitsFor());
        assertEquals(Position.DEPENDENT, r.gaps().get(3).position());
        assertEquals(Position.STANDALONE, r.gaps().get(2).position());
    }

    @Test
    void anOrderThroughAMasteredConceptIsKept() {
        for (String id : List.of("a-last", "middle", "z-first")) concept(id, "DSA", 1);
        requires("a-last", "middle");
        requires("middle", "z-first");
        state("a-last", 0.1, 0);
        state("middle", 0.95, 0);
        state("z-first", 0.6, 0);
        assertEquals(List.of("z-first", "a-last"), gapIds(service.assess("ann", "dsa-sde1", null)));
    }

    @Test
    void tiesAreBrokenByDomainWeightTimesUnlockedConcepts() {
        for (String id : List.of("os-base", "os-1", "os-2")) concept(id, "OS", 1);       // 0.20 * 2
        for (String id : List.of("db-base", "db-1", "db-2")) concept(id, "DBMS", 1);     // 0.25 * 2
        for (String id : List.of("oop-base", "oop-1", "oop-2", "oop-3")) concept(id, "OOP", 1); // 0.10 * 3
        List.of("os-1", "os-2").forEach(id -> requires(id, "os-base"));
        List.of("db-1", "db-2").forEach(id -> requires(id, "db-base"));
        List.of("oop-1", "oop-2", "oop-3").forEach(id -> requires(id, "oop-base"));
        assertEquals(List.of("db-base", "os-base", "oop-base"), gapIds(backend()).subList(0, 3));
    }

    @Test
    void aWeakPrerequisiteFromOutsideTheRoleIsAGapAndAStrongOneIsNot() {
        concept("sql", "DBMS", 1);
        state("sql", 0.3, 0);
        for (String id : List.of("sets", "logic")) {
            concept(id, "Mathematics", 0);
            concepts.get(concepts.size() - 1).put("upstream", true);
            requires("sql", id);
        }
        state("sets", 0.2, 0);
        state("logic", 0.9, 0);
        RoleReadiness r = backend();
        assertEquals(List.of("sets", "sql"), gapIds(r));
        assertFalse(r.gaps().get(0).hasMaterial());
        assertEquals(1, domain(r, "DBMS").totalConcepts(), "it does not count for the role itself");
        assertEquals(List.of("sql"), r.concepts().stream().map(ConceptOption::conceptId).toList());
    }

    @Test
    void fadingMemoryAndOpenMisconceptionsAreGapsAndMasteredConceptsAreNot() {
        for (String id : List.of("fresh", "fading", "wrong")) {
            concept(id, "OS", 1);
            state(id, 0.95, id.equals("fading") ? 9 : 0);
        }
        when(memory.countOpenMisconceptions("ann")).thenReturn(Map.of("wrong", 1));
        RoleReadiness r = backend();
        assertEquals(List.of("wrong", "fading"), gapIds(r));
        assertEquals("Recall down to 50%", r.gaps().get(1).priorityReason());
        assertEquals("1 active misconception from earlier answers", r.gaps().get(0).priorityReason().toLowerCase(Locale.ROOT));
    }

    @Test
    void aCycleInTheGraphDoesNotHideAGap() {
        for (String id : List.of("a", "b", "c")) concept(id, "DSA", 1);
        requires("b", "a");
        requires("c", "b");
        edges.add(Map.of("src", "c", "dst", "a", "conf", 0.4));
        RoleReadiness r = backend();
        assertEquals(List.of("a", "b", "c"), gapIds(r));
        assertEquals(List.of("B", "C"), r.gaps().get(0).unlocks());
    }

    @Test
    void anotherStudentsAnswersAreNotUsed() {
        concept("sql", "DBMS", 1);
        state("sql", 0.9, 0);
        assertEquals(14.0, service.assess("bob", "backend-developer", null).overallReadinessPct());
        verify(memory).countOpenMisconceptions("bob");
    }

    @Test
    void aWrongAnswerNeverRaisesTheReadiness() {
        concept("sql", "DBMS", 1);
        double untested = backend().overallReadinessPct();
        state("sql", 0.18, 0); // answered just now, and wrong
        assertEquals(12.6, backend().overallReadinessPct());
        assertTrue(backend().overallReadinessPct() < untested);

        states.clear();
        state("sql", 0.80, 0);
        assertEquals(86.0, backend().overallReadinessPct());
        when(memory.countOpenMisconceptions("ann")).thenReturn(Map.of("sql", 1));
        assertEquals(56.0, backend().overallReadinessPct()); // recalled, but partly wrong
    }

    @Test
    void anUnknownRoleIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> service.assess("ann", "astronaut", null));
    }
}
