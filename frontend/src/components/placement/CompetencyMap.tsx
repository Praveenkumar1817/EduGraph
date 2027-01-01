import { useState } from 'react';
import { Link } from 'react-router-dom';
import { BookOpen, ChevronDown } from 'lucide-react';
import { Badge, Card, Count, humanize, LoadError, Meter, plural, Skeleton } from '../kit';
import StudyDrawer, { type StudyTarget } from '../StudyDrawer';
import { modeLabel, STATES, type Competency, type EvidenceItem } from '../../learning/placement';
import { ImportanceBadge, StateBadge } from './badges';
import { usePlacement } from './usePlacement';

/** From a competency back to the questions and answers that say something about it */
function Evidence({ competency, userId }: { competency: Competency; userId: string }) {
  const { data, failed, reload } = usePlacement<EvidenceItem[]>(`/competencies/${encodeURIComponent(competency.id)}/evidence`, userId);
  if (failed) return <LoadError what="The evidence" onRetry={reload} />;
  if (!data) return <Skeleton rows={2} />;
  if (data.length === 0) return <p className="text-[13px] text-ink-2">No interview has asked about this yet.</p>;
  const threads = [...new Set(data.map((e) => e.threadId))].map((id) => data.filter((e) => e.threadId === id));
  return (
    <ul className="space-y-3">
      {threads.slice(0, 8).map((rows) => (
        <li key={rows[0].threadId} className="card-subtle px-4 py-3 text-[13px] leading-relaxed">
          <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-ink-3">
            <span>{modeLabel(rows[0].mode)}, {humanize(rows[0].level).toLowerCase()}, {new Date(rows[0].observedAt).toLocaleDateString()}</span>
            {!rows[0].counts && <Badge>Practice, does not count</Badge>}
          </div>
          <p className="mt-1.5 font-medium">{rows[0].question}</p>
          {rows[0].answer && <p className="mt-1 line-clamp-3 text-ink-2">{rows[0].answer}</p>}
          <div className="mt-2 flex flex-wrap gap-1.5">{rows.map((e) => <Badge key={e.dimension} mono title={e.note}>{humanize(e.dimension)} {e.scorePct}%</Badge>)}</div>
        </li>
      ))}
    </ul>
  );
}

