import type { Tone } from '../components/kit';

/* What the placement API returns, and what the pages derive from it. */

export type CompetencyState = 'INSUFFICIENT_EVIDENCE' | 'DEVELOPING' | 'DEMONSTRATED' | 'CONSISTENTLY_DEMONSTRATED';
export type Importance = 'CRITICAL' | 'IMPORTANT' | 'SUPPORTING' | 'OPTIONAL';
export type Level = 'FOUNDATIONAL' | 'INTERMEDIATE' | 'ADVANCED' | 'EXPERT';
export type InterviewMode = 'FUNDAMENTALS' | 'DSA' | 'DEBUGGING' | 'SYSTEM_DESIGN' | 'PROJECT' | 'BEHAVIOURAL';
export type Classification = 'EXPLICIT_MANDATORY' | 'EXPLICIT_PREFERRED' | 'STRONGLY_IMPLIED' | 'WEAKLY_INFERRED';
export type Verdict = 'CORRECT_COMPLETE' | 'CORRECT_INCOMPLETE' | 'PARTIALLY_CORRECT' | 'CONTRADICTED' | 'UNSUPPORTED' | 'UNCLEAR';
export type CriterionStatus = 'MET' | 'PARTIAL' | 'NOT_SHOWN' | 'CONTRADICTED' | 'UNVERIFIED';
export type ActivityType = 'STUDY_CONCEPT' | 'REVISE_CONCEPT' | 'FEYNMAN_EXPLANATION' | 'REVISIT_MISCONCEPTION' | 'ADD_MATERIAL'
  | 'CODING_PROBLEM' | 'DEBUGGING' | 'INTERVIEW_QUESTION' | 'SYSTEM_DESIGN' | 'MOCK_INTERVIEW';

export interface Readiness { state: CompetencyState; reason: string; demonstrated: number; assessed: number; required: number; open: string[] }

export interface Activity {
  id: string; type: ActivityType; title: string; competencyId: string | null; competencyName: string | null; mode: InterviewMode | null;
  conceptId: string | null; conceptName: string | null; importance: Importance; reason: string; evidence: string; prerequisite: string | null;
  demonstrates: string; minutes: number; scheduledFor: string | null; overdue: boolean; status: 'PLANNED' | 'COMPLETED' | 'SUPERSEDED';
  statusReason: string | null; closedAt: string | null;
}

export interface Opportunity {
  id: string; company: string | null; title: string; interviewDate: string | null; daysLeft: number | null; dailyMinutes: number;
  preferredModes: InterviewMode[]; status: 'ACTIVE' | 'ARCHIVED'; createdAt: string; analysed: boolean; readiness: Readiness | null;
  next: Activity | null; openInterviewId: string | null;
  /** The title is a role that was researched, and not one job with a description */
  forRole: boolean;
}

export interface Requirement {
  id: string; text: string; line: number; section: string; competencyId: string | null; classification: Classification; confidence: number;
  evidence: string | null; category: string;
  /** For a role: the posting that says so */
  sourceName: string | null; sourceUrl: string | null;
}

/** Where the profile of a role comes from. Null for the description of one job. */
export interface Research {
  role: string; source: string; sourceUrl: string; postings: number; limitation: string | null; examples: { title: string; company: string; url: string }[];
}

export interface StudyItem {
  competencyId: string; competencyName: string; state: 'WAITING' | 'SEARCHING' | 'ADDED' | 'NOT_FOUND' | 'FAILED';
  resourceId: string | null; title: string | null; url: string | null; source: string | null; licence: string | null;
}
export interface StudyMaterial { running: boolean; items: StudyItem[] }

export interface Requirements {
  version: number; analysedAt: string; targetLevel: Level; targetLevelReason: string; extractor: string; requirements: Requirement[];
  research: Research | null;
}

export interface OpportunityDetail {
  opportunity: Opportunity; jobDescription: string | null; jobUrl: string | null; extraContext: string | null; linkedGoalId: string | null;
  requirements: Requirements | null; stale: boolean; history: { version: number; createdAt: string; competencies: number; requirements: number }[];
}

