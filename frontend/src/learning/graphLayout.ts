import dagre from 'dagre';

export const NODE_WIDTH = 200;
export const NODE_HEIGHT = 90;
const GAP_X = 36;
const GAP_Y = 64;
const GROUP_GAP = 72;

type Point = { x: number; y: number };
type Group = { width: number; height: number; positions: Map<string, Point> };

/** The concepts that are linked with each other, directly or through others. */
function linkedGroups(ids: string[], edges: { source: string; target: string }[]): string[][] {
  const neighbours = new Map<string, string[]>(ids.map((id) => [id, []]));
  for (const { source, target } of edges) {
    neighbours.get(source)?.push(target);
    neighbours.get(target)?.push(source);
  }
  const seen = new Set<string>();
  const groups: string[][] = [];
  for (const id of ids) {
    if (seen.has(id)) continue;
    seen.add(id);
    const group = [id];
    for (let i = 0; i < group.length; i++) {
      for (const next of neighbours.get(group[i])!) {
        if (neighbours.has(next) && !seen.has(next)) {
          seen.add(next);
          group.push(next);
        }
      }
    }
    groups.push(group);
  }
  return groups;
}

/** Prerequisites above what they lead to. */
function layoutTree(ids: string[], edges: { source: string; target: string }[]): Group {
  const graph = new dagre.graphlib.Graph();
  graph.setDefaultEdgeLabel(() => ({}));
  graph.setGraph({ rankdir: 'TB', nodesep: GAP_X, ranksep: GAP_Y });
  const members = new Set(ids);
  ids.forEach((id) => graph.setNode(id, { width: NODE_WIDTH, height: NODE_HEIGHT }));
  edges.forEach((e) => { if (members.has(e.source) && members.has(e.target)) graph.setEdge(e.source, e.target); });
  dagre.layout(graph);
  return {
    width: graph.graph().width ?? NODE_WIDTH,
    height: graph.graph().height ?? NODE_HEIGHT,
    positions: new Map(ids.map((id) => {
      const { x, y } = graph.node(id);
      return [id, { x: x - NODE_WIDTH / 2, y: y - NODE_HEIGHT / 2 }];
    })),
  };
}

/** Concepts without any link, side by side. */
function layoutGrid(ids: string[], aspect: number): Group {
  const cellX = NODE_WIDTH + GAP_X, cellY = NODE_HEIGHT + GAP_X;
  const columns = Math.max(1, Math.round(Math.sqrt((ids.length * aspect * cellY) / cellX)));
  return {
    width: Math.min(columns, ids.length) * cellX - GAP_X,
    height: Math.ceil(ids.length / columns) * cellY - GAP_X,
    positions: new Map(ids.map((id, i) => [id, { x: (i % columns) * cellX, y: Math.floor(i / columns) * cellY }])),
  };
}

/** Puts the groups in rows that are at most so wide. */
function pack(groups: Group[], maxWidth: number) {
  let x = 0, y = 0, rowHeight = 0, width = 0;
  const offsets = groups.map((group) => {
    if (x > 0 && x + group.width > maxWidth) {
      x = 0;
      y += rowHeight + GROUP_GAP;
      rowHeight = 0;
    }
    const offset = { x, y };
    x += group.width + GROUP_GAP;
    width = Math.max(width, x - GROUP_GAP);
    rowHeight = Math.max(rowHeight, group.height);
    return offset;
  });
  return { offsets, width, height: y + rowHeight };
}

/**
 * Where each concept goes. Every group of linked concepts is laid out on its own, and the groups are packed into
 * the shape of the window (`aspect`: width by height). One single layout would put them all in one row, too wide to read.
 */
export function layoutConcepts(ids: string[], edges: { source: string; target: string }[], aspect: number): Map<string, Point> {
  const linked = linkedGroups(ids, edges);
  const alone = linked.filter((group) => group.length === 1).flat();
  const groups = linked.filter((group) => group.length > 1).map((group) => layoutTree(group, edges)).sort((a, b) => b.height - a.height);
  if (alone.length > 0) groups.push(layoutGrid(alone, aspect));

  // Of all row widths, the one that can be shown the largest
  let best: ReturnType<typeof pack> | undefined;
  let bestSize = Infinity;
  for (let i = 0; i < groups.length; i++) {
    const maxWidth = groups.slice(0, i + 1).reduce((sum, group) => sum + group.width + GROUP_GAP, 0);
    const packed = pack(groups, maxWidth);
    const size = Math.max(packed.width / aspect, packed.height);
    if (size < bestSize) [best, bestSize] = [packed, size];
  }
  const positions = new Map<string, Point>();
  groups.forEach((group, i) => group.positions.forEach((p, id) =>
    positions.set(id, { x: p.x + best!.offsets[i].x, y: p.y + best!.offsets[i].y })));
  return positions;
}
