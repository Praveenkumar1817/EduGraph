import { useState } from 'react';
import { ArrowRight, BriefcaseBusiness, FolderGit2, Plus } from 'lucide-react';
import { Badge, EmptyState, LoadError, Skeleton } from '../kit';
import { daysText, type Opportunity } from '../../learning/placement';
import { StateBadge } from './badges';
import OpportunityModal from './OpportunityModal';
import { usePlacement } from './usePlacement';

/** The roles and jobs that a student prepares for */
export default function OpportunityList({ userId, onOpen, onProjects }: { userId: string; onOpen: (id: string) => void; onProjects: () => void }) {
  const { data: jobs, failed, reload } = usePlacement<Opportunity[]>('/opportunities', userId);
  const [adding, setAdding] = useState(false);
  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-[15px] font-semibold tracking-tight">Your roles and jobs</h2>
        <div className="flex gap-2">
          <button type="button" onClick={onProjects} className="btn-secondary btn-sm"><FolderGit2 className="h-3.5 w-3.5" /> Your projects</button>
          {jobs && jobs.length > 0 && <button type="button" onClick={() => setAdding(true)} className="btn-primary btn-sm"><Plus className="h-3.5 w-3.5" /> Add a role or job</button>}
        </div>
      </div>
      {failed && !jobs ? <LoadError what="Your roles and jobs" onRetry={reload} /> : !jobs ? <Skeleton rows={2} className="h-36" /> : jobs.length === 0 ? (
        <EmptyState icon={BriefcaseBusiness} title="Which role are you preparing for?" action={<button type="button" onClick={() => setAdding(true)} className="btn-primary">Choose a role</button>}>
          Type any role. You get what current postings ask for, texts to study, a plan until the interview, and practice interviews that adapt to your answers. A single job with its description works too.
        </EmptyState>
      ) : (
        <ul className="grid gap-4 md:grid-cols-2">
          {jobs.map((o) => (
            <li key={o.id}>
              <button type="button" onClick={() => onOpen(o.id)} className="card-surface flex h-full w-full flex-col gap-3 p-5 text-left transition-colors hover:border-strong">
                <span className="flex w-full flex-wrap items-start justify-between gap-2">
                  <span className="min-w-0"><span className="block text-[15px] font-semibold tracking-tight">{o.title}</span><span className="mt-0.5 block text-[13px] text-ink-2">{[o.forRole ? 'Role' : 'Job', o.company, daysText(o.daysLeft)].filter(Boolean).join(' · ')}</span></span>
                  {o.openInterviewId ? <Badge tone="accent">Interview open</Badge> : o.readiness ? <StateBadge state={o.readiness.state} /> : <Badge>Not analysed</Badge>}
                </span>
                {o.readiness && <span className="text-[13px] leading-relaxed text-ink-2">{o.readiness.demonstrated} of {o.readiness.required} requirements demonstrated, {o.readiness.assessed} assessed.</span>}
                <span className="mt-auto flex w-full items-center justify-between gap-3 border-t pt-3 text-[13px]"><span className="min-w-0"><span className="text-ink-3">Next: </span>{o.next?.title ?? (o.analysed ? 'nothing planned' : o.forRole ? 'find out what it needs' : 'analyse the description')}</span><ArrowRight className="h-4 w-4 shrink-0 text-ink-3" /></span>
              </button>
            </li>
          ))}
        </ul>
      )}
      {adding && <OpportunityModal userId={userId} onClose={() => setAdding(false)} onSaved={(job) => onOpen(job.opportunity.id)} />}
    </div>
  );
}
