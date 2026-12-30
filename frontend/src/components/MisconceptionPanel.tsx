import { useEffect, useRef } from 'react';
import { useLocation } from 'react-router-dom';
import { ChevronDown, CircleX, RotateCcw } from 'lucide-react';
import { openMisconceptions, type MisconceptionMemory } from '../learning/feynman';
import { Card, Count, StatusBadge } from './kit';

/** What the student wrote, next to what the material says about it */
const Comparison = ({ memory }: { memory: MisconceptionMemory }) => (
  <dl className="grid gap-x-6 gap-y-3 text-[13px] leading-relaxed sm:grid-cols-2">
    <div className="min-w-0"><dt className="text-xs text-ink-3">You wrote</dt><dd className="mt-0.5 break-words">{memory.claim}</dd></div>
    <div className="min-w-0"><dt className="text-xs text-ink-3">Your material says</dt><dd className="mt-0.5 break-words">“{memory.evidenceQuote}”</dd></div>
  </dl>
);

/** Misconceptions from earlier explanations. Revisiting one starts a new session on its concept. */
export default function MisconceptionPanel({ memories, conceptName, onRevisit }: {
  memories: readonly { memoryType: string }[];
  conceptName: (conceptId: string) => string | undefined;
  onRevisit: (conceptId: string) => void;
}) {
  const open = openMisconceptions(memories);
  const resolved = (memories as MisconceptionMemory[]).filter((m) => m.memoryType === 'MISCONCEPTION' && m.resolutionStatus === 'RESOLVED');
  const { hash } = useLocation();
  const ref = useRef<HTMLDivElement>(null);
  const shown = open.length + resolved.length > 0;

  // The browser cannot follow the link by itself: the panel appears after its data was loaded
  useEffect(() => {
    if (shown && hash === '#misconceptions') ref.current?.scrollIntoView({ block: 'start' });
  }, [shown, hash]);

  if (!shown) return null;
  return (
    <div ref={ref} className="scroll-mt-6">
      <Card
        id="misconceptions" label="Misconceptions to revisit" icon={CircleX} title={<>Misconceptions <Count>{open.length} open</Count></>}
        hint="Explain the concept again in a session. A misconception is settled once your explanation gets it right."
      >
        {open.length === 0 && <p className="text-[13px] text-ink-2">None are open. Well done.</p>}
        <ul className="space-y-3">
          {open.map((m) => (
            <li key={m.id} className="rounded-lg border">
              <div className="flex flex-wrap items-center gap-x-3 gap-y-2 border-b px-4 py-2.5">
                <span className="text-[13px] font-semibold">{conceptName(m.conceptId) ?? 'Concept'}</span>
                <StatusBadge status="OPEN" label="Active" />
                {m.evidenceCount > 1 && <span className="text-xs tabular-nums text-ink-3">seen {m.evidenceCount} times</span>}
                <button type="button" onClick={() => onRevisit(m.conceptId)} className="btn-secondary btn-sm ml-auto"><RotateCcw className="h-3.5 w-3.5" /> Revisit &amp; Resolve</button>
              </div>
              <div className="p-4"><Comparison memory={m} /></div>
            </li>
          ))}
        </ul>
        {resolved.length > 0 && (
          <div className="mt-4 divide-y rounded-lg border">
            {resolved.map((m) => (
              <details key={m.id} className="group">
                <summary className="flex items-center gap-3 px-4 py-2.5 text-[13px]">
                  <span className="font-medium">{conceptName(m.conceptId) ?? 'Concept'}</span>
                  <StatusBadge status="RESOLVED" />
                  <span className="min-w-0 flex-1 truncate text-ink-3 group-open:invisible">{m.claim}</span>
                  <ChevronDown className="h-4 w-4 shrink-0 text-ink-3 transition-transform duration-150 group-open:rotate-180" />
                </summary>
                <div className="px-4 pb-4 pt-1"><Comparison memory={m} /></div>
              </details>
            ))}
          </div>
        )}
      </Card>
    </div>
  );
}
