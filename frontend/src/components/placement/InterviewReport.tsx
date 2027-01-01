import { ArrowLeft, Check, CircleAlert, ListChecks, Quote, TriangleAlert } from 'lucide-react';
import { Badge, Card, Count, humanize, LoadError, Notice, Skeleton, Stat } from '../kit';
import { CRITERIA, GROUNDINGS, STATES, type Report, type StartOptions, type ThreadReport } from '../../learning/placement';
import ActivityItem from './ActivityItem';
import { StateBadge } from './badges';
import TurnCard from './TurnCard';
import { usePlacement } from './usePlacement';

function Thread({ thread: t }: { thread: ThreadReport }) {
  return (
    <Card
      title={t.title} hint={`${t.competencyName}, ${humanize(t.difficulty).toLowerCase()}. ${GROUNDINGS[t.grounding].title}.`}
      action={<Badge mono tone="none" title="Average over what was asked. What only came with a follow-up counts less.">{t.scorePct == null ? 'Not judged' : `${t.scorePct}%`}</Badge>}
    >
      <ul className="space-y-2.5">
        {t.criteria.map((c) => (
          <li key={c.text} className="flex items-start gap-3 text-[13px] leading-relaxed">
            <Badge tone={CRITERIA[c.status].tone} className="mt-0.5 w-24 shrink-0 justify-center">{CRITERIA[c.status].label}</Badge>
            <div className="min-w-0">
              <p>{c.text} {!c.core && <span className="text-xs text-ink-3">(goes further)</span>}{c.withHelp && <span className="text-xs text-ink-3"> after a follow-up</span>}</p>
              {c.sentence && <p className="mt-0.5 flex gap-1.5 text-ink-2"><Quote className="mt-1 h-3 w-3 shrink-0 text-ink-3" />{c.sentence}</p>}
              {c.note && <p className="mt-0.5 text-xs text-ink-3">{c.note}</p>}
            </div>
          </li>
        ))}
      </ul>
      {[...t.contradictions.map((c) => [c, 'risk'] as const), ...t.differences.map((c) => [c, 'warn'] as const)].map(([c, tone], i) => (
        <Notice key={i} tone={tone} icon={TriangleAlert} className="mt-3" title={tone === 'risk' ? 'This does not agree with the source' : 'Your project description says something else'}>
          <p>You said: “{c.sentence}”</p>
          <p className="mt-1 text-ink-2">{c.source.resourceTitle ?? 'Source'}{c.source.pageNumber ? `, p. ${c.source.pageNumber}` : ''}: “{c.source.quote}”</p>
        </Notice>
      ))}
      <details className="mt-4"><summary className="text-link w-fit text-[13px]">Questions and your answers</summary><div className="mt-3 space-y-5">{t.turns.map((x) => <TurnCard key={x.id} turn={x} />)}</div></details>
      <details className="mt-2">
        <summary className="text-link w-fit text-[13px]">What this changed</summary>
        <div className="mt-2 space-y-2 text-[13px] leading-relaxed text-ink-2">
          {t.evidence.length === 0 ? <p>No evidence was recorded.</p> : (
            <><div className="flex flex-wrap gap-1.5">{t.evidence.map((e) => <Badge key={e.dimension} mono tone={e.counts ? 'accent' : 'none'}>{humanize(e.dimension)} {e.scorePct}%</Badge>)}</div><p>{t.evidence[0].note}</p></>
          )}
          {t.knowledge && <p>{t.knowledge}</p>}
          {t.citations.map((c, i) => <p key={i} className="text-xs">Source: {c.resourceTitle ?? 'Your material'}{c.pageNumber ? `, p. ${c.pageNumber}` : ''}{c.quote && `: “${c.quote}”`}</p>)}
        </div>
      </details>
      {t.nextChallenge && <p className="mt-3 text-[13px] leading-relaxed text-ink-2"><span className="font-medium text-ink">To think about:</span> {t.nextChallenge}</p>}
    </Card>
  );
}

/** What an interview showed, each statement with the words of the student that it rests on */
export default function InterviewReport({ interviewId, userId, busy, onStart, onClose }: { interviewId: string; userId: string; busy: boolean; onStart: (options: StartOptions) => void; onClose: () => void }) {
  const { data: r, failed, reload } = usePlacement<Report>(`/interviews/${interviewId}/evaluation`, userId);
  if (failed) return <LoadError what="The evaluation" onRetry={reload} />;
  if (!r) return <div className="mx-auto max-w-3xl"><Skeleton rows={4} className="h-28" /></div>;
  const list = (title: string, items: string[], ok: boolean) => (
    <Card title={<>{title} <Count>{items.length}</Count></>}>
      {items.length === 0 ? <p className="text-[13px] text-ink-2">{ok ? 'Nothing was shown completely yet.' : 'Nothing essential was left open.'}</p> : (
        <ul className="space-y-2 text-[13px] leading-relaxed">{items.map((s) => <li key={s} className="flex gap-2">{ok ? <Check className="mt-0.5 h-4 w-4 shrink-0 text-ok" /> : <CircleAlert className="mt-0.5 h-4 w-4 shrink-0 text-warn" />}{s}</li>)}</ul>
      )}
    </Card>
  );
  return (
    <div className="mx-auto max-w-3xl space-y-5">
      <div className="flex flex-wrap items-center gap-x-4 gap-y-3">
        <button type="button" onClick={onClose} className="btn-ghost btn-sm !px-2"><ArrowLeft className="h-4 w-4" /> Back</button>
        <h2 className="min-w-0 flex-1 truncate text-[15px] font-semibold tracking-tight">Evaluation: {r.interview.modeLabel}</h2>
        <span className="text-xs text-ink-3">{new Date(r.interview.startedAt).toLocaleString()}</span>
      </div>
      {r.threads.length === 0 ? <Notice tone="none">{r.interview.endReason} There is nothing to evaluate.</Notice> : (
        <>
          <Card>
            <div className="grid gap-2 sm:grid-cols-3">
              <Stat label="Shown of what was asked" value={r.scorePct == null ? 'Not judged' : `${r.scorePct}%`} />
              <Stat label="Questions answered" value={r.interview.turns.length} />
              <Stat label="Subjects" value={r.threads.length} />
            </div>
            <p className="mt-3 text-[13px] leading-relaxed text-ink-2">{r.interview.endReason} This describes one interview. It is not a chance of passing the next.</p>
          </Card>
          <div className="grid gap-5 md:grid-cols-2">{list('What you showed', r.strengths, true)}{list('What to work on', r.gaps, false)}</div>
          {r.threads.map((t) => <Thread key={t.threadId} thread={t} />)}
          <Card title="Where this leaves you">
            <ul className="-my-3 divide-y">
              {r.competencies.map((c) => <li key={c.id} className="flex flex-wrap items-center justify-between gap-2 py-3 text-[13px]"><span><span className="font-medium">{c.name}</span><span className="mt-0.5 block text-ink-2">{c.stateReason || STATES[c.state].label}</span></span><StateBadge state={c.state} /></li>)}
            </ul>
          </Card>
          {r.next.length > 0 && <Card icon={ListChecks} title="Next steps"><ul className="-my-4 divide-y">{r.next.map((a) => <li key={a.id}><ActivityItem activity={a} busy={busy} onStart={onStart} /></li>)}</ul></Card>}
        </>
      )}
    </div>
  );
}
