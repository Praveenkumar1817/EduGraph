import { hasMastered, prerequisiteEdges, READINESS_THRESHOLD, WEAK_MASTERY_THRESHOLD, type ConceptNode } from './concepts.ts';
import { parseReviewDate, projectRetention, RETENTION_THRESHOLDS } from './retention.ts';
import { idsInState, missingPrerequisites, simulateMastery } from './whatIf.ts';

/** Answers for the Student Hub, derived from the same concepts, curve and unlock rule as the graph page. */
export interface Outlook {
  mastered: ConceptNode[];
  /** Reviewed, but known to be weak; the weakest first */
  weak: ConceptNode[];
  /** Reviewed concepts that will need a review within the horizon; the first to fade first */
  fading: { concept: ConceptNode; today: number; later: number }[];
  /** Not mastered, and all prerequisites are ready; the ones that became ready last come first */
  ready: { concept: ConceptNode; readySince: number }[];
  /** What mastering one more concept would unlock; the most first */
  unlocks: { concept: ConceptNode; unlocks: ConceptNode[] }[];
  reviewedCount: number;
}

export const OUTLOOK_DAYS = 7;

export function learningOutlook(concepts: readonly ConceptNode[], now: number): Outlook {
  const byId = new Map(concepts.map((c) => [c.id, c]));
  const reviewed = concepts.filter((c) => c.learningState === 'REVIEWED');
  const prerequisitesOf = new Map<string, string[]>();
  const hasDependents = new Set<string>();
  for (const { prerequisite, dependent } of prerequisiteEdges(concepts)) {
    prerequisitesOf.set(dependent, [...(prerequisitesOf.get(dependent) ?? []), prerequisite]);
    hasDependents.add(prerequisite);
  }

  const fading = reviewed.flatMap((concept) => {
    const today = projectRetention(concept, 0, now);
    const later = projectRetention(concept, OUTLOOK_DAYS, now);
    return today.available && later.available && later.retrievability < RETENTION_THRESHOLDS.healthy
      ? [{ concept, today: today.retrievability, later: later.retrievability }] : [];
  });

  const ready = concepts.filter((c) => !hasMastered(c)).flatMap((concept) => {
    const prerequisites = prerequisitesOf.get(concept.id) ?? [];
    if (prerequisites.length === 0 || missingPrerequisites(prerequisites, byId, new Set()).length > 0) return [];
    const reviews = prerequisites.map((id) => parseReviewDate(byId.get(id)?.lastReviewedAt ?? ''));
    return [{ concept, readySince: Math.max(0, ...reviews.filter((t) => !Number.isNaN(t))) }];
  });

  const unlocks = concepts
    .filter((c) => (c.pMastery ?? 0) < READINESS_THRESHOLD && hasDependents.has(c.id))
    .map((concept) => ({
      concept,
      unlocks: idsInState(simulateMastery(concepts, new Set([concept.id])), 'unlocked').map((id) => byId.get(id)!),
    }))
    .filter((u) => u.unlocks.length > 0);

  return {
    mastered: concepts.filter(hasMastered),
    weak: reviewed.filter((c) => (c.pMastery ?? 0) < WEAK_MASTERY_THRESHOLD).sort((a, b) => (a.pMastery ?? 0) - (b.pMastery ?? 0)),
    fading: fading.sort((a, b) => a.later - b.later),
    ready: ready.sort((a, b) => b.readySince - a.readySince),
    unlocks: unlocks.sort((a, b) => b.unlocks.length - a.unlocks.length || a.concept.name.localeCompare(b.concept.name)),
    reviewedCount: reviewed.length,
  };
}
