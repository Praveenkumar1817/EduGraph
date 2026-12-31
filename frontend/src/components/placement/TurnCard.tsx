import { CornerDownRight } from 'lucide-react';
import { Badge, humanize } from '../kit';
import { FOLLOW_UPS, GROUNDINGS, VERDICTS, type Turn } from '../../learning/placement';
import ExecutionResult from './ExecutionResult';

export const Listing = ({ children, label }: { children: string; label?: string }) => (
  <figure className="min-w-0">{label && <figcaption className="mb-1 text-xs text-ink-3">{label}</figcaption>}
    <pre className="max-h-96 overflow-auto rounded-lg border bg-subtle px-3.5 py-3 font-mono text-[12.5px] leading-relaxed" tabIndex={0}>{children}</pre></figure>
);

/** What the question is about, where it comes from and why it is asked now */
export function TurnHeader({ turn }: { turn: Turn }) {
  return (
    <div className="space-y-2">
      <div className="flex flex-wrap items-center gap-2">
        {turn.followUp && <Badge tone="accent" icon={CornerDownRight}>{FOLLOW_UPS[turn.followUp]}</Badge>}
        <span className="text-sm font-semibold">{turn.competencyName}{turn.conceptName && turn.conceptName !== turn.competencyName && <span className="font-normal text-ink-2">, {turn.conceptName}</span>}</span>
        <Badge>{humanize(turn.difficulty)}</Badge>
        <Badge title={GROUNDINGS[turn.grounding].title}>{GROUNDINGS[turn.grounding].label}</Badge>
        {turn.revisit && <Badge tone="warn">Comes back</Badge>}
      </div>
      <p className="text-xs leading-relaxed text-ink-2"><span className="font-medium text-ink">Why this question:</span> {turn.reason}</p>
    </div>
  );
}

/** An answered question */
export default function TurnCard({ turn }: { turn: Turn }) {
  return (
    <article aria-label={`Question ${turn.position}`} className="space-y-2.5 text-[13px] leading-relaxed">
      <div className="flex flex-wrap items-center gap-2">
        <span className="mono-metric text-xs text-ink-3">{turn.position}</span>
        {turn.followUp && <Badge tone="accent">{FOLLOW_UPS[turn.followUp]}</Badge>}
        {turn.verdict && <Badge tone={VERDICTS[turn.verdict].tone}>{VERDICTS[turn.verdict].label}</Badge>}
      </div>
      <p className="whitespace-pre-line font-medium">{turn.prompt}</p>
      {turn.answer && <blockquote className="whitespace-pre-line border-l-2 border-strong pl-3 text-ink-2">{turn.answer}</blockquote>}
      {turn.program && <details><summary className="text-link w-fit text-xs">Your program</summary><div className="mt-1.5"><Listing>{turn.program}</Listing></div></details>}
      {turn.execution && <details><summary className="text-link w-fit text-xs">Test results: {turn.execution.status === 'EXECUTED' ? `${turn.execution.passed} of ${turn.execution.total} passed` : humanize(turn.execution.status)}</summary><div className="mt-2"><ExecutionResult execution={turn.execution} /></div></details>}
      {turn.feedback && <p>{turn.feedback}</p>}
    </article>
  );
}