function Details({ c, userId, names, onStudy }: { c: Competency; userId: string; names: Map<string, string>; onStudy: (target: StudyTarget) => void }) {
  return (
    <div className="space-y-5 border-t px-4 py-4 sm:px-5">
      <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg bg-subtle/60 px-3.5 py-2.5">
        <span className="text-xs text-ink-2">See what to study, self-check questions, and matching notes or articles for <strong>{c.name}</strong>.</span>
        <button
          type="button"
          onClick={() => onStudy({
            conceptId: c.concepts[0]?.id,
            competencyId: c.id,
            title: c.name,
            domain: 'Engineering',
          })}
          className="btn-secondary btn-sm shrink-0"
        >
          <BookOpen className="h-3.5 w-3.5" /> Study guide &amp; sources
        </button>
      </div>
      <div className="grid gap-5 lg:grid-cols-2">
        <div>
          <h4 className="text-[13px] font-semibold">Why it matters here</h4>
          <ul className="mt-1.5 list-disc space-y-0.5 pl-4 text-[13px] leading-relaxed text-ink-2">{c.reasons.map((r) => <li key={r}>{r}</li>)}</ul>
          {c.buildsOn.some((b) => names.has(b)) && <p className="mt-2 text-[13px] text-ink-2">Builds on {c.buildsOn.filter((b) => names.has(b)).map((b) => names.get(b)).join(', ')}.</p>}
          <h4 className="mt-4 text-[13px] font-semibold">In your knowledge graph</h4>
          {c.concepts.length === 0 ? <p className="mt-1.5 text-[13px] text-ink-2">Nothing of it is in your graph yet.</p> : (
            <ul className="mt-2 flex flex-wrap gap-1.5">
              {c.concepts.map((k) => (
                <li key={k.id}>
                  <Link to={`/learn?concept=${encodeURIComponent(k.id)}`} title={k.uncertain ? 'Found by its meaning, not by its name. It does not count as evidence.' : undefined}>
                    <Badge tone={k.openMisconceptions > 0 ? 'risk' : 'none'}>{k.name}{k.uncertain && ' ?'}{k.masteryPct != null && <span className="mono-metric">{k.masteryPct}%</span>}{!k.hasMaterial && <span className="text-ink-3">no material</span>}</Badge>
                  </Link>
                </li>
              ))}
            </ul>
          )}
          {c.missingConcepts.length > 0 && <p className="mt-2 text-xs leading-relaxed text-ink-3">Not in your graph: {c.missingConcepts.join(', ')}.</p>}
        </div>
        <div>
          <h4 className="text-[13px] font-semibold">What interviews showed</h4>
          <ul className="mt-2 space-y-2.5">
            {c.dimensions.map((d) => (
              <li key={d.dimension} className="text-[13px]">
                <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1"><span>{d.label}</span><StateBadge state={d.state} /></div>
                <div className="mt-1.5 flex items-center gap-3">
                  <Meter label={`${d.label}, certainty`} parts={[{ value: d.confidencePct, tone: 'accent', label: 'Certainty' }]} />
                  <span className="mono-metric w-36 shrink-0 text-right text-xs text-ink-3">{d.observations === 0 ? 'not asked yet' : `${d.abilityPct ?? '–'}% from ${d.observations}`}</span>
                </div>
              </li>
            ))}
          </ul>
          <p className="mt-2.5 text-xs leading-relaxed text-ink-3">The bar is how certain the estimate is, not how good it is.</p>
        </div>
      </div>
      <div>
        <h4 className="mb-2 text-[13px] font-semibold">Evidence</h4>
        <Evidence competency={c} userId={userId} />
      </div>
    </div>
  );
}

/** What the role or job needs, the most important first, with what is known about each */
export default function CompetencyMap({ competencies, userId, noun }: { competencies: Competency[]; userId: string; noun: 'role' | 'job' }) {
  const [open, setOpen] = useState<string | null>(null);
  const [studyTarget, setStudyTarget] = useState<StudyTarget | null>(null);
  const names = new Map(competencies.map((c) => [c.id, c.name]));
  return (
    <Card title={<>What this {noun} needs <Count>{competencies.length}</Count></>} hint="Mastery is what the knowledge model says about the concepts. What an interview showed is measured separately.">
      <ul className="space-y-2.5">
        {competencies.map((c) => (
          <li key={c.id} className="overflow-hidden rounded-lg border">
            <button type="button" aria-expanded={open === c.id} onClick={() => setOpen(open === c.id ? null : c.id)} className="flex w-full flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3 text-left transition-colors hover:bg-subtle sm:px-5">
              <span className="min-w-0 flex-1 basis-52">
                <span className="flex flex-wrap items-center gap-2"><span className="text-sm font-semibold">{c.name}</span><ImportanceBadge importance={c.importance} /></span>
                <span className="mt-0.5 block text-xs leading-relaxed text-ink-2">{c.stateReason}</span>
              </span>
              <span className="flex flex-wrap items-center gap-2">
                {c.masteryPct != null && <Badge mono title="BKT: average over the concepts of it that were assessed">Mastery {c.masteryPct}%</Badge>}
                <StateBadge state={c.state} />
              </span>
              <span className="mono-metric text-xs text-ink-3" title={`Certainty: ${c.confidencePct}%. ${STATES[c.state].label}`}>{plural(c.observations, 'observation')}</span>
              <ChevronDown className={`h-4 w-4 shrink-0 text-ink-3 transition-transform ${open === c.id ? 'rotate-180' : ''}`} />
            </button>
            {open === c.id && <Details c={c} userId={userId} names={names} onStudy={setStudyTarget} />}
          </li>
        ))}
      </ul>
      {studyTarget && <StudyDrawer target={studyTarget} onClose={() => setStudyTarget(null)} />}
    </Card>
  );
}
