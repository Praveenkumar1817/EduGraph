import { useState } from 'react';
import { Link } from 'react-router-dom';
import { CircleAlert, GitBranch, ListOrdered, Play, Target, TriangleAlert, Upload } from 'lucide-react';
import { Badge, Card, Count, EmptyState, Meter, plural, RadialRing, StatusBadge, TelemetryPills, type Tone } from '../kit';
import { percent, readinessTone, type DomainReadiness, type Gap, type RoleReadiness } from '../../learning/interview';

const PRIORITY: Record<DomainReadiness['priority'], { label: string; tone: Tone }> = {
  MUST_HAVE: { label: 'Must-have', tone: 'accent' },
  HIGH: { label: 'High', tone: 'none' },
  MEDIUM: { label: 'Medium', tone: 'none' },
};
const POSITION: Record<Gap['position'], { label: string; tone: Tone; title: string }> = {
  FOUNDATION: { label: 'Foundation', tone: 'accent', title: 'Other gaps build on it' },
  DEPENDENT: { label: 'Dependent', tone: 'none', title: 'It builds on gaps that come first' },
  STANDALONE: { label: 'Standalone', tone: 'none', title: 'No other gap is connected with it' },
};
const SHOWN = 6;

function DomainRow({ d }: { d: DomainReadiness }) {
  const tone = readinessTone(d);
  const known = [
    d.mastered && `${d.mastered} mastered`, d.developing && `${d.developing} developing`, d.weak && `${d.weak} weak`,
    d.fading && `${d.fading} fading`, d.insufficientEvidence && `${d.insufficientEvidence} not tested yet`,
  ].filter(Boolean).join(', ');
  return (
    <li className="py-4 first:pt-0 last:pb-0">
      <div className="flex flex-wrap items-center gap-x-2 gap-y-1.5">
        <h3 className="text-sm font-medium">{d.domain}</h3>
        <Badge tone={PRIORITY[d.priority].tone} title="How much this domain counts for the role">{PRIORITY[d.priority].label} · {Math.round(d.weight * 100)}%</Badge>
        {d.floorStatus === 'BELOW_FLOOR' && <Badge tone="risk" icon={TriangleAlert} title={`The minimum for this role is ${percent(d.floorPct)}`}>Below Must-Have Floor</Badge>}
        <span className="mono-metric ml-auto text-sm font-semibold">{percent(d.readinessPct)}</span>
      </div>
      <div className="relative mt-2.5">
        <Meter thick label={`Readiness in ${d.domain}`} parts={[{ value: d.readinessPct ?? 0, tone, label: 'Readiness' }]} />
        {d.priority === 'MUST_HAVE' && (
          <span className="absolute -inset-y-1 w-0.5 rounded bg-ink-2" style={{ left: `${d.floorPct}%` }} title={`Must-have floor: ${percent(d.floorPct)}`} />
        )}
      </div>
      <div className="mt-2.5 flex flex-wrap items-center gap-x-2 gap-y-1.5 text-xs text-ink-2">
        <TelemetryPills mastery={d.masteryPct} recall={d.recallPct} />
        {d.status === 'NO_MATERIAL_YET' ? (
          <span>
            {d.masteryPct != null ? 'From quiz telemetry only (no study notes uploaded yet).' : 'No material uploaded yet.'}{' '}
            <Link to="/resources" className="text-link">Upload notes</Link>
          </span>
        ) : (
          <span>{d.status === 'INSUFFICIENT_EVIDENCE' ? 'Not tested yet' : known}</span>
        )}
        {d.status !== 'NO_MATERIAL_YET' && d.uncovered > 0 && <span className="text-ink-3">{plural(d.uncovered, 'concept')} without material</span>}
        {d.priority === 'MUST_HAVE' && <span className="text-ink-3">Floor {percent(d.floorPct)}</span>}
      </div>
    </li>
  );
}

function GapRow({ gap, last, disabled, onPractise }: { gap: Gap; last: boolean; disabled: boolean; onPractise: () => void }) {
  const position = POSITION[gap.position];
  return (
    <li className="relative flex gap-3 pb-5 last:pb-0">
      {!last && <span aria-hidden="true" className="absolute bottom-0 left-[13px] top-8 w-px bg-hairline" />}
      <span className="mono-metric flex h-7 w-7 shrink-0 items-center justify-center rounded-full border bg-subtle text-xs font-semibold">{gap.order}</span>
      <div className="min-w-0 flex-1">
        <div className="flex flex-wrap items-center gap-x-2 gap-y-1.5">
          <h3 className="text-sm font-medium">{gap.conceptName}</h3>
          <Badge tone={position.tone} title={position.title}>{position.label}</Badge>
          {gap.unlockCount > 0 && <Badge icon={GitBranch} title={gap.unlocks.join(', ')}>Unlocks {gap.unlockCount}</Badge>}
          {gap.status !== 'INSUFFICIENT_EVIDENCE' && <StatusBadge status={gap.status} />}
          {gap.openMisconceptions > 0 && <Badge tone="risk">{plural(gap.openMisconceptions, 'misconception')}</Badge>}
        </div>
        <p className="mt-1 text-[13px] leading-relaxed text-ink-2">{gap.priorityReason}</p>
        {gap.waitsFor.length > 0 && (
          <p className="mt-0.5 text-xs leading-relaxed text-ink-3">Learn first: {gap.waitsFor.slice(0, 3).join(', ')}{gap.waitsFor.length > 3 ? `, and ${gap.waitsFor.length - 3} more` : ''}</p>
        )}
      </div>
      {gap.hasMaterial
        ? <button type="button" onClick={onPractise} disabled={disabled} aria-label={`Practise ${gap.conceptName}`} className="btn-secondary btn-sm"><Play className="h-3.5 w-3.5" /> Practise</button>
        : <Badge className="mt-0.5" title="Upload notes about it to get questions">No material</Badge>}
    </li>
  );
}

