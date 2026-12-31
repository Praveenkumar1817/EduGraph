import { useState } from 'react';
import axios from 'axios';
import { Link } from 'react-router-dom';
import { ArrowLeft, CircleAlert, FileSearch, History, ListChecks, Pencil, Play, RefreshCw, Trash2 } from 'lucide-react';
import { Badge, Card, ConfirmModal, Count, EmptyState, humanize, LoadError, Meter, Notice, plural, reasonOf, Skeleton, Spinner } from '../kit';
import { navItem } from '../ui';
import { CLASSIFICATIONS, daysText, requirementRows, type Classification, type Competency, type Interview, type InterviewSummary, type OpportunityDetail, type ReadinessDetail, type StartOptions } from '../../learning/placement';
import ActivityItem from './ActivityItem';
import AnalyticsPanel from './AnalyticsPanel';
import { ReadinessSummary } from './badges';
import CompetencyMap from './CompetencyMap';
import OpportunityModal from './OpportunityModal';
import PlanPanel from './PlanPanel';
import StartInterviewModal from './StartInterviewModal';
import { API, usePlacement } from './usePlacement';

const TABS = [['overview', 'Overview'], ['requirements', 'Requirements'], ['plan', 'Plan'], ['interviews', 'Interviews'], ['progress', 'Progress']] as const;
const CLASS_TONE = { EXPLICIT_MANDATORY: 'accent', EXPLICIT_PREFERRED: 'none', STRONGLY_IMPLIED: 'none', WEAKLY_INFERRED: 'none' } as const satisfies Record<Classification, string>;

function RequirementsList({ detail, names }: { detail: OpportunityDetail; names: Map<string, string> }) {
  const r = detail.requirements;
  if (!r) return null;
  return (
    <Card title="What the description says" hint={`Aimed at ${humanize(r.targetLevel).toLowerCase()} level. ${r.targetLevelReason.replace(/\.$/, '')}. Version ${r.version}, ${new Date(r.analysedAt).toLocaleDateString()}.`}>
      <ul className="-my-3 divide-y">
        {requirementRows(r.requirements).map((row) => (
          <li key={`${row.line}/${row.classification}/${row.text}`} className="flex flex-wrap items-start gap-x-4 gap-y-1.5 py-3 text-[13px] leading-relaxed">
            <Badge tone={CLASS_TONE[row.classification]} className="w-24 shrink-0 justify-center">{CLASSIFICATIONS[row.classification]}</Badge>
            <span className="min-w-0 flex-1 basis-64">“{row.text}”{row.line === 0 && <span className="text-ink-3"> (job title)</span>}</span>
            <span className="text-xs text-ink-2 sm:max-w-64 sm:text-right">{row.competencyIds.map((c) => names.get(c) ?? c).join(', ') || (row.category === 'COMPETENCY' ? 'Not recognised' : humanize(row.category))}</span>
          </li>
        ))}
      </ul>
      <details className="mt-5"><summary className="text-link w-fit text-[13px]">The whole description</summary><p className="mt-2 max-h-96 overflow-y-auto whitespace-pre-line text-[13px] leading-relaxed text-ink-2">{detail.jobDescription}</p></details>
    </Card>
  );
}

