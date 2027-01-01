import { useEffect, useRef, useState } from 'react';
import axios from 'axios';
import { Link, useSearchParams } from 'react-router-dom';
import { BookOpen, CircleAlert } from 'lucide-react';
import { LoadError, Notice, reasonOf, Skeleton } from '../kit';
import StudyDrawer, { type StudyTarget } from '../StudyDrawer';
import ConvertGoalModal from './ConvertGoalModal';
import InterviewDrillPanel from './InterviewDrillPanel';
import InterviewHistoryPanel from './InterviewHistoryPanel';
import ReadinessAuditPanel from './ReadinessAuditPanel';
import RoleSelectorCard from './RoleSelectorCard';
import { goalGaps, sessionForGoal, type GoalLink, type InterviewSession, type RoleProfile, type RoleReadiness } from '../../learning/interview';

/** Role drills of one learner. The address holds the role and the open drill, so that going back and reloading work. */
export default function RoleDrills({ userId }: { userId: string }) {
  const [params, setParams] = useSearchParams();
  const roleId = params.get('role');
  const sessionId = params.get('session');
  const [roles, setRoles] = useState<RoleProfile[]>([]);
  const [sessions, setSessions] = useState<InterviewSession[]>([]);
  const [report, setReport] = useState<RoleReadiness | null>(null);
  const [cheatSheet, setCheatSheet] = useState<any>(null);
  const [session, setSession] = useState<InterviewSession | null>(null);
  const [company, setCompany] = useState('');
  const [questionCount, setQuestionCount] = useState(5);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const [busy, setBusy] = useState<'analyze' | 'start' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [converting, setConverting] = useState(false);
  const [studyTarget, setStudyTarget] = useState<StudyTarget | null>(null);
  const auditRef = useRef<HTMLDivElement>(null);
  const headers = { 'X-User-Id': userId };

  // Answers for another learner or role than the one on screen are dropped
  const wanted = useRef({ roleId, sessionId });
  wanted.current = { roleId, sessionId };
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);

  const loadSessions = async () => {
    const { data } = await axios.get<InterviewSession[]>('/api/interview/sessions', { headers });
    if (mounted.current) setSessions(data);
  };

  const loadReport = async (role: string) => {
    const [{ data }, csRes] = await Promise.all([
      axios.get<RoleReadiness>('/api/interview/readiness', {
        params: { roleId: role, targetCompany: company.trim() || undefined }, headers,
      }),
      axios.get('/api/interview/cheat-sheet', { params: { roleId: role }, headers }).catch(() => ({ data: null }))
    ]);
    if (mounted.current && (wanted.current.roleId === role || wanted.current.sessionId)) {
      setReport(data);
      setCheatSheet(csRes.data);
    }
  };

  const loadAll = async () => {
    setLoading(true);
    try {
      const [{ data }] = await Promise.all([axios.get<RoleProfile[]>('/api/interview/roles', { headers }), loadSessions()]);
      if (!mounted.current) return;
      setRoles(data);
      setLoadFailed(false);
    } catch (err) {
      console.error(err);
      if (mounted.current) setLoadFailed(true);
    } finally {
      if (mounted.current) setLoading(false);
    }
  };

  useEffect(() => { loadAll(); }, []);

  // Opens the drill of the address: a new one, a resumed one, or the one before a reload
  useEffect(() => {
    if (!sessionId) {
      setSession(null);
      return;
    }
    if (session?.id === sessionId) return;
    (async () => {
      try {
        const { data } = await axios.get<InterviewSession>(`/api/interview/sessions/${encodeURIComponent(sessionId)}`, { headers });
        if (!mounted.current || wanted.current.sessionId !== sessionId) return;
        setSession(data);
        await loadReport(data.roleId).catch(console.error); // only for the missing prerequisites
      } catch (err) {
        console.error(err);
        if (!mounted.current || wanted.current.sessionId !== sessionId) return;
        setError(reasonOf(err, 'This drill could not be opened. Please try again.'));
        setParams(roleId ? { role: roleId } : { view: 'drills' }, { replace: true });
      }
    })();
  }, [sessionId]);

  const analyze = async () => {
    if (!roleId || busy) return;
    setBusy('analyze');
    setError(null);
    try {
      await loadReport(roleId);
      requestAnimationFrame(() => auditRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' }));
    } catch (err) {
      console.error(err);
      if (mounted.current) setError(reasonOf(err, 'Your readiness could not be measured. Please try again.'));
    } finally {
      if (mounted.current) setBusy(null);
    }
  };

  const createSession = async (role: string, focusConceptIds?: string[]) => {
    const { data } = await axios.post<InterviewSession>('/api/interview/sessions',
      { roleId: role, targetCompany: company.trim() || null, questionCount, focusConceptIds }, { headers });
    return data;
  };

  const start = async (conceptId?: string) => {
    if (!roleId || busy) return;
    setBusy('start');
    setError(null);
    try {
      const created = await createSession(roleId, conceptId ? [conceptId] : undefined);
      if (!mounted.current) return;
      setSession(created);
      setParams({ role: roleId, session: created.id });
      loadSessions().catch(console.error);
      loadReport(roleId).catch(console.error);
    } catch (err) {
      console.error(err);
      if (mounted.current) setError(reasonOf(err, 'The drill could not be started. Please try again.'));
    } finally {
      if (mounted.current) setBusy(null);
    }
  };

  const refresh = (role: string) => {
    loadSessions().catch(console.error);
    loadReport(role).catch(console.error);
  };

  /** From the audit, the plan starts with the gaps shown there; from a drill, with what went wrong in it. */
  const convert = async (deadlineDays: number, dailyMinutes: number): Promise<GoalLink> => {
    const role = roleId ?? '';
    const target = session ?? sessionForGoal(sessions, role) ?? await createSession(role);
    if (!session) setSessions((known) => (known.some((s) => s.id === target.id) ? known : [target, ...known]));
    const { data } = await axios.post<GoalLink>(`/api/interview/sessions/${target.id}/convert-to-goal`, {
      deadlineDays, dailyMinutes, conceptIds: session || !report ? undefined : goalGaps(report.gaps).map((g) => g.conceptId),
    }, { headers });
    loadSessions().catch(console.error);
    return data;
  };

  const shown = report?.roleId === (session?.roleId ?? roleId) ? report : null;
  return (
    <>
      {!sessionId && <p className="max-w-[72ch] text-sm leading-relaxed text-ink-2">See how ready you are for a role, close the gaps in the right order, and practise with questions from your own notes.</p>}
      {loadFailed && <LoadError what="Interview prep" onRetry={loadAll} />}
      {error && <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>}

      {sessionId ? (
        session?.id === sessionId ? (
          <InterviewDrillPanel
            key={session.id} session={session} gaps={shown?.gaps ?? []} headers={headers}
            onChanged={() => refresh(session.roleId)} onConvert={() => setConverting(true)}
            onClose={() => setParams({ role: session.roleId })}
          />
        ) : <div className="mx-auto max-w-3xl"><Skeleton rows={3} className="h-28" /></div>
      ) : loading ? <Skeleton rows={3} className="h-36" /> : !loadFailed && (
        <>
          <RoleSelectorCard
            roles={roles} roleId={roleId} company={company} questionCount={questionCount} busy={busy}
            onRole={(role) => { setError(null); setParams({ role }, { replace: true }); }}
            onCompany={setCompany} onQuestionCount={setQuestionCount} onAnalyze={analyze} onStart={() => start()}
          />
          <div ref={auditRef} className="scroll-mt-6 empty:hidden">
            {shown && <ReadinessAuditPanel report={shown} busy={busy !== null} onPractise={start} onConvert={() => setConverting(true)} />}
          </div>
          {cheatSheet?.highYieldItems?.length > 0 && (
            <section className="card-surface space-y-4 p-5 sm:p-6">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div>
                  <h3 className="text-base font-semibold">Last-Minute Revision Sheet: {cheatSheet.roleTitle}</h3>
                  <p className="text-xs text-ink-2">High-yield weak topics grounded in your notes — review the takeaway or drill one directly.</p>
                </div>
                <span className="mono-metric text-xs text-ink-2">{cheatSheet.highYieldItems.length} high-yield topics</span>
              </div>
              <div className="grid gap-3 sm:grid-cols-2">
                {cheatSheet.highYieldItems.map((item: any) => (
                  <div key={item.conceptId} className="card-subtle flex flex-col justify-between gap-2.5 p-4 text-xs">
                    <div>
                      <div className="flex items-center justify-between gap-2">
                        <span className="text-sm font-semibold text-ink">{item.conceptName}</span>
                        <span className="mono-metric text-ink-2">{item.masteryPct == null ? 'Not tested' : `${item.masteryPct}% mastery`}</span>
                      </div>
                      <p className="mt-1.5 leading-relaxed text-ink-2">{item.keyTakeaway}</p>
                      {item.sourceTitle && (
                        <div className="mt-1 text-[11px] text-ink-3">
                          Source:{' '}
                          {item.resourceId ? (
                            <Link to={`/resources/${item.resourceId}?page=${item.sourcePage || 1}`} className="text-link">
                              {item.sourceTitle} (p.{item.sourcePage || 1})
                            </Link>
                          ) : (
                            <>{item.sourceTitle} (p.{item.sourcePage || 1})</>
                          )}
                        </div>
                      )}
                    </div>
                    <div className="flex flex-wrap items-center gap-2">
                      {item.hasMaterial !== false ? (
                        <button
                          type="button"
                          disabled={busy !== null}
                          onClick={() => start(item.conceptId)}
                          className="btn-secondary btn-sm w-fit"
                        >
                          Drill {item.conceptName}
                        </button>
                      ) : (
                        <Link to="/resources?upload=1" className="text-link w-fit text-xs">
                          Upload notes on {item.conceptName} →
                        </Link>
                      )}
                      <button
                        type="button"
                        onClick={() => setStudyTarget({ conceptId: item.conceptId, title: item.conceptName })}
                        className="btn-ghost btn-sm text-xs"
                      >
                        <BookOpen className="h-3.5 w-3.5" /> Study guide
                      </button>
                    </div>
                  </div>
                ))}
              </div>
            </section>
          )}
          <InterviewHistoryPanel sessions={sessions} onOpen={(id) => { setError(null); setParams({ ...(roleId && { role: roleId }), session: id }); }} />
        </>
      )}

      {converting && (
        <ConvertGoalModal concepts={session || !report ? undefined : goalGaps(report.gaps).map((g) => g.conceptName)} onConvert={convert} onClose={() => setConverting(false)} />
      )}
      {studyTarget && (
        <StudyDrawer
          target={studyTarget}
          onClose={() => setStudyTarget(null)}
          onMaterialAdded={() => { if (roleId) refresh(roleId); }}
        />
      )}
    </>
  );
}
