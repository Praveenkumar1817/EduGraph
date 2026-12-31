import { useId } from 'react';
import { CircleCheck, CircleDashed, CircleHelp, CircleX, Lightbulb, TrendingUp, TriangleAlert, type LucideIcon } from 'lucide-react';
import { Badge, Meter, Notice, type Tone } from '../kit';
import { EvidenceList, Quote } from '../FeynmanPanel';
import { masteryChange, signed, type AnswerSentence, type Attempt, type RubricBand } from '../../learning/interview';

const BANDS: Record<RubricBand, { label: string; tone: Tone; icon: LucideIcon }> = {
  STRONG: { label: 'Strong', tone: 'ok', icon: CircleCheck },
  DEVELOPING: { label: 'Developing', tone: 'warn', icon: TrendingUp },
  NEEDS_IMPROVEMENT: { label: 'Needs Improvement', tone: 'warn', icon: TriangleAlert },
  MISCONCEPTION: { label: 'Misconception Detected', tone: 'risk', icon: CircleX },
};
const VERDICTS: Record<AnswerSentence['classification'], { label: string; tone: Tone; icon: LucideIcon }> = {
  SUPPORTED: { label: 'Supported', tone: 'ok', icon: CircleCheck },
  CONTRADICTED: { label: 'Contradicted', tone: 'risk', icon: CircleX },
  NOT_VERIFIABLE: { label: 'Not Verifiable', tone: 'none', icon: CircleHelp },
};

function Sentence({ s }: { s: AnswerSentence }) {
  const verdict = VERDICTS[s.classification];
  return (
    <li className="px-4 py-3.5">
      <div className="flex flex-wrap items-start justify-between gap-x-3 gap-y-1.5">
        <p className="min-w-0 flex-1 basis-64 break-words text-sm leading-relaxed">{s.sentence}</p>
        <Badge tone={verdict.tone} icon={verdict.icon} title={s.explanation}>{verdict.label}</Badge>
      </div>
      {s.classification === 'CONTRADICTED' ? (
        <div className="ml-3 mt-3 space-y-3 rounded-r-lg border-l-2 border-risk bg-risk-tint px-4 py-3 text-[13px] leading-relaxed sm:ml-6">
          <EvidenceList title="Your material says" evidence={s.counterEvidence} />
          {s.suggestedCorrection && <p><span className="font-medium">To correct it:</span> {s.suggestedCorrection}</p>}
        </div>
      ) : (s.supportingEvidence?.length ?? 0) > 0 && (
        <details className="mt-1.5">
          <summary className="text-link w-fit text-xs">{s.classification === 'SUPPORTED' ? 'Show the source' : 'Show the closest passage'}</summary>
          <div className="mt-2 border-l pl-3"><EvidenceList evidence={s.supportingEvidence} /></div>
        </details>
      )}
    </li>
  );
}

/** How an answer was graded: the score, which points it made, and what the material says about every sentence */
export default function InterviewScorecard({ attempt }: { attempt: Attempt }) {
  const { evaluation: e } = attempt;
  const band = BANDS[e.rubricBand];
  const change = masteryChange(attempt);
  const readiness = signed(attempt.readinessDelta);
  const id = useId();
  return (
    <div className="space-y-6" aria-live="polite">
      <div className="space-y-3">
        <div className="flex flex-wrap items-center gap-x-4 gap-y-2.5">
          <span className="mono-metric text-4xl font-semibold">{e.rubricScore}<span className="text-lg font-normal text-ink-3">/100</span></span>
          <Badge tone={band.tone} icon={band.icon}>{band.label}</Badge>
          {change
            ? <Badge mono tone={change.up ? 'ok' : change.down ? 'risk' : 'none'} title="Mastery of the concept before and after this answer">Mastery {change.label}</Badge>
            : <Badge title={attempt.bktReason}>Practice</Badge>}
          {readiness && <Badge mono tone={readiness.startsWith('+') ? 'ok' : 'risk'} title="Change of your readiness for the role, in percentage points">Readiness {readiness}</Badge>}
        </div>
        <Meter thick label="Score" parts={[{ value: e.rubricScore, tone: band.tone, label: 'Points' }]} />
        <p className="text-[13px] leading-relaxed text-ink-2">{attempt.bktReason}</p>
      </div>

      {e.resolvedMisconceptions.length > 0 && (
        <Notice tone="ok" icon={CircleCheck} title="Corrected since last time">{e.resolvedMisconceptions.map((claim) => `“${claim}”`).join(', ')}</Notice>
      )}
      {e.coaching && <Notice tone="accent" icon={Lightbulb} title="Coach">{e.coaching}</Notice>}

      <section aria-labelledby={`${id}-points`}>
        <h3 id={`${id}-points`} className="text-[13px] font-semibold">Key points <span className="mono-metric text-xs font-normal text-ink-3">{e.pointsCovered} of {e.pointsTotal}</span></h3>
        <ul className="mt-2 divide-y rounded-lg border">
          {e.keyPoints.map((p) => {
            const covered = p.status === 'COVERED';
            return (
              <li key={p.point} className="px-4 py-3">
                <div className="flex flex-wrap items-start justify-between gap-x-3 gap-y-1.5">
                  <p className="min-w-0 flex-1 basis-64 break-words text-[13px] leading-relaxed">{p.point}</p>
                  <Badge tone={covered ? 'ok' : 'warn'} icon={covered ? CircleCheck : CircleDashed}>{covered ? 'Covered' : 'Missing'}</Badge>
                </div>
                {p.source && (
                  <details className="mt-1">
                    <summary className="text-link w-fit text-xs">Show the source</summary>
                    <div className="mt-2 border-l pl-3"><Quote evidence={p.source} /></div>
                  </details>
                )}
              </li>
            );
          })}
        </ul>
      </section>

      {e.sentences.length > 0 && (
        <section aria-labelledby={`${id}-sentences`}>
          <h3 id={`${id}-sentences`} className="text-[13px] font-semibold">Your answer, sentence by sentence</h3>
          <p className="mt-0.5 text-xs text-ink-2">What your material does not mention is not held against you.</p>
          <ol className="mt-2 divide-y rounded-lg border">{e.sentences.map((s, i) => <Sentence key={i} s={s} />)}</ol>
        </section>
      )}
    </div>
  );
}
