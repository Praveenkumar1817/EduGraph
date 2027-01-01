import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  activityAction, clock, daysText, isoDay, jobPath, MODES, mostUrgent, openTurn, planDays, possibleModes, requirementRows, roleRows, secondsLeft, STATES, studyText, threadsOf,
  type Activity, type Competency, type Interview, type Opportunity, type Requirement, type StudyItem, type Turn,
} from '../src/learning/placement.ts';

const activity = (id: string, more: Partial<Activity> = {}) =>
  ({ id, type: 'STUDY_CONCEPT', mode: null, conceptId: null, competencyId: 'java', minutes: 20, scheduledFor: null, ...more }) as Activity;
const job = (id: string, more: Partial<Opportunity> = {}) => ({ id, status: 'ACTIVE', daysLeft: null, createdAt: '2026-01-01', ...more }) as Opportunity;
const turn = (id: string, threadId: string, answeredAt: string | null = 'x') => ({ id, threadId, answeredAt }) as Turn;

test('the clock counts down to zero and never below', () => {
  assert.equal(clock(754), '12:34');
  assert.equal(clock(3600), '60:00');
  assert.equal(clock(-5), '00:00');
  assert.equal(secondsLeft('2026-01-01T00:01:00Z', Date.parse('2026-01-01T00:00:30Z')), 30);
});

test('the time until the interview is said in words', () => {
  assert.equal(daysText(null), 'No interview date');
  assert.equal(daysText(-1), 'The interview date has passed');
  assert.equal(daysText(0), 'The interview is today');
  assert.equal(daysText(1), 'The interview is tomorrow');
  assert.equal(daysText(9), '9 days until the interview');
});

test('a sentence that asks for two things is one row', () => {
  const r = (line: number, text: string, competencyId: string | null, classification = 'EXPLICIT_MANDATORY') => ({ line, text, competencyId, classification, category: 'COMPETENCY' }) as Requirement;
  const rows = requirementRows([r(3, 'Java and OOP', 'java'), r(3, 'Java and OOP', 'oop'), r(1, 'A degree', null), r(3, 'Java and OOP', 'java'), r(0, 'Java Engineer', 'java', 'WEAKLY_INFERRED')]);
  assert.deepEqual(rows.map((x) => [x.text, x.competencyIds]), [['A degree', []], ['Java and OOP', ['java', 'oop']]]);
});

test('the plan is shown by day: overdue first, unscheduled last', () => {
  const days = planDays([activity('a', { scheduledFor: '2026-05-06' }), activity('b'), activity('c', { scheduledFor: '2026-05-05' }), activity('d', { scheduledFor: '2026-05-01' }), activity('e', { scheduledFor: '2026-05-05' })], '2026-05-05');
  assert.deepEqual(days.map((d) => d.activities.map((a) => a.id).join('')), ['d', 'ce', 'a', 'b']);
  assert.deepEqual([days[0].label, days[1].label, days[3].label], ['Overdue', 'Today', 'Not scheduled']);
  assert.equal(days[1].minutes, 40);
});

test('dates are those of the student, not of UTC', () => {
  assert.equal(isoDay(new Date(2026, 0, 5, 23, 59)), '2026-01-05');
  assert.equal(isoDay(new Date(2026, 0, 5, 0, 1)), '2026-01-05');
});

test('every activity leads to the place where it is done', () => {
  assert.deepEqual(activityAction(activity('a', { type: 'CODING_PROBLEM', mode: 'DSA', competencyId: 'dsa' })), { kind: 'interview', label: 'Practise', options: { mode: 'DSA', competencyIds: ['dsa'] } });
  assert.deepEqual(activityAction(activity('a', { type: 'MOCK_INTERVIEW', mode: 'FUNDAMENTALS' })), { kind: 'interview', label: 'Start the rehearsal', options: { mode: 'FUNDAMENTALS', competencyIds: undefined } });
  assert.deepEqual(activityAction(activity('a', { conceptId: 'a b' })), { kind: 'link', label: 'Study', to: '/learn?concept=a%20b' });
  assert.deepEqual(activityAction(activity('a', { type: 'REVISIT_MISCONCEPTION', conceptId: 'c' })), { kind: 'link', label: 'Explain it', to: '/intelligence', conceptId: 'c' });
  assert.equal((activityAction(activity('a', { type: 'ADD_MATERIAL' })) as { to: string }).to, '/resources?upload=1');
});

