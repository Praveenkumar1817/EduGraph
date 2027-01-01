package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.intelligence.service.LearningMemoryService;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import com.project.knowledgegraph.testsupport.StubNeo4jClient;
import org.junit.jupiter.api.Test;
import org.springframework.data.neo4j.core.Neo4jClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class LearningStateIsolationTest {

    @Test
    void everyLegacyMasteryReadInLearningServicesGuardsDefaultUser() {
        List<CapturedQuery> queries = new ArrayList<>();
        Neo4jClient client = StubNeo4jClient.answering((cypher, params) -> {
            queries.add(new CapturedQuery(cypher, Map.copyOf(params)));
            return List.of();
        });
        AiServiceClient ai = mock(AiServiceClient.class);
        CognitiveStateService cognitive = new CognitiveStateService(client);
        RecommendationEngineService recommender = new RecommendationEngineService(
                client, ai, mock(LearningMemoryService.class));
        LearningService learning = new LearningService(client, ai, cognitive, recommender);
        WhatIfSimulatorService simulator = new WhatIfSimulatorService(client);

        learning.getLearningPath("c1", "student-a", true, null);
        learning.getFlashcardsAndQuiz("DSA", "student-a");
        recommender.recommend("student-a");
        recommender.findPrerequisitesOfStruggledConcepts("student-a");
        simulator.simulate("student-a", "ROOT_CAUSE_FIRST", 30, 7, "c1");

        List<CapturedQuery> masteryQueries = queries.stream()
                .filter(q -> q.cypher().contains("masteryStatus"))
                .toList();

        assertFalse(masteryQueries.isEmpty(), "Expected Cypher queries referencing legacy masteryStatus");
        for (CapturedQuery q : masteryQueries) {
            assertEquals("student-a", q.params().get("uid"),
                    "Expected $uid parameter to be bound cleanly for query:\n" + q.cypher());
            assertTrue(q.cypher().contains("$uid = 'default-user'"),
                    "Expected legacy masteryStatus read to be guarded by $uid = 'default-user':\n" + q.cypher());
        }
    }

    private record CapturedQuery(String cypher, Map<String, Object> params) {}
}
