package com.project.knowledgegraph.learning.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.knowledgegraph.intelligence.domain.LearningIntervention;
import com.project.knowledgegraph.intelligence.repository.InterventionOutcomeRepository;
import com.project.knowledgegraph.intelligence.repository.LearningInterventionRepository;
import com.project.knowledgegraph.intelligence.service.LearningInterventionEngine;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import com.project.knowledgegraph.testsupport.StubNeo4jClient;
import org.junit.jupiter.api.Test;
import org.springframework.data.neo4j.core.Neo4jClient;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class IntegrationBackfillAndFallbackTest {

    @Test
    void ensureConceptEmbeddingsBackfillsMissingNodesAndDegradesGracefullyWhenOffline() {
        List<String> writtenQueries = new ArrayList<>();
        List<Map<String, Object>> missingRows = List.of(
                Map.of("id", "dsa-1", "name", "Array", "description", "Contiguous indexed structure"),
                Map.of("id", "dsa-3", "name", "Binary Search", "description", "O(log n) search")
        );
        Neo4jClient client = StubNeo4jClient.answering((cypher, params) -> {
            writtenQueries.add(cypher);
            if (cypher.contains("WHERE c.embedding IS NULL")) return missingRows;
            return List.of();
        });

        // Graceful degradation when AI service returns empty list (e.g. offline)
        AiServiceClient offlineAi = mock(AiServiceClient.class);
        when(offlineAi.generateBatchEmbeddings(anyList())).thenReturn(List.of());
        assertEquals(0, new GraphMetricsService(client, offlineAi).ensureConceptEmbeddings());

        // Populates embeddings when AI service responds
        AiServiceClient onlineAi = mock(AiServiceClient.class);
        when(onlineAi.generateBatchEmbeddings(List.of(
                "Array: Contiguous indexed structure",
                "Binary Search: O(log n) search"
        ))).thenReturn(List.of(List.of(0.1, 0.2), List.of(0.3, 0.4)));

        int updated = new GraphMetricsService(client, onlineAi).ensureConceptEmbeddings();
        assertEquals(2, updated);
        verify(onlineAi).generateBatchEmbeddings(List.of(
                "Array: Contiguous indexed structure",
                "Binary Search: O(log n) search"
        ));
    }

    @Test
    void interventionGeneratesDeterministicFallbackQuestionWhenConceptHasNoChunks() {
        Neo4jClient neo4j = StubNeo4jClient.answering((cypher, params) -> {
            if (cypher.contains("MATCH (c:Concept {id: $cid})")) {
                return List.of(Map.of(
                        "id", "os-2",
                        "name", "Process",
                        "domain", "OS",
                        "description", "An executing program instance",
                        "pMastery", 0.20,
                        "stability", 1.0
                ));
            }
            if (cypher.contains("MATCH (other:Concept)")) {
                return List.of(
                        Map.of("name", "Thread"),
                        Map.of("name", "Mutex"),
                        Map.of("name", "Semaphore")
                );
            }
            return List.of();
        });
        LearningService learning = mock(LearningService.class);
        when(learning.hybridSearch(any(), any())).thenReturn(Map.of("answer", "", "results", List.of(), "citations", List.of()));
        when(learning.generateConceptMicroQuiz("os-2")).thenReturn(Map.of("conceptId", "os-2", "questions", List.of()));

        LearningInterventionRepository intRepo = mock(LearningInterventionRepository.class);
        InterventionOutcomeRepository outRepo = mock(InterventionOutcomeRepository.class);
        when(intRepo.findByUserIdAndConceptIdOrderByCreatedAtDesc("u1", "os-2")).thenReturn(List.of());
        when(intRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        LearningInterventionEngine engine = new LearningInterventionEngine(
                neo4j, learning, intRepo, outRepo, new ObjectMapper());
        Map<String, Object> session = engine.executeIntervention("u1", "os-2", "TARGETED_EXPLANATION", "wf1", "pi1");

        LearningIntervention saved = (LearningIntervention) session.get("intervention");
        AnswerKey key = AnswerKey.fromJson(saved.getAnswerKeyJson());
        assertEquals(1, key.questions().size(), "Fallback question prevents workflow deadlock");
        assertEquals(4, key.questions().get(0).optionCount());
        @SuppressWarnings("unchecked")
        Map<String, Object> assessment = (Map<String, Object>) session.get("assessment");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> qs = (List<Map<String, Object>>) assessment.get("questions");
        assertEquals(1, qs.size());
        assertTrue(AssessmentSubmission.from(Map.of("answers", List.of(key.questions().get(0).correctIndex())))
                .grade(key) == 1.0);
    }
}
