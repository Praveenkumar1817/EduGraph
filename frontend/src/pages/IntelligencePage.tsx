import React, { useEffect, useRef, useState } from 'react';
import axios from 'axios';
import FeynmanPanel from '../components/FeynmanPanel';
import MisconceptionPanel from '../components/MisconceptionPanel';
import StudyDrawer, { type StudyTarget } from '../components/StudyDrawer';
import WorkflowPlan from '../components/WorkflowPlan';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { HeaderActions, useGlobalLearner } from '../components/shell';
import { learnerHeaders } from '../auth';
import {
  Badge, Card, Count, EmptyState, humanize, Labeled, LoadError, Meter, Modal, Notice, Page, reasonOf, Skeleton, Spinner, StatusBadge, toneOf,
} from '../components/kit';
import { BookOpen, CircleAlert, ClipboardCheck, ExternalLink, Play, Plus, RefreshCw, Sparkles, Target } from 'lucide-react';

const KNOWLEDGE_STATES = [
  { key: 'MASTERED', label: 'Mastered', bar: 'bg-ok' },
  { key: 'DEVELOPING', label: 'Developing', bar: 'bg-warn' },
  { key: 'NEEDS_ATTENTION', label: 'Needs attention', bar: 'bg-warn' },
  { key: 'AT_RISK', label: 'At risk', bar: 'bg-risk' },
  { key: 'INSUFFICIENT_EVIDENCE', label: 'Not enough evidence', bar: 'bg-none-bar' },
];

/** A list of past records in a card */
function HistoryCard({ title, items, empty, render }: { title: string; items: any[]; empty: string; render: (item: any) => React.ReactNode }) {
  return (
    <Card title={<>{title} <Count>{items.length}</Count></>}>
      {items.length === 0 ? <p className="text-[13px] text-ink-2">{empty}</p>
        : <ul className="-my-2.5 max-h-80 divide-y overflow-y-auto text-[13px] leading-relaxed">{items.slice(0, 6).map(render)}</ul>}
    </Card>
  );
}

