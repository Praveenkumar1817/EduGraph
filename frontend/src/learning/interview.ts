/** What `/api/interview` returns, and what the interview pages work out from it. */

import type { Evidence } from './feynman';

export type Difficulty = 'BASIC' | 'INTERMEDIATE' | 'PRACTICAL';
export type RubricBand = 'STRONG' | 'DEVELOPING' | 'NEEDS_IMPROVEMENT' | 'MISCONCEPTION';
export type SessionStatus = 'ACTIVE' | 'COMPLETED' | 'ABANDONED';
type Priority = 'MUST_HAVE' | 'HIGH' | 'MEDIUM';

export interface RoleProfile {
  roleId: string;
  title: string;
  description: string;
  typicalInterviewRounds: string[];
  domainWeights: { domain: string; weight: number; priority: Priority; minReadinessFloor: number }[];
}

export interface DomainReadiness {
  domain: string;
  weight: number;
  priority: Priority;
  floorPct: number;
  status: 'NO_MATERIAL_YET' | 'INSUFFICIENT_EVIDENCE' | 'ASSESSED';
  floorStatus: 'MET' | 'BELOW_FLOOR' | 'NOT_ASSESSED' | 'NONE';
  /** null when nothing is known: no material and no answers */
  readinessPct: number | null;
  masteryPct: number | null;
  recallPct: number | null;
  totalConcepts: number;
  mastered: number;
  developing: number;
  weak: number;
  fading: number;
  insufficientEvidence: number;
  uncovered: number;
  resourceCount: number;
}

export interface Gap {
  order: number;
  conceptId: string;
  conceptName: string;
  domain: string;
  status: string;
  masteryPct: number | null;
  recallPct: number | null;
  openMisconceptions: number;
  unlockCount: number;
  unlocks: string[];
  position: 'FOUNDATION' | 'DEPENDENT' | 'STANDALONE';
  /** Names of the gaps to close first, nearest first */
  waitsFor: string[];
  hasMaterial: boolean;
  priorityReason: string;
}

export interface RoleReadiness {
  roleId: string;
  roleTitle: string;
  targetCompany: string | null;
  overallReadinessPct: number | null;
  assessedWeightPct: number;
  corpusCoveragePct: number;
  knockouts: string[];
  domains: DomainReadiness[];
  gaps: Gap[];
}

export interface AnswerSentence {
  sentence: string;
  classification: 'SUPPORTED' | 'CONTRADICTED' | 'NOT_VERIFIABLE';
  confidence: number | null;
  explanation: string;
  supportingEvidence: Evidence[] | null;
  counterEvidence: Evidence[] | null;
  misconception: string | null;
  suggestedCorrection: string | null;
}

export interface KeyPoint {
  point: string;
  status: 'COVERED' | 'MISSING';
  matchedSentence: string | null;
  source: Evidence | null;
}

export interface Evaluation {
  rubricScore: number;
  rubricBand: RubricBand;
  pointsCovered: number;
  pointsTotal: number;
  sentences: AnswerSentence[];
  keyPoints: KeyPoint[];
  feedback: string;
  /** From Ollama; it has no influence on the score */
  coaching: string | null;
  resolvedMisconceptions: string[];
}

export interface Attempt {
  id: string;
  questionId: string;
  answer: string;
  evaluation: Evaluation;
  bktCounted: boolean;
  bktReason: string;
  /** Shares from 0 to 1, null if the answer did not count */
  masteryBefore: number | null;
  masteryAfter: number | null;
  readinessDelta: number | null;
  submittedAt: string;
}

export interface Question {
  id: string;
  conceptId: string;
  conceptName: string;
  domain: string;
  difficulty: Difficulty;
  questionType: string;
  prompt: string;
  generationMode: 'OLLAMA' | 'DETERMINISTIC_FALLBACK';
  sequenceOrder: number;
  masteryPct: number | null;
  expectedPointCount: number;
  /** Without quotes until the question was answered once */
  sources: (Omit<Evidence, 'quote' | 'sentenceIndex'> & { quote?: string | null; sentenceIndex?: number | null })[];
  attempts: Attempt[];
}

export interface InterviewSession {
  id: string;
  roleId: string;
  roleTitle: string;
  targetCompany: string | null;
  focusArea: string | null;
  questionCount: number;
  status: SessionStatus;
  initialReadinessPct: number | null;
  currentReadinessPct: number | null;
  linkedGoalId: string | null;
  createdAt: string;
  answeredCount: number;
  totalQuestions: number;
  /** null in the list of sessions */
  questions: Question[] | null;
}