export interface DimensionState {
  dimension: string; label: string; state: CompetencyState; abilityPct: number | null; confidencePct: number; observations: number;
  shownAt: Level | null; required: Level;
}

export interface Competency {
  id: string; name: string; area: string; description: string; classification: Classification; importance: Importance; reasons: string[];
  standing: boolean; namedAs: string[]; requirementIds: string[]; modes: InterviewMode[]; buildsOn: string[];
  concepts: { id: string; name: string; uncertain: boolean; masteryPct: number | null; recallPct: number | null; hasMaterial: boolean; openMisconceptions: number }[];
  missingConcepts: string[]; masteryPct: number | null; state: CompetencyState; stateReason: string; abilityPct: number | null; confidencePct: number;
  observations: number; practice: number; lastObservedAt: string | null; dimensions: DimensionState[];
}

export interface ReadinessDetail {
  readiness: Readiness; dimensions: { dimension: string; label: string; demonstrated: number; developing: number; unknown: number }[]; note: string;
}

export interface EvidenceItem {
  interviewId: string; threadId: string; dimension: string; level: Level; mode: InterviewMode; scorePct: number; certaintyPct: number; counts: boolean;
  note: string; observedAt: string; question: string | null; answer: string | null; followUps: number;
}

export interface Source { chunkId: string | null; resourceId: string | null; resourceTitle: string | null; pageNumber: number | null; quote: string | null }

export interface TestRun {
  name: string; hidden: boolean; outcome: 'PASSED' | 'WRONG_OUTPUT' | 'TIME_LIMIT' | 'MEMORY_LIMIT' | 'RUNTIME_ERROR'; ms?: number;
  stdin?: string; expected?: string; actual?: string; error?: string | null;
}
export interface Execution { status: string; message: string | null; tests: TestRun[] | null; passed: number; total: number }

export interface Coding { languages: string[]; starters: Record<string, string>; examples: { stdin: string; expected: string }[]; executable: boolean }

export interface Turn {
  id: string; position: number; threadId: string; followUp: 'PROBE' | 'CLARIFY' | 'COUNTEREXAMPLE' | null; prompt: string; reason: string; revisit: boolean;
  competencyId: string; competencyName: string; conceptName: string | null; difficulty: Level; title: string; kind: string;
  grounding: 'MATERIAL' | 'REFERENCE' | 'PROJECT'; sources: Source[]; code: string | null; codeLanguage: string | null; log: string | null; coding: Coding | null;
  minutes: number; askedAt: string; answeredAt: string | null; answer: string | null; program: string | null; language: string | null;
  verdict: Verdict | null; feedback: string | null; execution: Execution | null;
}

export interface Interview {
  id: string; opportunityId: string; mode: InterviewMode; modeLabel: string; status: 'ACTIVE' | 'COMPLETED' | 'ABANDONED'; targetLevel: Level; minutes: number;
  maxQuestions: number; startedAt: string; deadline: string; endedAt: string | null; endReason: string | null; turns: Turn[]; pending: boolean; notice: string | null;
}

export interface InterviewSummary {
  id: string; mode: InterviewMode; modeLabel: string; status: Interview['status']; startedAt: string; endedAt: string | null; questions: number; scorePct: number | null;
}

export interface Contradiction { sentence: string; source: Source; explanation: string | null }

export interface ThreadReport {
  threadId: string; title: string; competencyName: string; difficulty: Level; grounding: Turn['grounding']; citations: Source[]; scorePct: number | null;
  criteria: { text: string; dimension: string; core: boolean; status: CriterionStatus; withHelp: boolean; sentence: string | null; note: string | null }[];
  contradictions: Contradiction[]; differences: Contradiction[]; evidence: EvidenceItem[]; knowledge: string | null; nextChallenge: string | null; turns: Turn[];
}

