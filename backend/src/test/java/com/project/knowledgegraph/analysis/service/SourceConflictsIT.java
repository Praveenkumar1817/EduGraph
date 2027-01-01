package com.project.knowledgegraph.analysis.service;

import com.project.knowledgegraph.chunk.service.ChunkTagger;
import com.project.knowledgegraph.resource.service.AiServiceClient;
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
 * Runs the Cypher of the source comparison and of the concept embeddings on a real Neo4j, without the AI service.
 * Not part of {@code mvn test}; run it with {@code ./mvnw test -Dtest=SourceConflictsIT}.
 * Every test works in a transaction that is rolled back, so the database is left untouched.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SourceConflictsIT {

    private static final String RUN = "it-" + UUID.randomUUID().toString().substring(0, 8) + "-";
    private static final String RIGHT = "Zorbing is downhill.";
    private static final String WRONG = "Zorbing is uphill.";

    private Driver driver;
    private Neo4jClient client;
    private Neo4jTransactionManager transactions;
    private TransactionStatus transaction;
    private KnowledgeAnalysisService analysis;
    private boolean aiAnswers;

    /** Finds a contradiction between the two texts above, and gives every concept the same embedding. */
    private final AiServiceClient ai = new AiServiceClient() {
        @Override
        public Contradiction findContradiction(String a, String b) {
            if (!aiAnswers) return null;
            return Set.of(a, b).equals(Set.of(RIGHT, WRONG)) ? new Contradiction("CONTRADICTION", 0.99, a, b)
                    : new Contradiction("NEUTRAL", 0.0, null, null);
        }

        @Override
        public List<List<Double>> generateBatchEmbeddings(List<String> texts) {
            return aiAnswers ? texts.stream().map(t -> vector(1.0)).toList() : List.of();
        }
    };

    @BeforeAll
    void connect() {
        driver = GraphDatabase.driver(env("NEO4J_URI", "bolt://localhost:7687"),
                AuthTokens.basic(env("NEO4J_USERNAME", "neo4j"), env("NEO4J_PASSWORD", "password")));
        DatabaseSelectionProvider database = DatabaseSelectionProvider.getDefaultSelectionProvider();
        client = Neo4jClient.with(driver).withDatabaseSelectionProvider(database).build();
        transactions = new Neo4jTransactionManager(driver, database);
        analysis = new KnowledgeAnalysisService(client, ai, null);
    }

    @AfterAll
    void disconnect() {
        driver.close();
    }

    @BeforeEach
    void createGraph() {
        aiAnswers = true;
        transaction = transactions.getTransaction(new DefaultTransactionDefinition());
        client.query("CREATE (:Concept {id: $id, name: 'Zorbing', description: 'A sport', domain: 'Sport'})").bind(RUN + "c").to("id").run();
        passage("a", RIGHT, vector(1.0));
        passage("b", WRONG, vector(1.0));
        passage("c", "Zorbing is a sport.", vector(1.0));
        passage("d", "Zorbing tickets are sold here.", vector(-1.0));
    }

    @AfterEach
    void rollback() {
        transactions.rollback(transaction);
    }

    @Test
    void similarPassagesThatContradictEachOtherAreListedWithTheirSentences() {
        assertEquals(List.of(), mine(SourceConflicts.list(client)), "nothing is claimed before the comparison");
        compareEverything();

        List<Map<String, Object>> conflicts = mine(SourceConflicts.list(client));
        assertEquals(1, conflicts.size());
        Map<String, Object> conflict = conflicts.get(0);
        assertEquals("Zorbing", conflict.get("conceptName"));
        assertEquals("res a", conflict.get("resATitle"));
        assertEquals(RIGHT, conflict.get("sentenceA"));
        assertEquals(WRONG, conflict.get("sentenceB"));
        assertEquals(0L, count("MATCH (:Chunk {id: $id + 'd'})-[r:REVIEWED_DEVIATION]-() RETURN count(r)"), "too different to compare");
        assertEquals("CONTESTED", level());
    }

    @Test
    void aValidAlternativeIsNoLongerAnOpenConflict() {
        compareEverything();
        analysis.reviewConflict(RUN + "a", RUN + "b", "ALTERNATIVE_EXPLANATION");

        assertEquals(1, mine(SourceConflicts.list(client)).size());
        assertEquals(0, mine(SourceConflicts.open(client)).size());
        assertEquals("HIGH", level());
    }

    @Test
    void withoutTheAiServicePassagesStayToBeCompared() {
        aiAnswers = false;
        Map<String, Object> result = analysis.compareSources();
        assertEquals(false, result.get("available"));
        assertEquals(0, result.get("compared"));
        assertTrue((Long) result.get("remaining") >= 3);
    }

    @Test
    void conceptsWithoutEmbeddingGetOneBeforePassagesAreTagged() {
        passage("new", "Zorbing means rolling downhill in a ball.", vector(1.0));
        client.query("MATCH (:Chunk {id: $id})-[r:MENTIONS]->() DELETE r").bind(RUN + "new").to("id").run();
        aiAnswers = false;
        assertEquals(0, new ChunkTagger(client, transactions, ai).tag(RUN + "new"), "no embedding, so no link");

        aiAnswers = true;
        new ChunkTagger(client, transactions, ai).tag(RUN + "new");
        assertEquals(1L, count("MATCH (c:Concept {id: $id + 'c'}) WHERE size(c.embedding) = 384 RETURN count(c)"));
        assertEquals(1L, count("MATCH (:Chunk {id: $id + 'new'})-[r:MENTIONS]->(:Concept {id: $id + 'c'}) RETURN count(r)"));
    }

    private void compareEverything() {
        for (int i = 0; i < 20 && (Long) analysis.compareSources().get("remaining") > 0; i++);
    }

    private String level() {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> concepts = (List<Map<String, Object>>) analysis.getAnalysisOverview().get("concepts");
        return (String) concepts.stream().filter(c -> (RUN + "c").equals(c.get("id"))).findFirst().orElseThrow().get("confidenceLevel");
    }

    private List<Map<String, Object>> mine(List<Map<String, Object>> conflicts) {
        return conflicts.stream().filter(c -> (RUN + "c").equals(c.get("conceptId"))).toList();
    }

    private long count(String cypher) {
        return client.query(cypher).bind(RUN).to("id").fetchAs(Long.class).one().orElseThrow();
    }

    private void passage(String name, String text, List<Double> embedding) {
        client.query("""
                MATCH (c:Concept {id: $run + 'c'})
                CREATE (:Resource {id: $run + 'res-' + $name, title: 'res ' + $name})
                CREATE (:Chunk {id: $run + $name, resourceId: $run + 'res-' + $name, content: $text, embedding: $embedding, pageNumber: 1})
                       -[:MENTIONS {similarity: 0.9}]->(c)
                """).bind(RUN).to("run").bind(name).to("name").bind(text).to("text").bind(embedding).to("embedding").run();
    }

    private static List<Double> vector(double first) {
        List<Double> vector = new ArrayList<>(Collections.nCopies(384, 0.0));
        vector.set(0, first);
        vector.set(1, 0.1);
        return vector;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
