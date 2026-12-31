import { CalendarClock, Lightbulb, RotateCcw, X } from 'lucide-react';
import type { ConceptNode } from '../learning/concepts';
import { CONFIDENCE_STYLE, RISK_STYLE, WHAT_IF_STYLE } from '../learning/nodeStyle';
import type { RetentionRisk } from '../learning/retention';
import { dayLabel, MAX_DAY_OFFSET } from '../learning/simulation';
import { idsInState, type WhatIfResult } from '../learning/whatIf';

const RISKS: RetentionRisk[] = ['healthy', 'warning', 'high'];

function LegendItem({ dot, label, count }: { dot: string; label: string; count?: number }) {
  return (
    <span className="flex items-center gap-1.5 whitespace-nowrap">
      <span className={`h-2 w-2 shrink-0 rounded-full ${dot}`} /> {label}
      {count !== undefined && <strong className="mono-metric font-semibold text-ink">{count}</strong>}
    </span>
  );
}

const NO_FORECAST = 'border border-dashed border-ink-3';

/** What the status bar of the nodes shows at the moment. */
export function GraphLegend({ dayOffset, assuming }: { dayOffset: number; assuming: boolean }) {
  const [title, items] = assuming ? ['If you mastered it', Object.values(WHAT_IF_STYLE)]
    : dayOffset > 0 ? ['Recall', [...RISKS.map((r) => ({ label: RISK_STYLE[r].label, dot: RISK_STYLE[r].bar })), { label: 'No forecast', dot: NO_FORECAST }]]
    : ['Your material', Object.values(CONFIDENCE_STYLE)] as const;
  return (
    <div aria-label="Legend" className="glass flex max-w-[calc(100vw-2rem)] flex-wrap gap-x-3 gap-y-1 px-3 py-2 text-[11px] text-ink-2 @6xl:max-w-[200px]">
      <span className="w-full font-medium text-ink max-sm:hidden">{title}</span>
      {items.map((s) => <LegendItem key={s.label} dot={s.dot} label={s.label} />)}
    </div>
  );
}