export interface Report {
  interview: Interview; scorePct: number | null; strengths: string[]; gaps: string[]; threads: ThreadReport[]; competencies: Competency[]; next: Activity[];
}

export interface Plan {
  opportunityId: string; interviewDate: string | null; dailyMinutes: number; planned: Activity[]; closed: Activity[];
  revisions: { reason: string; changes: string[]; createdAt: string }[]; linkedGoalId: string | null;
}

export interface Project {
  id: string; name: string; summary: string; contribution: string | null; technologies: string[]; documentation: string | null; documentName: string | null; updatedAt: string;
}

export interface Analytics {
  interviews: number; answeredQuestions: number; independentObservations: number;
  progression: { interviewId: string; mode: InterviewMode; at: string; questions: number; scorePct: number }[];
  modes: { mode: InterviewMode; label: string; interviews: number; questions: number; averagePct: number }[];
  levels: { level: Level; questions: number; averagePct: number }[];
  strengths: Competency[]; weaknesses: Competency[];
  recurring: { text: string; competencyName: string; times: number; lastSeen: string }[];
  improvements: { competencyId: string; competencyName: string; beforePct: number; afterPct: number; observations: number }[];
  patterns: string[]; next: Activity[]; note: string;
}

export interface StartOptions { mode: InterviewMode; competencyIds?: string[]; projectId?: string; minutes?: number; maxQuestions?: number }

// --- labels ---------------------------------------------------------------------------------------------

export const MAX_ANSWER_CHARS = 8000;
export const MAX_CODE_CHARS = 20_000;

export const MODES: { mode: InterviewMode; label: string; about: string; minutes: number; questions: number }[] = [
  { mode: 'FUNDAMENTALS', label: 'Technical fundamentals', about: 'Concepts, from your own material where it covers them.', minutes: 30, questions: 10 },
  { mode: 'DSA', label: 'Coding', about: 'Write a program that is run against tests, then explain its complexity.', minutes: 60, questions: 6 },
  { mode: 'DEBUGGING', label: 'Debugging', about: 'Find the cause of a fault from code and a log.', minutes: 40, questions: 8 },
  { mode: 'SYSTEM_DESIGN', label: 'System design', about: 'Design a system and defend its trade-offs.', minutes: 45, questions: 7 },
  { mode: 'PROJECT', label: 'Project deep-dive', about: 'Questions about a project as you described it.', minutes: 30, questions: 8 },
  { mode: 'BEHAVIOURAL', label: 'Behavioural', about: 'Tell what you did in a real situation, and what came of it.', minutes: 30, questions: 8 },
];
export const modeLabel = (mode: InterviewMode) => MODES.find((m) => m.mode === mode)?.label ?? mode;

export const STATES: Record<CompetencyState, { label: string; tone: Tone }> = {
  INSUFFICIENT_EVIDENCE: { label: 'Not enough evidence', tone: 'none' },
  DEVELOPING: { label: 'Developing', tone: 'warn' },
  DEMONSTRATED: { label: 'Demonstrated', tone: 'ok' },
  CONSISTENTLY_DEMONSTRATED: { label: 'Consistently demonstrated', tone: 'ok' },
};

export const CLASSIFICATIONS: Record<Classification, string> = {
  EXPLICIT_MANDATORY: 'Required', EXPLICIT_PREFERRED: 'Nice to have', STRONGLY_IMPLIED: 'Implied', WEAKLY_INFERRED: 'Only a hint',
};

export const VERDICTS: Record<Verdict, { label: string; tone: Tone }> = {
  CORRECT_COMPLETE: { label: 'Complete', tone: 'ok' },
  CORRECT_INCOMPLETE: { label: 'Right, but incomplete', tone: 'warn' },
  PARTIALLY_CORRECT: { label: 'Partly right', tone: 'warn' },
  CONTRADICTED: { label: 'Conflicts with the reference', tone: 'risk' },
  UNSUPPORTED: { label: 'Could not be verified', tone: 'none' },
  UNCLEAR: { label: 'Not shown', tone: 'none' },
};

