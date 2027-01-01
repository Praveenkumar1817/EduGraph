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
  relatedConcepts?: { id: string }[] | null;
  partOf?: { id: string }[] | null;
  similarTo?: { id: string }[] | null;
  /** BKT: the probability that the student has mastered the concept. Not the same as being able to recall it today. */
  pMastery?: number | null;
  /** FSRS: how slowly the memory of it fades, in days. */
  stability?: number | null;
  lastReviewedAt?: string | null;
  /** UNREVIEWED: the values are initial assumptions. UNKNOWN: nothing is stored. */
  learningState?: 'REVIEWED' | 'UNREVIEWED' | 'UNKNOWN';
  /** True when at least one uploaded resource in the library covers this concept. */
  hasMaterial?: boolean;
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

export type SecondaryEdgeKind = 'RELATED_TO' | 'PART_OF' | 'SIMILAR_TO';

export interface SecondaryEdge {
  source: string;
  target: string;
  kind: SecondaryEdgeKind;
}

/** Additional non-prerequisite edges returned alongside each concept from Neo4j. */
export function secondaryEdges(concepts: readonly ConceptNode[]): SecondaryEdge[] {
  const known = new Set(concepts.map((c) => c.id));
  const out: SecondaryEdge[] = [];
  const seen = new Set<string>();

  const pushUnique = (source: string, target: string, kind: SecondaryEdgeKind, undirected = false) => {
    if (source === target || !known.has(target)) return;
    const key = undirected
      ? `${kind}:${source < target ? source : target}<->${source < target ? target : source}`
      : `${kind}:${source}->${target}`;
    if (seen.has(key)) return;
    seen.add(key);
    out.push({ source, target, kind });
  };

  for (const c of concepts) {
    for (const r of c.relatedConcepts ?? []) pushUnique(c.id, r.id, 'RELATED_TO', true);
    for (const p of c.partOf ?? []) pushUnique(c.id, p.id, 'PART_OF', false);
    for (const s of c.similarTo ?? []) pushUnique(c.id, s.id, 'SIMILAR_TO', true);
  }
  return out;
}
export function prerequisiteEdges(concepts: readonly ConceptNode[]): PrerequisiteEdge[] {
  const known = new Set(concepts.map((c) => c.id));
  return concepts.flatMap((c) =>
    [...new Set((c.prerequisites ?? []).map((dependent) => dependent.id))]
      .filter((dependent) => dependent !== c.id && known.has(dependent))
      .map((dependent) => ({ prerequisite: c.id, dependent }))
  );
}