/** The dock: the day of the forecast, the What-If question, and what both make of the graph. */
export function ForecastControls({ dayOffset, assuming, counts, unlocked, selected, selectedAssumed, open, onToggleOpen, onDayChange, onToggleSelected, onReset }: {
  dayOffset: number;
  assuming: boolean;
  counts: Record<RetentionRisk | 'unavailable', number>;
  /** How many concepts the assumptions unlock */
  unlocked: number;
  /** The concept the What-If button asks about: selected, and not mastered yet */
  selected?: ConceptNode;
  selectedAssumed: boolean;
  open: boolean;
  onToggleOpen: () => void;
  onDayChange: (day: number) => void;
  onToggleSelected: () => void;
  onReset: () => void;
}) {
  const simulating = dayOffset > 0 || assuming;
  const projected = counts.healthy + counts.warning + counts.high;
  if (!open && !simulating) {
    return (
      <div className="flex flex-wrap items-center gap-2">
        <button
          type="button"
          onClick={onToggleOpen}
          className="glass flex h-9 items-center gap-2 px-3.5 text-[13px] font-medium text-ink transition-colors hover:border-accent"
        >
          <CalendarClock className="h-4 w-4 text-accent-text" />
          <span>Forecast &amp; What-If</span>
        </button>
        {selected && (
          <button
            type="button"
            onClick={onToggleSelected}
            title={`What if I mastered ${selected.name}?`}
            className="glass flex h-9 items-center gap-1.5 px-3 text-xs font-medium text-ink-2 transition-colors hover:border-accent hover:text-ink"
          >
            <Lightbulb className="h-3.5 w-3.5 text-accent-text" />
            <span>What if I mastered {selected.name}?</span>
          </button>
        )}
      </div>
    );
  }
  return (
    <section aria-label="Memory forecast" className="glass w-[min(680px,calc(100vw-2rem))] px-4 py-3">
      <div className="flex items-center justify-between gap-3">
        <h2 className="flex min-w-0 items-center gap-2 text-[13px] font-semibold">
          <CalendarClock className="h-4 w-4 shrink-0 text-ink-3" /> Forgetting forecast
          {simulating && <span className="truncate text-xs font-normal text-ink-3">Simulation, nothing is saved</span>}
        </h2>
        <div className="flex shrink-0 items-center gap-1">
          <output htmlFor="day-offset" className="mono-metric text-[13px] font-semibold">{dayLabel(dayOffset)}</output>
          <button type="button" onClick={onReset} disabled={!simulating} aria-label="Reset the simulation" title="Reset the simulation" className="btn-ghost btn-icon btn-sm">
            <RotateCcw className="h-3.5 w-3.5" />
          </button>
          <button type="button" onClick={onToggleOpen} aria-label="Collapse forecast dock" title="Collapse forecast dock" className="btn-ghost btn-icon btn-sm">
            <X className="h-3.5 w-3.5" />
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
        className="mt-1.5 block w-full"
      />
      <div className="mono-metric flex justify-between text-[10px] text-ink-3" aria-hidden="true">
        <span>Today</span><span>+7 days</span><span>+14 days</span>
      </div>

      <div className="mt-2.5 flex flex-wrap items-center justify-between gap-x-4 gap-y-2 border-t pt-2.5">
        <div aria-live="polite" className="flex flex-wrap gap-x-3.5 gap-y-1 text-xs text-ink-2">
          {RISKS.map((r) => <LegendItem key={r} dot={RISK_STYLE[r].bar} label={RISK_STYLE[r].label} count={counts[r]} />)}
          <LegendItem dot="bg-accent" label="Unlocked" count={unlocked} />
          {counts.unavailable > 0 && <LegendItem dot={NO_FORECAST} label="No forecast" count={counts.unavailable} />}
        </div>
        <button
          type="button" aria-pressed={selectedAssumed} disabled={!selected} onClick={onToggleSelected}
          title={selected ? `What if I mastered ${selected.name}?` : 'Select a concept first'}
          className={`btn-sm max-w-full ${selectedAssumed ? 'btn-primary' : 'btn-secondary'}`}
        >
          <Lightbulb className="h-3.5 w-3.5" /> What if I mastered this?
        </button>
      </div>
      {projected === 0 && counts.unavailable > 0 && (
        <p className="mt-2 text-xs text-ink-2 max-sm:hidden">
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
    <section aria-label="What-if simulation" aria-live="polite" className="glass px-4 py-3 text-[13px]">
      <div className="flex items-center justify-between">
        <h3 className="flex items-center gap-2 font-semibold"><Lightbulb className="h-4 w-4 text-ink-3" /> What if you mastered…</h3>
        <button type="button" onClick={onReset} className="btn-ghost btn-sm -mr-2">Reset</button>
      </div>
      <div className="mt-1.5 flex flex-wrap gap-1.5">
        {idsInState(result, 'hypothetical').map((id) => (
          <button
            key={id}
            type="button"
            onClick={() => onToggle(id)}
            aria-label={`Stop assuming ${name(id)} is mastered`}
            className="badge-pill border-accent-line bg-accent-tint text-accent-text hover:border-accent"
          >
            {name(id)} <X className="h-3 w-3" />
          </button>
        ))}
      </div>
      <p className="mt-2.5 font-medium">
        {unlocked.length === 0 ? 'Unlocks nothing new yet.' : `Unlocks ${unlocked.length}: ${unlocked.map(name).join(', ')}`}
      </p>
      {blocked.length > 0 && (
        <ul className="mt-1.5 max-h-32 space-y-1 overflow-y-auto text-xs text-ink-2">
          {blocked.map((id) => (
            <li key={id}>{name(id)} still needs {result.nodes.get(id)!.missing.map(name).join(', ')}</li>
          ))}
        </ul>
      )}
    </section>
  );
}
