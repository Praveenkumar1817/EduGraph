package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.resource.service.AiServiceClient;
import com.project.knowledgegraph.testsupport.StubNeo4jClient;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class RecommendationEngineServiceTest {

    @Test
    void onlyWeakOrDecayedPrerequisitesOfAStruggledConceptAreRootCauses() {
        String fresh = Instant.now().toString();
        String longAgo = Instant.now().minus(60, ChronoUnit.DAYS).toString();
        List<Map<String, Object>> concepts = List.of(
                concept("mastered", 0.92, 5.0, fresh),
                concept("adequate", 0.72, 5.0, fresh),
                concept("weak", 0.30, 5.0, fresh),
                concept("decayed", 0.92, 5.0, longAgo),
                concept("weak-unrelated", 0.30, 5.0, fresh));
        RecommendationEngineService service = new RecommendationEngineService(
                StubNeo4jClient.answering((cypher, params) -> {
                    if (cypher.contains("AS neighborIds")) return concepts;
                    if (cypher.contains("AS ancId")) {
                        return List.of(Map.of("ancId", "mastered"), Map.of("ancId", "adequate"),
                                Map.of("ancId", "weak"), Map.of("ancId", "decayed"));
                    }
                    return List.of();
                }), mock(AiServiceClient.class));

        Map<String, String> channels = new HashMap<>();
        Map<String, List<?>> reasons = new HashMap<>();
        for (Object o : (List<?>) service.recommend("u1").get("recommendations")) {
            Map<?, ?> rec = (Map<?, ?>) o;
            channels.put((String) rec.get("id"), (String) rec.get("channel"));
            reasons.put((String) rec.get("id"), (List<?>) rec.get("reasons"));
        }

        assertEquals("ROOT_CAUSE_REMEDIATION", channels.get("weak"));
        assertEquals("ROOT_CAUSE_REMEDIATION", channels.get("decayed"));
        assertTrue(reasons.get("decayed").get(0).toString().startsWith("Decayed prerequisite"));
        assertFalse(channels.containsKey("mastered"), "a mastered, fresh prerequisite needs no action");
        assertEquals("ZPD_FRONTIER", channels.get("adequate"));
        assertEquals("ZPD_FRONTIER", channels.get("weak-unrelated"), "weak, but blocks nothing the learner struggles with");
    }

    private static Map<String, Object> concept(String id, double mastery, double stability, String lastReviewedAt) {
        Map<String, Object> row = new HashMap<>();
        row.put("id", id);
        row.put("name", id);
        row.put("domain", "DBMS");
        row.put("pMastery", mastery);
        row.put("stability", stability);
        row.put("lastReviewedAt", lastReviewedAt);
        row.put("resourceCount", 1L);
        row.put("downstreamUnlockCount", 1);
        row.put("estimatedMinutes", 10);
        row.put("prereqs", List.of());
        row.put("neighborIds", List.of());
        return row;
    }
}
