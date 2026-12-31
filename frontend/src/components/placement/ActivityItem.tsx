import { Link } from 'react-router-dom';
import { ArrowRight, Check } from 'lucide-react';
import { Badge, humanize, Spinner } from '../kit';
import { activityAction, type Activity, type StartOptions } from '../../learning/placement';
import { ImportanceBadge } from './badges';

/** One step of the plan with its reason, and the way to do it */
export default function ActivityItem({ activity: a, busy, onStart, onComplete }: {
  activity: Activity; busy?: boolean; onStart?: (options: StartOptions) => void; onComplete?: () => void;
}) {
  const action = activityAction(a);
  return (
    <div className="flex flex-wrap items-start gap-x-4 gap-y-3 py-4">
      <div className="min-w-0 flex-1 basis-72">
        <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
          <span className="text-sm font-semibold">{a.title}</span>
          <ImportanceBadge importance={a.importance} />
          {a.overdue && <Badge tone="warn">Overdue</Badge>}
          <span className="mono-metric text-xs text-ink-3">{a.minutes} min</span>
        </div>
        <p className="mt-1 text-[13px] leading-relaxed text-ink-2"><span className="font-medium text-ink">Why:</span> {a.reason}</p>
        <details className="mt-1 text-[13px] leading-relaxed text-ink-2">
          <summary className="text-link w-fit text-xs">What this is based on</summary>
          <dl className="mt-1.5 space-y-1">
            <div><dt className="inline font-medium text-ink">Evidence: </dt><dd className="inline">{a.evidence}</dd></div>
            <div><dt className="inline font-medium text-ink">It can show: </dt><dd className="inline">{a.demonstrates}</dd></div>
            {a.prerequisite && <div><dt className="inline font-medium text-ink">Builds on: </dt><dd className="inline">{a.prerequisite}</dd></div>}
          </dl>
        </details>
      </div>
      {a.status === 'PLANNED' ? (
        <div className="flex gap-1.5">
          {onComplete && !a.mode && <button type="button" onClick={onComplete} disabled={busy} title="Mark as done. Only an interview is evidence, so your readiness stays the same." className="btn-ghost btn-sm">{busy ? <Spinner /> : <Check className="h-3.5 w-3.5" />} Done</button>}
          {action.kind === 'link'
            ? <Link to={action.to} state={action.conceptId ? { startSession: { conceptId: action.conceptId } } : undefined} className="btn-secondary btn-sm">{action.label} <ArrowRight className="h-3.5 w-3.5" /></Link>
            : onStart && <button type="button" disabled={busy} onClick={() => onStart(action.options)} className="btn-secondary btn-sm">{action.label} <ArrowRight className="h-3.5 w-3.5" /></button>}
        </div>
      ) : <Badge tone={a.status === 'COMPLETED' ? 'ok' : 'none'} title={a.statusReason ?? undefined}>{a.status === 'COMPLETED' ? 'Done' : humanize(a.status)}</Badge>}
    </div>
  );
}