export interface AnswerResult {
  attempt: Attempt;
  question: Question;
  readinessPct: number | null;
  readinessDelta: number | null;
  sessionStatus: SessionStatus;
}

export interface GoalLink { goalId: string; title: string; planItemCount: number; existing: boolean }

export const DIFFICULTIES: Difficulty[] = ['BASIC', 'INTERMEDIATE', 'PRACTICAL'];
export const MAX_ANSWER_CHARS = 4000;
/** Questions about one concept in a row; after them the drill moves on to the next gap */
const PER_CONCEPT = 3;
const GOAL_CONCEPTS = 5;

export const countWords = (text: string) => text.split(/\s+/).filter((w) => /[\p{L}\p{N}]/u.test(w)).length;

/** 14 -> 14%, 16.8 -> 16.8%; a dash when nothing is known, because 0% would be a judgement */
export const percent = (value: number | null | undefined) => (value == null ? '—' : `${Math.round(value * 10) / 10}%`);

/** How mastery moved through an answer, e.g. 32% → 49%. Null for practice, which leaves it alone. */
export function masteryChange(attempt: Pick<Attempt, 'bktCounted' | 'masteryBefore' | 'masteryAfter'>) {
  if (!attempt.bktCounted || attempt.masteryBefore == null || attempt.masteryAfter == null) return null;
  const before = Math.round(attempt.masteryBefore * 100);
  const after = Math.round(attempt.masteryAfter * 100);
  return { label: `${before}% → ${after}%`, up: after > before, down: after < before };
}

/** +2.5 or -0.2, in percentage points. Null when nothing changed. */
export function signed(delta: number | null | undefined) {
  if (delta == null || Math.round(delta * 10) === 0) return null;
  const text = String(Math.abs(Math.round(delta * 10) / 10));
  return delta > 0 ? `+${text}` : `−${text}`;
}

export const isAnswered = (q: Question) => q.attempts.length > 0;

/** The next question without an answer after the current one; if there is none behind it, one before it. */
export function nextUnanswered(questions: readonly Question[], currentId: string | null, difficulty: Difficulty | null): Question | null {
  const at = questions.findIndex((q) => q.id === currentId);
  const following = [...questions.slice(at + 1), ...questions.slice(0, Math.max(at, 0))];
  return following.find((q) => !isAnswered(q) && (difficulty == null || q.difficulty === difficulty)) ?? null;
}

/** New questions replace what is known about them; the order is the order of asking. */
export function mergeQuestions(known: readonly Question[], incoming: readonly Question[]): Question[] {
  const byId = new Map([...known, ...incoming].map((q) => [q.id, q]));
  return [...byId.values()].sort((a, b) => a.sequenceOrder - b.sequenceOrder);
}

/**
 * What to ask the server for next. A drill walks through several concepts, so one request never takes up all of its
 * questions; with a difficulty chosen, there is one of that kind for each concept.
 */
export function questionRequest(session: Pick<InterviewSession, 'questionCount' | 'focusArea'>, asked: number, difficulty: Difficulty | null) {
  if (difficulty) return { difficulties: [difficulty], count: 1 };
  const left = session.questionCount - asked;
  const count = left > 0 ? left : PER_CONCEPT;
  return session.focusArea
    ? { count: Math.min(PER_CONCEPT, count) }
    : { count, spreadConcepts: true };
}

/** The gap to close before this concept, or null if nothing stands in its way. */
export function missingPrerequisite(gaps: readonly Gap[], conceptId: string): Gap | null {
  const first = gaps.find((g) => g.conceptId === conceptId)?.waitsFor[0];
  return gaps.find((g) => g.conceptName === first) ?? null;
}

/** The gaps a study goal starts with: in their order, those that can be studied from the student's own material first. */
export const goalGaps = (gaps: readonly Gap[]) =>
  [...gaps.filter((g) => g.hasMaterial), ...gaps.filter((g) => !g.hasMaterial)].slice(0, GOAL_CONCEPTS);

/** The unfinished session of a role that has no study goal yet. A goal always belongs to a session. */
export const sessionForGoal = (sessions: readonly InterviewSession[], roleId: string) =>
  sessions.find((s) => s.roleId === roleId && s.status === 'ACTIVE' && !s.linkedGoalId) ?? null;

export function readinessTone(d: Pick<DomainReadiness, 'readinessPct' | 'floorStatus' | 'status'>): 'ok' | 'warn' | 'risk' | 'none' {
  if (d.readinessPct == null || d.status !== 'ASSESSED') return 'none';
  if (d.floorStatus === 'BELOW_FLOOR') return 'risk';
  return d.readinessPct >= 70 ? 'ok' : 'warn';
}
