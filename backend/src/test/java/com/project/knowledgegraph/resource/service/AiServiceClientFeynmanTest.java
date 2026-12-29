package com.project.knowledgegraph.resource.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Classification;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

import static org.junit.jupiter.api.Assertions.*;

/** The Feynman call over real HTTP against a scripted server. */
@ExtendWith(OutputCaptureExtension.class)
class AiServiceClientFeynmanTest {

    private static final String SECRET = "my private explanation";

    private final ExecutorService threads = Executors.newCachedThreadPool();
    private HttpServer server;
    private volatile int status = 200;
    private volatile String answer = "{}";
    private volatile long delayMillis;
    private volatile JsonNode request;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(threads);
        server.createContext("/", exchange -> {
            request = new ObjectMapper().readTree(exchange.getRequestBody());
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                return;
            }
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        threads.shutdownNow();
    }

    private FeynmanEvaluation evaluate(Duration timeout) {
        return new AiServiceClient("http://127.0.0.1:" + server.getAddress().getPort() + "/x", timeout).evaluateFeynman(
                "TCP", SECRET, List.of(Map.of("chunk_id", "ch1", "content", "TCP is reliable.")), List.of());
    }

    private void assertFails(int expectedStatus, CapturedOutput output) {
        DependencyException e = assertThrows(DependencyException.class, () -> evaluate(Duration.ofMillis(300)));
        assertEquals(expectedStatus, e.status().value());
        assertTrue(e.getMessage().contains("Nothing was recorded"));
        assertFalse(e.getMessage().contains(SECRET));
        assertFalse(output.getAll().contains(SECRET), "the explanation must not be logged");
    }

    @Test
    void translatesTheRequestAndTheAnswer() {
        answer = """
                {"concept_name": "TCP", "coverage_score": 40, "misconception_summary": null, "overall_feedback": "ok",
                 "covered_key_points": [], "missing_key_points": [], "corrected_misconception_ids": ["m1"],
                 "a_field_added_later": 1,
                 "sentence_evaluations": [{"original_sentence": "s", "classification": "ENTAILED", "confidence": 0.9,
                   "explanation": "e", "counter_evidence": null, "repeats_misconception_id": null,
                   "supporting_evidence": [{"chunk_id": "ch1", "resource_id": "r1", "resource_title": "Networks",
                                            "page_number": 4, "sentence_index": 0, "quote": "TCP is reliable."}]}]}""";
        FeynmanEvaluation e = evaluate(Duration.ofSeconds(10));

        assertEquals(40, e.coverageScore());
        assertEquals(List.of("m1"), e.correctedMisconceptionIds());
        assertEquals(Classification.ENTAILED, e.sentenceEvaluations().get(0).classification());
        assertEquals(new FeynmanEvaluation.Evidence("ch1", "r1", "Networks", 4, 0, "TCP is reliable."),
                e.sentenceEvaluations().get(0).supportingEvidence().get(0));
        assertEquals("TCP", request.path("concept_name").asText());
        assertEquals(SECRET, request.path("student_explanation").asText());
        assertEquals("ch1", request.path("grounded_chunks").path(0).path("chunk_id").asText());
        assertTrue(request.path("open_misconceptions").isArray());
    }

    @Test
    void aSlowServiceIsATimeout(CapturedOutput output) {
        delayMillis = 2_000;
        assertFails(504, output);
    }

    @Test
    void anUnreachableOrBrokenServiceIsUnavailable(CapturedOutput output) {
        status = 500;
        answer = "{\"detail\": \"" + SECRET + "\"}";
        assertFails(503, output);
        server.stop(0);
        assertFails(503, output);
    }

    @Test
    void anythingElseIsAnInvalidAnswer(CapturedOutput output) {
        for (String garbage : List.of("not json", "[]", "{\"sentence_evaluations\": [{\"classification\": \"MAYBE\"}]}")) {
            answer = garbage;
            assertFails(502, output);
        }
        status = 422; // FastAPI repeats the rejected input here
        answer = "{\"detail\": [{\"msg\": \"bad\", \"input\": \"" + SECRET + "\"}]}";
        assertFails(502, output);
    }

    @Test
    void aRejectedExplanationIsReportedToTheStudent() {
        status = 400;
        answer = "{\"detail\": \"Explain the concept in 3 to 5 different, complete sentences (found 1)\"}";
        assertTrue(assertThrows(IllegalArgumentException.class, () -> evaluate(Duration.ofSeconds(10)))
                .getMessage().endsWith("(found 1)"));
    }
}
