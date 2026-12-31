package com.project.knowledgegraph.chunk.service;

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

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs the tagging Cypher on a real Neo4j. Not part of {@code mvn test}; run it with
 * <pre>./mvnw test -Dtest=ChunkTaggerIT</pre>
 * Every test works in a transaction that is rolled back, so the database is left untouched.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ChunkTaggerIT {

    private static final String RUN = UUID.randomUUID().toString().substring(0, 8);
    private static final String RESOURCE = "it-res-" + RUN;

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

    /** One passage about Zorbing, wrongly tagged with Quilting; the resource also covers Sailing, which no passage was tagged with. */
    @BeforeEach
    void createGraph() {
        transaction = transactions.getTransaction(new DefaultTransactionDefinition());
        concept("Zorbing", "VERIFIED", 0.8);
        concept("Quilting", "VERIFIED", 0.1);
        concept("Sailing", "VERIFIED", 0.0);
        concept("Bungee", "CANDIDATE", 0.9);
        client.query("""
                CREATE (r:Resource {id: $res}), (ch:Chunk {id: $chunk, resourceId: $res, content: $text, embedding: $embedding})
                WITH r, ch
                MATCH (c:Concept) WHERE c.id IN [$run + 'Quilting', $run + 'Sailing', $run + 'Bungee']
                MERGE (r)-[:COVERS]->(c)
                WITH ch, c WHERE c.name <> 'Sailing'
                MERGE (ch)-[:MENTIONS]->(c)
                """)
                .bind(RESOURCE).to("res").bind(RUN + "chunk").to("chunk").bind("Zorbing means rolling downhill in a ball. Bungee is another sport.").to("text")
                .bind(vector(1.0)).to("embedding").bind(RUN).to("run").run();
    }

    @AfterEach
    void rollback() {
        transactions.rollback(transaction);
    }

    @Test
    void retaggingReplacesWrongTagsAndKeepsTheRest() {
        Map<String, Object> result = new ChunkTagger(client, transactions).retagResource(RESOURCE);

        assertEquals(Map.of("chunks", 1, "linksBefore", 1, "linksAfter", 1), result);
        assertEquals(Set.of("Zorbing", "Bungee"), names("MATCH (:Chunk {resourceId: $id})-[:MENTIONS]->(c) RETURN c.name"));
        assertEquals(Set.of("Zorbing", "Bungee", "Sailing"), names("MATCH (:Resource {id: $id})-[:COVERS]->(c) RETURN c.name"));
        double similarity = client.query("MATCH (:Chunk {resourceId: $id})-[r:MENTIONS]->({name: 'Zorbing'}) RETURN r.similarity")
                .bind(RESOURCE).to("id").fetchAs(Double.class).one().orElseThrow();
        assertEquals(0.8, similarity, 0.001, "a plain cosine, not Neo4j's scale from 0 to 1");
    }

    private Set<String> names(String cypher) {
        return new HashSet<>(client.query(cypher).bind(RESOURCE).to("id").fetchAs(String.class).all());
    }

    private void concept(String name, String status, double cosine) {
        client.query("CREATE (:Concept {id: $id, name: $name, domain: 'Hobby', status: $status, embedding: $embedding})")
                .bind(RUN + name).to("id").bind(name).to("name").bind(status).to("status").bind(vector(cosine)).to("embedding").run();
    }

    /** As long as the real embeddings, since the real concepts are compared too; with this cosine to {@code vector(1)} */
    private static List<Double> vector(double cosine) {
        List<Double> v = new ArrayList<>(Collections.nCopies(384, 0.0));
        v.set(0, cosine);
        v.set(1, Math.sqrt(1 - cosine * cosine));
        return v;
    }

    private static String env(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback);
    }
}