test('only an unanswered question of an open interview can be answered', () => {
  const interview = (status: string, turns: Turn[]) => ({ status, turns }) as Interview;
  assert.equal(openTurn(interview('ACTIVE', [turn('1', '1'), turn('2', '1', null)]))?.id, '2');
  assert.equal(openTurn(interview('ACTIVE', [turn('1', '1')])), null);
  assert.equal(openTurn(interview('COMPLETED', [turn('1', '1', null)])), null);
  assert.equal(openTurn(interview('ACTIVE', [])), null);
});

test('follow-ups stay with their question', () => {
  assert.deepEqual(threadsOf([turn('1', '1'), turn('2', '1'), turn('3', '3')]).map((t) => t.map((x) => x.id)), [['1', '2'], ['3']]);
});

test('only rounds that fit the job are offered', () => {
  assert.deepEqual(possibleModes([{ modes: ['DSA', 'FUNDAMENTALS'] } as Competency]).map((m) => m.mode), ['FUNDAMENTALS', 'DSA']);
  assert.equal(MODES.length, 6);
});

test('the closest interview comes first, and what is over or archived is left out', () => {
  assert.equal(mostUrgent([job('a'), job('b', { daysLeft: 9 }), job('c', { daysLeft: 2 }), job('d', { daysLeft: -1 }), job('e', { daysLeft: 0, status: 'ARCHIVED' })])?.id, 'c');
  assert.equal(mostUrgent([job('a'), job('b', { createdAt: '2026-02-01' })])?.id, 'b');
  assert.equal(mostUrgent([job('d', { daysLeft: -1 })]), null);
});

test('missing evidence never looks like a failure or a success', () => {
  assert.equal(STATES.INSUFFICIENT_EVIDENCE.tone, 'none');
});

test('addresses keep the job', () => {
  assert.equal(jobPath('1'), '/interview?job=1');
  assert.equal(jobPath('1', { interview: '2' }), '/interview?job=1&interview=2');
});

test('the postings for a role are quoted by skill, with their address', () => {
  const r = (competencyId: string | null, text: string, sourceUrl: string | null = 'https://a.test/1') => ({ competencyId, text, sourceUrl, sourceName: 'A, Analyst' }) as Requirement;
  const rows = roleRows([r('siem', 'SIEM needed'), r('siem', 'SIEM needed', 'https://a.test/2'), r('siem', 'Splunk'), r(null, 'A degree'), r('java', 'Java', null), r('linux', 'Linux')]);
  assert.deepEqual(rows.map((x) => [x.competencyId, x.quotes.map((q) => q.text)]), [['siem', ['SIEM needed', 'Splunk']], ['linux', ['Linux']]]);
  assert.equal(rows[0].quotes[0].sourceUrl, 'https://a.test/1');
});

test('the search for study texts says how far it is and what it found', () => {
  const items = (...states: StudyItem['state'][]) => states.map((state) => ({ state }) as StudyItem);
  assert.equal(studyText({ running: true, items: items('ADDED', 'NOT_FOUND', 'SEARCHING', 'WAITING') }), 'Looking for texts: 2 of 4 skills done.');
  assert.equal(studyText({ running: false, items: items('ADDED', 'FAILED') }), 'A text for 1 of 2 skills.');
  assert.equal(studyText({ running: false, items: items('ADDED') }), 'A text for 1 skill.');
});
