import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import axios from 'axios';
import { Link } from 'react-router-dom';
import { ChevronDown, CircleX, Hourglass, LockOpen, type LucideIcon } from 'lucide-react';
import { Badge, Card, Count, Kpi, LoadError } from './kit';
import { useGlobalLearner } from './shell';
import { learnerHeaders } from '../auth';
import type { ConceptNode } from '../learning/concepts';
import { openMisconceptions } from '../learning/feynman';
import { RISK_STYLE } from '../learning/nodeStyle';
import { learningOutlook, OUTLOOK_DAYS } from '../learning/outlook';
import { retentionRisk } from '../learning/retention';

const SHOWN = 3;
const percent = (value: number) => `${Math.round(value * 100)}%`;
const names = (concepts: ConceptNode[]) => concepts.slice(0, 2).map((c) => c.name).join(', ') + (concepts.length > 2 ? ` and ${concepts.length - 2} more` : '');

function Detail({ icon, title, total, link, children }: {
  icon: LucideIcon; title: string; total: number; link?: { to: string; label: string }; children: ReactNode;
}) {
  return (
    <Card icon={icon} title={title} variant="subtle" className="flex flex-col">
      <div className="flex-1 space-y-2.5 text-[13px] leading-relaxed text-ink-2">{children}</div>
      {(link || total > SHOWN) && (
        <div className="mt-4 flex items-center justify-between gap-3 text-[13px]">
          {link ? <Link to={link.to} className="text-link">{link.label}</Link> : <span />}
          {total > SHOWN && <span className="text-ink-3">{total - SHOWN} more</span>}
        </div>
      )}
    </Card>
  );
}

const Row = ({ name, children }: { name: string; children: ReactNode }) => (
  <div className="flex items-center justify-between gap-3">
    <span className="min-w-0 truncate font-medium text-ink">{name}</span>{children}
  </div>
);

