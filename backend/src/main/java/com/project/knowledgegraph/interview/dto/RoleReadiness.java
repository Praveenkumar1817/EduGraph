package com.project.knowledgegraph.interview.dto;

import com.project.knowledgegraph.interview.domain.RoleProfile.Priority;

import java.util.List;

/**
 * How ready a student is for a role. All percentages have one decimal.
 *
 * @param overallReadinessPct weighted over the assessed domains; null if there is none
 * @param assessedWeightPct   how much of the role those domains are
 * @param corpusCoveragePct   how much of the role is backed by uploaded material, whatever the student knows
 * @param knockouts           the must-have domains that are below their floor
 * @param gaps                what to work on, prerequisites before what depends on them
 * @param concepts            all concepts of the role's domains, to choose from
 */
public record RoleReadiness(
        String roleId,
        String roleTitle,
        String targetCompany,
        Double overallReadinessPct,
        double assessedWeightPct,
        double corpusCoveragePct,
        List<String> knockouts,
        List<Domain> domains,
        List<Gap> gaps,
        List<ConceptOption> concepts) {

    public enum DomainStatus {
        /** The graph has no concepts of the domain, or no uploaded material covers them. */
        NO_MATERIAL_YET,
        /** There is material, but no answer of the student yet. */
        INSUFFICIENT_EVIDENCE,
        ASSESSED
    }

    /** NOT_ASSESSED: a must-have domain without anything to assess it by. NONE: the domain has no floor. */
    public enum FloorStatus { MET, BELOW_FLOOR, NOT_ASSESSED, NONE }

    public enum ConceptStatus { MASTERED, DEVELOPING, WEAK, FADING, INSUFFICIENT_EVIDENCE }

    /** Whether other gaps wait for this one, it waits for others, or neither. */
    public enum Position { FOUNDATION, DEPENDENT, STANDALONE }

    /**
     * @param readinessPct null if nothing about the domain can be assessed
     * @param masteryPct   average of the reviewed concepts, null if there are none; so is recallPct
     * @param uncovered    concepts without uploaded material, in addition to the other counts
     */
    public record Domain(
            String domain,
            List<String> graphDomains,
            double weight,
            Priority priority,
            double floorPct,
            DomainStatus status,
            FloorStatus floorStatus,
            Double readinessPct,
            Double masteryPct,
            Double recallPct,
            int totalConcepts,
            int mastered,
            int developing,
            int weak,
            int fading,
            int insufficientEvidence,
            int uncovered,
            int resourceCount) {}

    /**
     * @param masteryPct null if the student was never assessed on it; so is recallPct
     * @param unlocks    concepts of the role that build on this one, directly or not
     * @param waitsFor   gaps to close first
     */
    public record Gap(
            int order,
            String conceptId,
            String conceptName,
            String domain,
            ConceptStatus status,
            Integer masteryPct,
            Integer recallPct,
            int openMisconceptions,
            int unlockCount,
            List<String> unlocks,
            Position position,
            List<String> waitsFor,
            boolean hasMaterial,
            String priorityReason,
            List<String> reasons) {}

    public record ConceptOption(String conceptId, String conceptName, String domain, Integer masteryPct, boolean hasMaterial) {}
}
