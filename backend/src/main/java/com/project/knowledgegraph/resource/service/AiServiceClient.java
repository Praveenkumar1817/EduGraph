package com.project.knowledgegraph.resource.service;

import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation;
import com.project.knowledgegraph.interview.dto.GeneratedQuestions;
import com.project.knowledgegraph.interview.dto.InterviewEvaluation;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AiServiceClient {

    private static final Logger log = LoggerFactory.getLogger(AiServiceClient.class);

    private final String AI_SERVICE_URL = "http://localhost:8000/api/embeddings/analyze";
    private final String AI_EMBED_URL = "http://localhost:8000/api/embeddings/generate";
    private final String AI_BATCH_EMBED_URL = "http://localhost:8000/api/embeddings/generate-batch";
    private final String AI_NLI_URL = "http://localhost:8000/api/embeddings/nli";
    private final String AI_CONTRADICTION_URL = "http://localhost:8000/api/embeddings/contradiction";
    private final String AI_CHUNK_URL = "http://localhost:8000/api/embeddings/chunk";
    private final String AI_ANSWER_URL = "http://localhost:8000/api/embeddings/answer";
    private final String AI_RERANK_URL = "http://localhost:8000/api/recommendations/rerank";
    private final String AI_MICRO_QUIZ_URL = "http://localhost:8000/api/recommendations/micro-quiz";
    private final String AI_VERIFY_EXPLANATION_URL = "http://localhost:8000/api/recommendations/verify-explanation";
    private final String AI_STUDY_DECK_URL = "http://localhost:8000/api/recommendations/study-deck";
    private final RestTemplate restTemplate;
    private final String feynmanUrl;
    private final RestTemplate feynmanTemplate;
    private final String interviewUrl;
    private final RestTemplate interviewTemplate;
    private final String placementUrl;
    private final RestTemplate placementTemplate;

    public AiServiceClient() {
        this("http://localhost:8000/api/nlp/feynman-evaluate", Duration.ofSeconds(30));
    }

    public AiServiceClient(String feynmanUrl, Duration feynmanTimeout) {
        this(feynmanUrl, feynmanTimeout, "http://localhost:8000/api/interview", Duration.ofSeconds(60));
    }

    public AiServiceClient(String feynmanUrl, Duration feynmanTimeout, String interviewUrl, Duration interviewTimeout) {
        this(feynmanUrl, feynmanTimeout, interviewUrl, interviewTimeout, "http://localhost:8000/api/placement", Duration.ofSeconds(90));
    }

    @Autowired
    public AiServiceClient(
            @Value("${edugraph.feynman.ai-url:http://localhost:8000/api/nlp/feynman-evaluate}") String feynmanUrl,
            @Value("${edugraph.feynman.ai-timeout:30s}") Duration feynmanTimeout,
            @Value("${edugraph.interview.ai-url:http://localhost:8000/api/interview}") String interviewUrl,
            @Value("${edugraph.interview.ai-timeout:60s}") Duration interviewTimeout,
            @Value("${edugraph.placement.ai-url:http://localhost:8000/api/placement}") String placementUrl,
            @Value("${edugraph.placement.ai-timeout:90s}") Duration placementTimeout) {
        this.restTemplate = new RestTemplate();
        this.feynmanUrl = feynmanUrl;
        this.feynmanTemplate = withTimeout(feynmanTimeout);
        this.interviewUrl = interviewUrl;
        this.interviewTemplate = withTimeout(interviewTimeout);
        this.placementUrl = placementUrl;
        this.placementTemplate = withTimeout(placementTimeout);
    }

    private static RestTemplate withTimeout(Duration readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3_000);
        factory.setReadTimeout((int) readTimeout.toMillis());
        return new RestTemplate(factory);
    }

    /**
     * Compares an explanation with passages of the material. In contrast to the other calls this one reports why it
     * failed, and never logs a message or response body, since those can quote the student.
     *
     * @throws IllegalArgumentException if the explanation cannot be evaluated, with a message for the student
     * @throws DependencyException      if the AI service is unavailable, too slow, or answers with something else
     */
    public FeynmanEvaluation evaluateFeynman(
            String conceptName,
            String explanation,
            List<Map<String, Object>> chunks,
            List<Map<String, Object>> openMisconceptions) {
        Map<String, Object> requestBody = Map.of(
                "concept_name", conceptName,
                "student_explanation", explanation,
                "grounded_chunks", chunks,
                "open_misconceptions", openMisconceptions
        );
        return ask(feynmanTemplate, feynmanUrl, requestBody, FeynmanEvaluation.class, "explanation checker");
    }

    /**
     * Interview questions that the passages answer. Fails like {@link #evaluateFeynman}.
     *
     * @param request the fields of the AI service's generate-questions endpoint
     */
    public GeneratedQuestions generateInterviewQuestions(Map<String, Object> request) {
        return ask(interviewTemplate, interviewUrl + "/generate-questions", request, GeneratedQuestions.class, "question generator");
    }

    /** Grades an interview answer. Fails like {@link #evaluateFeynman}, and never logs the answer either. */
    public InterviewEvaluation evaluateInterviewAnswer(Map<String, Object> request) {
        return ask(interviewTemplate, interviewUrl + "/evaluate-answer", request, InterviewEvaluation.class, "answer checker");
    }

    /**
     * Calls the placement endpoints of the AI service. Fails like {@link #evaluateFeynman}, and never logs what is sent.
     *
     * @param who names the part of the AI service in messages for the student
     */
    public <T> T placement(String path, Map<String, Object> request, Class<T> answer, String who) {
        return ask(placementTemplate, placementUrl + path, request, answer, who);
    }

    private static <T> T ask(RestTemplate template, String url, Map<String, Object> request, Class<T> answer, String who) {
        try {
            return template.postForObject(url, request, answer);
        } catch (HttpClientErrorException.BadRequest e) {
            throw new IllegalArgumentException(detailOf(e));
        } catch (HttpServerErrorException e) {
            throw failure(who, HttpStatus.SERVICE_UNAVAILABLE, "is not available right now", e);
        } catch (ResourceAccessException e) {
            throw e.getCause() instanceof SocketTimeoutException
                    ? failure(who, HttpStatus.GATEWAY_TIMEOUT, "took too long", e)
                    : failure(who, HttpStatus.SERVICE_UNAVAILABLE, "is not available right now", e);
        } catch (RestClientException e) {
            throw failure(who, HttpStatus.BAD_GATEWAY, "gave an unusable answer", e);
        }
    }

    private static String detailOf(HttpClientErrorException e) {
        try {
            Map<?, ?> body = e.getResponseBodyAs(Map.class);
            if (body != null && body.get("detail") instanceof String detail) return detail;
        } catch (RestClientException | IllegalStateException ignored) {
            // not JSON
        }
        return "This text cannot be evaluated";
    }

    private static DependencyException failure(String who, HttpStatus status, String problem, Exception cause) {
        log.error("The {} failed with {}: {}", who, status.value(), cause.getClass().getSimpleName());
        return new DependencyException(status, "The " + who + " " + problem + ". Nothing was recorded; please try again.");
    }

    public static class ConceptData {
        public String name;
        public List<Double> embedding;
    }

    public static class AiAnalysisResponse {
        public List<Double> chunk_embedding;
        public List<ConceptData> extracted_concepts;
    }

    public static class EmbeddingResponse {
        public List<Double> embedding;
    }

    public static class BatchEmbeddingResponse {
        public List<List<Double>> embeddings;
    }

    public List<List<Double>> generateBatchEmbeddings(List<String> texts) {
        if (texts == null || texts.isEmpty()) return List.of();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> requestBody = Map.of("texts", texts);
        HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);

        try {
            ResponseEntity<BatchEmbeddingResponse> response = restTemplate.postForEntity(AI_BATCH_EMBED_URL, request, BatchEmbeddingResponse.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null && response.getBody().embeddings != null) {
                return response.getBody().embeddings;
            }
        } catch (Exception e) {
            System.err.println("Failed to get batch embeddings from AI service: " + e.getMessage());
        }
        return List.of();
    }

    public static class NliResponse {
        public String label;
        public Double confidence;
        public Map<String, Double> scores;
    }

    public static class SemanticChunkResponse {
        public List<String> chunks;
    }

    public List<String> semanticChunk(String text) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> requestBody = Map.of(
                "text", text,
                "min_words", 60,
                "max_words", 280
        );
        HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);

        try {
            ResponseEntity<SemanticChunkResponse> response = restTemplate.postForEntity(AI_CHUNK_URL, request, SemanticChunkResponse.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null && response.getBody().chunks != null) {
                return response.getBody().chunks;
            }
        } catch (Exception e) {
            System.err.println("Failed to semantic-chunk from AI service: " + e.getMessage());
        }
        return null;
    }

    public NliResponse classifyNli(String textA, String textB) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, String> requestBody = Map.of("text_a", textA, "text_b", textB);
        HttpEntity<Map<String, String>> request = new HttpEntity<>(requestBody, headers);

        try {
            ResponseEntity<NliResponse> response = restTemplate.postForEntity(AI_NLI_URL, request, NliResponse.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return response.getBody();
            }
        } catch (Exception e) {
            System.err.println("Failed to classify NLI from AI service: " + e.getMessage());
        }
        return null;
    }

    /** Two sentences of different passages that cannot both be true. Without any, the label is NEUTRAL and both are null. */
    public record Contradiction(
            String label, double confidence,
            @JsonProperty("sentence_a") String sentenceA, @JsonProperty("sentence_b") String sentenceB) {}

    /** @return null if the AI service did not answer */
    public Contradiction findContradiction(String textA, String textB) {
        try {
            return restTemplate.postForObject(AI_CONTRADICTION_URL, Map.of("text_a", textA, "text_b", textB), Contradiction.class);
        } catch (Exception e) {
            System.err.println("Failed to compare two passages with the AI service: " + e.getMessage());
            return null;
        }
    }

    public List<Double> generateEmbedding(String text) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, String> requestBody = Map.of("text", text);
        HttpEntity<Map<String, String>> request = new HttpEntity<>(requestBody, headers);

        try {
            ResponseEntity<EmbeddingResponse> response = restTemplate.postForEntity(AI_EMBED_URL, request, EmbeddingResponse.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return response.getBody().embedding;
            }
        } catch (Exception e) {
            System.err.println("Failed to get embedding from AI service: " + e.getMessage());
        }
        return null;
    }

    public AiAnalysisResponse analyzeText(String text) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, String> requestBody = Map.of("text", text);
        HttpEntity<Map<String, String>> request = new HttpEntity<>(requestBody, headers);

        try {
            ResponseEntity<AiAnalysisResponse> response = restTemplate.postForEntity(AI_SERVICE_URL, request, AiAnalysisResponse.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return response.getBody();
            }
        } catch (Exception e) {
            System.err.println("Failed to get analysis from AI service: " + e.getMessage());
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> answerQuery(String query, List<Map<String, Object>> passages) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> requestBody = Map.of(
                "query", query,
                "passages", passages == null ? List.of() : passages
        );
        HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);

        try {
            ResponseEntity<Map> response = restTemplate.postForEntity(AI_ANSWER_URL, request, Map.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return (Map<String, Object>) response.getBody();
            }
        } catch (Exception e) {
            System.err.println("Failed to synthesize grounded answer: " + e.getMessage());
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> rerankRecommendations(List<Map<String, Object>> candidates, double lambdaVal, int topK) {
        if (candidates == null || candidates.isEmpty()) return List.of();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> requestBody = Map.of(
                "candidates", candidates,
                "lambda_val", lambdaVal,
                "top_k", topK
        );
        HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);

        try {
            ResponseEntity<Map> response = restTemplate.postForEntity(AI_RERANK_URL, request, Map.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                Object recs = response.getBody().get("recommendations");
                if (recs instanceof List<?> list) {
                    return (List<Map<String, Object>>) list;
                }
            }
        } catch (Exception e) {
            System.err.println("MMR reranker unavailable, using Stage 2 ranking: " + e.getMessage());
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> generateMicroQuiz(String conceptId, String conceptName, String domain, List<Map<String, Object>> chunks) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> requestBody = Map.of(
                "conceptId", conceptId,
                "conceptName", conceptName,
                "domain", domain == null ? "General" : domain,
                "chunks", chunks == null ? List.of() : chunks
        );
        HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);

        try {
            ResponseEntity<Map> response = restTemplate.postForEntity(AI_MICRO_QUIZ_URL, request, Map.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return (Map<String, Object>) response.getBody();
            }
        } catch (Exception e) {
            System.err.println("Failed to generate micro-quiz: " + e.getMessage());
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> verifyExplanation(
            String conceptId,
            String conceptName,
            String explanation,
            List<Map<String, Object>> chunks) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> requestBody = Map.of(
                "conceptId", conceptId,
                "conceptName", conceptName,
                "explanation", explanation,
                "chunks", chunks == null ? List.of() : chunks
        );
        HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);

        try {
            ResponseEntity<Map> response = restTemplate.postForEntity(AI_VERIFY_EXPLANATION_URL, request, Map.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return (Map<String, Object>) response.getBody();
            }
        } catch (Exception e) {
            System.err.println("Failed to verify explanation: " + e.getMessage());
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> buildStudyDeck(List<Map<String, Object>> items) {
        if (items == null || items.isEmpty()) return null;
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> requestBody = Map.of("items", items);
        HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);

        try {
            ResponseEntity<Map> response = restTemplate.postForEntity(AI_STUDY_DECK_URL, request, Map.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return (Map<String, Object>) response.getBody();
            }
        } catch (Exception e) {
            System.err.println("Failed to build study deck from AI service: " + e.getMessage());
        }
        return null;
    }

    /** Structured topic guidance (core points & self-check questions) from curated engineering topics. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> fetchPlacementStudyGuide(String competencyId, String conceptName, String domain) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            Map<String, Object> body = new LinkedHashMap<>();
            if (competencyId != null && !competencyId.isBlank()) body.put("competencyId", competencyId);
            if (conceptName != null && !conceptName.isBlank()) body.put("conceptName", conceptName);
            if (domain != null && !domain.isBlank()) body.put("domain", domain);
            ResponseEntity<Map> res = placementTemplate.postForEntity(
                    placementUrl + "/study-guide", new HttpEntity<>(body, headers), Map.class);
            if (res.getStatusCode().is2xxSuccessful() && res.getBody() != null) {
                return res.getBody();
            }
        } catch (Exception e) {
            System.err.println("Study guide lookup skipped: " + e.getMessage());
        }
        return Map.of("found", false, "topics", List.of());
    }

    /** Looks up open-source study pages for a concept when the library lacks coverage. */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> fetchStudyPages(String name, List<String> concepts, List<String> excludeUrls, int limit) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            Map<String, Object> body = Map.of(
                    "name", name,
                    "concepts", concepts == null ? List.of() : concepts.stream().limit(40).toList(),
                    "excludeUrls", excludeUrls == null ? List.of() : excludeUrls.stream().limit(200).toList(),
                    "limit", Math.max(1, Math.min(3, limit)));
            ResponseEntity<Map> res = placementTemplate.postForEntity(
                    placementUrl + "/study-pages", new HttpEntity<>(body, headers), Map.class);
            if (res.getStatusCode().is2xxSuccessful() && res.getBody() != null && res.getBody().get("pages") instanceof List<?> list) {
                return (List<Map<String, Object>>) list;
            }
        } catch (Exception e) {
            System.err.println("Study pages lookup skipped: " + e.getMessage());
        }
        return List.of();
    }
}
