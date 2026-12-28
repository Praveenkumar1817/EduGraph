package com.project.knowledgegraph.learning.dto;

import java.util.List;

/**
 * Typed cognitive state snapshot for a user-concept pair (BKT + FSRS).
 */
public record ConceptStateDto(
        boolean updated,
        String userId,
        String conceptId,
        String conceptName,
        double pMastery,
        int masteryPct,
        double stability,
        double difficulty,
        int lapses,
        int retrievabilityPct,
        int grade,
        String legacyStatus,
        List<String> flaggedUpstreamPrerequisites
) {}
