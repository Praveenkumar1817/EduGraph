import type { RetentionProjection, RetentionRisk } from './retention.ts';
import type { WhatIfState } from './whatIf.ts';

/** How states look, for nodes and legends alike. Every colour goes with a label, so none carries meaning alone. */

export const RISK_STYLE: Record<RetentionRisk, { label: string; bar: string; border: string }> = {
  healthy: { label: 'Healthy', bar: 'bg-emerald-400', border: 'border-emerald-400/80 shadow-emerald-500/20' },
  warning: { label: 'Fading', bar: 'bg-amber-400', border: 'border-amber-400/80 shadow-amber-500/20' },
  high: { label: 'High risk', bar: 'bg-rose-500', border: 'border-rose-500 shadow-rose-500/30' },
};

export const WHAT_IF_STYLE: Record<Exclude<WhatIfState, 'unmastered'>, { label: string; dot: string; border: string }> = {
  hypothetical: { label: 'Assumed mastered', dot: 'bg-fuchsia-500', border: 'border-fuchsia-500 border-dashed shadow-fuchsia-500/40' },
  unlocked: { label: 'Newly unlocked', dot: 'bg-sky-600', border: 'border-sky-600 shadow-sky-500/50' },
  blocked: { label: 'Still blocked', dot: 'bg-slate-500', border: 'border-slate-500 border-dotted shadow-slate-900/40' },
  mastered: { label: 'Mastered', dot: 'bg-emerald-600', border: 'border-emerald-600 shadow-emerald-500/10' },
};

const CONFIDENCE_BORDER: Record<string, string> = {
  HIGH: 'border-emerald-500/75 shadow-emerald-500/20',
  CONTESTED: 'border-rose-500/80 shadow-rose-500/25',
  SINGLE_SOURCE: 'border-amber-500/65 shadow-amber-500/15',
  ORPHAN: 'border-slate-700 shadow-slate-900/40 opacity-80',
};

export function confidenceBorder(level?: string): string {
  return CONFIDENCE_BORDER[level ?? ''] ?? 'border-indigo-500/50 shadow-indigo-500/20';
}

/**
 * The border of a node shows the question being asked: What-If states while concepts are assumed to be mastered, the
 * forgetting risk while looking at a future day, and otherwise how well the material covers the concept.
 */
export function nodeBorder(view: {
  confidenceLevel?: string;
  dayOffset: number;
  retention: RetentionProjection;
  whatIf?: WhatIfState; // undefined when nothing is assumed
}): string {
  if (view.whatIf) {
    return view.whatIf === 'unmastered' ? 'border-slate-800 opacity-45' : WHAT_IF_STYLE[view.whatIf].border;
  }
  if (view.dayOffset > 0) {
    return view.retention.available ? RISK_STYLE[view.retention.risk].border : 'border-slate-700 opacity-60';
  }
  return confidenceBorder(view.confidenceLevel);
}
