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
}