export const CRITERIA: Record<CriterionStatus, { label: string; tone: Tone }> = {
  MET: { label: 'Shown', tone: 'ok' }, PARTIAL: { label: 'Touched on', tone: 'warn' }, NOT_SHOWN: { label: 'Missing', tone: 'none' },
  CONTRADICTED: { label: 'Wrong', tone: 'risk' }, UNVERIFIED: { label: 'Not checked', tone: 'none' },
};

export const FOLLOW_UPS: Record<NonNullable<Turn['followUp']>, string> = { PROBE: 'Follow-up', CLARIFY: 'Clarification', COUNTEREXAMPLE: 'Counterexample' };

/** Where a question comes from. The reference notes are never presented as the student's own material. */
export const GROUNDINGS: Record<Turn['grounding'], { label: string; title: string }> = {
  MATERIAL: { label: 'Study material', title: 'Made from passages of the study material' },
  REFERENCE: { label: 'Reference notes', title: 'From the reference notes of EduGraph, because the study material does not cover it' },
  PROJECT: { label: 'Your project', title: 'About the project as you described it' },
};

export const OUTCOMES: Record<TestRun['outcome'], string> = {
  PASSED: 'Passed', WRONG_OUTPUT: 'Wrong output', TIME_LIMIT: 'Too slow', MEMORY_LIMIT: 'Too much memory', RUNTIME_ERROR: 'Crashed',
};

// --- derived --------------------------------------------------------------------------------------------

/** 754 s -> 12:34. Never negative. */
export function clock(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds));
  return `${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`;
}

export const secondsLeft = (deadline: string, now: number) => Math.round((Date.parse(deadline) - now) / 1000);

export function daysText(days: number | null): string {
  if (days == null) return 'No interview date';
  if (days < 0) return 'The interview date has passed';
  if (days === 0) return 'The interview is today';
  return days === 1 ? 'The interview is tomorrow' : `${days} days until the interview`;
}

/** A sentence that asks for several things is one row with several competencies. A hint adds nothing to what is stated. */
export function requirementRows(requirements: Requirement[]): { text: string; line: number; classification: Classification; competencyIds: string[]; category: string }[] {
  const rows = new Map<string, { text: string; line: number; classification: Classification; competencyIds: string[]; category: string }>();
  const stated = new Set(requirements.filter((r) => r.classification !== 'WEAKLY_INFERRED').map((r) => r.competencyId));
  for (const r of requirements) {
    if (r.classification === 'WEAKLY_INFERRED' && stated.has(r.competencyId)) continue;
    const key = `${r.line}/${r.classification}/${r.text}`;
    const row = rows.get(key) ?? { text: r.text, line: r.line, classification: r.classification, competencyIds: [], category: r.category };
    if (r.competencyId && !row.competencyIds.includes(r.competencyId)) row.competencyIds.push(r.competencyId);
    rows.set(key, row);
  }
  return [...rows.values()].sort((a, b) => a.line - b.line);
}

export interface RoleRow { competencyId: string; quotes: { text: string; sourceName: string; sourceUrl: string }[] }

/** What the postings for a role say, by skill, in the order of the analysis. The same sentence is quoted once. */
export function roleRows(requirements: Requirement[]): RoleRow[] {
  const rows = new Map<string, RoleRow>();
  for (const r of requirements) {
    if (!r.competencyId || !r.sourceName || !r.sourceUrl) continue;
    const row = rows.get(r.competencyId) ?? { competencyId: r.competencyId, quotes: [] };
    if (!row.quotes.some((q) => q.text === r.text)) row.quotes.push({ text: r.text, sourceName: r.sourceName, sourceUrl: r.sourceUrl });
    rows.set(r.competencyId, row);
  }
  return [...rows.values()];
}

