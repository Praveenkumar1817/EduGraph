import { memo, useContext } from 'react';
import { Handle, Position, type Node, type NodeProps } from '@xyflow/react';
import { Network, FileText, Database, Server, Cpu, Code2, Zap, CircleCheck, LockOpen, Lock, Lightbulb } from 'lucide-react';
import { GraphSimulationContext } from './GraphSimulationContext';
import { hasMastered, type ConceptNode } from '../learning/concepts';
import { confidenceBorder, nodeBorder, RISK_STYLE, WHAT_IF_STYLE } from '../learning/nodeStyle';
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

function RetentionBar({ retention, dayOffset }: { retention: RetentionProjection; dayOffset: number }) {
  if (!retention.available) {
    return (
      <div className="flex-1 min-w-0" title="The forgetting curve needs a review to start from">
        <div className="h-1 rounded-full border border-dashed border-slate-700" />
        <div className="mt-1 text-[10px] text-slate-500 truncate">{UNAVAILABLE_TEXT[retention.reason]}</div>
      </div>
    );
  }
  const percent = Math.round(retention.retrievability * 100);
  const risk = RISK_STYLE[retention.risk];
  return (
    <div className="flex-1 min-w-0" title={`${dayLabel(dayOffset)}: ${percent}% chance of recalling this (${risk.label})`}>
      <div className="h-1 rounded-full bg-slate-800 overflow-hidden">
        <div className={`h-full rounded-full transition-all duration-300 ${risk.bar}`} style={{ width: `${percent}%` }} />
      </div>
      <div className="mt-1 text-[10px] text-slate-400 truncate">Recall {percent}% · {risk.label}</div>
    </div>
  );
}

function CustomNode({ id, data, selected }: NodeProps<GraphNode>) {
  const simulation = useContext(GraphSimulationContext);
  const isResource = data.type === 'Resource';
  const concept = data.concept;
  const retention = simulation && concept ? projectRetention(concept, simulation.dayOffset, simulation.now) : null;
  const state = simulation?.assuming ? simulation.whatIf.nodes.get(id)?.state : undefined;
  const assumed = state === 'hypothetical';

  // Choose icon based on domain or type
  const getIcon = () => {
    if (isResource) return <FileText className="w-5 h-5 text-emerald-400" />;
    switch(data.domain) {
      case 'OS': return <Cpu className="w-5 h-5 text-indigo-400" />;
      case 'DBMS': return <Database className="w-5 h-5 text-sky-400" />;
      case 'Computer Networks': return <Server className="w-5 h-5 text-amber-400" />;
      case 'OOP': return <Code2 className="w-5 h-5 text-rose-400" />;
      case 'DSA': return <Zap className="w-5 h-5 text-purple-400" />;
      default: return <Network className="w-5 h-5 text-slate-400" />;
    }
  };

  const getBorderClass = () => {
    if (isResource) return "border-emerald-500/50 shadow-emerald-500/20";
    if (!simulation || !retention) return confidenceBorder(data.confidenceLevel);
    return nodeBorder({ confidenceLevel: data.confidenceLevel, dayOffset: simulation.dayOffset, retention, whatIf: state });
  };

  const getConfidenceDot = () => {
    if (isResource || !data.confidenceLevel) return null;
    const colorMap: Record<string, string> = {
      HIGH: 'bg-emerald-400',
      CONTESTED: 'bg-rose-400',
      SINGLE_SOURCE: 'bg-amber-400',
      ORPHAN: 'bg-slate-500'
    };
    return (
      <span
        title={`Confidence: ${data.confidenceLevel}`}
        className={`absolute top-2 right-2 w-2.5 h-2.5 rounded-full ${colorMap[data.confidenceLevel] || 'bg-slate-500'}`}
      />
    );
  };

  const getStateBadge = () => {
    if (!state || state === 'unmastered') return null;
    const Icon = STATE_ICON[state];
    const { label, dot } = WHAT_IF_STYLE[state];
    return (
      <div className="absolute -top-3 left-3 z-10 flex items-center gap-1 rounded-full border border-slate-700 bg-slate-950 px-2 py-0.5 text-[10px] font-semibold text-slate-200">
        <span className={`rounded-full p-0.5 text-white ${dot}`}><Icon className="w-2.5 h-2.5" /></span> {label}
      </div>
    );
  };

  return (
    <div className={`px-4 py-3 shadow-lg rounded-xl bg-slate-900 border-2 ${getBorderClass()} ${selected ? 'ring-2 ring-white/70' : ''} w-[210px] relative transition-all duration-300 hover:scale-105`}>
      {getConfidenceDot()}
      {getStateBadge()}
      <Handle type="target" position={Position.Top} className="w-3 h-3 bg-slate-400 border-2 border-slate-900" />
      
      <div className="flex items-center gap-3">
        <div className="p-2 bg-slate-950 rounded-lg shadow-inner">
          {getIcon()}
        </div>
        <div className="min-w-0">
          <div className="text-sm font-bold text-slate-100 break-words pr-2">{data.label}</div>
          <div className="text-[10px] font-bold uppercase tracking-wider text-slate-500 mt-0.5">
            {isResource ? 'Resource' : data.domain}
          </div>
        </div>
      </div>

      {simulation && concept && retention && (
        <div className="mt-2.5 flex items-start gap-2">
          <RetentionBar retention={retention} dayOffset={simulation.dayOffset} />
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
              className={`nodrag nopan shrink-0 rounded-md border px-1.5 py-0.5 text-[10px] font-semibold transition-colors focus-visible:outline-2 focus-visible:outline-white ${
                assumed
                  ? 'border-fuchsia-500 bg-fuchsia-500/20 text-white'
                  : 'border-slate-700 bg-slate-800 text-slate-300 hover:border-fuchsia-500 hover:text-white'
              }`}
            >
              What if?
            </button>
          )}
        </div>
      )}
      
      <Handle type="source" position={Position.Bottom} className="w-3 h-3 bg-slate-400 border-2 border-slate-900" />
    </div>
  );
}

export default memo(CustomNode);
