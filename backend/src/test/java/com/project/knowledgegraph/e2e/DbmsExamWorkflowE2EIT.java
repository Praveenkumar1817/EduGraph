package com.project.knowledgegraph.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import org.junit.jupiter.api.*;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Record;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.DefaultResponseErrorHandler;
import org.springframework.web.client.RestTemplate;
import org.springframework.http.client.ClientHttpResponse;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Black-box test of the 7-day DBMS exam workflow against the running stack
 * (docker compose, FastAPI on 8000, Spring Boot on 8081). Not part of {@code mvn test}; run it with
 * <pre>./mvnw test -Dtest=DbmsExamWorkflowE2EIT</pre>
 * It uses throwaway users and removes everything it created.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DbmsExamWorkflowE2EIT {

    private static final String BASE_URL = env("E2E_BASE_URL", "http://localhost:8081");
    private static final String RUN = UUID.randomUUID().toString().substring(0, 8);
    private static final String USER = "e2e-" + RUN;
    private static final String OTHER = "e2e-other-" + RUN;

    private final ObjectMapper json = new ObjectMapper();
    private final Instant startedAt = Instant.now();
    private RestTemplate http;
    private JdbcTemplate sql;
    private Driver neo4j;

    private Set<String> conceptIdsBefore;
    private List<String> masteryFlagsBefore;
    private String resourceId;
    private String workflowId;
    private String firstPlanId;
    private String planItemId;
    private String conceptId;
    private String failedInterventionId;
    private String alternativeInterventionId;

    private record Response(int status, JsonNode body) {}

    @BeforeAll
    void connect() {
        // pgjdbc sends the JVM zone on connect; postgres:16 rejects legacy names such as Asia/Calcutta (same as main()).
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(90));
        http = new RestTemplate(factory);
        http.setErrorHandler(new DefaultResponseErrorHandler() {
            @Override
            public boolean hasError(ClientHttpResponse response) {
                return false;
            }
        });
        JsonNode health = assertDoesNotThrow(() -> call(HttpMethod.GET, "/health", null, null), "backend not running at " + BASE_URL).body();
        assertEquals("UP", health.path("postgresql").asText());
        assertEquals("UP", health.path("neo4j").asText());
        sql = new JdbcTemplate(new DriverManagerDataSource(
                env("POSTGRES_URL", "jdbc:postgresql://localhost:5433/" + env("POSTGRES_DB", "knowledge_graph")),
                env("POSTGRES_USER", "postgres"), env("POSTGRES_PASSWORD", "postgres")));
        neo4j = GraphDatabase.driver(env("NEO4J_URI", "bolt://localhost:7687"),
                AuthTokens.basic(env("NEO4J_USERNAME", "neo4j"), env("NEO4J_PASSWORD", "password")));
        conceptIdsBefore = new HashSet<>(strings("MATCH (c:Concept) RETURN c.id AS v", Map.of()));
        masteryFlagsBefore = masteryFlags();
    }

    @AfterAll
    void cleanUp() {
        if (neo4j == null) return; // stack was not reachable, nothing was created
        if (resourceId != null) call(HttpMethod.DELETE, "/api/resources/" + resourceId, null, null);
        List<String> users = List.of(USER, OTHER);
        cypher("MATCH (u:User) WHERE u.id IN $users OPTIONAL MATCH (u)-[:HAS_STATE]->(s) DETACH DELETE u, s", Map.of("users", users));
        cypher("""
                MATCH (c:Concept) WHERE c.status = 'CANDIDATE' AND NOT c.id IN $before AND NOT (:Chunk)-[:MENTIONS]->(c)
                DETACH DELETE c
                """, Map.of("before", List.copyOf(conceptIdsBefore)));
        // Search telemetry carries no user id: match this run's generated intervention queries only.
        List<String> names = sql.queryForList(
                "SELECT DISTINCT concept_name FROM learning_interventions WHERE user_id IN (?, ?)", String.class, USER, OTHER);
        cypher("""
                MATCH (b:BehaviorEvent {actionType: 'SEARCH'})
                WHERE b.timestamp >= $since AND any(n IN $names WHERE b.queryText IN [
                    'Explain ' + n + ' with core concepts',
                    'Practical examples and simplified prerequisite intuition for ' + n])
                DELETE b
                """, Map.of("since", startedAt.toString(), "names", names));
        for (String table : List.of("intervention_outcomes", "learning_interventions", "knowledge_diagnoses",
                "student_learning_memory", "assessment_attempts", "learning_decisions", "learning_plans", "learning_goals")) {
            if (table.equals("learning_plans")) {
                sql.update("DELETE FROM learning_plan_items WHERE plan_id IN (SELECT id FROM learning_plans WHERE user_id IN (?, ?))", USER, OTHER);
                sql.update("DELETE FROM workflow_step_executions WHERE workflow_id IN (SELECT id FROM learning_workflows WHERE user_id IN (?, ?))", USER, OTHER);
                sql.update("DELETE FROM learning_workflows WHERE user_id IN (?, ?)", USER, OTHER);
            }
            sql.update("DELETE FROM " + table + " WHERE user_id IN (?, ?)", USER, OTHER);
        }
        sql.update("DELETE FROM app_users WHERE id IN (?, ?)", USER, OTHER);
        neo4j.close();
    }

    @Test
    @Order(1)
    void ingestsDbmsMaterialIntoTheGraph() {
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ClassPathResource("e2e/dbms-notes.md"));
        form.add("title", "E2E DBMS Notes " + RUN);
        form.add("topic", "DBMS");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<String> res = http.postForEntity(BASE_URL + "/api/resources/upload", new HttpEntity<>(form, headers), String.class);
        assertEquals(200, res.getStatusCode().value(), res.getBody());
        resourceId = parse(res.getBody()).path("id").asText();

        Record graph = one("""
                MATCH (r:Resource {id: $id})
                OPTIONAL MATCH (ch:Chunk {resourceId: $id})
                OPTIONAL MATCH (ch)-[:MENTIONS]->(c:Concept)
                RETURN count(DISTINCT ch) AS chunks, count(DISTINCT CASE WHEN size(ch.embedding) = 384 THEN ch END) AS embedded,
                       collect(DISTINCT c.id) AS concepts
                """, Map.of("id", resourceId));
        assertTrue(graph.get("chunks").asInt() >= 1);
        assertEquals(graph.get("chunks").asInt(), graph.get("embedded").asInt(), "every chunk is embedded");
        assertTrue(graph.get("concepts").asList(v -> v.asString()).stream().anyMatch(id -> id.startsWith("dbms-")),
                "chunks are linked to seeded DBMS concepts");
    }

    @Test
    @Order(2)
    void parallelFirstRequestsOfANewUserAllSucceed() {
        List<String> paths = List.of("context", "strategy", "workflows", "interventions", "memory", "diagnoses");
        List<CompletableFuture<Integer>> calls = IntStream.range(0, 12)
                .mapToObj(i -> CompletableFuture.supplyAsync(
                        () -> get("/api/intelligence/" + paths.get(i % paths.size()), USER).status()))
                .toList();
        calls.forEach(c -> assertEquals(200, c.join()));
        assertEquals(1, count("SELECT count(*) FROM app_users WHERE id = ?", USER));
    }

    @Test
    @Order(3)
    void startPersistsDiagnosesAndASevenDayPlan() {
        Map<String, Object> request = Map.of(
                "title", "Prepare for DBMS Exam", "targetDomain", "DBMS",
                "targetDate", LocalDate.now().plusDays(7).toString(),
                "dailyStudyMinutes", 30, "idempotencyKey", "exam-" + RUN);
        Response res = post("/api/intelligence/workflows/start", USER, request);
        assertEquals(200, res.status(), res.body().toString());
        JsonNode wf = res.body().path("workflow");
        workflowId = wf.path("id").asText();
        firstPlanId = wf.path("planId").asText();
        assertEquals("AWAITING_APPROVAL", wf.path("currentState").asText());

        List<Map<String, Object>> diagnoses = sql.queryForList("SELECT * FROM knowledge_diagnoses WHERE user_id = ?", USER);
        assertFalse(diagnoses.isEmpty());
        diagnoses.forEach(d -> assertFalse(String.valueOf(d.get("diagnosis_message")).isBlank()));
        List<String> goalScope = strings("""
                MATCH (c:Concept)-[:PREREQUISITE_OF*0..6]->(t:Concept)
                WHERE toLower(t.domain) CONTAINS 'dbms' RETURN DISTINCT c.id AS v
                """, Map.of());
        diagnoses.forEach(d -> assertTrue(goalScope.contains(String.valueOf(d.get("concept_id"))), "off-topic diagnosis: " + d));

        Map<String, Object> plan = sql.queryForMap("SELECT * FROM learning_plans WHERE id = ?", firstPlanId);
        assertEquals(1, plan.get("version"));
        assertEquals("DRAFT", plan.get("status"));
        List<Map<String, Object>> items = planItems(firstPlanId);
        assertFalse(items.isEmpty());
        assertEquals(1, items.get(0).get("scheduled_day"), "day 1 is never left empty");
        Map<Integer, Integer> minutesPerDay = new TreeMap<>();
        for (Map<String, Object> i : items) {
            int day = (int) i.get("scheduled_day");
            assertEquals(day == 0, "UNSCHEDULED".equals(i.get("status")), "only over-capacity items have no day: " + i);
            if (day != 0) minutesPerDay.merge(day, (int) i.get("estimated_minutes"), Integer::sum);
        }
        minutesPerDay.forEach((day, minutes) -> assertTrue(day >= 1 && day <= 7 && minutes <= 30, "day " + day + ": " + minutes + " min"));

        // A long concept appears once per part; its parts are consecutive.
        List<String> order = items.stream().map(i -> String.valueOf(i.get("concept_id"))).distinct().toList();
        for (Record edge : cypher("MATCH (a:Concept)-[:PREREQUISITE_OF]->(b:Concept) WHERE a.id IN $ids AND b.id IN $ids RETURN a.id AS a, b.id AS b",
                Map.of("ids", order))) {
            assertTrue(order.indexOf(edge.get("a").asString()) < order.indexOf(edge.get("b").asString()),
                    "prerequisite scheduled first: " + edge.asMap());
        }

        Response replay = post("/api/intelligence/workflows/start", USER, request);
        assertEquals(workflowId, replay.body().path("workflow").path("id").asText(), "idempotent replay");
        assertEquals(1, count("SELECT count(*) FROM learning_workflows WHERE user_id = ?", USER));
        Response sameKeyOtherUser = post("/api/intelligence/workflows/start", OTHER, request);
        assertEquals(200, sameKeyOtherUser.status());
        assertNotEquals(workflowId, sameKeyOtherUser.body().path("workflow").path("id").asText(), "keys are per user");
    }

    @Test
    @Order(4)
    void approvalStartsAGroundedIntervention() {
        String wf = "/api/intelligence/workflows/" + workflowId;
        assertEquals(409, post(wf + "/resume", USER, Map.of()).status(), "not approved yet");
        assertEquals(200, post(wf + "/pause", USER, Map.of()).status());
        assertEquals(409, post(wf + "/resume", USER, Map.of()).status(), "pausing is no way around the approval");
        assertEquals("PAUSED", state());

        Response res = post("/api/intelligence/workflows/" + workflowId + "/approve", USER, Map.of());
        assertEquals(200, res.status(), res.body().toString());
        assertEquals("AWAITING_ASSESSMENT", state());
        assertEquals("APPROVED", sql.queryForObject("SELECT status FROM learning_plans WHERE id = ?", String.class, firstPlanId));

        JsonNode session = res.body().path("activeSession");
        JsonNode intervention = session.path("intervention");
        failedInterventionId = intervention.path("id").asText();
        conceptId = intervention.path("conceptId").asText();
        planItemId = intervention.path("planItemId").asText();
        assertEquals("TARGETED_EXPLANATION", intervention.path("interventionType").asText());
        assertEquals(0.20, intervention.path("baselineMastery").asDouble(), 1e-9);
        assertTrue(session.path("citations").size() > 0, "explanation cites the ingested notes: " + session.path("explanation"));
        assertEquals(3, session.path("assessment").path("questions").size());

        JsonNode storedCitations = parse(sql.queryForObject(
                "SELECT citations_json FROM learning_interventions WHERE id = ?", String.class, failedInterventionId));
        assertEquals(session.path("citations"), storedCitations, "citations_json holds JSON");
    }

    @Test
    @Order(5)
    void otherUsersCannotReachTheWorkflow() {
        Map<String, Object> pass = Map.of("interventionId", failedInterventionId, "score", 1.0);
        String wf = "/api/intelligence/workflows/" + workflowId;
        assertEquals(404, post(wf + "/approve", OTHER, Map.of()).status());
        assertEquals(404, post(wf + "/assess", OTHER, pass).status());
        assertEquals(404, post(wf + "/cancel", OTHER, Map.of()).status());
        assertEquals(404, post("/api/intelligence/interventions/" + failedInterventionId + "/evaluate", OTHER, pass).status());
        assertEquals(404, post("/api/intelligence/interventions/execute", OTHER,
                Map.of("conceptId", conceptId, "planItemId", planItemId)).status());
        assertEquals(0, get("/api/intelligence/memory", OTHER).body().size());
        assertEquals("AWAITING_ASSESSMENT", state());
        assertEquals(403, get("/api/governance/courses", USER).status());
        assertEquals(200, get("/api/governance/courses", null).status(), "demo mode keeps the faculty portal open");
    }

    @Test
    @Order(6)
    void failedAssessmentReplansAndSwitchesStrategy() {
        String assess = "/api/intelligence/workflows/" + workflowId + "/assess";
        for (Map<String, Object> bad : List.<Map<String, Object>>of(
                Map.of("score", 1.5), Map.of("score", -0.1), Map.of("score", 6, "maxScore", 5), Map.of(),
                Map.of("answers", List.of(0, 1, 4)), Map.of("answers", List.of(0)))) {
            Map<String, Object> body = new HashMap<>(bad);
            body.put("interventionId", failedInterventionId);
            assertEquals(400, post(assess, USER, body).status(), bad.toString());
        }
        Response res = post("/api/intelligence/workflows/" + workflowId + "/assess", USER,
                Map.of("interventionId", failedInterventionId, "score", 0.0));
        assertEquals(200, res.status(), res.body().toString());

        Map<String, Object> outcome = outcome(failedInterventionId);
        assertEquals("UNSUCCESSFUL", outcome.get("outcome_status"));
        assertTrue((double) outcome.get("mastery_delta") < 0);

        String newPlanId = res.body().path("workflow").path("planId").asText();
        assertNotEquals(firstPlanId, newPlanId);
        Map<String, Object> plan = sql.queryForMap("SELECT * FROM learning_plans WHERE id = ?", newPlanId);
        assertEquals(2, plan.get("version"));
        assertEquals("APPROVED", plan.get("status"));
        assertEquals("SUPERSEDED", sql.queryForObject("SELECT status FROM learning_plans WHERE id = ?", String.class, firstPlanId));

        JsonNode next = res.body().path("activeSession").path("intervention");
        alternativeInterventionId = next.path("id").asText();
        assertEquals("ALTERNATIVE_EXPLANATION", next.path("interventionType").asText());
        assertEquals(conceptId, next.path("conceptId").asText());

        Record state = cognitiveState();
        assertEquals(CognitiveStateService.applyBktUpdate(0.20, false), state.get("pMastery").asDouble(), 1e-4);
        assertEquals(1, state.get("lapses").asInt());
        assertEquals(0.45, state.get("stability").asDouble(), 1e-3);
        assertEquals("STRUGGLE_PATTERN", memory("TARGETED_EXPLANATION").get("memory_type"));

        Map<String, Object> duplicate = Map.of("interventionId", failedInterventionId, "score", 1.0);
        assertEquals(409, post("/api/intelligence/workflows/" + workflowId + "/assess", USER, duplicate).status());
        assertEquals(409, post("/api/intelligence/interventions/" + failedInterventionId + "/evaluate", USER, duplicate).status());
        assertEquals(state.asMap(), cognitiveState().asMap(), "a duplicate leaves BKT/FSRS alone");
        assertEquals("AWAITING_ASSESSMENT", state());
    }

    @Test
    @Order(7)
    void passedAssessmentUpdatesStateMemoryAndProgress() {
        Record before = cognitiveState();
        String planId = sql.queryForObject("SELECT plan_id FROM learning_workflows WHERE id = ?", String.class, workflowId);
        Response res = post("/api/intelligence/workflows/" + workflowId + "/assess", USER,
                Map.of("interventionId", alternativeInterventionId, "score", 1.0));
        assertEquals(200, res.status(), res.body().toString());

        Map<String, Object> outcome = outcome(alternativeInterventionId);
        assertEquals("SUCCESSFUL", outcome.get("outcome_status"));
        assertTrue((double) outcome.get("mastery_delta") > 0.02);

        Record after = cognitiveState();
        assertEquals(CognitiveStateService.applyBktUpdate(before.get("pMastery").asDouble(), true), after.get("pMastery").asDouble(), 1e-4);
        assertTrue(after.get("stability").asDouble() > before.get("stability").asDouble(), "FSRS stability grows");
        assertEquals(1, after.get("lapses").asInt());
        assertEquals("QUIZ_ANSWER", after.get("channelSource").asString());

        Map<String, Object> memory = memory("ALTERNATIVE_EXPLANATION");
        assertEquals("EFFECTIVE_STRATEGY", memory.get("memory_type"));
        assertEquals(1, memory.get("evidence_count"));

        assertEquals(List.of("COMPLETED"), sql.queryForList(
                "SELECT DISTINCT status FROM learning_plan_items WHERE plan_id = ? AND concept_id = ?", String.class, planId, conceptId));
        assertTrue(sql.queryForObject("SELECT progress_pct FROM learning_goals WHERE user_id = ?", Integer.class, USER) > 0);
        assertNotEquals(conceptId, res.body().path("activeSession").path("intervention").path("conceptId").asText(), "advances");
        assertEquals("AWAITING_ASSESSMENT", state());
        assertEquals(0, count("SELECT count(*) FROM workflow_step_executions WHERE workflow_id = ? AND status <> 'SUCCEEDED'", workflowId));
    }

    @Test
    @Order(8)
    void oneUsersResultsDoNotChangeAnotherUsersMastery() {
        for (JsonNode c : get("/api/intelligence/context", OTHER).body().path("concepts")) {
            assertEquals(0.20, c.path("pMastery").asDouble(), 1e-9, c.path("name").asText());
        }
        assertEquals(masteryFlagsBefore, masteryFlags(), "shared Concept.masteryStatus is untouched");
        assertEquals(1, get("/api/intelligence/workflows", USER).body().size());
    }

    @Test
    @Order(9)
    void studyPathAndRecommendationQueriesRunOnNeo4j5() {
        // Both endpoints log anonymous telemetry, so remove exactly the events they add.
        String events = "MATCH (b:BehaviorEvent) RETURN b.id AS v";
        List<String> before = strings(events, Map.of());
        Response path = get("/api/learning/path/" + conceptId + "?userId=" + USER, null);
        Response recommendations = get("/api/learning/behavior-recommendations?userId=" + USER, null);
        cypher("MATCH (b:BehaviorEvent) WHERE NOT b.id IN $before DELETE b", Map.of("before", before));
        assertEquals(200, path.status());
        assertEquals(200, recommendations.status());
        assertTrue(recommendations.body().path("recommendations").size() > 0);
    }

    @Test
    @Order(10)
    void parallelMicroQuizSubmissionsAreGradedOnce() {
        String quizUrl = "/api/learning/concepts/" + conceptId;
        JsonNode quiz = post(quizUrl + "/micro-quiz", USER, Map.of()).body();
        List<Integer> answers = new ArrayList<>();
        quiz.path("questions").forEach(q -> answers.add(q.path("correctIndex").asInt()));
        assertEquals(3, answers.size());
        Map<String, Object> submission = Map.of("attemptId", quiz.path("attemptId").asText(), "answers", answers);
        double before = cognitiveState().get("pMastery").asDouble();

        assertEquals(400, post(quizUrl + "/quiz-submit", USER, Map.of("attemptId", submission.get("attemptId"), "answers", List.of(0, 1, 9))).status());
        assertEquals(403, post(quizUrl + "/quiz-submit", OTHER, submission).status());
        List<Integer> statuses = IntStream.range(0, 6)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> post(quizUrl + "/quiz-submit", USER, submission).status()))
                .toList().stream().map(CompletableFuture::join).sorted().toList();

        assertEquals(List.of(200, 409, 409, 409, 409, 409), statuses);
        assertEquals(CognitiveStateService.applyBktUpdate(before, true), cognitiveState().get("pMastery").asDouble(), 1e-4);
        assertEquals(403, get("/api/learning/diagnose?userId=" + OTHER, USER).status());
        cypher("MATCH (b:BehaviorEvent {actionType: 'QUIZ_PASS', targetId: $cid}) WHERE b.timestamp >= $since DELETE b",
                Map.of("cid", conceptId, "since", startedAt.toString()));
    }

    // --- helpers

    private Response get(String path, String user) {
        return call(HttpMethod.GET, path, user, null);
    }

    private Response post(String path, String user, Object body) {
        return call(HttpMethod.POST, path, user, body);
    }

    private Response call(HttpMethod method, String path, String user, Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (user != null) headers.set("X-User-Id", user);
        if (body != null) headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> res = http.exchange(BASE_URL + path, method, new HttpEntity<>(body, headers), String.class);
        return new Response(res.getStatusCode().value(), parse(res.getBody()));
    }

    private JsonNode parse(String text) {
        try {
            return json.readTree(text == null || text.isBlank() ? "null" : text);
        } catch (Exception e) {
            return fail("Not JSON: " + text, e);
        }
    }

    private String state() {
        return sql.queryForObject("SELECT current_state FROM learning_workflows WHERE id = ?", String.class, workflowId);
    }

    private List<Map<String, Object>> planItems(String planId) {
        return sql.queryForList("SELECT * FROM learning_plan_items WHERE plan_id = ? ORDER BY order_index", planId);
    }

    private Map<String, Object> outcome(String interventionId) {
        return sql.queryForMap("SELECT * FROM intervention_outcomes WHERE intervention_id = ?", interventionId);
    }

    private Map<String, Object> memory(String interventionType) {
        return sql.queryForMap("SELECT * FROM student_learning_memory WHERE user_id = ? AND memory_key = ?",
                USER, interventionType + ":" + conceptId);
    }

    private int count(String query, Object... args) {
        return Objects.requireNonNull(sql.queryForObject(query, Integer.class, args));
    }

    private Record cognitiveState() {
        return one("""
                MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(:Concept {id: $cid})
                RETURN s.pMastery AS pMastery, s.stability AS stability, s.lapses AS lapses, s.channelSource AS channelSource
                """, Map.of("uid", USER, "cid", conceptId));
    }

    private List<String> masteryFlags() {
        return strings("MATCH (c:Concept) WHERE c.masteryStatus IS NOT NULL RETURN c.id + '=' + c.masteryStatus AS v ORDER BY v", Map.of());
    }

    private List<String> strings(String query, Map<String, Object> params) {
        return cypher(query, params).stream().map(r -> r.get("v").asString()).toList();
    }

    private Record one(String query, Map<String, Object> params) {
        List<Record> rows = cypher(query, params);
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    private List<Record> cypher(String query, Map<String, Object> params) {
        return neo4j.executableQuery(query).withParameters(params).execute().records();
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
