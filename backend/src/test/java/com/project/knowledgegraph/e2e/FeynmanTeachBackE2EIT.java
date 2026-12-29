package com.project.knowledgegraph.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import org.junit.jupiter.api.*;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Record;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.http.*;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.client.DefaultResponseErrorHandler;
import org.springframework.web.client.RestTemplate;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Black-box test of the Feynman teach-back and the learning state in the concept graph against the running stack
 * (docker compose, FastAPI on 8000, Spring Boot on 8081), with the real models. Not part of {@code mvn test}; run it with
 * <pre>./mvnw test -Dtest=FeynmanTeachBackE2EIT</pre>
 * It uses throwaway users, concepts and chunks, and removes everything it created.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FeynmanTeachBackE2EIT {

    private static final String BASE_URL = env("E2E_BASE_URL", "http://localhost:8081");
    private static final String RUN = UUID.randomUUID().toString().substring(0, 8);
    private static final String OTHER = "e2e-fb-other-" + RUN;
    private static final String TCP = "e2e-tcp-" + RUN;
    private static final String HTTP = "e2e-http-" + RUN;
    private static final String CHUNK = "e2e-chunk-" + RUN;
    private static final String DOOMED = "e2e-doomed-" + RUN;
    private static final String CONTENT = "TCP is a connection-oriented protocol that provides reliable, ordered delivery. "
            + "TCP uses a three-way handshake to open a connection. TCP retransmits segments that were not acknowledged.";
    private static final String MIXED = "TCP opens a connection with a three-way handshake. TCP is a connectionless protocol. "
            + "TCP was standardised in 1981.";
    private static final String CORRECT = "TCP opens a connection with a three-way handshake. TCP is a connection-oriented protocol. "
            + "TCP sends a segment again when it is not acknowledged.";

    private final ObjectMapper json = new ObjectMapper();
    private final Instant startedAt = Instant.now();
    private final List<String> users = new ArrayList<>(List.of(OTHER));
    private String user;
    private RestTemplate http;
    private JdbcTemplate sql;
    private Driver neo4j;

    private record Response(int status, JsonNode body) {}

    @BeforeAll
    void connect() {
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
        assertDoesNotThrow(() -> call(HttpMethod.GET, "/health", OTHER, null), "backend not running at " + BASE_URL);
        sql = new JdbcTemplate(new DriverManagerDataSource(
                env("POSTGRES_URL", "jdbc:postgresql://localhost:5433/" + env("POSTGRES_DB", "knowledge_graph")),
                env("POSTGRES_USER", "postgres"), env("POSTGRES_PASSWORD", "postgres")));
        neo4j = GraphDatabase.driver(env("NEO4J_URI", "bolt://localhost:7687"),
                AuthTokens.basic(env("NEO4J_USERNAME", "neo4j"), env("NEO4J_PASSWORD", "password")));
        cypher("""
                CREATE (t:Concept {id: $tcp, name: 'TCP', domain: 'E2E', description: ''}),
                       (h:Concept {id: $http, name: 'HTTP', domain: 'E2E', description: ''}),
                       (t)-[:PREREQUISITE_OF]->(h),
                       (:Chunk {id: $chunk, content: $content, pageNumber: 4})-[:MENTIONS {similarity: 0.9}]->(t)
                """, Map.of("tcp", TCP, "http", HTTP, "chunk", CHUNK, "content", CONTENT));
    }

    @BeforeEach
    void newUser() {
        user = "e2e-fb-" + UUID.randomUUID().toString().substring(0, 8);
        users.add(user);
    }

    @AfterAll
    void cleanUp() {
        if (neo4j == null) return;
        cypher("MATCH (u:User) WHERE u.id IN $users OPTIONAL MATCH (u)-[:HAS_STATE]->(s) DETACH DELETE u, s", Map.of("users", users));
        cypher("MATCH (n) WHERE (n:Concept OR n:Chunk) AND n.id IN $ids DETACH DELETE n", Map.of("ids", List.of(TCP, HTTP, DOOMED, CHUNK)));
        // Search telemetry carries no user id: match the queries that starting this test's sessions generated.
        cypher("MATCH (b:BehaviorEvent {actionType: 'SEARCH'}) WHERE b.timestamp >= $since "
                + "AND b.queryText = 'Explain TCP with core concepts' DELETE b", Map.of("since", startedAt.toString()));
        for (String table : List.of("feynman_evaluations", "intervention_outcomes", "learning_interventions", "student_learning_memory")) {
            for (String u : users) sql.update("DELETE FROM " + table + " WHERE user_id = ?", u);
        }
        neo4j.close();
    }

    @Test
    void anExplanationIsCheckedStoredAndCountedOnce() {
        String session = startSession();
        Response response = explain(session, user, MIXED);
        assertEquals(200, response.status(), () -> "" + response.body());
        JsonNode sentences = response.body().path("evaluation").path("sentenceEvaluations");
        assertEquals(List.of("ENTAILED", "CONTRADICTED", "UNSUPPORTED"), sentences.findValuesAsText("classification"));
        JsonNode counter = sentences.path(1).path("counterEvidence").path(0);
        assertEquals(CHUNK, counter.path("chunkId").asText());
        assertTrue(CONTENT.contains(counter.path("quote").asText()));

        // One correct and one wrong sentence: below 0.6, so a BKT failure
        assertTrue(response.body().path("learningEvidence").path("counted").asBoolean());
        double expected = CognitiveStateService.applyBktUpdate(0.2, false);
        Record state = state(user, TCP);
        assertEquals(expected, state.get("pMastery").asDouble(), 0.001);
        assertEquals("FEYNMAN_TEACH_BACK", state.get("source").asString());

        Map<String, Object> memory = sql.queryForMap("SELECT * FROM student_learning_memory WHERE user_id = ?", user);
        assertEquals("MISCONCEPTION", memory.get("memory_type"));
        assertEquals("TCP is a connectionless protocol.", memory.get("claim"));
        assertEquals(counter.path("quote").asText(), memory.get("evidence_quote"));
        assertEquals(CHUNK, memory.get("source_chunk_id"));
        assertEquals("OPEN", memory.get("resolution_status"));

        // The same text again, and a second explanation: neither updates mastery
        Response replay = explain(session, user, MIXED);
        assertTrue(replay.body().path("replayed").asBoolean());
        assertEquals(response.body().path("evaluation"), replay.body().path("evaluation"));
        assertFalse(explain(session, user, CORRECT).body().path("learningEvidence").path("counted").asBoolean());
        assertEquals(expected, state(user, TCP).get("pMastery").asDouble(), 0.001);
        assertEquals("OPEN", sql.queryForObject("SELECT resolution_status FROM student_learning_memory WHERE user_id = ?", String.class, user));

        // In a later session the corrected explanation counts, and settles the misconception
        JsonNode corrected = explain(startSession(), user, CORRECT).body();
        assertTrue(corrected.path("learningEvidence").path("counted").asBoolean());
        assertEquals(1, corrected.path("resolvedMisconceptions").size(), corrected::toString);
        assertEquals("RESOLVED", sql.queryForObject("SELECT resolution_status FROM student_learning_memory WHERE user_id = ?", String.class, user));
        assertTrue(state(user, TCP).get("pMastery").asDouble() > expected);

        JsonNode memories = call(HttpMethod.GET, "/api/intelligence/memory", user, null).body();
        assertEquals("RESOLVED", memories.path(0).path("resolutionStatus").asText());
    }

    @Test
    void parallelSubmissionsOfTheSameTextUpdateMasteryOnce() {
        String session = startSession();
        List<Response> responses = java.util.stream.IntStream.range(0, 4)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> explain(session, user, CORRECT))).toList()
                .stream().map(CompletableFuture::join).toList();
        for (Response r : responses) assertEquals(200, r.status(), () -> "" + r.body());
        assertEquals(1, responses.stream().map(r -> r.body().path("evaluationId").asText()).distinct().count());
        assertEquals(1, responses.stream().filter(r -> !r.body().path("replayed").asBoolean()).count());
        assertEquals(1, count("feynman_evaluations"));
        assertEquals(CognitiveStateService.applyBktUpdate(0.2, true), state(user, TCP).get("pMastery").asDouble(), 0.001);
    }

    @Test
    void parallelSessionsOfOneConceptDoNotOverwriteEachOther() {
        List<String> sessions = List.of(startSession(), startSession());
        List<Response> same = inParallel(sessions.stream().map(s -> (Supplier<Response>) () -> explain(s, user, CORRECT)).toList());
        for (Response r : same) assertEquals(200, r.status(), () -> "" + r.body());
        assertEquals(1, same.stream().filter(r -> r.body().path("learningEvidence").path("counted").asBoolean()).count());
        double once = CognitiveStateService.applyBktUpdate(0.2, true);
        assertEquals(once, state(user, TCP).get("pMastery").asDouble(), 0.001);

        List<String> more = List.of(startSession(), startSession());
        List<Response> different = inParallel(IntStream.range(0, 2).mapToObj(i ->
                (Supplier<Response>) () -> explain(more.get(i), user, CORRECT + " This is text number " + i + ".")).toList());
        for (Response r : different) assertTrue(r.body().path("learningEvidence").path("counted").asBoolean(), () -> "" + r.body());
        double thrice = CognitiveStateService.applyBktUpdate(CognitiveStateService.applyBktUpdate(once, true), true);
        assertEquals(thrice, state(user, TCP).get("pMastery").asDouble(), 0.001);
    }

    @Test
    void parallelObservationsOfAnyKindCreateOneState() {
        CognitiveStateService service = new CognitiveStateService(Neo4jClient.create(neo4j));
        for (int round = 0; round < 25; round++) { // the moment in which they can collide is short
            newUser();
            cypher("CREATE (:User {id: $id})", Map.of("id", user));
            inParallel(Collections.nCopies(8, () -> service.updateFromObservation(user, TCP, "QUIZ_ANSWER", 1.0)));
            assertNotNull(state(user, TCP)); // fails for duplicates
        }
    }

    @Test
    void aLostPostgresCommitDoesNotCountTwice() {
        String session = startSession();
        String name = "e2e_lost_commit_" + RUN.replaceAll("\\W", "");
        sql.execute("CREATE FUNCTION " + name + "() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'commit fails'; END $$");
        Response failed;
        try {
            // Deferred: PostgreSQL accepts the rows and fails when it commits, after Neo4j did
            sql.execute("CREATE CONSTRAINT TRIGGER " + name + " AFTER INSERT ON feynman_evaluations DEFERRABLE INITIALLY DEFERRED "
                    + "FOR EACH ROW WHEN (NEW.user_id = '" + user + "') EXECUTE FUNCTION " + name + "()");
            failed = explain(session, user, CORRECT);
        } finally {
            sql.execute("DROP FUNCTION " + name + "() CASCADE");
        }
        assertEquals(503, failed.status());
        assertEquals(0, count("feynman_evaluations"));
        double stability = state(user, TCP).get("stability").asDouble();

        Response retry = explain(session, user, CORRECT);
        assertEquals(200, retry.status(), () -> "" + retry.body());
        assertTrue(retry.body().path("learningEvidence").path("counted").asBoolean());
        assertEquals(1, count("feynman_evaluations"));
        assertEquals(CognitiveStateService.applyBktUpdate(0.2, true), state(user, TCP).get("pMastery").asDouble(), 0.001);
        assertEquals(stability, state(user, TCP).get("stability").asDouble());
    }

    private static <T> List<T> inParallel(List<Supplier<T>> calls) {
        return calls.stream().map(CompletableFuture::supplyAsync).toList().stream().map(CompletableFuture::join).toList();
    }

    @Test
    void invalidRequestsChangeNothing() {
        String session = startSession();
        assertEquals(404, explain(session, OTHER, CORRECT).status());
        assertEquals(400, explain(session, user, " ").status());
        Response tooShort = explain(session, user, "TCP is a reliable protocol.");
        assertEquals(400, tooShort.status());
        assertTrue(tooShort.body().path("error").asText().contains("3 to 5"), () -> "" + tooShort.body());

        sql.update("UPDATE learning_interventions SET executed_at = executed_at - INTERVAL '25 hours' WHERE id = ?", session);
        assertEquals(409, explain(session, user, CORRECT).status());
        String completed = startSession();
        sql.update("UPDATE learning_interventions SET status = 'EVALUATED' WHERE id = ?", completed);
        assertEquals(409, explain(completed, user, CORRECT).status());

        assertEquals(0, count("feynman_evaluations") + count("student_learning_memory"));
        assertNull(state(user, TCP));
    }

    @Test
    void aFailedMasteryUpdateLeavesNoRowsInPostgres() throws Exception {
        String session = startSession();
        cypher("CREATE (:Concept {id: $id, name: 'TCP', domain: 'E2E'})", Map.of("id", DOOMED));
        cypher("MATCH (ch:Chunk {id: $chunk}), (c:Concept {id: $id}) CREATE (ch)-[:MENTIONS {similarity: 0.9}]->(c)",
                Map.of("chunk", CHUNK, "id", DOOMED));
        sql.update("UPDATE learning_interventions SET concept_id = ? WHERE id = ?", DOOMED, session);

        CompletableFuture<Response> pending;
        try (Connection lock = Objects.requireNonNull(sql.getDataSource()).getConnection()) {
            lock.setAutoCommit(false);
            try (PreparedStatement hold = lock.prepareStatement("SELECT id FROM learning_interventions WHERE id = ? FOR UPDATE")) {
                hold.setString(1, session);
                hold.executeQuery();
            }
            // The evaluation runs, then storing it waits for the lock. Meanwhile the concept disappears from the graph.
            pending = CompletableFuture.supplyAsync(() -> explain(session, user, MIXED));
            Instant deadline = Instant.now().plusSeconds(60);
            while (sql.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' "
                    + "AND query ILIKE '%learning_interventions%'", Integer.class) == 0) {
                assertTrue(Instant.now().isBefore(deadline) && !pending.isDone(), "the request never waited for the session");
                Thread.sleep(100);
            }
            cypher("MATCH (c:Concept {id: $id}) DETACH DELETE c", Map.of("id", DOOMED));
            lock.rollback();
        }
        assertEquals(404, pending.join().status());
        assertEquals(0, count("feynman_evaluations") + count("student_learning_memory"));
        assertNull(state(user, DOOMED));
    }

    @Test
    void theConceptGraphShowsTheCallersStoredState() {
        explain(startSession(), user, CORRECT);
        Map<String, JsonNode> mine = concepts(user);
        Record stored = state(user, TCP);
        JsonNode tcp = mine.get(TCP);
        assertEquals("REVIEWED", tcp.path("learningState").asText());
        assertEquals(stored.get("pMastery").asDouble(), tcp.path("pMastery").asDouble());
        assertEquals(stored.get("stability").asDouble(), tcp.path("stability").asDouble());
        assertEquals(stored.get("lastReviewedAt").asString(), tcp.path("lastReviewedAt").asText());
        assertEquals(HTTP, tcp.path("prerequisites").path(0).path("id").asText()); // lists dependents, see the frontend
        assertEquals("UNKNOWN", mine.get(HTTP).path("learningState").asText());

        JsonNode others = concepts(OTHER).get(TCP);
        assertEquals("UNKNOWN", others.path("learningState").asText());
        assertTrue(others.path("pMastery").isNull());
    }

    // --- helpers ----------------------------------------------------------------------------------

    private String startSession() {
        Response r = call(HttpMethod.POST, "/api/intelligence/interventions/execute", user,
                Map.of("conceptId", TCP, "interventionType", "TARGETED_EXPLANATION"));
        assertEquals(200, r.status(), () -> "" + r.body());
        return r.body().path("intervention").path("id").asText();
    }

    private Response explain(String session, String as, String text) {
        return call(HttpMethod.POST, "/api/learning/sessions/" + session + "/feynman", as, Map.of("explanation", text));
    }

    private Map<String, JsonNode> concepts(String as) {
        Map<String, JsonNode> byId = new HashMap<>();
        call(HttpMethod.GET, "/api/concepts", as, null).body().forEach(c -> byId.put(c.path("id").asText(), c));
        return byId;
    }

    private Record state(String userId, String conceptId) {
        List<Record> rows = cypher("""
                MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(:Concept {id: $cid})
                RETURN s.pMastery AS pMastery, s.stability AS stability, s.lastReviewedAt AS lastReviewedAt, s.channelSource AS source
                """, Map.of("uid", userId, "cid", conceptId));
        assertTrue(rows.size() < 2, "duplicate concept states");
        return rows.isEmpty() ? null : rows.get(0);
    }

    private int count(String table) {
        return Objects.requireNonNull(sql.queryForObject("SELECT count(*) FROM " + table + " WHERE user_id = ?", Integer.class, user));
    }

    private Response call(HttpMethod method, String path, String as, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-User-Id", as);
        ResponseEntity<String> response = http.exchange(BASE_URL + path, method, new HttpEntity<>(body, headers), String.class);
        try {
            return new Response(response.getStatusCode().value(), json.readTree(response.getBody() == null ? "null" : response.getBody()));
        } catch (Exception e) {
            throw new AssertionError("Not JSON: " + response.getBody(), e);
        }
    }

    private List<Record> cypher(String query, Map<String, Object> params) {
        try (var session = neo4j.session()) {
            return session.executeWrite(tx -> tx.run(query, params).list());
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
