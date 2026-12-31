import { CircleCheckBig } from 'lucide-react';
import { Badge, Stat, type Tone } from '../kit';
import { STATES, type CompetencyState, type Importance, type Readiness } from '../../learning/placement';

export const StateBadge = ({ state }: { state: CompetencyState }) => (
  <Badge tone={STATES[state].tone} icon={state === 'CONSISTENTLY_DEMONSTRATED' ? CircleCheckBig : undefined}>{STATES[state].label}</Badge>
);

const IMPORTANCE: Record<Importance, { label: string; tone: Tone }> = {
  CRITICAL: { label: 'Critical', tone: 'accent' }, IMPORTANT: { label: 'Important', tone: 'accent' }, SUPPORTING: { label: 'Supporting', tone: 'none' }, OPTIONAL: { label: 'Optional', tone: 'none' },
};
export const ImportanceBadge = ({ importance }: { importance: Importance }) => <Badge tone={IMPORTANCE[importance].tone}>{IMPORTANCE[importance].label}</Badge>;

/** What was demonstrated of what the job requires. Never a probability. */
export function ReadinessSummary({ readiness }: { readiness: Readiness }) {
  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center gap-2"><StateBadge state={readiness.state} /></div>
      <p className="text-[13px] leading-relaxed text-ink-2">{readiness.reason}</p>
      <div className="grid grid-cols-3 gap-2">
        <Stat label="Required" value={readiness.required} />
        <Stat label="Assessed" value={readiness.assessed} />
        <Stat label="Demonstrated" value={readiness.demonstrated} tone={readiness.demonstrated > 0 ? 'ok' : undefined} />
      </div>
    </div>
  );
}
