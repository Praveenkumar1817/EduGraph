import assert from 'node:assert/strict';
import { test } from 'node:test';
import { hasMastered, prerequisiteEdges, type ConceptNode } from '../src/learning/concepts.ts';
import { nodeBorder, RISK_STYLE, WHAT_IF_STYLE } from '../src/learning/nodeStyle.ts';
import { learningOutlook } from '../src/learning/outlook.ts';
import { projectRetention, retentionRisk, retrievability } from '../src/learning/retention.ts';
import { dayLabel, MAX_DAY_OFFSET, NO_SIMULATION, simulationReducer } from '../src/learning/simulation.ts';
import { edgeKey, idsInState, simulateMastery } from '../src/learning/whatIf.ts';

const NOW = Date.parse('2026-12-29T12:00:00Z');
const daysAgo = (days: number) => new Date(NOW - days * 86_400_000).toISOString();

function concept(id: string, pMastery: number | null = 0.2, dependents: string[] = [], more: Partial<ConceptNode> = {}): ConceptNode {
  return { id, name: id, pMastery, prerequisites: dependents.map((d) => ({ id: d })), learningState: 'REVIEWED',
    stability: 2, lastReviewedAt: daysAgo(0), ...more };
}

/** Freezes everything, so that a simulation that writes to its input throws. */
function frozen(concepts: ConceptNode[]): ConceptNode[] {
  concepts.forEach((c) => { c.prerequisites?.forEach(Object.freeze); Object.freeze(c.prerequisites); Object.freeze(c); });
  return Object.freeze(concepts) as ConceptNode[];
}

// process, mutex and semaphore lead to deadlock; deadlock to recovery
const OS = frozen([
  concept('process', 0.9, ['mutex', 'semaphore']),
  concept('mutex', 0.3, ['deadlock']),
  concept('semaphore', 0.5, ['deadlock']),
  concept('deadlock', 0.2, ['recovery']),
  concept('recovery', null),
  concept('sql', 0.2),
]);
const simulate = (concepts: ConceptNode[], ...assumed: string[]) => simulateMastery(concepts, new Set(assumed));

test('the API lists dependents under "prerequisites"', () => {
  assert.deepEqual(prerequisiteEdges([concept('a', 1, ['b', 'b', 'a', 'gone']), concept('b'), { id: 'c', name: 'c' }]),
    [{ prerequisite: 'a', dependent: 'b' }]);
});

test('retrievability follows R = 1 / (1 + t / 9S)', () => {
  assert.equal(retrievability(0, 3), 1);
  assert.equal(retrievability(9, 1), 0.5);
  assert.equal(retrievability(18, 2), 0.5);
  assert.ok(Math.abs(retrievability(5, 3) - 27 / 32) < 1e-12);
});

test('a projection adds the slider to the days since the last review', () => {
  const p = projectRetention(concept('a', 0.9, [], { stability: 1, lastReviewedAt: daysAgo(4) }), 5, NOW);
  assert.ok(p.available);
  assert.equal(p.elapsedDays, 9);
  assert.equal(p.retrievability, 0.5);
  assert.equal(p.risk, 'high');
  // Mastery plays no part in it
  assert.deepEqual(projectRetention(concept('a', 0.1, [], { stability: 1, lastReviewedAt: daysAgo(4) }), 5, NOW), p);
});

test('dates as the backend writes them, and clocks that disagree', () => {
  const nanos = projectRetention(concept('a', 0.9, [], { lastReviewedAt: '2026-12-28T12:00:00.123456789Z' }), 0, NOW);
  assert.ok(nanos.available && nanos.elapsedDays > 0.99 && nanos.elapsedDays < 1);
  const future = projectRetention(concept('a', 0.9, [], { lastReviewedAt: daysAgo(-1) }), 2, NOW);
  assert.ok(future.available && future.elapsedDays === 2);
});

test('nothing is projected without real review data', () => {
  const reason = (more: Partial<ConceptNode>) => {
    const p = projectRetention(concept('a', 0.9, [], more), 3, NOW);
    return p.available ? 'available' : p.reason;
  };
  assert.equal(reason({}), 'available');
  assert.equal(reason({ learningState: 'UNREVIEWED' }), 'never-reviewed');
  assert.equal(reason({ learningState: 'UNKNOWN' }), 'no-data');
  assert.equal(reason({ learningState: undefined }), 'no-data');
  assert.equal(reason({ lastReviewedAt: null }), 'never-reviewed');
  assert.equal(reason({ lastReviewedAt: 'yesterday' }), 'invalid-date');
  assert.equal(reason({ stability: null }), 'missing-stability');
  for (const stability of [0, -1, NaN, Infinity]) assert.equal(reason({ stability }), 'invalid-stability');
});

