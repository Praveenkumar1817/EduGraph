import { memo, useContext } from 'react';
import { Handle, Position, useStore, type Node, type NodeProps } from '@xyflow/react';
import { CircleCheck, Lightbulb, Lock, LockOpen } from 'lucide-react';
import { GraphSimulationContext } from './GraphSimulationContext';
import { hasMastered, type ConceptNode } from '../learning/concepts';
import { CONFIDENCE_STYLE, confidenceBorder, nodeBorder, RISK_STYLE, WHAT_IF_STYLE } from '../learning/nodeStyle';
import { projectRetention, UNAVAILABLE_TEXT, type RetentionProjection } from '../learning/retention';
import { dayLabel } from '../learning/simulation';
import type { WhatIfState } from '../learning/whatIf';

type GraphNode = Node<{
  label: string;
  domain?: string | null;
  type: string;
  confidenceLevel?: string;
  concept?: ConceptNode;
}, 'custom'>;

const STATE_ICON: Record<Exclude<WhatIfState, 'unmastered'>, typeof Lock> = {
  hypothetical: Lightbulb,
  unlocked: LockOpen,
  blocked: Lock,
  mastered: CircleCheck,
};

/** What is known about the memory of the concept: its recall on the simulated day, or why there is none. */
function Recall({ retention, dayOffset }: { retention: RetentionProjection; dayOffset: number }) {
  if (!retention.available) {
    return (
      <span title="The forgetting curve needs a review to start from" className="truncate rounded-full bg-subtle px-1.5 text-[10px] leading-[18px] text-ink-3">
        {retention.reason === 'never-reviewed' ? 'Unreviewed' : UNAVAILABLE_TEXT[retention.reason]}
      </span>
    );
  }
  const percent = Math.round(retention.retrievability * 100);
  const risk = RISK_STYLE[retention.risk];
  return (
    <span title={`${dayLabel(dayOffset)}: ${percent}% chance of recalling this (${risk.label})`} className="flex items-center gap-1">
      <span className={`h-1.5 w-1.5 rounded-full ${risk.bar}`} /><span className="mono-metric">R {percent}%</span>
    </span>
  );
}

/** Below this zoom the small print cannot be read, so the card shows its name only, larger */
const FAR_ZOOM = 0.6;

function CustomNode({ id, data, selected }: NodeProps<GraphNode>) {
  const simulation = useContext(GraphSimulationContext);
  const far = useStore((s) => s.transform[2] < FAR_ZOOM);
  const isResource = data.type === 'Resource';
  const concept = data.concept;
  const retention = simulation && concept ? projectRetention(concept, simulation.dayOffset, simulation.now) : null;
  const state = simulation?.assuming ? simulation.whatIf.nodes.get(id)?.state : undefined;
  const assumed = state === 'hypothetical';
  const confidence = CONFIDENCE_STYLE[data.confidenceLevel ?? ''];

  const border = isResource ? 'node-emerald'
    : !simulation || !retention ? confidenceBorder(data.confidenceLevel)
    : nodeBorder({ confidenceLevel: data.confidenceLevel, dayOffset: simulation.dayOffset, retention, whatIf: state });

  const badge = state && state !== 'unmastered' && { icon: STATE_ICON[state], ...WHAT_IF_STYLE[state] };

  return (
    <div
      title={[data.label, confidence && `Material: ${confidence.label}`].filter(Boolean).join('. ')}
      className={`relative w-[200px] ${far ? 'h-[90px]' : ''} rounded-[10px] border bg-surface text-ink shadow-card transition-[box-shadow,opacity,border-color] duration-150 hover:shadow-float ${border} ${selected ? 'outline-2 outline-offset-2 outline-accent' : ''}`}
    >
      <span className={`absolute inset-y-0 left-0 ${far ? 'w-2' : 'w-[3px]'} rounded-l-[10px] bg-(--node-status)`} />
      <Handle type="target" position={Position.Top} className="!h-1.5 !w-1.5 !border-0 !bg-none-bar" />
      {badge && (
        <div className={`absolute left-3 z-10 flex items-center whitespace-nowrap gap-1 rounded-full border bg-surface px-2 font-medium text-ink ${far ? '-top-4 h-7 text-[17px]' : '-top-2.5 h-5 text-[10px]'}`}>
          <badge.icon className="h-[1em] w-[1em]" /> {badge.label}
        </div>
      )}

      {far ? (
        <div className="flex h-full items-center pl-4 pr-1">
          <span className="line-clamp-2 text-[22px] font-semibold leading-[1.15] tracking-[-0.03em] break-words">{data.label}</span>
        </div>
      ) : (
        <div className="py-2.5 pl-4 pr-3">
          <div className="text-[13px] font-semibold leading-snug tracking-tight break-words">{data.label}</div>
          <div className="mt-0.5 text-[11px] text-ink-3">{isResource ? 'Resource' : data.domain}</div>
        </div>
      )}

      {!far && simulation && concept && retention && (
        <div className="flex h-8 items-center gap-2.5 border-t pl-4 pr-1.5 text-[10.5px] text-ink-2">
          <span className="mono-metric" title="BKT: how likely you have mastered this">
            M {concept.pMastery == null ? '–' : `${Math.round(concept.pMastery * 100)}%`}
          </span>
          <Recall retention={retention} dayOffset={simulation.dayOffset} />
          {!hasMastered(concept) && (
            <button
              type="button"
              aria-pressed={assumed}
              aria-label={`What if I mastered ${concept.name}?`}
              title={assumed ? 'Stop assuming this is mastered' : 'What if I mastered this?'}
              onClick={(e) => {
                e.stopPropagation();
                simulation.toggleMastered(id);
              }}
              className={`nodrag nopan ml-auto flex h-6 w-6 shrink-0 items-center justify-center rounded-md transition-colors duration-150 ${
                assumed ? 'bg-accent-button text-white' : 'text-ink-3 hover:bg-accent-tint hover:text-accent-text'
              }`}
            >
              <Lightbulb className="h-3.5 w-3.5" />
            </button>
          )}
        </div>
      )}
      <Handle type="source" position={Position.Bottom} className="!h-1.5 !w-1.5 !border-0 !bg-none-bar" />
    </div>
  );
}

export default memo(CustomNode);
