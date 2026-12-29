/** The response of `POST /api/learning/sessions/{sessionId}/feynman`. */

export type Classification = 'ENTAILED' | 'CONTRADICTED' | 'UNSUPPORTED';

export interface Evidence {
  chunkId: string;
  resourceId?: string | null;
  resourceTitle?: string | null;
  pageNumber?: number | null;
  sentenceIndex: number;
  quote: string;
}

export interface SentenceEvaluation {
  originalSentence: string;
  classification: Classification;
  confidence?: number | null;
  explanation: string;
  supportingEvidence?: Evidence[] | null;
  counterEvidence?: Evidence[] | null;
  misconception?: string | null;
  suggestedCorrection?: string | null;
}

export interface FeynmanResult {
  evaluationId: string;
  evaluation: {
    coverageScore: number;
    sentenceEvaluations: SentenceEvaluation[];
    misconceptionSummary?: string | null;
    coveredKeyPoints: Evidence[];
    missingKeyPoints: Evidence[];
    overallFeedback: string;
  };
  learningEvidence: { counted: boolean; score?: number | null; reason: string };
  updatedState?: { masteryPct: number; stability: number } | null;
  resolvedMisconceptions: { id: string; claim: string }[];
  replayed: boolean;
}

/** A misconception as `GET /api/intelligence/memory` lists it among the other learning memories. */
export interface MisconceptionMemory {
  id: string;
  memoryType: string;
  conceptId: string;
  claim: string;
  evidenceQuote: string;
  evidenceCount: number;
  resolutionStatus: 'OPEN' | 'RESOLVED';
}

export const MAX_EXPLANATION_CHARS = 2000;
export const MIN_SENTENCES = 3;
export const MAX_SENTENCES = 5;

/** For the counter below the editor. The server decides, and may count repeated or empty sentences differently. */
export function countSentences(text: string): number {
  return text.split(/(?<=[.!?])\s+|\n+/).filter((s) => s.trim().split(/\s+/).length >= 3).length;
}

export function openMisconceptions(memories: readonly { memoryType: string }[]): MisconceptionMemory[] {
  return (memories as MisconceptionMemory[]).filter((m) => m.memoryType === 'MISCONCEPTION' && m.resolutionStatus === 'OPEN');
}

/** What to tell the student when a request failed: the server's reason if it gave one. */
export function errorMessage(error: unknown): string {
  const response = (error as { response?: { status?: number; data?: { error?: unknown } } } | null)?.response;
  if (!response) return 'The server could not be reached. Your text is still here; please try again.';
  const reason = response.data?.error;
  return typeof reason === 'string' && (response.status ?? 500) !== 500
    ? reason
    : 'Something went wrong on the server. Your text is still here; please try again.';
}
