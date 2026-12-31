import { useState } from 'react';
import axios from 'axios';
import { Link } from 'react-router-dom';
import { CalendarDays, CircleAlert, History, RefreshCw, Target } from 'lucide-react';
import { Card, Count, EmptyState, LoadError, Notice, plural, reasonOf, Skeleton, Spinner } from '../kit';
import { isoDay, planDays, type Plan, type StartOptions } from '../../learning/placement';
import ActivityItem from './ActivityItem';
import { API, usePlacement } from './usePlacement';

export default function PlanPanel({ userId, jobId, busy, onStart, onChanged }: {
  userId: string; jobId: string; busy: boolean; onStart: (options: StartOptions) => void; onChanged: () => void;
}) {
  const { data: plan, failed, reload, setData } = usePlacement<Plan>(`/opportunities/${jobId}/plan`, userId);
  const [working, setWorking] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const headers = { 'X-User-Id': userId };

  const run = async (key: string, action: () => Promise<void>, fallback: string) => {
    if (working) return;
    setWorking(key);
    setError(null);
    setNotice(null);
    try {
      await action();
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, fallback));
    } finally {
      setWorking(null);
    }
  };
  const refresh = () => run('refresh', async () => {
    const before = plan?.revisions[0]?.createdAt;
    const { data } = await axios.post<Plan>(`${API}/opportunities/${jobId}/plan/generate`, null, { headers });
    setData(data);
    setNotice(data.revisions[0]?.createdAt === before ? 'The plan still fits what is known about you, so nothing changed.' : 'The plan was updated. The changes are listed below.');
  }, 'The plan could not be updated. Please try again.');
  const complete = (id: string) => run(id, async () => {
    await axios.post(`${API}/activities/${id}/complete`, null, { headers });
    await reload();
    onChanged();
  }, 'This could not be marked as done. Please try again.');
  const toGoal = () => run('goal', async () => {
    const { data } = await axios.post<{ goalId: string; concepts: number }>(`${API}/opportunities/${jobId}/plan/study-goal`, null, { headers });
    await reload();
    setNotice(`A study goal with ${plural(data.concepts, 'concept')} was made. It waits for your approval under Intelligence & Goals.`);
  }, 'The study goal could not be made. Please try again.');

  if (failed && !plan) return <LoadError what="The plan" onRetry={reload} />;
  if (!plan) return <Skeleton rows={4} className="h-20" />;
  const days = planDays(plan.planned, isoDay(new Date()));
  const hasConcepts = plan.planned.some((a) => a.conceptId);
  return (
    <div className="space-y-6">
      {error && <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>}
      {notice && <Notice tone="accent" role="status">{notice}</Notice>}
      <Card
        icon={CalendarDays} title={<>Preparation plan <Count>{plural(plan.planned.length, 'step')}</Count></>}
        hint={`Up to ${plan.dailyMinutes} minutes a day. It adapts after every interview and keeps what you have done.`}
        action={
          <>
            {plan.linkedGoalId ? <Link to="/intelligence" className="btn-secondary btn-sm"><Target className="h-3.5 w-3.5" /> Open the study goal</Link>
              : hasConcepts && <button type="button" onClick={toGoal} disabled={working !== null} className="btn-secondary btn-sm">{working === 'goal' ? <Spinner /> : <Target className="h-3.5 w-3.5" />} Make a study goal</button>}
            <button type="button" onClick={refresh} disabled={working !== null} className="btn-secondary btn-sm">{working === 'refresh' ? <Spinner /> : <RefreshCw className="h-3.5 w-3.5" />} Update</button>
          </>
        }
      >
        {days.length === 0 ? <EmptyState icon={CalendarDays} title="Nothing is planned">Everything this job requires has been shown consistently, or was just completed. An interview now and then keeps it that way.</EmptyState> : (
          <div className="space-y-5">
            {days.map((d) => (
              <section key={d.day} aria-label={d.label}>
                <h3 className="flex items-baseline justify-between gap-2 border-b pb-1.5 text-[13px] font-semibold"><span className={d.day === 'overdue' ? 'text-warn' : ''}>{d.label}</span><span className="mono-metric text-xs font-normal text-ink-3">{d.minutes} min</span></h3>
                <ul className="divide-y">{d.activities.map((a) => <li key={a.id}><ActivityItem activity={a} busy={busy || working === a.id} onStart={onStart} onComplete={() => complete(a.id)} /></li>)}</ul>
              </section>
            ))}
          </div>
        )}
      </Card>
      {plan.revisions.length > 0 && (
        <Card icon={History} title="How the plan changed" variant="subtle">
          <ul className="space-y-3">
            {plan.revisions.slice(0, 8).map((r, i) => (
              <li key={r.createdAt} className="text-[13px] leading-relaxed">
                <details open={i === 0 && r.changes.length <= 5}>
                  <summary className="cursor-pointer"><span className="font-medium">{r.reason}</span> <span className="text-xs text-ink-3">{new Date(r.createdAt).toLocaleString()}, {plural(r.changes.length, 'change')}</span></summary>
                  <ul className="mt-1.5 list-disc space-y-0.5 pl-5 text-ink-2">{r.changes.map((c) => <li key={c}>{c}</li>)}</ul>
                </details>
              </li>
            ))}
          </ul>
        </Card>
      )}
      {plan.closed.length > 0 && (
        <Card title={<>Done or no longer needed <Count>{plan.closed.length}</Count></>} variant="subtle">
          <ul className="-my-2 divide-y">
            {plan.closed.map((a) => (
              <li key={a.id} className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1 py-2 text-[13px]">
                <span className={a.status === 'SUPERSEDED' ? 'text-ink-3' : ''}>{a.title}</span><span className="text-xs text-ink-3">{a.statusReason}</span>
              </li>
            ))}
          </ul>
        </Card>
      )}
    </div>
  );
}
