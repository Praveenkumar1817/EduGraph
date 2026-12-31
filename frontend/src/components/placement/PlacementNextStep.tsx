import { Link } from 'react-router-dom';
import { ArrowRight, BriefcaseBusiness } from 'lucide-react';
import { Card } from '../kit';
import { useGlobalLearner } from '../shell';
import { daysText, jobPath, mostUrgent, type Opportunity } from '../../learning/placement';
import { StateBadge } from './badges';
import { usePlacement } from './usePlacement';

/** The job that comes first, with its next step. Nothing is shown without one. */
export default function PlacementNextStep() {
  const [userId] = useGlobalLearner();
  const { data } = usePlacement<Opportunity[]>('/opportunities', userId);
  const job = data && mostUrgent(data);
  if (!job) return null;
  return (
    <Card
      icon={BriefcaseBusiness} title={`${job.title}${job.company ? ` at ${job.company}` : ''}`} hint={daysText(job.daysLeft)} label="Interview preparation"
      action={<>{job.readiness && <StateBadge state={job.readiness.state} />}<Link to={jobPath(job.id, job.openInterviewId ? { interview: job.openInterviewId } : {})} className="btn-secondary btn-sm">{job.openInterviewId ? 'Continue the interview' : 'Prepare'} <ArrowRight className="h-3.5 w-3.5" /></Link></>}
    >
      {job.readiness && <p className="text-[13px] leading-relaxed text-ink-2">{job.readiness.demonstrated} of {job.readiness.required} requirements demonstrated, {job.readiness.assessed} assessed.</p>}
      {job.next && <p className="mt-1 text-[13px] leading-relaxed text-ink-2"><span className="font-medium text-ink">Next: {job.next.title}.</span> {job.next.reason}</p>}
    </Card>
  );
}
