package com.project.knowledgegraph.concept.service;

import com.project.knowledgegraph.learning.service.GraphMetricsService;
import com.project.knowledgegraph.resource.repository.ResourceRepository;
import org.junit.jupiter.api.*;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.springframework.data.neo4j.core.DatabaseSelectionProvider;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.data.neo4j.core.transaction.Neo4jTransactionManager;
import org.springframework.data.neo4j.repository.query.Query;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs the Cypher for prerequisites on a real Neo4j. Not part of {@code mvn test}; run it with
 * <pre>./mvnw test -Dtest=PrerequisiteLinkerIT</pre>
 * Every test works in a transaction that is rolled back, so the database is left untouched.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PrerequisiteLinkerIT {

    private static final String RUN = UUID.randomUUID().toString().substring(0, 8);
    private static final String RESOURCE = "it-res-" + RUN;

    private Driver driver;
    private Neo4jClient client;
    private Neo4jTransactionManager transactions;
    private TransactionStatus transaction;
    private PrerequisiteLinker linker;

    @BeforeAll
    void connect() {
        driver = GraphDatabase.driver(env("NEO4J_URI", "bolt://localhost:7687"),
                AuthTokens.basic(env("NEO4J_USERNAME", "neo4j"), env("NEO4J_PASSWORD", "password")));
        DatabaseSelectionProvider database = DatabaseSelectionProvider.getDefaultSelectionProvider();
        client = Neo4jClient.with(driver).withDatabaseSelectionProvider(database).build();
        transactions = new Neo4jTransactionManager(driver, database);
        linker = new PrerequisiteLinker(client, new GraphMetricsService(client));
    }

    @AfterAll
    void disconnect() {
        driver.close();
    }

    @BeforeEach
    void createGraph() {
        transaction = transactions.getTransaction(new DefaultTransactionDefinition());
        client.query("""
                UNWIND ['Zorbing', 'Bungee', 'Quilting'] AS name
                CREATE (:Concept {id: $run + name, name: name, domain: 'IT', status: CASE name WHEN 'Quilting' THEN 'CANDIDATE' ELSE 'VERIFIED' END})
                """).bind(RUN).to("run").run();
        client.query("""
                CREATE (r:Resource {id: $res, title: 'Sports'}), (:Section {id: $res + 's', resourceId: $res}),
                       (:Chunk {id: $res + 'c', resourceId: $res, chunkIndex: 1, content: 'Before learning Zorbing, you should know Bungee.\nQuilting is based on Bungee.'})
                WITH r MATCH (c:Concept {id: $run + 'Quilting'}) CREATE (r)-[:COVERS]->(c)
                """).bind(RESOURCE).to("res").bind(RUN).to("run").run();
    }

    @AfterEach
    void rollback() {
        transactions.rollback(transaction);
    }

    @Test
    void addsALinkOnceAndKeepsItsSource() {
        assertEquals(1, linker.learnFrom(RESOURCE));
        assertEquals(0, linker.learnFrom(RESOURCE));
        Map<String, Object> link = linker.learnedFrom(RESOURCE).iterator().next();
        assertEquals("Bungee", link.get("prerequisite"));
        assertEquals("Zorbing", link.get("dependent"));
        assertEquals("Before learning Zorbing, you should know Bungee.", link.get("evidence"));
        assertEquals(1L, unlocks("Bungee"));
    }

    @Test
    void aSuggestedConceptGetsItsLinksOnceItIsVerified() {
        linker.learnFrom(RESOURCE);
        client.query("MATCH (c:Concept {id: $id}) SET c.status = 'VERIFIED'").bind(RUN + "Quilting").to("id").run();
        assertEquals(1, linker.learnAbout(RUN + "Quilting"));
        assertEquals(2, linker.learnedFrom(RESOURCE).size());
    }

    @Test
    void removesOnlyTheLinksOfTheResource() {
        linker.learnFrom(RESOURCE);
        assertFalse(linker.remove("another", RUN + "Bungee", RUN + "Zorbing"));
        assertTrue(linker.remove(RESOURCE, RUN + "Bungee", RUN + "Zorbing"));
        assertTrue(linker.learnedFrom(RESOURCE).isEmpty());
        assertEquals(0L, unlocks("Bungee"));
    }

    @Test
    void deletingTheResourceTakesItsLinksAlong() throws Exception {
        linker.learnFrom(RESOURCE);
        long before = links();
        String delete = ResourceRepository.class.getMethod("deleteResourceWithCascade", String.class).getAnnotation(Query.class).value();
        client.query(delete).bind(RESOURCE).to("id").run();
        assertEquals(before - 1, links());
        assertEquals(0L, count("MATCH (n) WHERE n.resourceId = $id OR n.id = $id RETURN count(n)", RESOURCE));
        assertEquals(3L, count("MATCH (c:Concept) WHERE c.id STARTS WITH $id RETURN count(c)", RUN));
    }

    private long links() {
        return count("MATCH ()-[r:PREREQUISITE_OF]->() WHERE $id <> '' RETURN count(r)", RUN);
    }

    private Object unlocks(String name) {
        return count("MATCH (c:Concept {id: $id}) RETURN c.downstreamUnlockCount", RUN + name);
    }

    private long count(String query, String id) {
        return client.query(query).bind(id).to("id").fetchAs(Long.class).one().orElseThrow();
    }

    private static String env(String name, String fallback) {
        return Optional.ofNullable(System.getenv(name)).orElse(fallback);
    }
}
