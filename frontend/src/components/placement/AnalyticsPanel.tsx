import { ChartNoAxesColumn } from 'lucide-react';
import { Card, EmptyState, humanize, LoadError, Meter, Notice, plural, Skeleton, Stat } from '../kit';
import { modeLabel, type Analytics } from '../../learning/placement';
import { StateBadge } from './badges';
import { usePlacement } from './usePlacement';

const Bars = ({ rows }: { rows: { label: string; pct: number; questions: number }[] }) => (
  <ul className="space-y-3">
    {rows.map((r) => (
      <li key={r.label} className="text-[13px]">
        <div className="mb-1.5 flex justify-between gap-3"><span>{r.label}</span><span className="mono-metric text-xs text-ink-2">{r.pct}% in {plural(r.questions, 'question')}</span></div>
        <Meter label={r.label} parts={[{ value: r.pct, tone: 'accent', label: 'Shown' }]} />
      </li>
    ))}
  </ul>
);

/** Only what was really observed. Whatever needs more observations says so instead of guessing. */
export default function AnalyticsPanel({ userId, jobId }: { userId: string; jobId: string }) {
  const { data: a, failed, reload } = usePlacement<Analytics>(`/opportunities/${jobId}/analytics`, userId);
  if (failed) return <LoadError what="The analysis of your interviews" onRetry={reload} />;
  if (!a) return <Skeleton rows={3} className="h-32" />;
  if (a.interviews === 0) return <EmptyState icon={ChartNoAxesColumn} title="No progress data yet">Complete a mock interview (or end an active one after answering) to unlock score progression, difficulty breakdowns, and recurring gap patterns.</EmptyState>;
  return (
    <div className="space-y-6">
      <div className="grid gap-2 sm:grid-cols-3">
        <Stat label="Interviews" value={a.interviews} /><Stat label="Questions answered" value={a.answeredQuestions} /><Stat label="Independent observations" value={a.independentObservations} />
      </div>
      <div className="grid gap-6 lg:grid-cols-2">
        <Card title="Interview by interview" hint="What you showed of what was asked. Harder questions make a lower number no step back.">
          <Bars rows={a.progression.map((p) => ({ label: `${modeLabel(p.mode)}, ${new Date(p.at).toLocaleDateString()}`, pct: p.scorePct, questions: p.questions }))} />
        </Card>
        <Card title="By difficulty"><Bars rows={a.levels.map((l) => ({ label: humanize(l.level), pct: l.averagePct, questions: l.questions }))} /></Card>
        <Card title="Strengths">{a.strengths.length === 0 ? <p className="text-[13px] text-ink-2">Nothing has been demonstrated with enough evidence yet.</p> : <ul className="space-y-2">{a.strengths.map((c) => <li key={c.id} className="flex items-center justify-between gap-2 text-[13px]">{c.name}<StateBadge state={c.state} /></li>)}</ul>}</Card>
        <Card title="Still developing">{a.weaknesses.length === 0 ? <p className="text-[13px] text-ink-2">There is not enough evidence to name a weakness.</p> : <ul className="space-y-2">{a.weaknesses.map((c) => <li key={c.id} className="flex items-center justify-between gap-2 text-[13px]">{c.name}<StateBadge state={c.state} /></li>)}</ul>}</Card>
        {a.recurring.length > 0 && <Card title="Missing more than once"><ul className="space-y-2.5 text-[13px] leading-relaxed">{a.recurring.map((m) => <li key={m.competencyName + m.text}><span className="font-medium">{m.competencyName}:</span> {m.text} <span className="mono-metric text-xs text-ink-3">{m.times}×</span></li>)}</ul></Card>}
        {a.improvements.length > 0 && <Card title="Earlier and later answers"><ul className="space-y-2 text-[13px]">{a.improvements.map((i) => <li key={i.competencyId} className="flex justify-between gap-3">{i.competencyName}<span className="mono-metric">{i.beforePct}% → {i.afterPct}%</span></li>)}</ul></Card>}
      </div>
      {a.patterns.length > 0 && <Card title="Patterns"><ul className="list-disc space-y-1 pl-4 text-[13px] leading-relaxed text-ink-2">{a.patterns.map((p) => <li key={p}>{p}</li>)}</ul></Card>}
      <Notice tone="none">{a.note}</Notice>
    </div>
  );
}
