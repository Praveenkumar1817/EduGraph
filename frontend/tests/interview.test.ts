import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  countWords, goalGaps, masteryChange, mergeQuestions, missingPrerequisite, nextUnanswered, percent, questionRequest,
  readinessTone, sessionForGoal, signed, type Gap, type InterviewSession, type Question,
} from '../src/learning/interview.ts';

const question = (id: string, sequenceOrder: number, difficulty = 'BASIC', answered = false) =>
  ({ id, sequenceOrder, difficulty, attempts: answered ? [{ id: `${id}-a` }] : [] }) as unknown as Question;

const gap = (conceptId: string, hasMaterial = true, waitsFor: string[] = []) =>
  ({ conceptId, conceptName: conceptId.toUpperCase(), hasMaterial, waitsFor }) as Gap;

test('words are counted for the editor, punctuation is not', () => {
  assert.equal(countWords(''), 0);
  assert.equal(countWords('  \n '), 0);
  assert.equal(countWords('A lock — or mutex —\nguards x = 1.'), 7);
  assert.equal(countWords('Die Größe wächst'), 3);
});

test('an unknown readiness is not shown as zero', () => {
  assert.equal(percent(null), '—');
  assert.equal(percent(0), '0%');
  assert.equal(percent(14), '14%');
  assert.equal(percent(16.84), '16.8%');
});

test('the mastery pill shows the change of a counted answer only', () => {
  assert.deepEqual(masteryChange({ bktCounted: true, masteryBefore: 0.32, masteryAfter: 0.488 }), { label: '32% → 49%', up: true, down: false });
  assert.deepEqual(masteryChange({ bktCounted: true, masteryBefore: 0.2, masteryAfter: 0.177 }), { label: '20% → 18%', up: false, down: true });
  assert.equal(masteryChange({ bktCounted: false, masteryBefore: null, masteryAfter: null }), null);
  assert.equal(masteryChange({ bktCounted: false, masteryBefore: 0.3, masteryAfter: 0.5 }), null);
});

test('the readiness change has a sign, and is left out when nothing moved', () => {
  assert.equal(signed(2.5), '+2.5');
  assert.equal(signed(-0.2), '−0.2');
  assert.equal(signed(0), null);
  assert.equal(signed(0.04), null);
  assert.equal(signed(null), null);
});

test('the next question is an unanswered one of the chosen difficulty', () => {
  const list = [question('a', 1), question('b', 2, 'BASIC', true), question('c', 3, 'PRACTICAL'), question('d', 4)];
  assert.equal(nextUnanswered(list, 'a', null)?.id, 'c');
  assert.equal(nextUnanswered(list, 'a', 'BASIC')?.id, 'd');
  assert.equal(nextUnanswered(list, 'd', null)?.id, 'a'); // skipped ones come back
  assert.equal(nextUnanswered(list, null, null)?.id, 'a');
  assert.equal(nextUnanswered(list, 'c', 'PRACTICAL'), null); // never the current one again
  assert.equal(nextUnanswered([], null, null), null);
});

test('questions that come in twice are kept once, with their latest state', () => {
  const merged = mergeQuestions([question('a', 1), question('b', 2)], [question('c', 3), question('a', 1, 'BASIC', true)]);
  assert.deepEqual(merged.map((q) => [q.id, q.attempts.length]), [['a', 1], ['b', 0], ['c', 0]]);
});

test('a drill spreads over the concepts of the role instead of asking everything about one', () => {
  assert.deepEqual(questionRequest({ questionCount: 5 }, 0, null), { count: 5, spreadConcepts: true });
  assert.deepEqual(questionRequest({ questionCount: 5 }, 3, null), { count: 2, spreadConcepts: true });
  assert.deepEqual(questionRequest({ questionCount: 5 }, 5, null), { count: 3, spreadConcepts: true }); // more than planned, on request
  assert.deepEqual(questionRequest({ questionCount: 5 }, 0, 'PRACTICAL'), { difficulties: ['PRACTICAL'], count: 1 });
});

test('a drill on one focus area asks at most three questions about a concept at a time', () => {
  assert.deepEqual(questionRequest({ questionCount: 5, focusArea: 'Databases' }, 0, null), { count: 3 });
  assert.deepEqual(questionRequest({ questionCount: 5, focusArea: 'Databases' }, 4, null), { count: 1 });
});

test('the missing prerequisite is the nearest gap in front of a concept', () => {
  const gaps = [gap('process'), gap('thread', true, ['PROCESS']), gap('mutex', true, ['THREAD', 'PROCESS'])];
  assert.equal(missingPrerequisite(gaps, 'mutex')?.conceptId, 'thread');
  assert.equal(missingPrerequisite(gaps, 'process'), null);
  assert.equal(missingPrerequisite(gaps, 'unknown'), null);
});

test('a study goal starts with gaps that the material covers, in their order', () => {
  const gaps = [gap('a', false), gap('b'), gap('c', false), gap('d'), gap('e'), gap('f'), gap('g')];
  assert.deepEqual(goalGaps(gaps).map((g) => g.conceptId), ['b', 'd', 'e', 'f', 'g']);
  assert.deepEqual(goalGaps(gaps.slice(0, 3)).map((g) => g.conceptId), ['b', 'a', 'c']);
});

test('a goal is attached to an open session of the role that has none', () => {
  const sessions = [
    { id: '1', roleId: 'data-engineer', status: 'ACTIVE', linkedGoalId: null },
    { id: '2', roleId: 'backend-developer', status: 'ABANDONED', linkedGoalId: null },
    { id: '3', roleId: 'backend-developer', status: 'ACTIVE', linkedGoalId: 'g' },
    { id: '4', roleId: 'backend-developer', status: 'ACTIVE', linkedGoalId: null },
  ] as InterviewSession[];
  assert.equal(sessionForGoal(sessions, 'backend-developer')?.id, '4');
  assert.equal(sessionForGoal(sessions, 'devops-engineer'), null);
});

test('a domain is only judged by its colour once there are answers', () => {
  assert.equal(readinessTone({ readinessPct: 40, floorStatus: 'BELOW_FLOOR', status: 'ASSESSED' }), 'risk');
  assert.equal(readinessTone({ readinessPct: 65, floorStatus: 'MET', status: 'ASSESSED' }), 'warn');
  assert.equal(readinessTone({ readinessPct: 82, floorStatus: 'NONE', status: 'ASSESSED' }), 'ok');
  assert.equal(readinessTone({ readinessPct: 14, floorStatus: 'BELOW_FLOOR', status: 'INSUFFICIENT_EVIDENCE' }), 'none');
  assert.equal(readinessTone({ readinessPct: null, floorStatus: 'NOT_ASSESSED', status: 'NO_MATERIAL_YET' }), 'none');
});
