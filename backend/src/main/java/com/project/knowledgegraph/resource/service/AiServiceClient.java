package com.project.knowledgegraph.resource.service;

import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import java.util.List;
import java.util.Map;

@Service
public class AiServiceClient {

    private final String AI_SERVICE_URL = "http://localhost:8000/api/embeddings/analyze";
    private final String AI_EMBED_URL = "http://localhost:8000/api/embeddings/generate";
    private final String AI_BATCH_EMBED_URL = "http://localhost:8000/api/embeddings/generate-batch";
    private final String AI_NLI_URL = "http://localhost:8000/api/embeddings/nli";
    private final String AI_CHUNK_URL = "http://localhost:8000/api/embeddings/chunk";
    private final String AI_ANSWER_URL = "http://localhost:8000/api/embeddings/answer";
    private final String AI_RERANK_URL = "http://localhost:8000/api/recommendations/rerank";
    private final String AI_MICRO_QUIZ_URL = "http://localhost:8000/api/recommendations/micro-quiz";
    private final String AI_VERIFY_EXPLANATION_URL = "http://localhost:8000/api/recommendations/verify-explanation";
    private final RestTemplate restTemplate;

    public AiServiceClient() {
        this.restTemplate = new RestTemplate();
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
                "max_words", 280,
                "similarity_threshold", 0.45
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
}
