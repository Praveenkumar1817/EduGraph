package com.project.knowledgegraph.analysis.service;

import com.project.knowledgegraph.learning.service.CognitiveStateService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class DirectedPrerequisiteInferenceTest {

    @Test
    void cycleGuardDetectsMultiHopCyclesAndPreservesDag() {
        KnowledgeAnalysisService service = new KnowledgeAnalysisService(null, null, null);
        Map<String, Set<String>> adj = new HashMap<>();
        adj.put("A", new HashSet<>(Set.of("B")));
        adj.put("B", new HashSet<>(Set.of("C")));

        // Adding C -> A would create A -> B -> C -> A (cycle): hasDirectedPath(A, C) is true? Wait:
        // To check if edge (src -> dst) creates a cycle, we check hasDirectedPath(dst, src, adj).
        // For C -> A: src="C", dst="A", hasDirectedPath("A", "C") is TRUE -> blocked!
        assertTrue(service.hasDirectedPath("A", "C", adj));

        // Adding A -> D (src="A", dst="D"): hasDirectedPath("D", "A") is FALSE -> allowed!
        assertFalse(service.hasDirectedPath("D", "A", adj));
    }

    @Test
    void fsrsPowerLawRetrievabilityDecaysCorrectly() {
        String nowIso = Instant.now().toString();
        double rNow = CognitiveStateService.computeRetrievability(2.0, nowIso);
        assertEquals(1.0, rNow, 0.02);

        // At t = 9 * S days (18 days when S = 2.0), R(t, S) = (1 + 1)^-1 = 0.50
        String eighteenDaysAgo = Instant.now().minus(18, ChronoUnit.DAYS).toString();
        double rHalf = CognitiveStateService.computeRetrievability(2.0, eighteenDaysAgo);
        assertEquals(0.50, rHalf, 0.03);
    }
}