test('risk levels and their configurable thresholds', () => {
  assert.deepEqual([1, 0.85, 0.849, 0.7, 0.699, 0].map((r) => retentionRisk(r)),
    ['healthy', 'healthy', 'warning', 'warning', 'high', 'high']);
  assert.equal(retentionRisk(0.6, { healthy: 0.6, warning: 0.3 }), 'healthy');
});

test('the simulated day stays within the slider, and resets', () => {
  const day = (n: number) => simulationReducer(NO_SIMULATION, { type: 'set-day', day: n }).dayOffset;
  assert.deepEqual([0, 7, 14, 99, -3, 2.6, NaN].map(day), [0, 7, MAX_DAY_OFFSET, MAX_DAY_OFFSET, 0, 3, 0]);
  assert.deepEqual([dayLabel(0), dayLabel(5)], ['Today', 'Day +5']);

  let state = simulationReducer(NO_SIMULATION, { type: 'set-day', day: 5 });
  state = simulationReducer(state, { type: 'toggle-mastered', conceptId: 'a' });
  state = simulationReducer(state, { type: 'toggle-mastered', conceptId: 'b' });
  state = simulationReducer(state, { type: 'toggle-mastered', conceptId: 'a' });
  assert.deepEqual([state.dayOffset, [...state.assumed]], [5, ['b']]);
  assert.deepEqual([...simulationReducer(state, { type: 'reset-day' }).assumed], ['b']);
  assert.equal(simulationReducer(state, { type: 'reset-what-if' }).dayOffset, 5);
  assert.deepEqual(simulationReducer(state, { type: 'reset' }), { dayOffset: 0, assumed: new Set() });
  assert.equal(NO_SIMULATION.assumed.size, 0);
});

test('one of two prerequisites is not enough to unlock', () => {
  const one = simulate(OS, 'mutex');
  assert.equal(one.nodes.get('mutex')!.state, 'hypothetical');
  assert.deepEqual(one.nodes.get('deadlock'), { state: 'blocked', missing: ['semaphore'] });
  assert.deepEqual(one.nodes.get('recovery'), { state: 'blocked', missing: ['deadlock'] });
  assert.equal(one.nodes.get('process')!.state, 'mastered');
  assert.equal(one.nodes.get('sql')!.state, 'unmastered');
  assert.deepEqual(one.path, new Set(['mutex->deadlock', 'deadlock->recovery']));
});

test('a concept unlocks when all its prerequisites are ready, and only it', () => {
  const both = simulate(OS, 'mutex', 'semaphore');
  assert.deepEqual(idsInState(both, 'unlocked'), ['deadlock']);
  assert.deepEqual(both.nodes.get('recovery'), { state: 'blocked', missing: ['deadlock'] }); // unlocked is not mastered

  const ready = OS.map((c) => (c.id === 'semaphore' ? { ...c, pMastery: 0.75 } : c)); // ready, though not mastered
  assert.deepEqual(idsInState(simulate(ready, 'mutex'), 'unlocked'), ['deadlock']);
  const almost = OS.map((c) => (c.id === 'semaphore' ? { ...c, pMastery: 0.7499 } : c));
  assert.deepEqual(idsInState(simulate(almost, 'mutex'), 'unlocked'), []);
});

test('what was open already is not reported as unlocked', () => {
  assert.equal(simulate(OS).nodes.get('mutex')!.state, 'unmastered');
  assert.deepEqual(idsInState(simulate(OS, 'sql'), 'unlocked'), []);
  assert.deepEqual(simulate(OS).path, new Set());
});

test('cycles, unknown ids and missing mastery do no harm', () => {
  const cycle = [concept('a', 0.2, ['b']), concept('b', null, ['a'])];
  assert.deepEqual(simulate(cycle, 'a', 'gone').nodes.get('b')!.state, 'unlocked');
  assert.equal(simulate(cycle, 'a').path.size, 2);
});

