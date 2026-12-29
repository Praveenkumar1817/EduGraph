import { useEffect, useRef } from 'react';
import { useLocation } from 'react-router-dom';
import { CircleX, RotateCcw } from 'lucide-react';
import { openMisconceptions } from '../learning/feynman';

/** Open misconceptions from earlier explanations. Revisiting one starts a new session on its concept. */
export default function MisconceptionPanel({ memories, conceptName, onRevisit }: {
  memories: readonly { memoryType: string }[];
  conceptName: (conceptId: string) => string | undefined;
  onRevisit: (conceptId: string) => void;
}) {
  const open = openMisconceptions(memories);
  const { hash } = useLocation();
  const ref = useRef<HTMLElement>(null);
  const shown = open.length > 0;

  // The browser cannot follow the link by itself: the panel appears after its data was loaded
  useEffect(() => {
    if (shown && hash === '#misconceptions') ref.current?.scrollIntoView({ block: 'start' });
  }, [shown, hash]);

  if (!shown) return null;
  return (
    <section ref={ref} id="misconceptions" aria-label="Misconceptions to revisit" className="space-y-3 rounded-2xl border border-rose-500/30 bg-slate-900/50 p-6">
      <div>
        <h2 className="flex items-center gap-2 text-lg font-bold text-white">
          <CircleX className="w-5 h-5 text-rose-400" /> Misconceptions to Revisit ({open.length})
        </h2>
        <p className="mt-1 text-xs text-slate-400">
          Start a session and explain the concept again. A misconception is settled once your explanation gets it right.
        </p>
      </div>
      <ul className="grid gap-3 md:grid-cols-2">
        {open.map((m) => (
          <li key={m.id} className="flex flex-col gap-2 rounded-xl border border-slate-800 bg-slate-950 p-4 text-xs">
            <div className="flex items-center justify-between gap-2">
              <span className="font-semibold text-white">{conceptName(m.conceptId) ?? 'Concept'}</span>
              {m.evidenceCount > 1 && <span className="text-slate-500">{m.evidenceCount} times</span>}
            </div>
            <p className="text-slate-300 break-words"><span className="text-slate-500">You wrote:</span> {m.claim}</p>
            <p className="text-slate-300 break-words"><span className="text-slate-500">Your material says:</span> “{m.evidenceQuote}”</p>
            <button
              type="button"
              onClick={() => onRevisit(m.conceptId)}
              className="mt-auto inline-flex w-fit items-center gap-1.5 rounded-lg bg-indigo-600 px-3 py-1.5 font-semibold text-white hover:bg-indigo-500"
            >
              <RotateCcw className="w-3 h-3" /> Revisit
            </button>
          </li>
        ))}
      </ul>
    </section>
  );
}
