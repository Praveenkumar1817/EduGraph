import { useState } from 'react';
import { ArrowRight, History, RotateCcw } from 'lucide-react';
import { Badge, Card, Count, StatusBadge } from '../kit';
import { percent, signed, type InterviewSession } from '../../learning/interview';

const SHOWN = 5;

/** Earlier drills, with what they changed */
export default function InterviewHistoryPanel({ sessions, onOpen }: { sessions: InterviewSession[]; onOpen: (id: string) => void }) {
  const [all, setAll] = useState(false);
  return (
    <Card icon={History} title={<>Past drills <Count>{sessions.length}</Count></>}>
      {sessions.length === 0 ? <p className="text-[13px] text-ink-2">Your mock interviews will be listed here. You can leave one at any time and go on later.</p> : (
        <ul className="-my-3 divide-y">
          {(all ? sessions : sessions.slice(0, SHOWN)).map((s) => {
            const { initialReadinessPct: from, currentReadinessPct: to } = s;
            const change = from != null && to != null ? signed(to - from) : null;
            const open = s.status !== 'COMPLETED';
            return (
              <li key={s.id} className="flex flex-wrap items-center gap-x-4 gap-y-2 py-3">
                <div className="min-w-56 flex-1">
                  <div className="flex flex-wrap items-center gap-2"><span className="text-sm font-medium">{s.roleTitle}{s.targetCompany && ` at ${s.targetCompany}`}</span><StatusBadge status={s.status} /></div>
                  <p className="mt-0.5 text-xs text-ink-2">
                    {new Date(s.createdAt).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' })}, {s.answeredCount} of {Math.max(s.questionCount, s.totalQuestions)} answered{s.focusArea && `, on ${s.focusArea}`}
                  </p>
                </div>
                <div className="flex items-center gap-2" title="Readiness for the role: when the drill started, and after its last answer">
                  <span className="mono-metric text-[13px]">{percent(from)} → {percent(to)}</span>
                  {change && <Badge mono tone={change.startsWith('+') ? 'ok' : 'risk'}>{change}</Badge>}
                </div>
                <button type="button" onClick={() => onOpen(s.id)} aria-label={`${open ? 'Resume' : 'Review'} the ${s.roleTitle} drill`} className="btn-secondary btn-sm">
                  {open ? <><RotateCcw className="h-3.5 w-3.5" /> Resume</> : <>Review <ArrowRight className="h-3.5 w-3.5" /></>}
                </button>
              </li>
            );
          })}
        </ul>
      )}
      {sessions.length > SHOWN && (
        <button type="button" onClick={() => setAll(!all)} aria-expanded={all} className="btn-ghost btn-sm mt-5">{all ? 'Show fewer' : `Show all ${sessions.length}`}</button>
      )}
    </Card>
  );
}
