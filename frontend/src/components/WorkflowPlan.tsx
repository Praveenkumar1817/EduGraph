import { useState } from 'react';
import { CircleCheck, Pause, Play, RefreshCw, TriangleAlert, XCircle } from 'lucide-react';
import { Badge, humanize, Meter, Notice, StatusBadge } from './kit';
import { navItem } from './ui';

const DAY_MS = 86_400_000;
const FINISHED = ['COMPLETED', 'CANCELLED', 'FAILED'];
/** The day the scheduler gives to what does not fit before the deadline */
const OVER_CAPACITY = 0;

/** "Joins (Part 1/2)": the scheduler splits what does not fit into one day */
function splitPart(name: string): [string, string | null] {
  const match = /^(.*) \(Part (\d+\/\d+)\)$/.exec(name);
  return match ? [match[1], match[2]] : [name, null];
}

/** A goal with its plan, day by day. */
export default function WorkflowPlan({ view, goal, onApprove, onReplan, onControl, onStudy }: {
  view: any;
  goal?: any;
  onApprove: () => void;
  onReplan: () => void;
  onControl: (action: 'PAUSE' | 'RESUME' | 'CANCEL') => void;
  onStudy?: (conceptId: string, conceptName: string) => void;
}) {
  const wf = view.workflow;
  const items: any[] = view.planItems || [];
  const [picked, setPicked] = useState<number | null>(null);

  const awaiting = wf.currentState === 'AWAITING_APPROVAL' || (wf.currentState === 'PAUSED' && !view.approved);
  const finished = FINISHED.includes(wf.currentState);
  const horizon = goal?.targetDate && goal?.createdAt
    ? Math.round((Date.parse(goal.targetDate) - Date.parse(goal.createdAt.slice(0, 10))) / DAY_MS) : 0;
  const days = Math.max(1, Math.min(30, horizon || 0), ...items.map((i) => i.scheduledDay));
  const over = items.filter((i) => i.scheduledDay === OVER_CAPACITY);
  const nextDay = items.find((i) => i.scheduledDay > 0 && i.status !== 'COMPLETED')?.scheduledDay ?? 1;
  const day = picked ?? nextDay;
  const shown = items.filter((i) => i.scheduledDay === day);
  const minutesOf = (list: any[]) => list.reduce((sum, i) => sum + (i.estimatedMinutes || 0), 0);
  const minutes = minutesOf(shown);
  const budget: number | undefined = goal?.dailyStudyMinutes;
  const done = items.filter((i) => i.status === 'COMPLETED').length;

  return (
    <article className="rounded-xl border">
      <div className="flex flex-wrap items-center justify-between gap-3 px-4 py-3">
        <div className="min-w-0">
          <h3 className="flex flex-wrap items-center gap-2 text-sm font-semibold">{goal?.title ?? 'Learning goal'} <StatusBadge status={wf.currentState} /></h3>
          <p className="mt-0.5 text-xs tabular-nums text-ink-3">
            {done} of {items.length} steps done{goal?.targetDate && `, due ${new Date(`${goal.targetDate}T00:00`).toLocaleDateString()}`}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-1.5">
          {wf.goalId && wf.goalId !== 'PENDING' && (
            <button onClick={onReplan} className="btn-ghost btn-sm"><RefreshCw className="h-3.5 w-3.5" /> Replan</button>
          )}
          {wf.currentState === 'PAUSED' ? view.approved && (
            <button onClick={() => onControl('RESUME')} className="btn-primary btn-sm"><Play className="h-3.5 w-3.5" /> Resume</button>
          ) : !finished ? (
            <button onClick={() => onControl('PAUSE')} title="Pause workflow" className="btn-ghost btn-sm"><Pause className="h-3.5 w-3.5" /> Pause</button>
          ) : null}
          {wf.currentState !== 'COMPLETED' && wf.currentState !== 'CANCELLED' && (
            <button onClick={() => onControl('CANCEL')} title="Cancel workflow" className="btn-ghost btn-sm hover:!text-risk"><XCircle className="h-3.5 w-3.5" /> Cancel</button>
          )}
        </div>
      </div>

      {awaiting && (
        <div className="flex flex-wrap items-center justify-between gap-3 border-t border-accent-line bg-accent-tint px-4 py-3">
          <p className="text-[13px]"><strong className="font-semibold">This plan waits for you.</strong> Look through the days, then approve it to begin.</p>
          <button onClick={onApprove} className="btn-primary"><CircleCheck className="h-4 w-4" /> Approve &amp; Start Plan</button>
        </div>
      )}

      {items.length > 0 && (
        <>
          <div role="group" aria-label="Days of the plan" className="flex gap-1 overflow-x-auto border-t px-3 py-2.5">
            {Array.from({ length: days }, (_, i) => i + 1).map((d) => (
              <button key={d} type="button" aria-pressed={day === d} onClick={() => setPicked(d)} className={`h-8 px-3 text-[13px] tabular-nums ${navItem(day === d)}`}>Day {d}</button>
            ))}
            {over.length > 0 && (
              <button type="button" aria-pressed={day === OVER_CAPACITY} onClick={() => setPicked(OVER_CAPACITY)} className={`badge-pill !h-8 self-center border-warn-line bg-warn-tint !px-3 text-warn ${day === OVER_CAPACITY ? 'outline-2 -outline-offset-2 outline-warn' : ''}`}>
                <TriangleAlert className="h-3.5 w-3.5" /> Over Capacity <span className="mono-metric">{over.length}</span>
              </button>
            )}
          </div>
          <div className="space-y-3 px-4 pb-4 pt-1">
            {day === OVER_CAPACITY ? (
              <Notice tone="warn">
                <span className="mono-metric">{minutes}</span> min do not fit before the deadline. Study longer each day, move the date, or leave these out.
              </Notice>
            ) : (
              <div className="flex items-center gap-3">
                <Meter label={`Study time on day ${day}`} total={budget ?? Math.max(1, minutes)} parts={[{ value: minutes, tone: 'accent', label: 'Minutes' }]} />
                <span className="mono-metric shrink-0 text-xs text-ink-2">{minutes}{budget ? ` / ${budget}` : ''} min</span>
              </div>
            )}
            {shown.length === 0 ? <p className="py-3 text-[13px] text-ink-2">Nothing is planned for this day.</p> : (
              <ul className="divide-y">
                {shown.map((item) => {
                  const [name, part] = splitPart(item.conceptName || '');
                  return (
                    <li key={item.id} className="flex items-center justify-between gap-3 py-2.5">
                      <div className="min-w-0">
                        <div className="flex flex-wrap items-center gap-2 text-[13px] font-medium">{name}{part && <Badge mono>Part {part}</Badge>}</div>
                        <div className="mt-0.5 text-xs text-ink-3">{humanize(item.actionType)}, about <span className="tabular-nums">{item.estimatedMinutes}</span> min</div>
                      </div>
                      <div className="flex shrink-0 items-center gap-2">
                        {onStudy && item.conceptId && (
                          <button type="button" onClick={() => onStudy(item.conceptId, name)} className="btn-ghost btn-sm text-xs">
                            Study
                          </button>
                        )}
                        <StatusBadge status={item.status} />
                      </div>
                    </li>
                  );
                })}
              </ul>
            )}
          </div>
        </>
      )}
    </article>
  );
}