test('simulating changes neither the concepts nor the assumptions', () => {
  const before = structuredClone(OS);
  const assumed = new Set(['mutex', 'semaphore']);
  simulateMastery(OS, assumed); // OS is frozen: a write would throw
  learningOutlook(OS, NOW);
  OS.forEach((c) => projectRetention(c, 14, NOW));
  assert.deepEqual(OS, before);
  assert.deepEqual([...assumed], ['mutex', 'semaphore']);
  assert.equal(edgeKey({ prerequisite: 'a', dependent: 'b' }), 'a->b');
});

test('the border of a node answers the question being asked', () => {
  const retention = projectRetention(concept('a', 0.9, [], { stability: 1, lastReviewedAt: daysAgo(4) }), 5, NOW);
  const none = projectRetention(concept('a', 0.9, [], { learningState: 'UNREVIEWED' }), 5, NOW);
  const today = { confidenceLevel: 'HIGH', dayOffset: 0, retention };
  assert.match(nodeBorder(today), /emerald/); // coverage, as before
  assert.equal(nodeBorder({ ...today, dayOffset: 5 }), RISK_STYLE.high.border);
  assert.match(nodeBorder({ ...today, dayOffset: 5, retention: none }), /slate/);
  assert.equal(nodeBorder({ ...today, dayOffset: 5, whatIf: 'unlocked' }), WHAT_IF_STYLE.unlocked.border);
  assert.match(nodeBorder({ ...today, whatIf: 'unmastered' }), /opacity/);
});

test('the outlook of the Student Hub', () => {
  const concepts = [
    concept('process', 0.9, ['mutex'], { lastReviewedAt: daysAgo(2), stability: 30 }),
    concept('mutex', 0.76, ['deadlock'], { lastReviewedAt: daysAgo(1), stability: 1 }),
    concept('semaphore', 0.5, ['deadlock'], { lastReviewedAt: daysAgo(6), stability: 1 }),
    concept('deadlock', 0.2, ['recovery'], { learningState: 'UNREVIEWED', lastReviewedAt: null }),
    concept('recovery', null, [], { learningState: 'UNKNOWN', stability: null, lastReviewedAt: null }),
  ];
  const outlook = learningOutlook(concepts, NOW);
  assert.deepEqual(outlook.mastered.map((c) => c.id), ['process']);
  assert.deepEqual(outlook.weak.map((c) => c.id), ['semaphore']); // never reviewed is not weak, it is unknown
  assert.deepEqual(outlook.fading.map((f) => f.concept.id), ['semaphore', 'mutex']);
  assert.ok(outlook.fading[0].later < outlook.fading[0].today);
  assert.deepEqual(outlook.ready.map((r) => r.concept.id), ['mutex']);
  assert.deepEqual(outlook.unlocks.map((u) => [u.concept.id, u.unlocks.map((c) => c.id)]),
    [['deadlock', ['recovery']], ['semaphore', ['deadlock']]]);
  assert.equal(outlook.reviewedCount, 3);
  assert.equal(hasMastered(concepts[1]), false);
});

test('the lower limit for stability is the one of the backend', () => {
  assert.equal(retrievability(1.8, 0.01), 0.5);
  assert.equal(retrievability(1.8, 0.2), 0.5);
});

test('unlocking agrees with its definition on random graphs, also cyclic ones', () => {
  let seed = 7;
  const random = () => (seed = (seed * 16807) % 2147483647) / 2147483647;
  for (let round = 0; round < 300; round++) {
    const ids = ['a', 'b', 'c', 'd', 'e', 'f'];
    const concepts = frozen(ids.map((id) => concept(id, random(), ids.filter(() => random() < 0.3))));
    const assumed = new Set(ids.filter(() => random() < 0.3));
    const before = JSON.stringify(concepts);
    const result = simulateMastery(concepts, assumed);
    for (const c of concepts) {
      const needs = concepts.filter((p) => p.id !== c.id && p.prerequisites!.some((d) => d.id === c.id));
      const ready = (p: ConceptNode) => p.pMastery! >= 0.75;
      const unlocked = !needs.every(ready) && needs.every((p) => ready(p) || assumed.has(p.id)) && c.pMastery! < 0.85 && !assumed.has(c.id);
      assert.equal(result.nodes.get(c.id)!.state === 'unlocked', unlocked, `${c.id} in ${before} assuming ${[...assumed]}`);
    }
    assert.equal(JSON.stringify(concepts), before);
  }
});