export default function IntelligencePage() {
  const [userId] = useGlobalLearner();
  const [context, setContext] = useState<any>(null);
  const [strategy, setStrategy] = useState<any>(null);
  const [workflows, setWorkflows] = useState<any[]>([]);
  const [interventions, setInterventions] = useState<any[]>([]);
  const [memories, setMemories] = useState<any[]>([]);
  const [diagnoses, setDiagnoses] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);

  // New Goal Workflow form
  const [goalTitle, setGoalTitle] = useState('Prepare for DBMS Examination');
  const [goalDomain, setGoalDomain] = useState('DBMS');
  const [dailyMinutes, setDailyMinutes] = useState(120);
  const [horizonDays, setHorizonDays] = useState(7);
  const [targetConceptIds, setTargetConceptIds] = useState<string[]>([]);
  const [submitting, setSubmitting] = useState(false);
  const [creatingGoal, setCreatingGoal] = useState(false);

  // Active intervention session
  const [activeSession, setActiveSession] = useState<any>(null);
  const [activeWorkflowId, setActiveWorkflowId] = useState<string | null>(null);
  const [quizAnswers, setQuizAnswers] = useState<Record<number, number>>({});
  const [lastEvaluation, setLastEvaluation] = useState<any>(null);
  const [explaining, setExplaining] = useState(false);
  const [loadFailed, setLoadFailed] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  const [starting, setStarting] = useState(false);
  const [studyTarget, setStudyTarget] = useState<StudyTarget | null>(null);
  const sessionRef = useRef<HTMLDivElement>(null);
  const sessionId = activeSession?.intervention?.id;

  const headers = learnerHeaders(userId);
  // An answer can arrive after the learner was switched, and must not show one learner's data to another
  const currentUser = useRef(userId);

  const loadAll = async (targetUser = currentUser.current) => {
    const reqHeaders = learnerHeaders(targetUser);
    setLoading(true);
    try {
      const [ctxRes, stratRes, wfRes, intRes, memRes, diagRes] = await Promise.all([
        axios.get('/api/intelligence/context', { headers: reqHeaders }),
        axios.get('/api/intelligence/strategy', { headers: reqHeaders }),
        axios.get('/api/intelligence/workflows', { headers: reqHeaders }),
        axios.get('/api/intelligence/interventions', { headers: reqHeaders }),
        axios.get('/api/intelligence/memory', { headers: reqHeaders }),
        axios.get('/api/intelligence/diagnoses', { headers: reqHeaders })
      ]);
      if (currentUser.current !== targetUser) return;
      setContext(ctxRes.data);
      setStrategy(stratRes.data);
      setWorkflows(wfRes.data || []);
      setInterventions(intRes.data || []);
      setMemories(memRes.data || []);
      setDiagnoses(diagRes.data || []);
      setLoadFailed(false);
    } catch (err) {
      console.error(err);
      if (currentUser.current === targetUser) setLoadFailed(true);
    } finally {
      if (currentUser.current === targetUser) setLoading(false);
    }
  };

  useEffect(() => {
    currentUser.current = userId;
    setContext(null);
    setStrategy(null);
    setWorkflows([]);
    setInterventions([]);
    setMemories([]);
    setDiagnoses([]);
    setActiveSession(null);
    setActiveWorkflowId(null);
    setLastEvaluation(null);
    setTargetConceptIds([]);
    loadAll(userId);
  }, [userId]);

  useEffect(() => {
    setExplaining(false);
    if (sessionId) sessionRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }, [sessionId]);

  const handleStartWorkflow = async (e: React.FormEvent) => {
    e.preventDefault();
    setSubmitting(true);
    setActionError(null);
    try {
      const targetDate = new Date(Date.now() + horizonDays * 86400000).toISOString().slice(0, 10);
      await axios.post('/api/intelligence/workflows/start', {
        title: goalTitle,
        targetDomain: goalDomain,
        dailyStudyMinutes: dailyMinutes,
        targetDate,
        ...(targetConceptIds.length > 0 ? { targetConceptIds } : {})
      }, { headers });
      setCreatingGoal(false);
      setTargetConceptIds([]);
      await loadAll();
    } catch (err) {
      console.error(err);
      setActionError(reasonOf(err, 'The plan could not be made. Please try again.'));
    } finally {
      setSubmitting(false);
    }
  };

  const handleApproveWorkflow = async (wfId: string) => {
    setActionError(null);
    try {
      const res = await axios.post(`/api/intelligence/workflows/${wfId}/approve`, {}, { headers });
      if (res.data?.activeSession) {
        setActiveSession(res.data.activeSession);
        setActiveWorkflowId(wfId);
        setQuizAnswers({});
        setLastEvaluation(null);
      }
      await loadAll();
    } catch (err) {
      console.error(err);
      setActionError(reasonOf(err, 'The plan could not be changed. Please try again.'));
    }
  };

  const handleWorkflowControl = async (wfId: string, action: string) => {
    setActionError(null);
    try {
      const res = await axios.post(`/api/intelligence/workflows/${wfId}/${action}`, {}, { headers });
      if (res.data?.activeSession) {
        setActiveSession(res.data.activeSession);
        setActiveWorkflowId(wfId);
        setQuizAnswers({});
      }
      await loadAll();
    } catch (err) {
      console.error(err);
      setActionError(reasonOf(err, 'The plan could not be changed. Please try again.'));
    }
  };

  const handleReplanGoal = async (goalId: string) => {
    setActionError(null);
    try {
      await axios.post(`/api/intelligence/goals/${goalId}/replan`, { reason: 'User requested incremental replan' }, { headers });
      await loadAll();
    } catch (err) {
      console.error(err);
      setActionError(reasonOf(err, 'The plan could not be changed. Please try again.'));
    }
  };

  const handleExecuteStrategyAction = async (bestAction: any) => {
    if (!bestAction) return;
    setStarting(true);
    setActionError(null);
    try {
      const res = await axios.post('/api/intelligence/interventions/execute', {
        conceptId: bestAction.conceptId,
        interventionType: bestAction.selectedAction
      }, { headers });
      if (currentUser.current !== userId) return;
      setActiveSession(res.data);
      setActiveWorkflowId(null);
      setQuizAnswers({});
      setLastEvaluation(null);
      await loadAll();
    } catch (err) {
      console.error(err);
      setActionError(reasonOf(err, 'The session could not be started. Please try again.'));
    } finally {
      setStarting(false);
    }
  };

  const handleSubmitSessionAssessment = async () => {
    if (!activeSession?.intervention) return;
    const questions = activeSession.assessment?.questions || [];
    if (questions.length === 0) {
      setActionError('This session has no assessment questions yet. Complete the explanation check above to provide genuine evidence.');
      return;
    }
    const unanswered = questions.some((_: any, idx: number) => typeof quizAnswers[idx] !== 'number');
    if (unanswered) {
      setActionError('Answer every question before submitting your understanding check.');
      return;
    }
    const result = { answers: questions.map((_: any, idx: number) => quizAnswers[idx]) };

    setActionError(null);
    try {
      if (activeWorkflowId) {
        const res = await axios.post(`/api/intelligence/workflows/${activeWorkflowId}/assess`, {
          interventionId: activeSession.intervention.id,
          ...result
        }, { headers });
        setLastEvaluation(res.data?.lastEvaluation || null);
        setActiveSession(res.data?.activeSession || null);
      } else {
        const res = await axios.post(`/api/intelligence/interventions/${activeSession.intervention.id}/evaluate`, result, { headers });
        setLastEvaluation(res.data);
        setActiveSession(null);
      }
      setQuizAnswers({});
      await loadAll();
    } catch (err) {
      console.error(err);
      setActionError(reasonOf(err, 'Your answers could not be evaluated. They are still here; please try again.'));
    }
  };

  const stateCounts = context?.stateCounts || {};
  const bestAction = strategy?.bestAction;

  // "Start Session" on another page leads here. The request is taken out of the history, so that going back does not repeat it.
  const location = useLocation();
  const navigate = useNavigate();
  const requested = (location.state as { startSession?: { conceptId: string } } | null)?.startSession;
  const handled = useRef<unknown>(null);
  useEffect(() => {
    if (!requested || handled.current === requested) return;
    handled.current = requested;
    navigate('.', { replace: true, state: null });
    handleExecuteStrategyAction({ conceptId: requested.conceptId, selectedAction: 'TARGETED_EXPLANATION' });
  }, [requested]);

  const session = activeSession?.intervention;
  const questions: any[] = activeSession?.assessment?.questions || [];
  const goalOf = (id: string) => (context?.goals || []).find((g: any) => g.id === id);
  const reasons = bestAction && [
    ['Why this action', bestAction.whyThisAction], ['Why now', bestAction.whyNow],
    ['Evidence', bestAction.supportingEvidence], ['What it brings', bestAction.expectedBenefit],
  ];

  return (
    <Page>
      <HeaderActions>
        <button onClick={() => loadAll()} aria-label="Refresh" title="Refresh" className="btn-secondary btn-icon max-sm:hidden"><RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} /></button>
        <button onClick={() => { setActionError(null); setCreatingGoal(true); }} aria-label="New goal" className="btn-primary"><Plus className="h-4 w-4" /><span className="max-sm:hidden">New goal</span></button>
      </HeaderActions>

      <div className="flex gap-2 sm:hidden">
        <button onClick={() => loadAll()} aria-label="Refresh" className="btn-secondary btn-icon"><RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} /></button>
      </div>

      {loadFailed && <LoadError what="Your learning state" onRetry={() => loadAll()} />}
      {actionError && !creatingGoal && <Notice tone="risk" icon={CircleAlert} role="alert">{actionError}</Notice>}
      {starting && <Notice tone="accent" role="status"><span className="flex items-center gap-2"><Spinner /> Preparing your session from your material</span></Notice>}

      {/* Active learning session, and what came of the last one */}
      {(activeSession || lastEvaluation) && (
        <div ref={sessionRef} className="scroll-mt-6 space-y-6">
          {lastEvaluation?.outcome && (
            <Notice tone={toneOf(lastEvaluation.outcome.outcomeStatus)} icon={ClipboardCheck} title={humanize(lastEvaluation.outcome.outcomeStatus)}>{lastEvaluation.outcome.evaluationSummary}</Notice>
          )}

          {session && (
            <section aria-label="Active session" className="card-surface mx-auto max-w-3xl space-y-5 p-5 sm:p-8">
              <div>
                <Badge tone="accent">{humanize(session.interventionType)}</Badge>
                <h2 className="mt-3 text-xl font-semibold tracking-tight">{session.conceptName}</h2>
                <p className="mt-1 text-sm leading-relaxed text-ink-2">{session.objective}</p>
              </div>

              {/* Both show sentences of the material, which would defeat explaining from memory */}
              {explaining && <p className="text-[13px] text-ink-3">The reference and the questions are hidden while you write from memory.</p>}
              {!explaining && (
                <div className="space-y-4">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <h3 className="label-text">What to study &amp; sources</h3>
                    <button
                      type="button"
                      onClick={() => setStudyTarget({ conceptId: session.conceptId, title: session.conceptName })}
                      className="btn-secondary btn-sm"
                    >
                      <BookOpen className="h-3.5 w-3.5" /> Open full study guide &amp; add sources
                    </button>
                  </div>

                  {activeSession.explanation && (
                    <p className="prose-answer whitespace-pre-line">{activeSession.explanation}</p>
                  )}

                  {activeSession.studyGuide?.keyTakeaways?.length > 0 && (
                    <div className="rounded-xl border bg-subtle/40 p-3.5 text-[13px]">
                      <div className="font-semibold text-ink">Key points to understand</div>
                      <ul className="mt-1.5 list-disc space-y-1 pl-5 text-ink-2">
                        {activeSession.studyGuide.keyTakeaways.map((k: string, idx: number) => <li key={idx}>{k}</li>)}
                      </ul>
                    </div>
                  )}

                  {activeSession.studyGuide?.prerequisites?.filter((p: any) => p.needsWork).length > 0 && (
                    <div className="flex flex-wrap items-center gap-2 text-xs text-ink-2">
                      <span className="font-medium text-ink">Foundations to review first:</span>
                      {activeSession.studyGuide.prerequisites.filter((p: any) => p.needsWork).map((p: any) => (
                        <button
                          key={p.id}
                          type="button"
                          onClick={() => setStudyTarget({ conceptId: p.id, title: p.name, domain: p.domain })}
                          className="badge-pill border-warn-line bg-warn-tint text-warn hover:border-accent"
                        >
                          {p.name} ({p.masteryPct}%)
                        </button>
                      ))}
                    </div>
                  )}

                  {activeSession.studyGuide?.sources?.length > 0 ? (
                    <div className="space-y-2">
                      <div className="text-xs font-medium text-ink-3">Grounded in your documents:</div>
                      <div className="grid gap-2.5 sm:grid-cols-2">
                        {activeSession.studyGuide.sources.slice(0, 4).map((src: any, i: number) => (
                          <div key={src.resourceId || i} className="rounded-lg border p-3 text-xs">
                            <div className="flex items-center justify-between gap-2 font-semibold text-ink">
                              <span className="truncate">{src.resourceTitle}</span>
                              {src.resourceId && (
                                <Link
                                  to={`/resources/${encodeURIComponent(src.resourceId)}?page=${src.passages?.[0]?.pageNumber || 1}`}
                                  className="text-link shrink-0"
                                >
                                  p. {src.passages?.[0]?.pageNumber || 1} <ExternalLink className="inline h-3 w-3" />
                                </Link>
                              )}
                            </div>
                            {src.passages?.[0]?.content && (
                              <p className="mt-1.5 line-clamp-4 leading-relaxed text-ink-2">{src.passages[0].content}</p>
                            )}
                          </div>
                        ))}
                      </div>
                    </div>
                  ) : (
                    <p className="text-xs text-ink-2">
                      No uploaded document covers <strong>{session.conceptName}</strong> yet — click <strong>Open full study guide &amp; add sources</strong> to pull open reading material or paste notes.
                    </p>
                  )}
                </div>
              )}

              <FeynmanPanel
                key={sessionId}
                sessionId={sessionId}
                conceptId={session.conceptId}
                conceptName={session.conceptName}
                headers={headers}
                referenceShown={!explaining}
                onWritingChange={setExplaining}
                onEvaluated={() => loadAll()}
              />

              {!explaining && questions.length > 0 && (
                <div className="space-y-6 border-t pt-5">
                  <h3 className="text-[15px] font-semibold tracking-tight">Check your understanding</h3>
                  {questions.map((q: any, qIdx: number) => (
                    <div key={qIdx} role="group" aria-label={`Question ${qIdx + 1}`} className="space-y-2.5">
                      <p className="text-sm font-medium leading-relaxed">{qIdx + 1}. {q.question}</p>
                      <div className="grid gap-2 sm:grid-cols-2">
                        {(q.options || []).map((opt: string, oIdx: number) => (
                          <button
                            key={oIdx} type="button" aria-pressed={quizAnswers[qIdx] === oIdx}
                            onClick={() => setQuizAnswers((prev) => ({ ...prev, [qIdx]: oIdx }))}
                            className={`choice ${quizAnswers[qIdx] === oIdx ? 'choice-picked' : ''}`}
                          >
                            {opt}
                          </button>
                        ))}
                      </div>
                    </div>
                  ))}
                </div>
              )}

              {!explaining && (
                questions.length > 0 ? (
                  <div className="flex flex-wrap items-center gap-3">
                    <button onClick={handleSubmitSessionAssessment} className="btn-primary">Submit my answers</button>
                    <span className="text-[13px] tabular-nums text-ink-2">{Object.keys(quizAnswers).length} of {questions.length} answered</span>
                  </div>
                ) : (
                  <p className="text-[13px] text-ink-2">No quiz questions are available for this session. Use the explanation check above to assess your understanding.</p>
                )
              )}
            </section>
          )}
        </div>
      )}

      {loading && !context ? <Skeleton rows={3} className="h-36" /> : (
        <>
          {/* Best next action, with the reasons for it */}
          {bestAction && (
            <Card
              icon={Sparkles} title="Recommended next action"
              action={<button onClick={() => handleExecuteStrategyAction(bestAction)} disabled={starting} className={session ? 'btn-secondary' : 'btn-primary'}><Play className="h-4 w-4" /> Start Session</button>}
            >
              <div className="flex flex-wrap items-center gap-x-3 gap-y-1.5">
                <span className="text-xl font-semibold tracking-tight">{bestAction.conceptName}</span>
                <Badge tone="accent">{humanize(bestAction.selectedAction)}</Badge>
                <span className="text-[13px] text-ink-3">{bestAction.domain}, about <span className="tabular-nums">{bestAction.estimatedMinutes}</span> min</span>
              </div>
              <dl className="mt-5 grid gap-x-6 gap-y-4 sm:grid-cols-2 lg:grid-cols-4">
                {reasons.map(([label, text]: string[]) => (
                  <div key={label}><dt className="label-text">{label}</dt><dd className="mt-1 text-[13px] leading-relaxed">{text}</dd></div>
                ))}
              </dl>
            </Card>
          )}

          {/* What is known about the concepts */}
          {context && (
            <Card title="Knowledge state">
              <Meter
                thick label="Concepts by knowledge state"
                total={KNOWLEDGE_STATES.reduce((sum, s) => sum + (stateCounts[s.key] ?? 0), 0)}
                parts={KNOWLEDGE_STATES.map((s) => ({ value: stateCounts[s.key] ?? 0, tone: toneOf(s.key), label: s.label }))}
              />
              <dl className="mt-4 grid grid-cols-2 gap-4 sm:grid-cols-5">
                {KNOWLEDGE_STATES.map((s) => (
                  <div key={s.key} className="flex flex-col-reverse justify-end">
                    <dt className="flex items-center gap-1.5 text-xs text-ink-2"><span className={`h-2 w-2 shrink-0 rounded-full ${s.bar}`} /> {s.label}</dt>
                    <dd className="text-2xl font-semibold tabular-nums tracking-tight">{stateCounts[s.key] ?? 0}</dd>
                  </div>
                ))}
              </dl>
            </Card>
          )}

          <Card icon={Target} title={<>Goals and plans <Count>{workflows.length}</Count></>}>
            {workflows.length === 0 ? (
              <EmptyState icon={Target} title="No goal yet" action={<button onClick={() => setCreatingGoal(true)} className="btn-primary"><Plus className="h-4 w-4" /> New goal</button>}>
                Say what you are preparing for and how much time you have. You get a day-by-day plan to approve before anything starts.
              </EmptyState>
            ) : (
              <div className="space-y-4">
                {workflows.map((w: any) => (
                  <WorkflowPlan
                    key={w.workflow.id} view={w} goal={goalOf(w.workflow.goalId)}
                    onApprove={() => handleApproveWorkflow(w.workflow.id)}
                    onReplan={() => handleReplanGoal(w.workflow.goalId)}
                    onControl={(action) => handleWorkflowControl(w.workflow.id, action)}
                    onStudy={(cid, cname) => setStudyTarget({ conceptId: cid, title: cname })}
                  />
                ))}
              </div>
            )}
          </Card>

          <MisconceptionPanel
            memories={memories}
            conceptName={(id) =>
              (context?.concepts || []).find((c: any) => c.id === id)?.name
              ?? interventions.find((row) => row.intervention.conceptId === id)?.intervention.conceptName
            }
            onRevisit={(conceptId) => handleExecuteStrategyAction({ conceptId, selectedAction: 'TARGETED_EXPLANATION' })}
          />

          <div className="grid items-start gap-6 lg:grid-cols-3">
            <HistoryCard title="Past sessions" items={interventions} empty="Your sessions will be listed here." render={(row) => (
              <li key={row.intervention.id} className="py-2.5">
                <div className="flex items-center justify-between gap-2"><span className="font-medium">{row.intervention.conceptName}</span><StatusBadge status={row.intervention.status} /></div>
                <div className="text-ink-2">{humanize(row.intervention.interventionType)}</div>
                {row.outcomes?.[0] && <p className="mt-1 text-ink-2">{row.outcomes[0].evaluationSummary}</p>}
              </li>
            )} />
            <HistoryCard title="Diagnoses" items={diagnoses} empty="Gaps that are found in a session will be listed here." render={(d) => (
              <li key={d.id} className="py-2.5">
                <div className="flex items-center justify-between gap-2"><span className="font-medium">{d.conceptName}</span><StatusBadge status={d.severity} /></div>
                <p className="text-ink-2">{d.diagnosisMessage}</p>
                {d.conceptId && (
                  <button
                    type="button"
                    onClick={() => setStudyTarget({ conceptId: d.conceptId, title: d.conceptName })}
                    className="text-link mt-1 text-xs font-medium"
                  >
                    Study {d.conceptName} &amp; sources →
                  </button>
                )}
              </li>
            )} />
            <HistoryCard title="Learning memory" items={memories} empty="What works for you is remembered here over time." render={(m) => (
              <li key={m.id} className="py-2.5">
                <div className="flex items-center justify-between gap-2">
                  <span className="font-medium">{humanize(m.memoryType)}</span>
                  <span className="mono-metric text-xs text-ink-3" title={`Seen ${m.evidenceCount} times`}>{Math.round(m.confidence * 100)}% · {m.evidenceCount}×</span>
                </div>
                <p className="text-ink-2">{m.summary}</p>
              </li>
            )} />
          </div>
        </>
      )}

      {creatingGoal && (
        <Modal title="New goal" onClose={() => setCreatingGoal(false)}>
          <form onSubmit={handleStartWorkflow} className="space-y-4">
            <Labeled label="What are you preparing for?">
              <input type="text" required value={goalTitle} onChange={(e) => setGoalTitle(e.target.value)} className="field" />
            </Labeled>
            <div className="grid grid-cols-2 gap-4">
              <Labeled label="Subject (or ALL)">
                <input type="text" value={goalDomain} onChange={(e) => setGoalDomain(e.target.value)} placeholder="DBMS or ALL" className="field" />
              </Labeled>
              <Labeled label="Days until then">
                <input type="number" min={1} max={30} value={horizonDays} onChange={(e) => setHorizonDays(Number(e.target.value))} className="field tabular-nums" />
              </Labeled>
            </div>
            <Labeled label="Study time per day" value={`${dailyMinutes} min`}>
              <input type="range" min={30} max={240} step={15} value={dailyMinutes} onChange={(e) => setDailyMinutes(Number(e.target.value))} className="block w-full" />
            </Labeled>
            {(context?.concepts?.length ?? 0) > 0 && (
              <Labeled label={`Target concepts (optional${targetConceptIds.length > 0 ? `, ${targetConceptIds.length} selected` : ''})`}>
                <div className="max-h-36 space-y-1 overflow-y-auto rounded-lg border bg-subtle p-2.5 text-[13px]">
                  {(context.concepts as any[])
                    .filter((c) => goalDomain.trim().toUpperCase() === 'ALL' || !goalDomain.trim() || String(c.domain || '').toLowerCase().includes(goalDomain.trim().toLowerCase()))
                    .map((c) => {
                      const checked = targetConceptIds.includes(c.id);
                      return (
                        <label key={c.id} className="flex cursor-pointer items-center gap-2 rounded px-1.5 py-1 hover:bg-surface">
                          <input
                            type="checkbox"
                            checked={checked}
                            onChange={() => setTargetConceptIds((prev) => checked ? prev.filter((id) => id !== c.id) : [...prev, c.id])}
                            className="h-3.5 w-3.5"
                          />
                          <span className="min-w-0 flex-1 truncate">{c.name}</span>
                          {c.domain && <span className="text-xs text-ink-3">{c.domain}</span>}
                        </label>
                      );
                    })}
                </div>
              </Labeled>
            )}
            {actionError && <Notice tone="risk" role="alert">{actionError}</Notice>}
            <div className="flex justify-end gap-2 pt-2">
              <button type="button" onClick={() => setCreatingGoal(false)} className="btn-ghost">Cancel</button>
              <button type="submit" disabled={submitting} className="btn-primary">{submitting && <Spinner />}{submitting ? 'Making your plan' : 'Make my plan'}</button>
            </div>
          </form>
        </Modal>
      )}

      {studyTarget && (
        <StudyDrawer
          target={studyTarget}
          onClose={() => setStudyTarget(null)}
          onMaterialAdded={loadAll}
        />
      )}
    </Page>
  );
}
