/** A concept as `GET /api/concepts` returns it, with the caller's stored learning state. */
export interface ConceptNode {
  id: string;
  name: string;
  domain?: string | null;
  /**
   * Despite its name, the API lists the concepts that *depend on* this one here: the field follows the outgoing
   * `(prerequisite)-[:PREREQUISITE_OF]->(dependent)` relationships. Use `prerequisiteEdges`.
   */
  prerequisites?: { id: string }[] | null;
  /** BKT: the probability that the student has mastered the concept. Not the same as being able to recall it today. */
  pMastery?: number | null;
  /** FSRS: how slowly the memory of it fades, in days. */
  stability?: number | null;
  lastReviewedAt?: string | null;
  /** UNREVIEWED: the values are initial assumptions. UNKNOWN: nothing is stored. */
  learningState?: 'REVIEWED' | 'UNREVIEWED' | 'UNKNOWN';
}

export interface PrerequisiteEdge {
  prerequisite: string;
  dependent: string;
}

/** The backend's thresholds, see LearningContextManager and WhatIfSimulatorService. */
export const READINESS_THRESHOLD = 0.75;
export const MASTERED_THRESHOLD = 0.85;
export const WEAK_MASTERY_THRESHOLD = 0.7;

export function hasMastered(concept: ConceptNode): boolean {
  return (concept.pMastery ?? 0) >= MASTERED_THRESHOLD;
}

/** The distinct prerequisite relationships between the given concepts. */
export function prerequisiteEdges(concepts: readonly ConceptNode[]): PrerequisiteEdge[] {
  const known = new Set(concepts.map((c) => c.id));
  return concepts.flatMap((c) =>
    [...new Set((c.prerequisites ?? []).map((dependent) => dependent.id))]
      .filter((dependent) => dependent !== c.id && known.has(dependent))
      .map((dependent) => ({ prerequisite: c.id, dependent }))
  );
}
