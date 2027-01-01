package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.auth.AuthException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.governance.service.ExamGovernanceService;
import com.project.knowledgegraph.intelligence.domain.LearningPlanItem;
import com.project.knowledgegraph.intelligence.repository.LearningGoalRepository;
import com.project.knowledgegraph.intelligence.repository.LearningPlanItemRepository;
import com.project.knowledgegraph.intelligence.repository.LearningPlanRepository;
import com.project.knowledgegraph.intelligence.service.GoalAndPlanningEngine;
import com.project.knowledgegraph.intelligence.service.LearningMemoryService;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.junit.jupiter.api.*;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.springframework.data.neo4j.core.DatabaseSelectionProvider;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.data.neo4j.core.transaction.Neo4jTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Runs the diagnosis, planner, recommender and course ownership Cypher on a real Neo4j. Not part of {@code mvn test}; run it with
 * <pre>./mvnw test -Dtest=GraphQueryScopingIT</pre>
 * Every test works in a transaction that is rolled back, so the database is left untouched.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GraphQueryScopingIT {

    private static final String RUN = UUID.randomUUID().toString().substring(0, 8);
    private static final String USER = "it-" + RUN;
    private static final String DBMS = "DBMS-" + RUN;

    private Driver driver;
    private Neo4jClient client;
    private Neo4jTransactionManager transactions;
    private TransactionStatus transaction;

    @BeforeAll
    void connect() {
        driver = GraphDatabase.driver(env("NEO4J_URI", "bolt://localhost:7687"),
                AuthTokens.basic(env("NEO4J_USERNAME", "neo4j"), env("NEO4J_PASSWORD", "password")));
        DatabaseSelectionProvider database = DatabaseSelectionProvider.getDefaultSelectionProvider();
        client = Neo4jClient.with(driver).withDatabaseSelectionProvider(database).build();
        transactions = new Neo4jTransactionManager(driver, database);
    }

    @AfterAll
    void disconnect() {
        driver.close();
    }

    /**
     * discrete-math (Math) -> relations (Math) -> model -> sql -> joins (DBMS) -> orm (OOP); ip -> tcp (Networks).
     * The Networks concepts have the lowest mastery, so an unscoped query ranks them first.
     */
    @BeforeEach
    void createGraph() {
        transaction = transactions.getTransaction(new DefaultTransactionDefinition());
        client.query("""
                UNWIND $concepts AS row
                CREATE (:Concept {id: $run + row[0], name: row[0], domain: row[1]})
                """)
                .bind(List.of(
                        List.of("discrete-math", "Math"), List.of("relations", "Math"),
                        List.of("model", DBMS), List.of("sql", DBMS), List.of("joins", DBMS),
                        List.of("orm", "OOP"), List.of("ip", "Networks"), List.of("tcp", "Networks"))).to("concepts")
                .bind(RUN).to("run").run();
        client.query("""
                UNWIND $edges AS e
                MATCH (a:Concept {id: $run + e[0]}), (b:Concept {id: $run + e[1]})
                CREATE (a)-[:PREREQUISITE_OF]->(b)
                """)
                .bind(List.of(
                        List.of("discrete-math", "relations"), List.of("relations", "model"), List.of("model", "sql"),
                        List.of("sql", "joins"), List.of("joins", "orm"), List.of("ip", "tcp"))).to("edges")
                .bind(RUN).to("run").run();
        state("tcp", 0.01, 0);
        state("orm", 0.02, 0);
    }

    @AfterEach
    void rollback() {
        transactions.rollback(transaction);
    }

    @Test
    void dbmsGoalIsDiagnosedOnlyWithinItsDomainAndUpstreamPrerequisites() {
        List<Map<String, Object>> gaps = new GapDiagnosisService(client).diagnoseGoalGaps(USER, DBMS.toLowerCase(Locale.ROOT), List.of());

        assertEquals(List.of("joins", "model", "sql", "relations"), gaps.stream().map(g -> g.get("conceptName")).toList(),
                "own concepts first, then upstream; never Networks or downstream OOP");
        Set<Object> rootCauses = gaps.stream()
                .flatMap(g -> ((List<?>) g.get("rootCauses")).stream())
                .map(r -> ((Map<?, ?>) r).get("name")).collect(Collectors.toSet());
        assertEquals(Set.of("discrete-math", "relations", "model", "sql"), rootCauses);
    }

    @Test
    void targetConceptsScopeTheDiagnosisWithoutADomain() {
        List<Map<String, Object>> gaps = new GapDiagnosisService(client).diagnoseGoalGaps(USER, "ALL", List.of(RUN + "model"));
        assertEquals(List.of("model", "relations"), gaps.stream().map(g -> g.get("conceptName")).toList());
    }

    @Test
    void goalForAllTopicsIsStillDiagnosedGlobally() {
        List<Map<String, Object>> gaps = new GapDiagnosisService(client).diagnoseGoalGaps(USER, "ALL", List.of());
        assertTrue(gaps.stream().anyMatch(g -> "tcp".equals(g.get("conceptName"))));
    }

    @Test
    void onlyPrerequisitesOfStruggledConceptsAreRootCauseCandidates() {
        RecommendationEngineService service = new RecommendationEngineService(
                client, mock(AiServiceClient.class), mock(LearningMemoryService.class));
        assertEquals(Set.of(), prerequisitesOfStruggled(service), "nothing failed yet");

        state("joins", 0.15, 1);
        assertEquals(Set.of("sql", "model"), prerequisitesOfStruggled(service));
    }

    @Test
    void domainMatchesOnWholeWordsInDiagnosisAndPlan() {
        String os = "OS" + RUN; // unique word, so the rest of the database cannot match
        concept("scheduling", os);
        concept("paging", "CS3401 " + os.toLowerCase(Locale.ROOT) + " Lab");
        concept("ethics", "Phil" + os + "ophy");
        for (String c : List.of("scheduling", "paging", "ethics")) {
            client.query("MATCH (a:Concept {id: $a}), (b:Concept {id: $b}) CREATE (a)-[:PREREQUISITE_OF]->(b)")
                    .bind(RUN + "discrete-math").to("a").bind(RUN + c).to("b").run();
        }

        assertEquals(Set.of("scheduling", "paging"), new GapDiagnosisService(client).diagnoseGoalGaps(USER, os, List.of())
                .stream().map(g -> g.get("conceptName")).collect(Collectors.toSet()));
        assertEquals(Set.of("scheduling", "paging"), Set.copyOf(plannedConcepts(os, List.of())));
    }

    @Test
    void targetConceptsArePlannedWithTheirPrerequisites() {
        assertEquals(List.of("discrete-math", "relations", "model"), plannedConcepts("ALL", List.of(RUN + "model")));
    }

    @Test
    void facultyMembersSeeAndManageOnlyTheirOwnCourses() throws Exception {
        AiServiceClient ai = mock(AiServiceClient.class);
        ExamGovernanceService service = new ExamGovernanceService(client, ai);
        String profA = "prof-a-" + RUN;
        String profB = "prof-b-" + RUN;
        Map<?, ?> course = (Map<?, ?>) service.createCourseFromSyllabus(profA, "DBMS", "CS1", "Unit 1: SQL", null).get("course");
        String id = String.valueOf(course.get("id"));

        assertEquals(profA, course.get("ownerId"));
        assertEquals(List.of(id), service.listCourses(profA).stream().map(c -> c.get("id")).toList());
        assertEquals(List.of(), service.listCourses(profB));
        assertThrows(AuthException.class, () -> service.getCourseDetails(id, profB));
        assertThrows(AuthException.class, () -> service.auditQuestionPaper(id, profB, "Q1. Define SQL", null, null));
        assertThrows(AuthException.class, () -> service.deleteCourse(id, profB));
        service.deleteCourse(id, profA);
        assertThrows(ResourceNotFoundException.class, () -> service.getCourseDetails(id, profA));

        client.query("CREATE (:ObeCourse {id: $id, name: 'before ownership'})").bind(RUN).to("id").run();
        assertThrows(AuthException.class, () -> service.getCourseDetails(RUN, profA));
        assertTrue(service.listCourses("default-user").stream().anyMatch(c -> RUN.equals(c.get("id"))));
    }

    @Test
    void legacyMasteryStatusDoesNotLeakAcrossUsersInLearningModules() {
        client.query("""
                MATCH (c:Concept) WHERE c.id IN [$dm, $rel, $mod]
                SET c.masteryStatus = 'MASTERED'
                """)
                .bind(RUN + "discrete-math").to("dm")
                .bind(RUN + "relations").to("rel")
                .bind(RUN + "model").to("mod")
                .run();
        client.query("MATCH (c:Concept {id: $sql}) SET c.masteryStatus = 'NEEDS_REVIEW'")
                .bind(RUN + "sql").to("sql")
                .run();
        client.query("""
                MATCH (c:Concept {id: $dm})
                CREATE (r:Resource {id: $res, title: 'Legacy Isolation Notes', topic: $dbms}),
                       (ch:Chunk {id: $chk, resourceId: $res, content: 'Discrete math sets the foundation for relations.', pageNumber: 1})
                MERGE (r)-[:COVERS]->(c)
                MERGE (ch)-[m:MENTIONS]->(c) SET m.similarity = 0.95
                """)
                .bind(RUN + "discrete-math").to("dm")
                .bind(RUN + "res").to("res")
                .bind(DBMS).to("dbms")
                .bind(RUN + "chk").to("chk")
                .run();

        AiServiceClient ai = mock(AiServiceClient.class);
        LearningMemoryService memory = mock(LearningMemoryService.class);
        RecommendationEngineService recommender = new RecommendationEngineService(client, ai, memory);
        LearningService learning = new LearningService(client, ai, new CognitiveStateService(client), recommender);
        WhatIfSimulatorService simulator = new WhatIfSimulatorService(client);

        // 1. Learning path for isolated USER must NOT prune or report 90% from c.masteryStatus
        Map<String, Object> isolatedPath = learning.getLearningPath(RUN + "model", USER, true, null);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> isolatedSteps = (List<Map<String, Object>>) isolatedPath.get("steps");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> isolatedSkipped = (List<Map<String, Object>>) isolatedPath.get("skippedMasteredSteps");
        assertEquals(List.of("discrete-math", "relations", "model"),
                isolatedSteps.stream().map(s -> s.get("name")).toList(),
                "Unreviewed prerequisites must stay active for isolated user");
        assertTrue(isolatedSteps.stream().allMatch(s -> ((Number) s.get("masteryPct")).intValue() == 20));
        assertTrue(isolatedSkipped.isEmpty());

        // Contrast: default-user still retains legacy masteryStatus fallback when ConceptState is absent
        Map<String, Object> defaultPath = learning.getLearningPath(RUN + "model", "default-user", true, null);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> defaultSkipped = (List<Map<String, Object>>) defaultPath.get("skippedMasteredSteps");
        assertTrue(defaultSkipped.stream().anyMatch(s -> "discrete-math".equals(s.get("name"))
                && ((Number) s.get("masteryPct")).intValue() == 90));

        // 2. Flashcard deck for isolated USER must NOT inherit MASTERED status
        Map<String, Object> deck = learning.getFlashcardsAndQuiz(DBMS, USER);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> cards = (List<Map<String, Object>>) deck.get("flashcards");
        assertFalse(cards.isEmpty());
        assertNull(cards.get(0).get("masteryStatus"));

        // 3. Struggled-concept root-cause detection must ignore default-user's NEEDS_REVIEW on sql
        assertEquals(Set.of(), prerequisitesOfStruggled(recommender));

        // 4. What-If simulator for isolated USER ignores c.masteryStatus='MASTERED', whereas default-user retains it
        Map<String, Object> simIsolated = simulator.simulate(USER, "ROOT_CAUSE_FIRST", 30, 7, RUN + "model");
        Map<String, Object> simDefault = simulator.simulate("default-user", "ROOT_CAUSE_FIRST", 30, 7, RUN + "model");
        long isolatedBaseline = ((Number) simIsolated.get("baselineMasteryPct")).longValue();
        long defaultBaseline = ((Number) simDefault.get("baselineMasteryPct")).longValue();
        assertTrue(isolatedBaseline <= 20L, "Isolated user baseline should not be inflated by c.masteryStatus, got " + isolatedBaseline);
        assertTrue(defaultBaseline > isolatedBaseline, "default-user should still retain legacy masteryStatus fallback");
    }

    @Test
    void targetConceptIdsWithDomainExcludesUnrelatedDomainSiblings() {
        assertEquals(List.of("discrete-math", "relations", "model"), plannedConcepts(DBMS, List.of(RUN + "model")),
                "Explicit targetConceptIds must pull only targets and their prerequisites, not unrelated DBMS siblings");
    }

    private List<String> plannedConcepts(String domain, List<String> targetConceptIds) {
        LearningGoalRepository goals = mock(LearningGoalRepository.class);
        LearningPlanRepository plans = mock(LearningPlanRepository.class);
        LearningPlanItemRepository items = mock(LearningPlanItemRepository.class);
        when(goals.save(any())).thenAnswer(c -> c.getArgument(0));
        when(plans.save(any())).thenAnswer(c -> c.getArgument(0));
        List<String> names = new ArrayList<>();
        when(items.saveAll(any())).thenAnswer(c -> {
            Iterable<LearningPlanItem> saved = c.getArgument(0);
            saved.forEach(i -> names.add(i.getConceptName()));
            return List.of();
        });
        new GoalAndPlanningEngine(client, goals, plans, items)
                .createGoalAndPlan(USER, "t", "", domain, null, 600, "HIGH", targetConceptIds);
        return names;
    }

    private void concept(String name, String domain) {
        client.query("CREATE (:Concept {id: $id, name: $name, domain: $domain})")
                .bind(RUN + name).to("id").bind(name).to("name").bind(domain).to("domain").run();
    }

    private static Set<String> prerequisitesOfStruggled(RecommendationEngineService service) {
        return service.findPrerequisitesOfStruggledConcepts(USER).stream()
                .filter(id -> id.startsWith(RUN)).map(id -> id.substring(RUN.length())).collect(Collectors.toSet());
    }

    private void state(String concept, double mastery, int lapses) {
        client.query("""
                MATCH (c:Concept {id: $cid})
                MERGE (u:User {id: $uid})
                CREATE (u)-[:HAS_STATE]->(:ConceptState {pMastery: $mastery, stability: 1.0, lapses: $lapses})-[:FOR_CONCEPT]->(c)
                """)
                .bind(RUN + concept).to("cid").bind(USER).to("uid")
                .bind(mastery).to("mastery").bind(lapses).to("lapses").run();
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
