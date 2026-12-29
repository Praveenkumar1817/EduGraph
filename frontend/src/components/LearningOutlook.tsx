import { useEffect, useMemo, useState, type ReactNode } from 'react';
import axios from 'axios';
import { Link } from 'react-router-dom';
import { Brain, CircleX, Compass, Hourglass, LockOpen } from 'lucide-react';
import type { ConceptNode } from '../learning/concepts';
import { openMisconceptions } from '../learning/feynman';
import { RISK_STYLE } from '../learning/nodeStyle';
import { learningOutlook, OUTLOOK_DAYS } from '../learning/outlook';
import { retentionRisk } from '../learning/retention';

const SHOWN = 3;
const percent = (value: number) => `${Math.round(value * 100)}%`;

function Card({ icon: Icon, question, children, link, wide }: {
  icon: typeof Brain; question: string; children: ReactNode; link?: { to: string; label: string }; wide?: boolean;
}) {
  return (
    <section className={`flex flex-col gap-3 rounded-2xl border border-slate-800 bg-slate-900/60 p-5 text-xs text-slate-300 ${wide ? 'lg:col-span-3' : 'lg:col-span-2'}`}>
      <h3 className="flex items-center gap-2 text-sm font-bold text-white"><Icon className="w-4 h-4 text-indigo-400" /> {question}</h3>
      <div className="flex-1 space-y-2">{children}</div>
      {link && <Link to={link.to} className="font-semibold text-indigo-300 hover:text-white">{link.label}</Link>}
    </section>
  );
}

const Row = ({ children }: { children: ReactNode }) => (
  <div className="flex items-center justify-between gap-3 rounded-lg bg-slate-950 px-3 py-2">{children}</div>
);

const Name = ({ children }: { children: ReactNode }) => <span className="min-w-0 truncate font-semibold text-slate-100">{children}</span>;

const More = ({ total }: { total: number }) => (total > SHOWN ? <p className="text-slate-500">and {total - SHOWN} more</p> : null);