/** Everything about one job: what it needs, what was shown, and what to do next */
export default function OpportunityWorkspace({ userId, jobId, tab, onTab, onInterview, onProjects, onClose }: {
  userId: string; jobId: string; tab: string; onTab: (tab: string) => void; onInterview: (id: string) => void; onProjects: () => void; onClose: () => void;
}) {
  const base = `/opportunities/${jobId}`;
  const { data: detail, failed, status, reload, setData } = usePlacement<OpportunityDetail>(base, userId);
  const analysed = Boolean(detail?.requirements);
  const { data: competencies, failed: mapFailed, reload: reloadMap } = usePlacement<Competency[]>(analysed ? `${base}/competencies` : null, userId);
  const { data: readiness, reload: reloadReadiness } = usePlacement<ReadinessDetail>(analysed ? `${base}/readiness` : null, userId);
  const { data: interviews, failed: listFailed, reload: reloadList } = usePlacement<InterviewSummary[]>(`${base}/interviews`, userId);
  const [dialog, setDialog] = useState<'edit' | 'delete' | 'start' | null>(null);
  const [busy, setBusy] = useState<'analyse' | 'start' | 'delete' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const headers = { 'X-User-Id': userId };

  const run = async (kind: 'analyse' | 'start' | 'delete', action: () => Promise<void>, fallback: string) => {
    if (busy) return;
    setBusy(kind);
    setError(null);
    try {
      await action();
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, fallback));
    } finally {
      setBusy(null);
    }
  };
  const analyse = (force: boolean) => run('analyse', async () => {
    const { data } = await axios.post<OpportunityDetail>(`${API}${base}/analyse`, null, { headers, params: { force } });
    setData(data);
    reloadMap();
    reloadReadiness();
  }, 'The description could not be analysed. Please try again.');
  const start = (options: StartOptions) => run('start', async () => {
    const { data } = await axios.post<Interview>(`${API}${base}/interviews`, options, { headers });
    onInterview(data.id);
  }, 'The interview could not be started. Please try again.');
  const remove = () => run('delete', async () => {
    await axios.delete(`${API}${base}`, { headers });
    onClose();
  }, 'The job could not be deleted. Please try again.');

  const back = <button type="button" onClick={onClose} className="btn-ghost btn-sm !px-2"><ArrowLeft className="h-4 w-4" /> Jobs</button>;
  if (failed && !detail) return status === 404 || status === 403 || status === 400
    ? <div className="space-y-4">{back}<EmptyState icon={FileSearch} title="This job does not exist">It may have been deleted, or it belongs to another learner.</EmptyState></div>
    : <LoadError what="This job" onRetry={reload} />;
  if (!detail) return <Skeleton rows={3} className="h-32" />;

  const o = detail.opportunity;
  const names = new Map((competencies ?? []).map((c) => [c.id, c.name]));
  const shownTab = TABS.some(([t]) => t === tab) ? tab : 'overview';
  return (
    <div className="space-y-6">
      <header className="space-y-4">
        {back}
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="min-w-0">
            <h2 className="text-xl font-semibold tracking-tight">{o.title}</h2>
            <p className="mt-1 text-[13px] text-ink-2">{[o.company, daysText(o.daysLeft)].filter(Boolean).join(' · ')}{detail.jobUrl && <> · <a href={detail.jobUrl} target="_blank" rel="noreferrer noopener" className="text-link">Posting</a></>}</p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <button type="button" onClick={() => setDialog('edit')} className="btn-ghost btn-icon" aria-label="Change this job"><Pencil className="h-4 w-4" /></button>
            <button type="button" onClick={() => setDialog('delete')} className="btn-ghost btn-icon" aria-label="Delete this job"><Trash2 className="h-4 w-4" /></button>
            {o.openInterviewId ? <button type="button" onClick={() => onInterview(o.openInterviewId as string)} className="btn-primary"><Play className="h-4 w-4" /> Continue the interview</button>
              : analysed && <button type="button" onClick={() => { setError(null); setDialog('start'); }} disabled={!competencies} className="btn-primary"><Play className="h-4 w-4" /> Start an interview</button>}
          </div>
        </div>
        {analysed && <nav aria-label="Parts of this job" className="flex gap-1 overflow-x-auto">{TABS.map(([t, label]) => <button key={t} type="button" aria-current={shownTab === t ? 'page' : undefined} onClick={() => onTab(t)} className={`h-[34px] px-3 text-[13px] ${navItem(shownTab === t)}`}>{label}</button>)}</nav>}
      </header>

      {error && dialog !== 'start' && <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>}
      {analysed && detail.stale && (
        <Notice tone="warn" icon={CircleAlert}><div className="flex flex-wrap items-center justify-between gap-3"><span>The description changed since it was analysed.</span><button type="button" onClick={() => analyse(false)} disabled={busy !== null} className="btn-secondary btn-sm">{busy === 'analyse' && <Spinner />}Analyse again</button></div></Notice>
      )}
      {!analysed ? (
        <EmptyState icon={FileSearch} title="This description has not been analysed yet" action={<button type="button" onClick={() => analyse(false)} disabled={busy !== null} className="btn-primary">{busy === 'analyse' && <Spinner />}{busy === 'analyse' ? 'Reading the description' : 'Analyse it'}</button>}>
          The analysis finds what the job requires, and what of it your material and your interviews already cover.
        </EmptyState>
      ) : shownTab === 'plan' ? <PlanPanel userId={userId} jobId={jobId} busy={busy === 'start'} onStart={start} onChanged={reload} />
        : shownTab === 'progress' ? <AnalyticsPanel userId={userId} jobId={jobId} />
        : shownTab === 'interviews' ? (
          listFailed && !interviews ? <LoadError what="Your interviews" onRetry={reloadList} /> : !interviews ? <Skeleton rows={3} /> : interviews.length === 0 ? (
            <EmptyState icon={History} title="No interview for this job yet" action={<button type="button" onClick={() => setDialog('start')} disabled={!competencies} className="btn-primary">Start an interview</button>}>It adapts to your answers: it asks for what is missing, and gets harder when you do well.</EmptyState>
          ) : (
            <Card title={<>Interviews <Count>{interviews.length}</Count></>}>
              <ul className="-my-3 divide-y">
                {interviews.map((i) => (
                  <li key={i.id} className="flex flex-wrap items-center gap-x-4 gap-y-2 py-3 text-[13px]">
                    <span className="min-w-0 flex-1 basis-48"><span className="font-medium">{i.modeLabel}</span><span className="block text-xs text-ink-3">{new Date(i.startedAt).toLocaleString()}, {plural(i.questions, 'answer')}</span></span>
                    {i.status === 'ACTIVE' ? <Badge tone="accent">Open</Badge> : i.status === 'ABANDONED' ? <Badge>Not answered</Badge> : <span className="mono-metric text-xs text-ink-2">{i.scorePct == null ? 'Not judged' : `${i.scorePct}% shown`}</span>}
                    <button type="button" onClick={() => onInterview(i.id)} className="btn-secondary btn-sm">{i.status === 'ACTIVE' ? 'Continue' : 'Evaluation'}</button>
                  </li>
                ))}
              </ul>
            </Card>
          )
        ) : shownTab === 'requirements' ? (
          <div className="space-y-6">
            <RequirementsList detail={detail} names={names} />
            <div className="flex flex-wrap items-center justify-between gap-3 text-[13px] text-ink-2">
              <span>After adding material, analyse again so that new concepts are connected.</span>
              <button type="button" onClick={() => analyse(true)} disabled={busy !== null} className="btn-secondary btn-sm">{busy === 'analyse' ? <Spinner /> : <RefreshCw className="h-3.5 w-3.5" />} Analyse again</button>
            </div>
          </div>
        ) : (
          <div className="space-y-6">
            <div className="grid items-start gap-6 lg:grid-cols-12">
              <Card title="Readiness for this job" className="lg:col-span-7">
                {!readiness ? <Skeleton rows={3} /> : (
                  <>
                    <ReadinessSummary readiness={readiness.readiness} />
                    <ul className="mt-4 space-y-2.5">
                      {readiness.dimensions.map((d) => (
                        <li key={d.dimension} className="grid items-center gap-x-4 gap-y-1 text-[13px] sm:grid-cols-[13rem_1fr_auto]">
                          <span className="text-ink-2">{d.label}</span>
                          <Meter label={d.label} total={d.demonstrated + d.developing + d.unknown} parts={[{ value: d.demonstrated, tone: 'ok', label: 'Demonstrated' }, { value: d.developing, tone: 'warn', label: 'Developing' }]} />
                          <span className="mono-metric text-xs text-ink-3 sm:w-24 sm:text-right">{d.unknown === d.demonstrated + d.developing + d.unknown ? 'not known' : `${d.demonstrated} of ${d.demonstrated + d.developing + d.unknown}`}</span>
                        </li>
                      ))}
                    </ul>
                    <p className="mt-3 text-xs leading-relaxed text-ink-3">Over the competencies that the job requires. Green: demonstrated. Amber: developing. {readiness.note}</p>
                  </>
                )}
              </Card>
              <Card icon={ListChecks} title="Next step" variant="featured" className="lg:col-span-5" action={<button type="button" className="text-link text-[13px]" onClick={() => onTab('plan')}>Whole plan</button>}>
                {o.next ? <div className="-my-4"><ActivityItem activity={o.next} busy={busy === 'start'} onStart={start} /></div> : <p className="text-[13px] text-ink-2">Nothing is planned at the moment.</p>}
                {o.next?.conceptId && <p className="mt-4 text-xs text-ink-3">See where it stands in the <Link to={`/learn?concept=${encodeURIComponent(o.next.conceptId)}`} className="text-link">learning path</Link>.</p>}
              </Card>
            </div>
            {mapFailed && !competencies ? <LoadError what="The competencies" onRetry={reloadMap} /> : !competencies ? <Skeleton rows={4} /> : <CompetencyMap competencies={competencies} userId={userId} />}
          </div>
        )}

      {dialog === 'edit' && <OpportunityModal userId={userId} job={detail} onClose={() => setDialog(null)} onSaved={(saved) => { setDialog(null); setData(saved); reloadMap(); reloadReadiness(); }} />}
      {dialog === 'start' && competencies && <StartInterviewModal userId={userId} competencies={competencies} busy={busy === 'start'} error={error} onStart={start} onProjects={onProjects} onClose={() => { setDialog(null); setError(null); }} />}
      {dialog === 'delete' && <ConfirmModal title={`Delete ${o.title}?`} confirmLabel="Delete" busy={busy === 'delete'} onConfirm={remove} onCancel={() => setDialog(null)} message="Its analysis, plan, interviews and the evidence from them are deleted for good. What you have learned stays in your knowledge graph." />}
    </div>
  );
}
