import React, { useEffect, useRef, useState } from 'react';
import axios from 'axios';
import FeynmanPanel from '../components/FeynmanPanel';
import MisconceptionPanel from '../components/MisconceptionPanel';
import {
  Brain,
  Target,
  Play,
  CheckCircle2,
  RefreshCw,
  Pause,
  XCircle,
  Sparkles,
  History,
  Database,
  AlertTriangle
} from 'lucide-react';

export default function IntelligencePage() {
  const [userId, setUserId] = useState<string>('default-user');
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
  const [submitting, setSubmitting] = useState(false);

  // Active intervention session
  const [activeSession, setActiveSession] = useState<any>(null);
  const [activeWorkflowId, setActiveWorkflowId] = useState<string | null>(null);
  const [quizAnswers, setQuizAnswers] = useState<Record<number, number>>({});
  const [lastEvaluation, setLastEvaluation] = useState<any>(null);
  const [explaining, setExplaining] = useState(false);
  const sessionRef = useRef<HTMLDivElement>(null);
  const sessionId = activeSession?.intervention?.id;

  const headers = { 'X-User-Id': userId };
  // An answer can arrive after the learner was switched, and must not show one learner's data to another
  const currentUser = useRef(userId);

  const loadAll = async () => {
    setLoading(true);
    try {
      const [ctxRes, stratRes, wfRes, intRes, memRes, diagRes] = await Promise.all([
        axios.get('/api/intelligence/context', { headers }),
        axios.get('/api/intelligence/strategy', { headers }),
        axios.get('/api/intelligence/workflows', { headers }),
        axios.get('/api/intelligence/interventions', { headers }),
        axios.get('/api/intelligence/memory', { headers }),
        axios.get('/api/intelligence/diagnoses', { headers })
      ]);
      if (currentUser.current !== userId) return;
      setContext(ctxRes.data);
      setStrategy(stratRes.data);
      setWorkflows(wfRes.data || []);
      setInterventions(intRes.data || []);
      setMemories(memRes.data || []);
      setDiagnoses(diagRes.data || []);
    } catch (err) {
      console.error(err);
    } finally {
      if (currentUser.current === userId) setLoading(false);
    }
  };

  useEffect(() => {
    currentUser.current = userId;
    loadAll();
  }, [userId]);

  useEffect(() => {
    setExplaining(false);
    if (sessionId) sessionRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }, [sessionId]);

  const handleStartWorkflow = async (e: React.FormEvent) => {
    e.preventDefault();
    setSubmitting(true);
    try {
      const targetDate = new Date(Date.now() + horizonDays * 86400000).toISOString().slice(0, 10);
      await axios.post('/api/intelligence/workflows/start', {
        title: goalTitle,
        targetDomain: goalDomain,
        dailyStudyMinutes: dailyMinutes,
        targetDate
      }, { headers });
      await loadAll();
    } catch (err) {
      console.error(err);
    } finally {
      setSubmitting(false);
    }
  };

  const handleApproveWorkflow = async (wfId: string) => {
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
    }
  };

  const handleWorkflowControl = async (wfId: string, action: string) => {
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
    }
  };

  const handleReplanGoal = async (goalId: string) => {
    try {
      await axios.post(`/api/intelligence/goals/${goalId}/replan`, { reason: 'User requested incremental replan' }, { headers });
      await loadAll();
    } catch (err) {
      console.error(err);
    }
  };

  const handleExecuteStrategyAction = async (bestAction: any) => {
    if (!bestAction) return;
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
    }
  };

  const handleSubmitSessionAssessment = async () => {
    if (!activeSession?.intervention) return;
    const questions = activeSession.assessment?.questions || [];
    const result = questions.length > 0
      ? { answers: questions.map((_: any, idx: number) => quizAnswers[idx] ?? null) }
      : { score: 0.75 };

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
    }
  };

  const stateCounts = context?.stateCounts || {};
  const bestAction = strategy?.bestAction;

  return (
    <div className="p-6 md:p-8 h-full overflow-y-auto bg-slate-950 text-slate-200">
      <div className="max-w-7xl mx-auto space-y-6">
        {/* Header & Multi-User Switcher */}
        <div className="flex flex-col md:flex-row justify-between items-start md:items-center gap-4 border-b border-slate-800 pb-5">
          <div>
            <h1 className="text-2xl md:text-3xl font-bold text-white flex items-center gap-2.5">
              <Brain className="w-7 h-7 text-indigo-400" />
              Autonomous Learning Intelligence
            </h1>
            <p className="text-sm text-slate-400 mt-1">
              Closed-loop learning orchestration: Observe → Understand → Diagnose → Plan → Execute → Evaluate → Adapt.
            </p>
          </div>
          <div className="flex items-center gap-2">
            <select
              value={userId}
              onChange={(e) => {
                setUserId(e.target.value);
                setActiveSession(null); // it belongs to the previous learner
                setLastEvaluation(null);
              }}
              className="bg-slate-900 border border-slate-700 rounded-xl px-3 py-2 text-xs text-white"
            >
              <option value="default-user">Learner: default-user</option>
              <option value="student-a">Learner: student-a</option>
              <option value="student-b">Learner: student-b</option>
            </select>
            <button
              onClick={loadAll}
              className="p-2 rounded-xl bg-slate-900 border border-slate-700 text-slate-300 hover:text-white"
              title="Refresh intelligence state"
            >
              <RefreshCw className={`w-4 h-4 ${loading ? 'animate-spin' : ''}`} />
            </button>
          </div>
        </div>

        {/* Knowledge State Classification Strip */}
        <div className="grid grid-cols-2 sm:grid-cols-5 gap-3">
          {[
            { key: 'MASTERED', label: 'Mastered', cls: 'text-emerald-400 border-emerald-500/30 bg-emerald-950/20' },
            { key: 'DEVELOPING', label: 'Developing', cls: 'text-sky-400 border-sky-500/30 bg-sky-950/20' },
            { key: 'NEEDS_ATTENTION', label: 'Needs Attention', cls: 'text-amber-400 border-amber-500/30 bg-amber-950/20' },
            { key: 'AT_RISK', label: 'At Risk', cls: 'text-rose-400 border-rose-500/30 bg-rose-950/20' },
            { key: 'INSUFFICIENT_EVIDENCE', label: 'Insufficient Evidence', cls: 'text-slate-300 border-slate-700 bg-slate-900/50' }
          ].map((s) => (
            <div key={s.key} className={`rounded-xl border p-3.5 ${s.cls}`}>
              <div className="text-[11px] uppercase tracking-wider opacity-80">{s.label}</div>
              <div className="text-2xl font-bold mt-1">{stateCounts[s.key] ?? 0}</div>
            </div>
          ))}
        </div>

        {/* Best Next Action (Explainable Strategy Engine) */}
        {bestAction && (
          <div className="bg-gradient-to-br from-indigo-950/40 via-slate-900 to-slate-900 border border-indigo-500/35 rounded-2xl p-6 space-y-3">
            <div className="flex flex-col md:flex-row md:items-center justify-between gap-3">
              <div>
                <div className="text-xs font-bold uppercase tracking-wider text-indigo-300 flex items-center gap-1.5">
                  <Sparkles className="w-4 h-4 text-amber-400" />
                  Recommended Next Action • {bestAction.selectedAction.replaceAll('_', ' ')}
                </div>
                <h2 className="text-xl font-bold text-white mt-1">
                  {bestAction.conceptName} <span className="text-sm font-normal text-slate-400">({bestAction.domain} • ~{bestAction.estimatedMinutes}m)</span>
                </h2>
              </div>
              <button
                onClick={() => handleExecuteStrategyAction(bestAction)}
                className="px-5 py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 text-white text-sm font-semibold inline-flex items-center gap-2 shrink-0"
              >
                <Play className="w-4 h-4" /> Execute Intervention
              </button>
            </div>
            <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-3 text-xs pt-2">
              <div className="bg-slate-950/80 border border-slate-800 rounded-xl p-3">
                <div className="font-semibold text-indigo-300 mb-1">Why This Action?</div>
                <p className="text-slate-300">{bestAction.whyThisAction}</p>
              </div>
              <div className="bg-slate-950/80 border border-slate-800 rounded-xl p-3">
                <div className="font-semibold text-sky-300 mb-1">Why Now?</div>
                <p className="text-slate-300">{bestAction.whyNow}</p>
              </div>
              <div className="bg-slate-950/80 border border-slate-800 rounded-xl p-3">
                <div className="font-semibold text-amber-300 mb-1">Supporting Evidence</div>
                <p className="text-slate-300">{bestAction.supportingEvidence}</p>
              </div>
              <div className="bg-slate-950/80 border border-slate-800 rounded-xl p-3">
                <div className="font-semibold text-emerald-300 mb-1">Expected Benefit</div>
                <p className="text-slate-300">{bestAction.expectedBenefit}</p>
              </div>
            </div>
          </div>
        )}

        {/* Active Learning Session + Outcome Evaluation */}
        {(activeSession || lastEvaluation) && (
          <div ref={sessionRef} className="bg-slate-900/60 border border-emerald-500/35 rounded-2xl p-6 space-y-4">
            {lastEvaluation?.outcome && (
              <div className="bg-emerald-950/30 border border-emerald-500/35 rounded-xl p-4 text-xs text-emerald-200">
                <div className="font-bold text-sm text-white mb-1">
                  Closed-Loop Evaluation: {lastEvaluation.outcome.outcomeStatus}
                </div>
                <p>{lastEvaluation.outcome.evaluationSummary}</p>
              </div>
            )}

            {activeSession?.intervention && (
              <div className="space-y-4">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div>
                    <span className="text-xs px-2.5 py-0.5 rounded-full bg-indigo-500/20 text-indigo-300 border border-indigo-500/30 font-semibold">
                      {activeSession.intervention.interventionType}
                    </span>
                    <h3 className="text-lg font-bold text-white mt-1.5">
                      Active Session: {activeSession.intervention.conceptName}
                    </h3>
                    <p className="text-xs text-slate-400">{activeSession.intervention.objective}</p>
                  </div>
                </div>

                {/* Both show sentences of the material, which would defeat explaining from memory */}
                {explaining && (
                  <div className="flex items-center justify-between gap-3 bg-slate-950 border border-slate-800 rounded-xl p-4 text-xs text-slate-400">
                    The grounded explanation and the assessment are hidden while you write from memory.
                    <button type="button" onClick={() => setExplaining(false)} className="shrink-0 font-semibold text-indigo-300 hover:text-white">
                      Show them
                    </button>
                  </div>
                )}
                {!explaining && activeSession.explanation && (
                  <div className="bg-slate-950 border border-slate-800 rounded-xl p-4 text-xs text-slate-200 leading-relaxed">
                    <div className="font-semibold text-indigo-300 mb-1">Grounded Explanation</div>
                    {activeSession.explanation}
                  </div>
                )}

                <FeynmanPanel
                  key={sessionId}
                  sessionId={sessionId}
                  conceptId={activeSession.intervention.conceptId}
                  conceptName={activeSession.intervention.conceptName}
                  headers={headers}
                  onWritingChange={setExplaining}
                  onEvaluated={loadAll}
                />

                {!explaining && activeSession.assessment?.questions?.length > 0 && (
                  <div className="space-y-3">
                    <div className="text-xs font-semibold uppercase text-slate-400">Follow-Up Assessment</div>
                    {activeSession.assessment.questions.map((q: any, qIdx: number) => (
                      <div key={qIdx} className="bg-slate-950 border border-slate-800 rounded-xl p-3.5 space-y-2">
                        <div className="text-xs font-semibold text-white">{qIdx + 1}. {q.question}</div>
                        <div className="grid grid-cols-1 sm:grid-cols-2 gap-1.5">
                          {(q.options || []).map((opt: string, oIdx: number) => (
                            <button
                              key={oIdx}
                              onClick={() => setQuizAnswers((prev) => ({ ...prev, [qIdx]: oIdx }))}
                              className={`text-left text-xs px-3 py-2 rounded-lg border ${
                                quizAnswers[qIdx] === oIdx
                                  ? 'bg-indigo-600/30 border-indigo-400 text-white'
                                  : 'bg-slate-900 border-slate-800 text-slate-300 hover:border-slate-600'
                              }`}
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
                  <button
                    onClick={handleSubmitSessionAssessment}
                    className="px-5 py-2.5 rounded-xl bg-emerald-600 hover:bg-emerald-500 text-white text-sm font-semibold"
                  >
                    Submit Assessment &amp; Evaluate Outcome
                  </button>
                )}
              </div>
            )}
          </div>
        )}

        <MisconceptionPanel
          memories={memories}
          conceptName={(id) => interventions.find((row) => row.intervention.conceptId === id)?.intervention.conceptName}
          onRevisit={(conceptId) => handleExecuteStrategyAction({ conceptId, selectedAction: 'TARGETED_EXPLANATION' })}
        />

        {/* Goal Workflow Creator & Active Workflows */}
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
          <form onSubmit={handleStartWorkflow} className="lg:col-span-4 bg-slate-900/50 border border-slate-800 rounded-2xl p-6 space-y-4 h-fit">
            <h2 className="text-lg font-bold text-white flex items-center gap-2">
              <Target className="w-5 h-5 text-indigo-400" /> Create Goal Workflow
            </h2>
            <div>
              <label className="block text-xs text-slate-400 mb-1">Learning Goal</label>
              <input
                type="text"
                value={goalTitle}
                onChange={(e) => setGoalTitle(e.target.value)}
                className="w-full bg-slate-950 border border-slate-800 rounded-xl px-3 py-2 text-sm text-white"
              />
            </div>
            <div className="grid grid-cols-2 gap-3">
              <div>
                <label className="block text-xs text-slate-400 mb-1">Subject / Domain</label>
                <input
                  type="text"
                  value={goalDomain}
                  onChange={(e) => setGoalDomain(e.target.value)}
                  placeholder="DBMS or ALL"
                  className="w-full bg-slate-950 border border-slate-800 rounded-xl px-3 py-2 text-xs text-white"
                />
              </div>
              <div>
                <label className="block text-xs text-slate-400 mb-1">Horizon (Days)</label>
                <input
                  type="number"
                  min={1}
                  max={30}
                  value={horizonDays}
                  onChange={(e) => setHorizonDays(Number(e.target.value))}
                  className="w-full bg-slate-950 border border-slate-800 rounded-xl px-3 py-2 text-xs text-white"
                />
              </div>
            </div>
            <div>
              <label className="block text-xs text-slate-400 mb-1">Daily Study Time: <strong className="text-white">{dailyMinutes} min/day</strong></label>
              <input
                type="range"
                min={30}
                max={240}
                step={15}
                value={dailyMinutes}
                onChange={(e) => setDailyMinutes(Number(e.target.value))}
                className="w-full accent-indigo-500"
              />
            </div>
            <button
              type="submit"
              disabled={submitting}
              className="w-full py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 text-white text-sm font-semibold"
            >
              {submitting ? 'Diagnosing & Planning...' : 'Start Autonomous Workflow'}
            </button>
          </form>

          {/* Workflows & Plans */}
          <div className="lg:col-span-8 bg-slate-900/50 border border-slate-800 rounded-2xl p-6 space-y-4">
            <h2 className="text-lg font-bold text-white flex items-center gap-2">
              <Database className="w-5 h-5 text-sky-400" /> Durable Learning Workflows ({workflows.length})
            </h2>
            {workflows.length === 0 ? (
              <p className="text-sm text-slate-400">No workflows started yet. Create a goal on the left to start the closed-loop engine.</p>
            ) : (
              <div className="space-y-4">
                {workflows.map((w: any) => {
                  const wf = w.workflow;
                  const items = w.planItems || [];
                  return (
                    <div key={wf.id} className="bg-slate-950 border border-slate-800 rounded-xl p-4 space-y-3">
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <div className="flex items-center gap-2">
                          <span className="text-xs font-bold px-2.5 py-0.5 rounded-full bg-indigo-500/20 text-indigo-300 border border-indigo-500/30">
                            {wf.currentState}
                          </span>
                          <span className="text-xs text-slate-400">Plan items: {items.length}</span>
                          {items.some((it: any) => it.scheduledDay === 0) && (
                            <span className="text-xs text-amber-400">
                              {items.filter((it: any) => it.scheduledDay === 0).length} over capacity
                            </span>
                          )}
                        </div>
                        <div className="flex flex-wrap gap-1.5">
                          {(wf.currentState === 'AWAITING_APPROVAL' || (wf.currentState === 'PAUSED' && !w.approved)) && (
                            <button
                              onClick={() => handleApproveWorkflow(wf.id)}
                              className="text-xs px-3 py-1 rounded-lg bg-emerald-600 hover:bg-emerald-500 text-white font-semibold inline-flex items-center gap-1"
                            >
                              <CheckCircle2 className="w-3.5 h-3.5" /> Approve &amp; Start
                            </button>
                          )}
                          {wf.goalId && wf.goalId !== 'PENDING' && (
                            <button
                              onClick={() => handleReplanGoal(wf.goalId)}
                              className="text-xs px-2.5 py-1 rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-200"
                            >
                              Replan
                            </button>
                          )}
                          {wf.currentState === 'PAUSED' ? w.approved && (
                            <button
                              onClick={() => handleWorkflowControl(wf.id, 'RESUME')}
                              className="text-xs px-2.5 py-1 rounded-lg bg-sky-600/20 text-sky-300 border border-sky-500/30"
                            >
                              Resume
                            </button>
                          ) : !['COMPLETED', 'CANCELLED', 'FAILED'].includes(wf.currentState) ? (
                            <button
                              onClick={() => handleWorkflowControl(wf.id, 'PAUSE')}
                              className="text-xs px-2 py-1 rounded-lg bg-slate-800 text-slate-300"
                              title="Pause workflow"
                            >
                              <Pause className="w-3.5 h-3.5" />
                            </button>
                          ) : null}
                          {wf.currentState !== 'COMPLETED' && wf.currentState !== 'CANCELLED' && (
                            <button
                              onClick={() => handleWorkflowControl(wf.id, 'CANCEL')}
                              className="text-xs px-2 py-1 rounded-lg bg-slate-800 text-rose-400"
                              title="Cancel workflow"
                            >
                              <XCircle className="w-3.5 h-3.5" />
                            </button>
                          )}
                        </div>
                      </div>

                      {items.length > 0 && (
                        <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                          {items.slice(0, 6).map((it: any) => (
                            <div key={it.id} className="bg-slate-900 border border-slate-800 rounded-lg p-2.5 text-xs flex justify-between items-center">
                              <div className="min-w-0">
                                <div className="font-semibold text-white truncate">{it.scheduledDay === 0 ? 'Over capacity' : `Day ${it.scheduledDay}`}: {it.conceptName}</div>
                                <div className="text-[11px] text-slate-400">{it.actionType} • ~{it.estimatedMinutes}m</div>
                              </div>
                              <span className={`text-[10px] px-1.5 py-0.5 rounded ${it.status === 'COMPLETED' ? 'bg-emerald-500/20 text-emerald-300' : 'bg-slate-800 text-slate-400'}`}>
                                {it.status}
                              </span>
                            </div>
                          ))}
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        </div>

        {/* History: Interventions, Diagnoses & Learning Memory */}
        <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
          <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-5 space-y-3">
            <h3 className="text-sm font-bold text-white flex items-center gap-2">
              <History className="w-4 h-4 text-emerald-400" /> Intervention History ({interventions.length})
            </h3>
            <div className="space-y-2 max-h-64 overflow-y-auto">
              {interventions.slice(0, 6).map((row: any) => (
                <div key={row.intervention.id} className="bg-slate-950 border border-slate-800 rounded-lg p-3 text-xs">
                  <div className="font-semibold text-white">{row.intervention.conceptName}</div>
                  <div className="text-slate-400 mt-0.5">{row.intervention.interventionType} • {row.intervention.status}</div>
                  {row.outcomes?.[0] && (
                    <div className="text-emerald-300 mt-1">{row.outcomes[0].evaluationSummary}</div>
                  )}
                </div>
              ))}
            </div>
          </div>

          <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-5 space-y-3">
            <h3 className="text-sm font-bold text-white flex items-center gap-2">
              <AlertTriangle className="w-4 h-4 text-amber-400" /> Persisted Diagnoses ({diagnoses.length})
            </h3>
            <div className="space-y-2 max-h-64 overflow-y-auto">
              {diagnoses.slice(0, 6).map((d: any) => (
                <div key={d.id} className="bg-slate-950 border border-slate-800 rounded-lg p-3 text-xs">
                  <div className="font-semibold text-white">{d.conceptName} ({d.severity})</div>
                  <div className="text-slate-400 mt-0.5">{d.diagnosisMessage}</div>
                </div>
              ))}
            </div>
          </div>

          <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-5 space-y-3">
            <h3 className="text-sm font-bold text-white flex items-center gap-2">
              <Brain className="w-4 h-4 text-sky-400" /> Learning Memory ({memories.length})
            </h3>
            <div className="space-y-2 max-h-64 overflow-y-auto">
              {memories.slice(0, 6).map((m: any) => (
                <div key={m.id} className="bg-slate-950 border border-slate-800 rounded-lg p-3 text-xs">
                  <div className="flex justify-between">
                    <span className="font-semibold text-indigo-300">{m.memoryType}</span>
                    <span className="text-slate-400">{Math.round(m.confidence * 100)}% conf ({m.evidenceCount}x)</span>
                  </div>
                  <div className="text-slate-300 mt-0.5">{m.summary}</div>
                </div>
              ))}
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