/** Readiness for a role, domain by domain, and what to learn first */
export default function ReadinessAuditPanel({ report, busy, onPractise, onConvert }: {
  report: RoleReadiness;
  busy: boolean;
  onPractise: (conceptId: string) => void;
  onConvert: () => void;
}) {
  const [all, setAll] = useState(false);
  const { overallReadinessPct: overall, gaps } = report;
  const answered = report.domains.some((d) => d.status === 'ASSESSED' || d.masteryPct != null);
  const tone: Tone = !answered || overall == null ? 'none' : report.knockouts.length > 0 ? 'risk' : overall >= 70 ? 'ok' : 'warn';
  return (
    <section aria-label={`Readiness for ${report.roleTitle}`} className="space-y-6">
      <Card>
        <div className="flex flex-wrap items-center gap-x-10 gap-y-6">
          <div className="flex min-w-64 flex-1 items-center gap-5">
            {overall == null
              ? <span className="flex h-24 w-24 shrink-0 items-center justify-center rounded-full border-[6px] border-subtle text-lg text-ink-3">—</span>
              : <RadialRing value={overall} size={96} tone={tone} />}
            <div className="min-w-0">
              <h2 className="text-[15px] font-semibold tracking-tight">{report.roleTitle}{report.targetCompany && ` at ${report.targetCompany}`}</h2>
              <p className="mt-1 text-[13px] leading-relaxed text-ink-2">
                {overall == null
                  ? 'There is nothing to measure yet. Upload notes for one of the domains below, then answer a few questions.'
                  : !answered
                    ? 'Nothing is tested yet, so this is only a cautious starting value. Answer a few questions to measure it.'
                    : `Weighted readiness over the domains that can be assessed: ${percent(report.assessedWeightPct)} of what the role asks for.`}
              </p>
            </div>
          </div>
          <div className="w-full sm:w-72">
            <div className="flex justify-between gap-2 text-[13px]"><span className="text-ink-2">Covered by your material</span><span className="mono-metric font-semibold">{percent(report.corpusCoveragePct)}</span></div>
            <div className="mt-2"><Meter thick label="Role syllabus covered by your material" parts={[{ value: report.corpusCoveragePct, tone: 'accent', label: 'Covered' }]} /></div>
            <p className="mt-2 text-xs leading-relaxed text-ink-3">The share of the role&apos;s concepts that your uploads explain. Questions exist only for these.</p>
          </div>
        </div>
        {report.knockouts.length > 0 && (
          <div role="status" className="mt-5 flex items-start gap-2.5 rounded-lg border border-risk-line bg-risk-tint px-4 py-3 text-[13px] leading-relaxed">
            <CircleAlert className="mt-0.5 h-4 w-4 shrink-0 text-risk" />
            <span><strong className="font-semibold">Knockout risk:</strong> {report.knockouts.join(' and ')} {report.knockouts.length === 1 ? 'is' : 'are'} below the minimum for this role. A strong overall score does not make up for that.</span>
          </div>
        )}
      </Card>

      <div className="grid items-start gap-6 lg:grid-cols-2">
        <Card title="By domain"><ul className="divide-y">{report.domains.map((d) => <DomainRow key={d.domain} d={d} />)}</ul></Card>

        <Card
          icon={ListOrdered} title={<>What to learn first <Count>{gaps.length}</Count></>} hint="Each concept comes after the ones it builds on."
          action={gaps.length > 0 && <button type="button" onClick={onConvert} disabled={busy} className="btn-primary"><Target className="h-4 w-4" /> Convert Top Gaps to Study Goal</button>}
        >
          {gaps.length === 0 ? (
            report.domains.every((d) => d.totalConcepts === 0)
              ? <EmptyState icon={Upload} title="No concepts for this role yet" action={<Link to="/resources" className="btn-secondary">Upload notes</Link>}>They are found in the material you upload.</EmptyState>
              : <EmptyState icon={Target} title="No gaps left">Every concept of this role is known and fresh. A drill keeps it that way.</EmptyState>
          ) : (
            <>
              <ol>{(all ? gaps : gaps.slice(0, SHOWN)).map((g, i, list) => (
                <GapRow key={g.conceptId} gap={g} last={i === list.length - 1} disabled={busy} onPractise={() => onPractise(g.conceptId)} />
              ))}</ol>
              {gaps.length > SHOWN && (
                <button type="button" onClick={() => setAll(!all)} aria-expanded={all} className="btn-ghost btn-sm mt-4">{all ? 'Show fewer' : `Show all ${gaps.length}`}</button>
              )}
            </>
          )}
        </Card>
      </div>
    </section>
  );
}
