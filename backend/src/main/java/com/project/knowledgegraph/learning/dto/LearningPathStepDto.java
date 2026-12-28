package com.project.knowledgegraph.learning.dto;

import java.util.List;
import java.util.Map;

/**
 * Typed step in Adaptive Learning Path v2.
 */
public record LearningPathStepDto(
        String id,
        String name,
        String domain,
        String difficulty,
        String description,
        int downstreamUnlockCount,
        int estimatedMinutes,
        int masteryPct,
        int retrievabilityPct,
        boolean isMasteredAndFresh,
        boolean upstreamDiagnosticFlag,
        List<Map<String, Object>> resources,
        List<Map<String, Object>> sampleChunks,
        Boolean withinBudget
) {}
