package com.project.knowledgegraph.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.springframework.http.*;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.client.DefaultResponseErrorHandler;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Black-box test of the placement preparation against a running stack, with the real models and the real sandbox: a
 * job, its analysis, adaptive interviews, evidence, plan and readiness. Not part of {@code mvn test}; run it with
 * <pre>./mvnw test -Dtest=PlacementE2EIT</pre>
 * E2E_BASE_URL, POSTGRES_URL and NEO4J_URI point it to another stack than the local one. It needs the image
 * edugraph-sandbox:1, uses throwaway users and one throwaway concept, and removes everything it created.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PlacementE2EIT {

    private static final String BASE_URL = env("E2E_BASE_URL", "http://localhost:8081");
    private static final String RUN = UUID.randomUUID().toString().substring(0, 8);
    private static final String CONCEPT = "e2e-vm-" + RUN;
    private static final String CHUNK = "e2e-vm-chunk-" + RUN;
    private static final String CONTENT = "Virtual memory gives every process its own address space. Virtual memory uses a page table to map virtual pages to physical frames. "
            + "With virtual memory, a page fault occurs when a referenced page is not in physical memory.";
    private static final String JOB = """
            Requirements:
            - Strong knowledge of data structures and algorithms
            - Solid understanding of virtual memory and operating systems
            - Experience with relational databases and SQL
            Nice to have:
            - Docker
            Responsibilities:
            - Debug production issues together with the team
            1-3 years of experience.""";
    private static final String MERGE_INTERVALS = """
            import sys
            lines = sys.stdin.read().split("\\n")
            items = sorted(tuple(map(int, l.split())) for l in lines[1:int(lines[0]) + 1])
            out = []
            for a, b in items:
                if out and a <= out[-1][1]:
                    out[-1][1] = max(out[-1][1], b)
                else:
                    out.append([a, b])
            print("\\n".join(f"{a} {b}" for a, b in out))
            """;

    private final ObjectMapper json = new ObjectMapper();
    private final List<String> users = new ArrayList<>();
    private String user;
    private RestTemplate http;
    private JdbcTemplate sql;
    private Driver neo4j;

    private record Response(int status, JsonNode body) {}

    @BeforeAll
    void connect() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(100));
        http = new RestTemplate(factory);
        http.setErrorHandler(new DefaultResponseErrorHandler() {
            @Override
            public boolean hasError(ClientHttpResponse response) {
                return false;
            }
        });
        sql = new JdbcTemplate(new DriverManagerDataSource(env("POSTGRES_URL", "jdbc:postgresql://localhost:5433/" + env("POSTGRES_DB", "knowledge_graph")),
                env("POSTGRES_USER", "postgres"), env("POSTGRES_PASSWORD", "postgres")));
        neo4j = GraphDatabase.driver(env("NEO4J_URI", "bolt://localhost:7687"), AuthTokens.basic(env("NEO4J_USERNAME", "neo4j"), env("NEO4J_PASSWORD", "password")));
        neo4j.executableQuery("""
                CREATE (:Chunk {id: $chunk, content: $content, pageNumber: 3})-[:MENTIONS {similarity: 0.9}]->
                       (:Concept {id: $concept, name: 'Virtual Memory', domain: 'Operating Systems', description: '', status: 'VERIFIED'})
                """).withParameters(Map.of("chunk", CHUNK, "content", CONTENT, "concept", CONCEPT)).execute();
    }

    @BeforeEach
    void newUser() {
        user = "e2e-pl-" + UUID.randomUUID().toString().substring(0, 8);
        users.add(user);
    }

    @AfterAll
    void cleanUp() {
        if (neo4j == null) return;
        neo4j.executableQuery("MATCH (u:User) WHERE u.id IN $users OPTIONAL MATCH (u)-[:HAS_STATE]->(s) DETACH DELETE u, s").withParameters(Map.of("users", users)).execute();
        neo4j.executableQuery("MATCH (n) WHERE (n:Concept OR n:Chunk) AND n.id IN $ids DETACH DELETE n").withParameters(Map.of("ids", List.of(CONCEPT, CHUNK))).execute();
        for (String table : List.of("placement_opportunities", "placement_projects", "student_learning_memory", "learning_interventions")) { // the rest goes with the jobs
            for (String u : users) sql.update("DELETE FROM " + table + " WHERE user_id = ?", u);
        }
        neo4j.close();
    }

    @Test
    void fromAJobDescriptionToEvidenceAndAnAdaptedPlan() {
        String job = job();
        JsonNode requirements = ok(HttpMethod.GET, "/opportunities/" + job + "/requirements", null).path("requirements");
        assertTrue(all(requirements).allMatch(r -> !r.path("text").asText().isBlank() && r.hasNonNull("confidence")));
        JsonNode competencies = ok(HttpMethod.GET, "/opportunities/" + job + "/competencies", null);
        assertEquals("EXPLICIT_PREFERRED", by(competencies, "id", "docker").path("classification").asText());
        JsonNode os = by(competencies, "id", "os");
        assertTrue(os.path("concepts").findValuesAsText("id").contains(CONCEPT), os::toString);
        assertEquals("INSUFFICIENT_EVIDENCE", readiness(job).path("state").asText());
        JsonNode plan = ok(HttpMethod.GET, "/opportunities/" + job + "/plan", null);
        assertTrue(all(plan.path("planned")).allMatch(a -> !a.path("reason").asText().isBlank() && !a.path("demonstrates").asText().isBlank()));

        // An interview about the student's own material, with a follow-up on what was missing
        JsonNode interview = start(job, Map.of("mode", "FUNDAMENTALS", "competencyIds", List.of("os"), "maxQuestions", 4));
        JsonNode first = last(interview);
        assertEquals("MATERIAL", first.path("grounding").asText(), first::toString);
        assertFalse(first.toString().contains("physical frames"), "the question does not contain its answer");
        interview = say(interview, "Each process has an address space of its own.");
        assertFalse(last(interview).path("followUp").isNull(), interview::toString);
        assertFalse(last(interview).path("reason").asText().isBlank());
        interview = say(interview, "The page table translates virtual pages to physical frames, and a page fault happens when the page is not in physical memory.");
        if (interview.path("status").asText().equals("ACTIVE")) interview = ok(HttpMethod.POST, "/interviews/" + interview.path("id").asText() + "/complete", null);
        assertEquals("COMPLETED", interview.path("status").asText());

        // Question, answer, judgement and evidence belong together, and the knowledge model moved once
        JsonNode report = ok(HttpMethod.GET, "/interviews/" + interview.path("id").asText() + "/evaluation", null);
        JsonNode thread = report.path("threads").path(0);
        assertTrue(thread.path("evidence").size() > 0 && thread.path("citations").size() > 0, report::toString);
        assertTrue(thread.path("knowledge").asText().startsWith("Mastery of Virtual Memory: 20%"), thread.path("knowledge")::asText);
        assertEquals(1, states());
        assertTrue(ok(HttpMethod.GET, "/competencies/os/evidence", null).size() > 0);
        JsonNode adapted = ok(HttpMethod.GET, "/opportunities/" + job + "/plan", null);
        assertEquals("After your interview (Technical fundamentals)", adapted.path("revisions").path(0).path("reason").asText());
        assertTrue(adapted.path("closed").findValuesAsText("status").contains("COMPLETED"));
        assertEquals("INSUFFICIENT_EVIDENCE", readiness(job).path("state").asText(), "one interview about one requirement is not enough");

        // The next interview does not ask the same question again
        JsonNode second = start(job, Map.of("mode", "FUNDAMENTALS", "competencyIds", List.of("os")));
        assertNotEquals(first.path("prompt").asText(), last(second).path("prompt").asText());
    }

    @Test
    void aProgramIsReallyExecuted() {
        String job = job();
        JsonNode interview = start(job, Map.of("mode", "DSA", "competencyIds", List.of("dsa")));
        JsonNode task = last(interview);
        Assumptions.assumeTrue(task.path("title").asText().equals("Merge overlapping intervals"), "this test only knows the solution of that problem");
        JsonNode wrong = ok(HttpMethod.POST, "/interviews/" + interview.path("id").asText() + "/run", Map.of("turnId", task.path("id").asText(), "code", "print(1)", "language", "python"));
        assertEquals("EXECUTED", wrong.path("status").asText(), wrong::toString);
        assertEquals(0, wrong.path("passed").asInt());
        JsonNode after = ok(HttpMethod.POST, "/interviews/" + interview.path("id").asText() + "/answer", Map.of("turnId", task.path("id").asText(), "code", MERGE_INTERVALS, "language", "python",
                "answer", "I sort the intervals by their start and merge each one that overlaps the last. Sorting takes O(n log n) time and the output needs O(n) space."));
        JsonNode execution = after.path("turns").path(0).path("execution");
        assertEquals("EXECUTED", execution.path("status").asText(), execution::toString);
        assertEquals(execution.path("total").asInt(), execution.path("passed").asInt());
        assertTrue(execution.path("total").asInt() > 2, "there are more tests than the visible ones");
    }

    @Test
    void parallelRequestsCountOnce() {
        String job = job();
        List<Response> starts = inParallel(Collections.nCopies(4, () -> call(HttpMethod.POST, "/opportunities/" + job + "/interviews", user, Map.of("mode", "FUNDAMENTALS", "competencyIds", List.of("os"), "maxQuestions", 6))));
        assertEquals(1, starts.stream().filter(r -> r.status() == 201).count(), starts::toString);
        assertEquals(3, starts.stream().filter(r -> r.status() == 409).count());
        JsonNode interview = starts.stream().filter(r -> r.status() == 201).findFirst().orElseThrow().body();
        String id = interview.path("id").asText(), turn = last(interview).path("id").asText();

        Map<String, String> answer = Map.of("turnId", turn, "answer", "The page table maps every virtual page to a frame.");
        List<Response> same = inParallel(Collections.nCopies(4, () -> call(HttpMethod.POST, "/interviews/" + id + "/answer", user, answer)));
        assertTrue(same.stream().allMatch(r -> r.status() == 200), same::toString);
        JsonNode now = ok(HttpMethod.GET, "/interviews/" + id, null);
        assertEquals(2, now.path("turns").size(), now::toString);

        String open = last(now).path("id").asText();
        List<Response> different = inParallel(IntStream.range(0, 3).mapToObj(i -> (Supplier<Response>) () ->
                call(HttpMethod.POST, "/interviews/" + id + "/answer", user, Map.of("turnId", open, "answer", "This is text number " + i + " about the address space of a process."))).toList());
        assertEquals(1, different.stream().filter(r -> r.status() == 200).count(), different::toString);
        assertEquals(2, different.stream().filter(r -> r.status() == 409).count());

        List<Response> ends = inParallel(Collections.nCopies(4, () -> call(HttpMethod.POST, "/interviews/" + id + "/complete", user, null)));
        assertTrue(ends.stream().allMatch(r -> r.status() == 200), ends::toString);
        assertEquals(0, sql.queryForObject("SELECT count(*) - count(DISTINCT (thread_id, dimension)) FROM competency_evidence WHERE user_id = ?", Integer.class, user));
        assertEquals(1, states());
        assertEquals(1, sql.queryForObject("SELECT count(*) FROM preparation_plan_revisions r JOIN placement_opportunities o ON o.id = r.opportunity_id WHERE o.user_id = ? AND r.reason LIKE 'After%'", Integer.class, user));
    }

    @Test
    void aStudentOnlyReachesTheirOwnAndCanDeleteEverything() {
        String job = job();
        String interview = start(job, Map.of("mode", "BEHAVIOURAL")).path("id").asText();
        String other = "e2e-pl-other-" + RUN;
        for (String path : List.of("/opportunities/" + job, "/opportunities/" + job + "/plan", "/opportunities/" + job + "/readiness", "/interviews/" + interview)) {
            assertEquals(403, call(HttpMethod.GET, path, other, null).status(), path);
        }
        assertEquals(204, call(HttpMethod.DELETE, "/opportunities/" + job, user, null).status());
        assertEquals(404, call(HttpMethod.GET, "/interviews/" + interview, user, null).status());
        assertEquals(0, sql.queryForObject("SELECT count(*) FROM adaptive_turns WHERE user_id = ?", Integer.class, user));
    }

    // --- helpers ------------------------------------------------------------------------------------------

    private String job() {
        JsonNode created = ok(HttpMethod.POST, "/opportunities", Map.of("title", "Software Engineer", "company", "Acme", "jobDescription", JOB, "interviewDate", LocalDate.now().plusDays(10).toString()));
        String id = created.path("opportunity").path("id").asText();
        ok(HttpMethod.POST, "/opportunities/" + id + "/analyse", null);
        return id;
    }

    private JsonNode start(String job, Map<String, Object> body) {
        return ok(HttpMethod.POST, "/opportunities/" + job + "/interviews", body);
    }

    private JsonNode say(JsonNode interview, String text) {
        return ok(HttpMethod.POST, "/interviews/" + interview.path("id").asText() + "/answer", Map.of("turnId", last(interview).path("id").asText(), "answer", text));
    }

    private JsonNode readiness(String job) {
        return ok(HttpMethod.GET, "/opportunities/" + job + "/readiness", null).path("readiness");
    }

    private static JsonNode last(JsonNode interview) {
        return interview.path("turns").path(interview.path("turns").size() - 1);
    }

    private static java.util.stream.Stream<JsonNode> all(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false);
    }

    private static JsonNode by(JsonNode array, String field, String value) {
        return all(array).filter(n -> n.path(field).asText().equals(value)).findFirst().orElseThrow(() -> new AssertionError(value + " is missing in " + array));
    }

    /** How many concepts of the user were updated by an interview */
    private int states() {
        return neo4j.executableQuery("MATCH (:User {id: $user})-[:HAS_STATE]->(s) WHERE s.channelSource = 'ADAPTIVE_INTERVIEW' RETURN count(s) AS n").withParameters(Map.of("user", user))
                .execute().records().get(0).get("n").asInt();
    }

    private static <T> List<T> inParallel(List<Supplier<T>> calls) {
        return calls.stream().map(CompletableFuture::supplyAsync).toList().stream().map(CompletableFuture::join).toList();
    }

    private JsonNode ok(HttpMethod method, String path, Object body) {
        Response r = call(method, path, user, body);
        assertTrue(r.status() >= 200 && r.status() < 300, () -> method + " " + path + " -> " + r);
        return r.body();
    }

    private Response call(HttpMethod method, String path, String as, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-User-Id", as);
        ResponseEntity<String> r = http.exchange(BASE_URL + "/api/placement" + path, method, new HttpEntity<>(body, headers), String.class);
        try {
            return new Response(r.getStatusCode().value(), r.getBody() == null ? json.nullNode() : json.readTree(r.getBody()));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