/** The state of the student's learning at a glance. All numbers are stored values or follow from them. */
export default function LearningOutlook({ version, children }: {
  /** Changes when mastery may have changed */
  version: number;
  /** What the page shows between the numbers and the details */
  children?: ReactNode;
}) {
  const [userId] = useGlobalLearner();
  const [concepts, setConcepts] = useState<ConceptNode[] | null>(null);
  const [memories, setMemories] = useState<{ memoryType: string }[] | null>(null);
  const [now, setNow] = useState(() => Date.now());
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [watchlistOpen, setWatchlistOpen] = useState(false);
  const currentUser = useRef(userId);
  const lastLoadedUser = useRef(userId);

  useEffect(() => {
    let current = true;
    currentUser.current = userId;
    if (lastLoadedUser.current !== userId) {
      lastLoadedUser.current = userId;
      setConcepts(null);
      setMemories(null);
      setWatchlistOpen(false);
    }
    setFailed(false);
    const headers = learnerHeaders(userId);
    Promise.allSettled([
      axios.get('/api/concepts', { headers }),
      axios.get('/api/intelligence/memory', { headers }),
    ]).then(([conceptResult, memoryResult]) => {
      if (!current || currentUser.current !== userId) return;
      setNow(Date.now());
      const validConcepts = conceptResult.status === 'fulfilled' && Array.isArray(conceptResult.value.data);
      if (validConcepts) {
        setConcepts(conceptResult.value.data);
        setFailed(false);
      } else {
        setConcepts(null);
        setFailed(true);
      }
      setMemories(memoryResult.status === 'fulfilled' && Array.isArray(memoryResult.value.data) ? memoryResult.value.data : null);
    });
    return () => { current = false; };
  }, [userId, version, attempt]);

  const studiedConcepts = useMemo(() => {
    if (!concepts) return null;
    const scoped = concepts.filter((c) => c.hasMaterial || c.learningState === 'REVIEWED');
    return scoped.length > 0 ? scoped : concepts;
  }, [concepts]);

  const outlook = useMemo(() => (studiedConcepts ? learningOutlook(studiedConcepts, now) : null), [studiedConcepts, now]);
  const fullOutlook = useMemo(() => (concepts ? learningOutlook(concepts, now) : null), [concepts, now]);

  if (failed) return <><LoadError what="Your learning overview" onRetry={() => setAttempt((n) => n + 1)} />{children}</>;
  if (!outlook || !fullOutlook || !concepts || !studiedConcepts) {
    return (
      <>
        <div role="status" aria-label="Loading" className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
          {[0, 1, 2, 3].map((i) => <div key={i} className="skeleton-pulse h-[132px]" />)}
        </div>
        {children}
      </>
    );
  }

  const nameOf = new Map(concepts.map((c) => [c.id, c.name]));
  const misconceptions = memories && openMisconceptions(memories);
  const unlocksList = fullOutlook.unlocks.length > 0 ? fullOutlook.unlocks : outlook.unlocks;
  const bottleneck = unlocksList[0];
  const { mastered, fading, ready, weak, reviewedCount } = outlook;

  return (
    <>
      <div role="group" aria-label="Learning overview" className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <Kpi
          label="Mastered Concepts" tone="ok" value={mastered.length} unit={`of ${studiedConcepts.length}`}
          insight={reviewedCount === 0 ? 'Nothing assessed yet. A quiz sets the first value.' : `${reviewedCount} assessed so far${weak.length > 0 ? `, ${weak.length} still weak` : ''}.`}
        />
        <Kpi
          label="Fading Soon (FSRS)" tone="warn" value={fading.length} unit={`within ${OUTLOOK_DAYS} days`}
          insight={fading.length > 0 ? `${names(fading.map((f) => f.concept))}.` : reviewedCount === 0 ? 'The forecast starts with your first review.' : 'Everything you reviewed stays fresh.'}
        />
        <Kpi
          label="Ready to Learn (ZPD)" tone="accent" value={ready.length} unit={ready.length === 1 ? 'concept' : 'concepts'}
          insight={ready.length > 0 ? `${names(ready.map((r) => r.concept))}.` : 'Master a prerequisite to open the next concept.'}
        />
        <Kpi
          label="Highest-Leverage Bottleneck" tone="risk" value={bottleneck ? bottleneck.concept.name : 'None'}
          insight={bottleneck
            ? <>Unlocks {bottleneck.unlocks.length} {bottleneck.unlocks.length === 1 ? 'concept' : 'concepts'}. <Link to={`/graph?whatIf=${encodeURIComponent(bottleneck.concept.id)}`} className="text-link">See what opens</Link></>
            : 'No single concept unlocks another right now.'}
        />
      </div>

      {children}

      <div className="rounded-xl border bg-surface">
        <button
          type="button"
          aria-expanded={watchlistOpen}
          onClick={() => setWatchlistOpen((o) => !o)}
          className="flex w-full items-center justify-between gap-3 px-4 py-3 text-left transition-colors hover:bg-subtle/60"
        >
          <span className="flex flex-wrap items-center gap-2 text-[13px] font-semibold">
            Memory watchlist, unlocks &amp; misconceptions
            <Count>{fading.length + weak.length} fading/weak</Count>
            <Count>{outlook.unlocks.length} unlocks</Count>
            {misconceptions && <Count>{misconceptions.length} misconceptions</Count>}
          </span>
          <ChevronDown className={`h-4 w-4 shrink-0 text-ink-3 transition-transform duration-150 ${watchlistOpen ? 'rotate-180' : ''}`} />
        </button>
        {watchlistOpen && (
          <div className="grid gap-6 border-t p-4 lg:grid-cols-3">
            <Detail icon={Hourglass} title="Memory watchlist" total={Math.max(fading.length, weak.length)} link={{ to: '/graph', label: 'See the forecast in the graph' }}>
              {fading.length === 0 && weak.length === 0 && (
                <p>{reviewedCount === 0
                  ? 'There is no forecast yet. It starts with your first quiz or explanation.'
                  : `Everything you reviewed stays fresh for the next ${OUTLOOK_DAYS} days.`}</p>
              )}
              {fading.length > 0 && <p className="text-xs text-ink-3">Recall today and in {OUTLOOK_DAYS} days, without a review</p>}
              {fading.slice(0, SHOWN).map(({ concept, today, later }) => {
                const risk = RISK_STYLE[retentionRisk(later)];
                return (
                  <Row key={concept.id} name={concept.name}>
                    <span className="mono-metric flex shrink-0 items-center gap-1.5 text-xs" title={`${risk.label} in ${OUTLOOK_DAYS} days without a review`}>
                      <span className={`h-2 w-2 rounded-full ${risk.bar}`} /> {percent(today)} → {percent(later)}
                    </span>
                  </Row>
                );
              })}
              {weak.length > 0 && <p className="pt-1 text-xs text-ink-3">Still weak</p>}
              {weak.slice(0, SHOWN).map((c) => (
                <Row key={c.id} name={c.name}><span className="mono-metric shrink-0 text-xs">{percent(c.pMastery ?? 0)} mastery</span></Row>
              ))}
            </Detail>

            <Detail icon={LockOpen} title="What opens if you master…" total={unlocksList.length}>
              {unlocksList.length === 0 && <p>No single concept unlocks another one at the moment.</p>}
              {unlocksList.slice(0, SHOWN).map(({ concept, unlocks }) => (
                <Link
                  key={concept.id} to={`/graph?whatIf=${encodeURIComponent(concept.id)}`}
                  className="-mx-2 block rounded-lg px-2 py-1.5 transition-colors duration-150 hover:bg-subtle"
                >
                  <span className="flex items-center justify-between gap-3">
                    <span className="truncate font-medium text-ink">{concept.name}</span><Badge tone="accent" mono>+{unlocks.length}</Badge>
                  </span>
                  <span className="block truncate text-xs" title={unlocks.map((c) => c.name).join(', ')}>{unlocks.map((c) => c.name).join(', ')}</span>
                </Link>
              ))}
            </Detail>

            <Detail
              icon={CircleX} title="Open misconceptions" total={misconceptions?.length ?? 0}
              link={misconceptions?.length ? { to: '/intelligence#misconceptions', label: 'Revisit them' } : undefined}
            >
              {misconceptions === null && <p>Your misconceptions could not be loaded.</p>}
              {misconceptions?.length === 0 && <p>None are open. Explain a concept in a learning session to check your understanding.</p>}
              {misconceptions?.slice(0, SHOWN).map((m) => (
                <div key={m.id}>
                  <span className="font-medium text-ink">{nameOf.get(m.conceptId) ?? 'Concept'}</span>
                  <p className="line-clamp-2 break-words">“{m.claim}”</p>
                </div>
              ))}
            </Detail>
          </div>
        )}
      </div>
    </>
  );
}
