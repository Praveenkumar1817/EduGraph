import { hasMastered, prerequisiteEdges, READINESS_THRESHOLD, type ConceptNode, type PrerequisiteEdge } from './concepts.ts';

/** Shows what mastering some concepts would unlock. It works on ids next to the concepts, which it never changes. */

export type WhatIfState =
  | 'mastered'
  | 'unmastered'
  | 'hypothetical' // assumed to be mastered
  | 'unlocked' // could be started now, but only under this assumption
  | 'blocked'; // depends on an assumed concept, but also on others that are not ready

export interface WhatIfNode {
  state: WhatIfState;
  /** The direct prerequisites that are not ready, also under the assumption. */
  missing: string[];
}

export interface WhatIfResult {
  nodes: Map<string, WhatIfNode>;
  /** The edges that lead downstream from the assumed concepts. */
  path: Set<string>;
}

export const edgeKey = (e: PrerequisiteEdge) => `${e.prerequisite}->${e.dependent}`;

/**
 * The one rule for "can this be started": every direct prerequisite is mastered well enough, or assumed to be.
 * Returns those that are not.
 */
export function missingPrerequisites(
  prerequisites: readonly string[], concepts: ReadonlyMap<string, ConceptNode>, assumed: ReadonlySet<string>
): string[] {
  return prerequisites.filter((id) => !assumed.has(id) && !((concepts.get(id)?.pMastery ?? 0) >= READINESS_THRESHOLD));
}

const NOBODY: ReadonlySet<string> = new Set();

export function simulateMastery(concepts: readonly ConceptNode[], assumed: ReadonlySet<string>): WhatIfResult {
  const byId = new Map(concepts.map((c) => [c.id, c]));
  const prerequisitesOf = new Map<string, string[]>(concepts.map((c) => [c.id, []]));
  const dependentsOf = new Map<string, PrerequisiteEdge[]>(concepts.map((c) => [c.id, []]));
  for (const edge of prerequisiteEdges(concepts)) {
    prerequisitesOf.get(edge.dependent)!.push(edge.prerequisite);
    dependentsOf.get(edge.prerequisite)!.push(edge);
  }

  // Everything downstream; the graph may contain cycles
  const path = new Set<string>();
  const downstream = new Set<string>();
  const queue = [...assumed].filter((id) => byId.has(id));
  const visited = new Set(queue);
  for (let id = queue.shift(); id !== undefined; id = queue.shift()) {
    for (const edge of dependentsOf.get(id)!) {
      path.add(edgeKey(edge));
      downstream.add(edge.dependent);
      if (!visited.has(edge.dependent)) {
        visited.add(edge.dependent);
        queue.push(edge.dependent);
      }
    }
  }

  const nodes = new Map<string, WhatIfNode>();
  for (const concept of concepts) {
    const prerequisites = prerequisitesOf.get(concept.id)!;
    const missing = missingPrerequisites(prerequisites, byId, assumed);
    let state: WhatIfState = 'unmastered';
    if (hasMastered(concept)) state = 'mastered';
    else if (assumed.has(concept.id)) state = 'hypothetical';
    else if (missing.length > 0) state = downstream.has(concept.id) ? 'blocked' : 'unmastered';
    else if (missingPrerequisites(prerequisites, byId, NOBODY).length > 0) state = 'unlocked';
    nodes.set(concept.id, { state, missing });
  }
  return { nodes, path };
}

export function idsInState(result: WhatIfResult, state: WhatIfState): string[] {
  return [...result.nodes].filter(([, node]) => node.state === state).map(([id]) => id);
}
