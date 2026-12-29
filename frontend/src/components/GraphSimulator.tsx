import { CalendarClock, Lightbulb, RotateCcw, X } from 'lucide-react';
import type { ConceptNode } from '../learning/concepts';
import { RISK_STYLE, WHAT_IF_STYLE } from '../learning/nodeStyle';
import type { RetentionRisk } from '../learning/retention';
import { dayLabel, MAX_DAY_OFFSET } from '../learning/simulation';
import { idsInState, type WhatIfResult } from '../learning/whatIf';

const RISKS: RetentionRisk[] = ['healthy', 'warning', 'high'];

function LegendItem({ dot, label, count }: { dot: string; label: string; count?: number }) {
  return (
    <span className="flex items-center gap-1.5">
      <span className={`w-2.5 h-2.5 rounded-full ${dot}`} /> {label}
      {count !== undefined && <strong className="text-white tabular-nums">{count}</strong>}
    </span>
  );
}

/** The day slider, and the legend for whatever the borders of the nodes show at the moment. */
export function ForecastControls({ dayOffset, assuming, counts, onDayChange, onReset }: {
  dayOffset: number;
  assuming: boolean;
  counts: Record<RetentionRisk | 'unavailable', number>;
  onDayChange: (day: number) => void;
  onReset: () => void;
}) {
  const simulating = dayOffset > 0 || assuming;
  const projected = counts.healthy + counts.warning + counts.high;
  return (
    <section
      aria-label="Memory forecast"
      className={`w-[min(600px,calc(100vw-2rem))] rounded-xl border bg-slate-900/90 px-4 py-3 shadow-lg backdrop-blur-md transition-colors ${simulating ? 'border-indigo-400/60' : 'border-slate-800'}`}
    >
      <div className="flex items-center justify-between gap-3">
        <h2 className="flex items-center gap-2 text-xs font-bold text-slate-200">
          <CalendarClock className="w-4 h-4 text-indigo-400" /> Memory Forecast
          {simulating && (
            <span className="rounded-full bg-indigo-500/20 px-2 py-0.5 text-[10px] font-semibold text-indigo-200">Simulation, nothing is saved</span>
          )}
        </h2>
        <div className="flex items-center gap-3">
          <output htmlFor="day-offset" className="text-sm font-bold text-white tabular-nums">{dayLabel(dayOffset)}</output>
          <button
            type="button"
            onClick={onReset}
            disabled={!simulating}
            className="flex items-center gap-1 rounded-md border border-slate-700 px-2 py-1 text-[11px] font-semibold text-slate-300 hover:text-white disabled:opacity-40"
          >
            <RotateCcw className="w-3 h-3" /> Reset
          </button>
        </div>
      </div>
      <input
        id="day-offset"
        type="range"
        min={0}
        max={MAX_DAY_OFFSET}
        step={1}
        value={dayOffset}
        onChange={(e) => onDayChange(e.target.valueAsNumber)}
        aria-label="Days from today, without any review until then"
        aria-valuetext={dayLabel(dayOffset)}
        className="mt-2 w-full accent-indigo-500"
      />
      <div className="flex justify-between text-[10px] text-slate-500" aria-hidden="true">
        <span>Today</span><span>+7 days</span><span>+14 days</span>
      </div>

      <div className="mt-2 flex flex-wrap gap-x-4 gap-y-1 text-[11px] text-slate-300">
        {assuming ? (
          Object.values(WHAT_IF_STYLE).map((s) => <LegendItem key={s.label} {...s} />)
        ) : dayOffset === 0 ? (
          <>
            <LegendItem dot="bg-emerald-400" label="High Confidence" />
            <LegendItem dot="bg-amber-400" label="Single Source" />
            <LegendItem dot="bg-rose-400" label="Contested" />
            <LegendItem dot="bg-slate-500" label="Uncovered Gap" />
          </>
        ) : null}
      </div>
      <div className="mt-1 flex flex-wrap gap-x-4 gap-y-1 text-[11px] text-slate-300">
        <span className="text-slate-500">Recall:</span>
        {RISKS.map((r) => <LegendItem key={r} dot={RISK_STYLE[r].bar} label={RISK_STYLE[r].label} count={counts[r]} />)}
        <LegendItem dot="border border-dashed border-slate-500" label="No forecast" count={counts.unavailable} />
      </div>
      {projected === 0 && counts.unavailable > 0 && (
        <p className="mt-1.5 text-[11px] text-slate-400">
          There is nothing to forecast yet: a forgetting curve starts with a review, such as a quiz or an explanation.
        </p>
      )}
    </section>
  );
}

/** What the assumptions change, in words. It covers the whole graph, also concepts that a filter hides. */
export function WhatIfSummary({ result, concepts, onToggle, onReset }: {
  result: WhatIfResult;
  concepts: ReadonlyMap<string, ConceptNode>;
  onToggle: (conceptId: string) => void;
  onReset: () => void;
}) {
  const name = (id: string) => concepts.get(id)?.name ?? id;
  const unlocked = idsInState(result, 'unlocked');
  const blocked = idsInState(result, 'blocked');
  return (
    <section aria-label="What-if simulation" aria-live="polite" className="mt-4 border-t border-slate-800 pt-4 text-xs text-slate-300">
      <div className="mb-2 flex items-center justify-between">
        <h3 className="flex items-center gap-1.5 font-bold text-white"><Lightbulb className="w-4 h-4 text-fuchsia-400" /> What if you mastered…</h3>
        <button type="button" onClick={onReset} className="font-semibold text-slate-400 hover:text-white">Reset</button>
      </div>
      <div className="flex flex-wrap gap-1.5">
        {idsInState(result, 'hypothetical').map((id) => (
          <button
            key={id}
            type="button"
            onClick={() => onToggle(id)}
            aria-label={`Stop assuming ${name(id)} is mastered`}
            className="flex items-center gap-1 rounded-md border border-fuchsia-500/70 bg-fuchsia-500/15 px-2 py-1 font-semibold text-white"
          >
            {name(id)} <X className="w-3 h-3" />
          </button>
        ))}
      </div>
      <p className="mt-3 font-semibold text-white">
        {unlocked.length === 0 ? 'Unlocks nothing new yet.' : `Unlocks ${unlocked.length}: ${unlocked.map(name).join(', ')}`}
      </p>
      {blocked.length > 0 && (
        <ul className="mt-2 max-h-32 space-y-1 overflow-y-auto custom-scrollbar text-slate-400">
          {blocked.map((id) => (
            <li key={id}>{name(id)} still needs {result.nodes.get(id)!.missing.map(name).join(', ')}</li>
          ))}
        </ul>
      )}
    </section>
  );
}
