import type { ConceptNode } from './concepts.ts';

/**
 * Projects how well a concept can still be recalled on a future day, with the forgetting curve that the backend
 * schedules with (CognitiveStateService.computeRetrievability). It reads the stored state and changes nothing.
 */

const DAY_MS = 86_400_000;

/** Retrievability from which on a memory is healthy, or only fading. The backend suggests a review below 0.85. */
export const RETENTION_THRESHOLDS = { healthy: 0.85, warning: 0.7 };

export type RetentionRisk = 'healthy' | 'warning' | 'high';

export type UnavailableReason = 'no-data' | 'never-reviewed' | 'invalid-date' | 'missing-stability' | 'invalid-stability';

export type RetentionProjection =
  | { available: true; retrievability: number; elapsedDays: number; risk: RetentionRisk }
  | { available: false; reason: UnavailableReason };

export const UNAVAILABLE_TEXT: Record<UnavailableReason, string> = {
  'no-data': 'No learning data',
  'never-reviewed': 'Not reviewed yet',
  'invalid-date': 'Review date unreadable',
  'missing-stability': 'No memory data',
  'invalid-stability': 'Memory data invalid',
};

/** R(t, S) = (1 + t / (9 S))^-1, with the lower limit for S that the backend uses */
export function retrievability(elapsedDays: number, stability: number): number {
  return 1 / (1 + elapsedDays / (9 * Math.max(0.2, stability)));
}

export function retentionRisk(value: number, thresholds = RETENTION_THRESHOLDS): RetentionRisk {
  if (value >= thresholds.healthy) return 'healthy';
  return value >= thresholds.warning ? 'warning' : 'high';
}

/** The backend writes nanoseconds, which not every browser parses. */
export function parseReviewDate(iso: string): number {
  return Date.parse(iso.replace(/(\.\d{3})\d+/, '$1'));
}

/** @param dayOffset how many days after `now` to look at */
export function projectRetention(
  concept: ConceptNode, dayOffset: number, now: number, thresholds = RETENTION_THRESHOLDS
): RetentionProjection {
  if (concept.learningState !== 'REVIEWED') {
    return { available: false, reason: concept.learningState === 'UNREVIEWED' ? 'never-reviewed' : 'no-data' };
  }
  if (!concept.lastReviewedAt) return { available: false, reason: 'never-reviewed' };
  const reviewedAt = parseReviewDate(concept.lastReviewedAt);
  if (Number.isNaN(reviewedAt)) return { available: false, reason: 'invalid-date' };
  if (concept.stability == null) return { available: false, reason: 'missing-stability' };
  if (!Number.isFinite(concept.stability) || concept.stability <= 0) return { available: false, reason: 'invalid-stability' };

  // A review can seem to lie in the future when the clocks of browser and server differ
  const elapsedDays = Math.max(0, (now - reviewedAt) / DAY_MS) + dayOffset;
  const value = retrievability(elapsedDays, concept.stability);
  return { available: true, retrievability: value, elapsedDays, risk: retentionRisk(value, thresholds) };
}