/** What to say about the search for study material */
export function studyText({ running, items }: StudyMaterial): string {
  const added = items.filter((i) => i.state === 'ADDED').length;
  if (running) return `Looking for texts: ${items.filter((i) => i.state !== 'WAITING' && i.state !== 'SEARCHING').length} of ${items.length} skills done.`;
  if (items.length === 0) return 'Nothing was looked up.';
  if (added === items.length) return items.length === 1 ? 'A text for 1 skill.' : `A text for each of ${items.length} skills.`;
  return `A text for ${added} of ${items.length} skills.`;
}

/** The plan by day. What is overdue comes first, what has no day last. */
export function planDays(activities: Activity[], today: string): { day: string; label: string; minutes: number; activities: Activity[] }[] {
  const days = new Map<string, Activity[]>();
  for (const a of activities) {
    const day = a.scheduledFor == null ? 'later' : a.scheduledFor < today ? 'overdue' : a.scheduledFor;
    days.set(day, [...(days.get(day) ?? []), a]);
  }
  const rank = (day: string) => (day === 'overdue' ? '0' : day === 'later' ? '9' : `1${day}`);
  return [...days].sort(([a], [b]) => rank(a).localeCompare(rank(b))).map(([day, list]) => ({
    day,
    label: day === 'overdue' ? 'Overdue' : day === 'later' ? 'Not scheduled' : day === today ? 'Today'
      : new Date(`${day}T12:00:00`).toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'short' }),
    minutes: list.reduce((sum, a) => sum + a.minutes, 0),
    activities: list,
  }));
}

/** Today in the time zone of the student, as the backend writes dates */
export const isoDay = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;

export type ActivityAction =
  | { kind: 'interview'; label: string; options: StartOptions }
  | { kind: 'link'; label: string; to: string; conceptId?: string };

/** Where an activity is done. `conceptId` opens a learning session about it, which contains the teach-back. */
export function activityAction(a: Activity): ActivityAction {
  if (a.mode) {
    return { kind: 'interview', label: a.type === 'MOCK_INTERVIEW' ? 'Start the rehearsal' : 'Practise', options: { mode: a.mode, competencyIds: a.type === 'MOCK_INTERVIEW' || !a.competencyId ? undefined : [a.competencyId] } };
  }
  if (a.type === 'ADD_MATERIAL') return { kind: 'link', label: 'Add material', to: '/resources?upload=1' };
  if ((a.type === 'FEYNMAN_EXPLANATION' || a.type === 'REVISIT_MISCONCEPTION') && a.conceptId) {
    return { kind: 'link', label: 'Explain it', to: '/intelligence', conceptId: a.conceptId };
  }
  return { kind: 'link', label: a.type === 'REVISE_CONCEPT' ? 'Revise' : 'Study', to: a.conceptId ? `/learn?concept=${encodeURIComponent(a.conceptId)}` : '/learn' };
}

/** The question that waits for an answer */
export const openTurn = (interview: Interview): Turn | null => {
  const last = interview.turns.at(-1);
  return interview.status === 'ACTIVE' && last && !last.answeredAt ? last : null;
};

/** Questions with their follow-ups */
export function threadsOf(turns: Turn[]): Turn[][] {
  const threads = new Map<string, Turn[]>();
  for (const t of turns) threads.set(t.threadId, [...(threads.get(t.threadId) ?? []), t]);
  return [...threads.values()];
}

/** The rounds that can show something about at least one competency of the job */
export const possibleModes = (competencies: Competency[]) => MODES.filter((m) => competencies.some((c) => c.modes.includes(m.mode)));

/** The job that needs attention first: the closest interview that is still ahead, then the newest without a date */
export function mostUrgent(opportunities: Opportunity[]): Opportunity | null {
  const open = opportunities.filter((o) => o.status === 'ACTIVE' && (o.daysLeft == null || o.daysLeft >= 0));
  return open.sort((a, b) => (a.daysLeft ?? Infinity) - (b.daysLeft ?? Infinity) || b.createdAt.localeCompare(a.createdAt))[0] ?? null;
}

export const jobPath = (job: string, more: { tab?: string; interview?: string } = {}) => `/interview?${new URLSearchParams({ job, ...more })}`;
