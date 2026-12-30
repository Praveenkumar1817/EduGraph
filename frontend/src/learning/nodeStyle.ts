import type { RetentionProjection, RetentionRisk } from './retention.ts';
import type { WhatIfState } from './whatIf.ts';

/**
 * How states look, for nodes and legends alike. Every colour goes with a label, so none carries meaning alone.
 * A border is made of the node-* classes in style.css: they set the colour of the status bar of the node.
 */

export const RISK_STYLE: Record<RetentionRisk, { label: string; bar: string; border: string }> = {
  healthy: { label: 'Healthy', bar: 'bg-ok', border: 'node-emerald' },
  warning: { label: 'Fading', bar: 'bg-warn', border: 'node-amber' },
  high: { label: 'At risk', bar: 'bg-risk', border: 'node-rose' },
};

export const WHAT_IF_STYLE: Record<Exclude<WhatIfState, 'unmastered'>, { label: string; dot: string; border: string }> = {
  hypothetical: { label: 'Assumed mastered', dot: 'border border-dashed border-accent bg-accent-tint', border: 'node-indigo border-dashed border-accent' },
  unlocked: { label: 'Unlocked', dot: 'bg-accent', border: 'node-indigo node-glow' },
  blocked: { label: 'Still blocked', dot: 'bg-none-bar', border: 'node-slate border-dotted border-strong' },
  mastered: { label: 'Mastered', dot: 'bg-ok', border: 'node-emerald' },
};

export const CONFIDENCE_STYLE: Record<string, { label: string; dot: string; border: string }> = {
  HIGH: { label: 'High confidence', dot: 'bg-ok', border: 'node-emerald' },
  SINGLE_SOURCE: { label: 'Single source', dot: 'bg-warn', border: 'node-amber' },
  CONTESTED: { label: 'Contested', dot: 'bg-risk', border: 'node-rose' },
  ORPHAN: { label: 'No material', dot: 'bg-none-bar', border: 'node-slate' },
};

export function confidenceBorder(level?: string): string {
  return CONFIDENCE_STYLE[level ?? '']?.border ?? 'node-indigo';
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
    return view.whatIf === 'unmastered' ? 'node-slate opacity-45' : WHAT_IF_STYLE[view.whatIf].border;
  }
  if (view.dayOffset > 0) {
    return view.retention.available ? RISK_STYLE[view.retention.risk].border : 'node-slate opacity-60';
  }
  return confidenceBorder(view.confidenceLevel);
}