/** The state of the student's learning in five questions. All numbers are stored values or follow from them. */
export default function LearningOutlook({ version, recommendations }: {
  /** Changes when mastery may have changed */
  version: number;
  recommendations: { id: string; name: string; reasons?: string[] }[];
}) {
  const [concepts, setConcepts] = useState<ConceptNode[] | null>(null);
  const [memories, setMemories] = useState<{ memoryType: string }[] | null>(null);
  const [now, setNow] = useState(() => Date.now());
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let current = true;
    Promise.allSettled([axios.get('/api/concepts'), axios.get('/api/intelligence/memory')]).then(([conceptResult, memoryResult]) => {
      if (!current) return;
      setNow(Date.now());
      if (conceptResult.status === 'fulfilled') setConcepts(conceptResult.value.data);
      setFailed(conceptResult.status === 'rejected');
      setMemories(memoryResult.status === 'fulfilled' ? memoryResult.value.data : null);
    });
    return () => { current = false; };
  }, [version]);

  const outlook = useMemo(() => (concepts ? learningOutlook(concepts, now) : null), [concepts, now]);
  if (failed) return <p role="alert" className="text-sm text-slate-400">Your learning overview could not be loaded.</p>;
  if (!outlook || !concepts) return null;

  const names = new Map(concepts.map((c) => [c.id, c.name]));
  const misconceptions = memories && openMisconceptions(memories);

  return (
    <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-6" role="group" aria-label="Learning overview">
      <Card icon={Brain} question="What do I understand?">
        <p>
          <strong className="text-2xl text-white tabular-nums">{outlook.mastered.length}</strong> of {concepts.length} concepts mastered,{' '}
          {outlook.reviewedCount} assessed so far.
        </p>
        {outlook.mastered.length > 0 && <p className="text-slate-400">{outlook.mastered.slice(0, 5).map((c) => c.name).join(', ')}{outlook.mastered.length > 5 && ' …'}</p>}
        {outlook.weak.length > 0 && <p className="font-semibold text-slate-400">Still weak</p>}
        {outlook.weak.slice(0, SHOWN).map((c) => (
          <Row key={c.id}><Name>{c.name}</Name><span className="shrink-0 tabular-nums">{percent(c.pMastery ?? 0)} mastery</span></Row>
        ))}
        <More total={outlook.weak.length} />
      </Card>

      <Card icon={Hourglass} question="What will I likely forget?" link={{ to: '/graph', label: 'See the forecast in the graph' }}>
        {outlook.fading.length === 0 && (
          <p>{outlook.reviewedCount === 0
            ? 'There is no forecast yet. It starts with your first quiz or explanation.'
            : `Everything you reviewed stays fresh for the next ${OUTLOOK_DAYS} days.`}</p>
        )}
        {outlook.fading.slice(0, SHOWN).map(({ concept, today, later }) => {
          const risk = RISK_STYLE[retentionRisk(later)];
          return (
            <Row key={concept.id}>
              <Name>{concept.name}</Name>
              <span className="flex shrink-0 items-center gap-1.5 tabular-nums" title={`${risk.label} in ${OUTLOOK_DAYS} days without a review`}>
                <span className={`h-2 w-2 rounded-full ${risk.bar}`} /> {percent(today)} → {percent(later)}
              </span>
            </Row>
          );
        })}
        <More total={outlook.fading.length} />
        {outlook.fading.length > 0 && <p className="text-slate-500">Recall today and in {OUTLOOK_DAYS} days, without a review.</p>}
      </Card>

      <Card
        icon={CircleX} question="What misconceptions do I have?"
        link={misconceptions?.length ? { to: '/intelligence#misconceptions', label: 'Revisit them' } : undefined}
      >
        {misconceptions === null && <p>Your misconceptions could not be loaded.</p>}
        {misconceptions?.length === 0 && <p>None are open. Explain a concept in a learning session to check your understanding.</p>}
        {misconceptions?.slice(0, SHOWN).map((m) => (
          <div key={m.id} className="rounded-lg bg-slate-950 px-3 py-2">
            <Name>{names.get(m.conceptId) ?? 'Concept'}</Name>
            <p className="mt-0.5 line-clamp-2 break-words">“{m.claim}”</p>
          </div>
        ))}
        <More total={misconceptions?.length ?? 0} />
      </Card>

      <Card wide icon={Compass} question="What should I learn next?" link={{ to: '/intelligence', label: 'Start a learning session' }}>
        {recommendations.length === 0 && outlook.ready.length === 0 && <p>There are no recommendations yet. Study a topic first.</p>}
        {recommendations.slice(0, SHOWN).map((r) => (
          <div key={r.id} className="rounded-lg bg-slate-950 px-3 py-2">
            <Name>{r.name}</Name>
            {r.reasons?.[0] && <p className="mt-0.5 line-clamp-2 text-slate-400">{r.reasons[0]}</p>}
          </div>
        ))}
        {outlook.ready.length > 0 && (
          <p><span className="text-slate-400">Unlocked, because you know what they build on:</span>{' '}
            {outlook.ready.slice(0, SHOWN).map((r) => r.concept.name).join(', ')}{outlook.ready.length > SHOWN && ' …'}</p>
        )}
      </Card>

      <Card wide icon={LockOpen} question="What becomes available if I master…">
        {outlook.unlocks.length === 0 && <p>No single concept unlocks another one at the moment.</p>}
        {outlook.unlocks.slice(0, SHOWN).map(({ concept, unlocks }) => (
          <Link
            key={concept.id} to={`/graph?whatIf=${encodeURIComponent(concept.id)}`}
            className="block rounded-lg border border-transparent bg-slate-950 px-3 py-2 hover:border-indigo-500/60"
          >
            <Name>{concept.name}?</Name>
            <p className="mt-0.5 line-clamp-2 text-slate-400">Unlocks {unlocks.map((c) => c.name).join(', ')}</p>
          </Link>
        ))}
        <More total={outlook.unlocks.length} />
      </Card>
    </div>
  );
}
