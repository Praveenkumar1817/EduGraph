package com.project.knowledgegraph.learning.dto;

import java.util.List;

/**
 * Typed recommendation item produced by the 3-Stage Knowledge Graph Recommender.
 */
public record RecommendationItemDto(
        String id,
        String name,
        String domain,
        String difficulty,
        String description,
        String channel,
        double stage2Score,
        int matchPercent,
        int masteryPct,
        int retrievabilityPct,
        int estimatedMinutes,
        int downstreamUnlockCount,
        int coveredPrereqCount,
        int totalPrereqCount,
        List<String> satisfiedPrerequisites,
        long resourceCount,
        String conflictAlert,
        List<String> reasons
) {}
