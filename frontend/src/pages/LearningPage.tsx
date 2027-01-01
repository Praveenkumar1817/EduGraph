import React, { useEffect, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import axios from 'axios';
import GroundedAnswer from '../components/GroundedAnswer';
import StudyDrawer, { type StudyTarget } from '../components/StudyDrawer';
import { HeaderActions, useGlobalLearner } from '../components/shell';
import { learnerHeaders } from '../auth';
import {
  Badge, Card, EmptyState, humanize, Labeled, LoadError, Meter, Modal, Notice, Page, reasonOf, Skeleton, Spinner, Stat, StatusBadge,
  TelemetryPills, toneOf,
} from '../components/kit';
import {
  BookOpen, Check, ChevronDown, CircleAlert, CircleCheck, Download, Gauge, Library, MessageSquareText, Printer, Route, Search,
  SlidersHorizontal, Sparkles, SquareCheckBig,
} from 'lucide-react';

/** What a student can do with a concept: read study guide & sources, prove understanding, quiz, or mark status */
function ConceptActions({ onStudy, onExplain, onQuiz, onMark }: {
  onStudy: () => void; onExplain: () => void; onQuiz: () => void; onMark: (action: 'MARK_MASTERED' | 'MARK_NEEDS_REVIEW') => void;
}) {
  return (
    <div className="flex flex-wrap gap-1.5">
      <button type="button" onClick={onStudy} className="btn-secondary btn-sm"><BookOpen className="h-3.5 w-3.5" /> Study guide</button>
      <button type="button" onClick={onExplain} className="btn-secondary btn-sm"><MessageSquareText className="h-3.5 w-3.5" /> Explain back</button>
      <button type="button" onClick={onQuiz} className="btn-secondary btn-sm"><SquareCheckBig className="h-3.5 w-3.5" /> Quiz</button>
      <button type="button" onClick={() => onMark('MARK_MASTERED')} className="btn-ghost btn-sm">Mastered</button>
      <button type="button" onClick={() => onMark('MARK_NEEDS_REVIEW')} className="btn-ghost btn-sm">Needs review</button>
    </div>
  );
}

/** Points of a verdict, if there are any */
function Points({ title, points, color }: { title: string; points?: string[]; color: string }) {
  if (!points?.length) return null;
  return (
    <div>
      <h3 className={`text-[13px] font-semibold ${color}`}>{title}</h3>
      <ul className="mt-1 list-disc space-y-1 pl-5 text-[13px] leading-relaxed marker:text-ink-3">{points.map((p, i) => <li key={i}>{p}</li>)}</ul>
    </div>
  );
}

export default function LearningPage() {
  const [userId] = useGlobalLearner();
  const [params] = useSearchParams();
  const linkedQuery = params.get('q');
  const linkedConcept = params.get('concept');
  const [concepts, setConcepts] = useState<any[]>([]);
  const [selectedConceptId, setSelectedConceptId] = useState<string>('');
  const [pathData, setPathData] = useState<any>(null);
  const [loadingPath, setLoadingPath] = useState(false);

  const [recommendations, setRecommendations] = useState<any[]>([]);
  const [topicReadiness, setTopicReadiness] = useState<any[]>([]);
  const [behaviorEvents, setBehaviorEvents] = useState<number>(0);
  const [metrics, setMetrics] = useState<any>(null);
  const [pruneMastered, setPruneMastered] = useState<boolean>(true);
  const [maxMinutes, setMaxMinutes] = useState<string>('');
  const [activeQuiz, setActiveQuiz] = useState<any>(null);
  const [quizAnswers, setQuizAnswers] = useState<Record<number, number>>({});
  const [quizResult, setQuizResult] = useState<any>(null);
  const [loadingQuiz, setLoadingQuiz] = useState(false);
  const [diagnosis, setDiagnosis] = useState<any>(null);
  const [simStrategy, setSimStrategy] = useState<string>('ROOT_CAUSE_FIRST');
  const [simMinutes, setSimMinutes] = useState<number>(45);
  const [simDays, setSimDays] = useState<number>(14);
  const [simResult, setSimResult] = useState<any>(null);
  const [simulating, setSimulating] = useState(false);
  const [diagSession, setDiagSession] = useState<any>(null);
  const [diagDomain, setDiagDomain] = useState<string>('ALL');
  const [diagLoading, setDiagLoading] = useState(false);
  const [explainTarget, setExplainTarget] = useState<{ id: string; name: string } | null>(null);
  const [explainText, setExplainText] = useState('');
  const [explainResult, setExplainResult] = useState<any>(null);
  const [explaining, setExplaining] = useState(false);
  const [query, setQuery] = useState('');
  const [searchResults, setSearchResults] = useState<any>(null);
  const [searching, setSearching] = useState(false);
  const [searchTopic, setSearchTopic] = useState('ALL');
  const [topics, setTopics] = useState<string[]>([]);
  const [searchFailed, setSearchFailed] = useState(false);
  const [searchError, setSearchError] = useState<string | null>(null);
  const [loadFailed, setLoadFailed] = useState(false);
  const [pathFailed, setPathFailed] = useState(false);
  const [pathError, setPathError] = useState<string | null>(null);
  const [recsLoading, setRecsLoading] = useState(true);
  const [recsError, setRecsError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [simError, setSimError] = useState<string | null>(null);
  const [diagError, setDiagError] = useState<string | null>(null);
  const [explainError, setExplainError] = useState<string | null>(null);
  const [quizError, setQuizError] = useState<string | null>(null);
  const [submittingQuiz, setSubmittingQuiz] = useState(false);
  const [diagOpen, setDiagOpen] = useState(false);
  const [studyTarget, setStudyTarget] = useState<StudyTarget | null>(null);
  const quizRequest = useRef(0);
  const currentUser = useRef(userId);
  const recsRequest = useRef(0);
  const pathRequest = useRef(0);

  const refreshRecommendations = async (targetUser = currentUser.current) => {
    const seq = ++recsRequest.current;
    const headers = learnerHeaders(targetUser);
    setRecsError(null);
    try {
      const [recRes, metRes] = await Promise.all([
        axios.get('/api/learning/behavior-recommendations', { headers }),
        axios.get('/api/learning/recommender-metrics', { headers })
      ]);
      if (currentUser.current !== targetUser || seq !== recsRequest.current) return;
      if (!recRes.data || typeof recRes.data !== 'object') {
        setRecsError('Recommendations returned an unexpected empty response.');
        return;
      }
      setRecommendations((() => {
        const all = Array.isArray(recRes.data?.recommendations) ? recRes.data.recommendations : [];
        const covered = all.filter((r: any) => (r.resourceCount || 0) > 0 || (r.masteryPct ?? 20) > 20);
        return covered.length > 0 ? covered : all;
      })());
      setTopicReadiness((() => {
        const all = Array.isArray(recRes.data?.topicReadiness) ? recRes.data.topicReadiness : [];
        const covered = all.filter((t: any) => (t.coveredCount || 0) > 0 || (t.masteredCount || 0) > 0);
        return covered.length > 0 ? covered : all;
      })());
      setBehaviorEvents(recRes.data?.eventCount || 0);
      setMetrics(metRes.data || null);
    } catch (err) {
      if (currentUser.current !== targetUser || seq !== recsRequest.current) return;
      console.error(err);
      setRecsError(reasonOf(err, 'Recommendations could not be loaded. Please try again.'));
    } finally {
      if (currentUser.current === targetUser && seq === recsRequest.current) setRecsLoading(false);
    }
  };

  const loadInitial = async (targetUser = currentUser.current) => {
    setLoadFailed(false);
    const headers = learnerHeaders(targetUser);
    axios.get('/api/resources')
      .then((res) => setTopics([...new Set<string>((Array.isArray(res.data) ? res.data : []).map((r: any) => r.topic || 'General'))].sort()))
      .catch(() => {}); // the search then covers all topics
    try {
      const [conceptsRes] = await Promise.all([
        axios.get('/api/concepts', { headers }),
        refreshRecommendations(targetUser)
      ]);
      if (currentUser.current !== targetUser) return;
      if (!Array.isArray(conceptsRes.data)) {
        setLoadFailed(true);
        return;
      }
      const sorted = [...conceptsRes.data].sort((a: any, b: any) =>
        (a.name || '').localeCompare(b.name || '')
      );
      setConcepts(sorted);
      const defaultTarget =
        sorted.find((c: any) => c.hasMaterial)
        || sorted.find((c: any) => c.name === 'Transactions')
        || sorted[0];
      if (defaultTarget) setSelectedConceptId((current) => current || defaultTarget.id);
    } catch (err) {
      if (currentUser.current !== targetUser) return;
      console.error(err);
      setLoadFailed(true);
    }
  };

  useEffect(() => {
    currentUser.current = userId;
    setRecommendations([]);
    setTopicReadiness([]);
    setBehaviorEvents(0);
    setMetrics(null);
    setPathData(null);
    setDiagnosis(null);
    setSimResult(null);
    setDiagSession(null);
    setExplainResult(null);
    setActiveQuiz(null);
    setQuizResult(null);
    setRecsError(null);
    setActionError(null);
    setSimError(null);
    setDiagError(null);
    setExplainError(null);
    setQuizError(null);
    setPathError(null);
    setRecsLoading(true);
    loadInitial(userId);
  }, [userId]);

  // Links from the quick search and the graph
  const pathRef = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!linkedConcept) return;
    setSelectedConceptId(linkedConcept);
    pathRef.current?.scrollIntoView({ block: 'start' });
  }, [linkedConcept]);
  useEffect(() => {
    if (linkedQuery) runSearch(linkedQuery);
  }, [linkedQuery]);

  const handleMarkMastery = async (conceptId: string, conceptName: string, actionType: 'MARK_MASTERED' | 'MARK_NEEDS_REVIEW') => {
    const capturedUser = currentUser.current;
    setActionError(null);
    try {
      await axios.post('/api/learning/behavior', {
        actionType,
        targetId: conceptId,
        targetName: conceptName
      }, { headers: learnerHeaders(capturedUser) });
      if (currentUser.current !== capturedUser) return;
      refreshRecommendations(capturedUser);
    } catch (err) {
      if (currentUser.current !== capturedUser) return;
      console.error(err);
      setActionError(reasonOf(err, 'Could not update concept status. Please try again.'));
    }
  };

  useEffect(() => {
    if (!selectedConceptId) return;
    const seq = ++pathRequest.current;
    const capturedUser = userId;
    const fetchPath = async () => {
      setLoadingPath(true);
      setPathError(null);
      try {
        const headers = learnerHeaders(capturedUser);
        const [pathRes, diagRes] = await Promise.all([
          axios.get(`/api/learning/path/${selectedConceptId}`, {
            params: {
              pruneMastered,
              maxMinutes: maxMinutes ? Number(maxMinutes) : undefined
            },
            headers
          }),
          axios.get(`/api/learning/diagnose/${selectedConceptId}`, { headers })
        ]);
        if (currentUser.current !== capturedUser || seq !== pathRequest.current) return;
        if (!pathRes.data || typeof pathRes.data !== 'object') {
          setPathFailed(true);
          setPathError('Learning path returned an empty response.');
          return;
        }
        setPathData(pathRes.data);
        setDiagnosis(diagRes.data);
        setPathFailed(false);
      } catch (err) {
        if (currentUser.current !== capturedUser || seq !== pathRequest.current) return;
        console.error(err);
        setPathFailed(true);
        setPathError(reasonOf(err, 'The path to this concept could not be loaded.'));
      } finally {
        if (currentUser.current === capturedUser && seq === pathRequest.current) setLoadingPath(false);
      }
    };
    fetchPath();
  }, [userId, selectedConceptId, pruneMastered, maxMinutes]);

  const handleRunSimulation = async (overrideStrategy?: string) => {
    const capturedUser = currentUser.current;
    setSimulating(true);
    setSimError(null);
    try {
      const res = await axios.post('/api/learning/simulate', {
        strategy: overrideStrategy || simStrategy,
        dailyMinutes: simMinutes,
        horizonDays: simDays,
        targetConceptId: selectedConceptId || undefined
      }, { headers: learnerHeaders(capturedUser) });
      if (currentUser.current !== capturedUser) return;
      if (!res.data || typeof res.data !== 'object') {
        setSimError('Simulation returned an empty response.');
        return;
      }
      setSimResult(res.data);
    } catch (err) {
      if (currentUser.current !== capturedUser) return;
      console.error(err);
      setSimError(reasonOf(err, 'The simulation could not be run. Please try again.'));
    } finally {
      if (currentUser.current === capturedUser) setSimulating(false);
    }
  };

  const handleStartDiagnostic = async (overrideDomain?: string) => {
    const capturedUser = currentUser.current;
    const dom = overrideDomain ?? diagDomain;
    setDiagLoading(true);
    setDiagError(null);
    try {
      const res = await axios.post('/api/learning/diagnostic-test/start', { domain: dom }, { headers: learnerHeaders(capturedUser) });
      if (currentUser.current !== capturedUser) return;
      if (!res.data || typeof res.data !== 'object') {
        setDiagError('Pre-test returned an empty response.');
        return;
      }
      setDiagSession(res.data);
    } catch (err) {
      if (currentUser.current !== capturedUser) return;
      console.error(err);
      setDiagError(reasonOf(err, 'Could not start the pre-test. Please try again.'));
    } finally {
      if (currentUser.current === capturedUser) setDiagLoading(false);
    }
  };

  const handleAnswerDiagnostic = async (pickedIdx: number) => {
    if (!diagSession?.sessionId || !diagSession?.question) return;
    const capturedUser = currentUser.current;
    setDiagLoading(true);
    setDiagError(null);
    try {
      const res = await axios.post('/api/learning/diagnostic-test/answer', {
        sessionId: diagSession.sessionId,
        stepNumber: diagSession.stepNumber,
        selectedIndex: pickedIdx
      }, { headers: learnerHeaders(capturedUser) });
      if (currentUser.current !== capturedUser) return;
      setDiagSession(res.data);
      if (res.data?.done) {
        refreshRecommendations(capturedUser);
      }
    } catch (err) {
      if (currentUser.current !== capturedUser) return;
      console.error(err);
      setDiagError(reasonOf(err, 'Could not record that answer. Please try again.'));
    } finally {
      if (currentUser.current === capturedUser) setDiagLoading(false);
    }
  };

  const handleSubmitExplanation = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!explainTarget || explainText.trim().length < 3) return;
    const capturedUser = currentUser.current;
    setExplaining(true);
    setExplainError(null);
    try {
      const res = await axios.post(`/api/learning/concepts/${explainTarget.id}/verify-explanation`, {
        explanation: explainText.trim()
      }, { headers: learnerHeaders(capturedUser) });
      if (currentUser.current !== capturedUser) return;
      if (!res.data?.verification) {
        setExplainError('Verification returned an empty response.');
        return;
      }
      setExplainResult(res.data);
      refreshRecommendations(capturedUser);
    } catch (err) {
      if (currentUser.current !== capturedUser) return;
      console.error(err);
      setExplainError(reasonOf(err, 'Could not check your explanation. Please try again.'));
    } finally {
      if (currentUser.current === capturedUser) setExplaining(false);
    }
  };

  const handleAcceptRecommendation = async (rec: any, rankIdx: number) => {
    const capturedUser = currentUser.current;
    setSelectedConceptId(rec.id);
    setActionError(null);
    try {
      await axios.post('/api/learning/behavior', {
        actionType: 'REC_ACCEPTED',
        targetId: rec.id,
        targetName: rec.channel || 'ZPD_FRONTIER',
        queryText: String(rankIdx + 1)
      }, { headers: learnerHeaders(capturedUser) });
      if (currentUser.current !== capturedUser) return;
      refreshRecommendations(capturedUser);
    } catch (err) {
      if (currentUser.current !== capturedUser) return;
      console.error(err);
      setActionError(reasonOf(err, 'Could not record recommendation feedback.'));
    }
  };

  const handleOpenMicroQuiz = async (conceptId: string, conceptName: string) => {
    const capturedUser = currentUser.current;
    const request = ++quizRequest.current;
    setLoadingQuiz(true);
    setQuizAnswers({});
    setQuizResult(null);
    setQuizError(null);
    setActiveQuiz({ conceptId, conceptName, questions: [] });
    try {
      const res = await axios.post(`/api/learning/concepts/${conceptId}/micro-quiz`, {}, { headers: learnerHeaders(capturedUser) });
      if (request !== quizRequest.current || currentUser.current !== capturedUser) return; // closed or switched meanwhile
      setActiveQuiz(res.data?.questions?.length ? res.data : { conceptId, conceptName, questions: [] });
    } catch (err) {
      console.error(err);
      if (request === quizRequest.current && currentUser.current === capturedUser) {
        setActiveQuiz({ conceptId, conceptName, questions: [], failed: true });
        setQuizError(reasonOf(err, 'The questions could not be made. Close this and try again.'));
      }
    } finally {
      if (request === quizRequest.current && currentUser.current === capturedUser) setLoadingQuiz(false);
    }
  };

  const closeQuiz = () => {
    quizRequest.current++;
    setLoadingQuiz(false);
    setSubmittingQuiz(false);
    setActiveQuiz(null);
    setQuizResult(null);
    setQuizError(null);
  };

  const openExplain = (id: string, name: string) => {
    setExplainTarget({ id, name });
    setExplainText('');
    setExplainResult(null);
    setExplainError(null);
  };

  const handleSubmitMicroQuiz = async () => {
    if (!activeQuiz || !activeQuiz.questions?.length) return;
    if (!activeQuiz.attemptId) {
      setQuizError('This quiz is missing a valid attempt ID and cannot be graded.');
      return;
    }
    const unanswered = activeQuiz.questions.some((_: any, idx: number) => typeof quizAnswers[idx] !== 'number');
    if (unanswered) {
      setQuizError('Answer every question before submitting.');
      return;
    }
    const capturedUser = currentUser.current;
    setSubmittingQuiz(true);
    setQuizError(null);
    let correct = 0;
    activeQuiz.questions.forEach((q: any, idx: number) => {
      if (quizAnswers[idx] === q.correctIndex) correct++;
    });
    try {
      const res = await axios.post(`/api/learning/concepts/${activeQuiz.conceptId}/quiz-submit`, {
        attemptId: activeQuiz.attemptId,
        answers: activeQuiz.questions.map((_: any, idx: number) => quizAnswers[idx])
      }, { headers: learnerHeaders(capturedUser) });
      if (currentUser.current !== capturedUser) return;
      setQuizResult({ correct, total: activeQuiz.questions.length, state: res.data });
      refreshRecommendations(capturedUser);
    } catch (err) {
      if (currentUser.current !== capturedUser) return;
      console.error(err);
      setQuizError(reasonOf(err, 'Could not submit your quiz answers. Please try again.'));
    } finally {
      if (currentUser.current === capturedUser) setSubmittingQuiz(false);
    }
  };

  const runSearch = async (qText: string) => {
    const trimmed = qText.trim();
    if (!trimmed) return;
    const capturedUser = currentUser.current;
    setQuery(trimmed);
    setSearching(true);
    setSearchFailed(false);
    setSearchError(null);
    try {
      const res = await axios.get('/api/learning/search', {
        params: { q: trimmed, topic: searchTopic !== 'ALL' ? searchTopic : undefined },
        headers: learnerHeaders(capturedUser)
      });
      if (currentUser.current !== capturedUser) return;
      if (!res.data || typeof res.data !== 'object') {
        setSearchFailed(true);
        setSearchError('Search returned an empty response.');
        return;
      }
      setSearchResults(res.data);
    } catch (err) {
      if (currentUser.current !== capturedUser) return;
      console.error(err);
      setSearchFailed(true);
      setSearchError(reasonOf(err, 'The search did not work. Check that the backend is running, then try again.'));
    } finally {
      if (currentUser.current === capturedUser) setSearching(false);
    }
  };

  const handleSearch = async (e: React.FormEvent) => {
    e.preventDefault();
    runSearch(query);
  };

  const handleExportPathMarkdown = () => {
    if (!pathData || !pathData.steps) return;
    const targetName = pathData.steps[pathData.steps.length - 1]?.name || 'Learning Path';
    const lines: string[] = [
      `# Revision Cheat-Sheet: ${targetName}`,
      '',
      `- **Total Steps:** ${pathData.totalSteps}`,
      `- **Covered:** ${pathData.coveredSteps}`,
      `- **Missing Material:** ${pathData.missingSteps}`,
      ''
    ];
    pathData.steps.forEach((step: any, idx: number) => {
      const covered = step.resources && step.resources.length > 0;
      lines.push(`## ${idx + 1}. ${step.name} (${step.domain || 'General'} • ${step.difficulty || 'Intermediate'})`);
      lines.push(`**Status:** ${covered ? 'Covered' : 'Missing Material'}`);
      if (step.description) lines.push('', step.description);
      if (covered) {
        lines.push('', `**Sources:** ${step.resources.map((r: any) => r.title).join(', ')}`);
      }
      if (step.sampleChunks?.length > 0) {
        lines.push('', '**Key Excerpts:**');
        step.sampleChunks.forEach((sc: any) => {
          lines.push(`- *${sc.resourceTitle} (p.${sc.pageNumber}):* ${sc.snippet}...`);
        });
      }
      lines.push('');
    });
    const blob = new Blob([lines.join('\n')], { type: 'text/markdown;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `${targetName.toLowerCase().replace(/[^a-z0-9]+/g, '-')}-cheat-sheet.md`;
    a.click();
    URL.revokeObjectURL(url);
  };

  const steps: any[] = pathData?.steps || [];

  return (
    <Page>
      <HeaderActions>
        <button onClick={() => setDiagOpen(true)} className="btn-primary" aria-label="Calibrate"><Gauge className="h-4 w-4" /><span className="max-sm:hidden">Calibrate (Pre-Test)</span></button>
      </HeaderActions>

      {/* Hybrid GraphRAG search */}
      <section aria-label="Ask your material" className="card-surface p-5 sm:p-6">
        <form onSubmit={handleSearch} className="flex flex-col gap-2 rounded-xl border border-strong bg-surface p-1.5 focus-within:border-accent sm:flex-row sm:items-center">
          <div className="flex min-w-0 flex-1 items-center gap-2.5 pl-2.5">
            <Search className="h-4 w-4 shrink-0 text-ink-3" />
            <input
              type="text" aria-label="Question" value={query} onChange={(e) => setQuery(e.target.value)}
              placeholder="Ask your material a question, e.g. how does process scheduling work?"
              className="h-9 w-full min-w-0 bg-transparent text-[15px] !outline-none"
            />
          </div>
          <div className="flex gap-2">
            <select aria-label="Topic" value={searchTopic} onChange={(e) => setSearchTopic(e.target.value)} className="h-9 min-w-0 flex-1 rounded-full border bg-subtle px-3 text-[13px] text-ink-2 sm:max-w-40">
              <option value="ALL">All topics</option>
              {topics.map((t) => <option key={t} value={t}>{t}</option>)}
            </select>
            <button type="submit" disabled={searching || !query.trim()} className="btn-primary !h-9">{searching && <Spinner />}{searching ? 'Searching' : 'Ask'}</button>
          </div>
        </form>
        {searchFailed && <Notice tone="risk" icon={CircleAlert} role="alert" className="mt-4">{searchError || 'The search did not work. Check that the backend is running, then try again.'}</Notice>}
        {searching && !searchResults && <div className="mt-6"><Skeleton rows={3} className="h-16" /></div>}
        {searchResults && (
          <div className={`mt-6 transition-opacity duration-150 ${searching ? 'opacity-50' : ''}`}>
            <GroundedAnswer
              result={searchResults} onAsk={runSearch}
              onConcept={(id) => { setSelectedConceptId(id); pathRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' }); }}
            />
          </div>
        )}
      </section>

      {loadFailed && <LoadError what="Your concepts" onRetry={() => loadInitial(userId)} />}
      {actionError && <Notice tone="risk" icon={CircleAlert} role="alert">{actionError}</Notice>}

      <div className="grid items-start gap-6 lg:grid-cols-12">
        {/* Prerequisite learning path */}
        <div ref={pathRef} className="min-w-0 scroll-mt-6 lg:col-span-7">
          <Card
            icon={Route} title="Prerequisite learning path"
            action={steps.length > 0 && (
              <>
                <button onClick={handleExportPathMarkdown} className="btn-secondary btn-sm"><Download className="h-3.5 w-3.5" /> Export Cheat-Sheet</button>
                <button onClick={() => window.print()} aria-label="Print" title="Print" className="btn-ghost btn-icon btn-sm"><Printer className="h-4 w-4" /></button>
              </>
            )}
          >
            <div className="no-print flex flex-wrap items-end gap-3">
              <Labeled label="I want to learn" className="flex-1 basis-52">
                <select value={selectedConceptId} onChange={(e) => setSelectedConceptId(e.target.value)} className="field">
                  {concepts.map((c: any) => <option key={c.id} value={c.id}>{c.name} ({c.domain || 'General'})</option>)}
                </select>
              </Labeled>
              <Labeled label="Time limit" className="w-24">
                <input type="number" min={5} placeholder="minutes" value={maxMinutes} onChange={(e) => setMaxMinutes(e.target.value)} className="field tabular-nums" />
              </Labeled>
              <label className="flex h-9 items-center gap-2 text-[13px] text-ink-2">
                <input type="checkbox" checked={pruneMastered} onChange={(e) => setPruneMastered(e.target.checked)} className="h-4 w-4" /> Skip what I know
              </label>
            </div>

            {pathFailed && <Notice tone="risk" icon={CircleAlert} role="alert" className="mt-4">{pathError || 'The path to this concept could not be loaded.'}</Notice>}

            {pathData && !pathFailed && (
              <div className="mt-5 grid grid-cols-2 gap-2 sm:grid-cols-4">
                <Stat label="Steps" value={pathData.totalSteps} />
                <Stat label="Time" value={`${pathData.totalMinutes || 0} min`} />
                <Stat label="Covered" value={pathData.coveredSteps} tone="ok" />
                <Stat label="Missing material" value={pathData.missingSteps} tone={pathData.missingSteps > 0 ? 'warn' : undefined} />
              </div>
            )}
            {pathData?.skippedMasteredSteps?.length > 0 && (
              <p className="mt-3 text-[13px] text-ink-2">
                <Check className="mr-1 inline h-3.5 w-3.5 text-ok" />Skipped, because you know them: {pathData.skippedMasteredSteps.map((s: any) => s.name).join(', ')}
              </p>
            )}

            {diagnosis && !pathFailed && (
              <Notice tone={diagnosis.severity === 'CRITICAL' || diagnosis.severity === 'MODERATE' ? toneOf(diagnosis.severity) : 'ok'} className="mt-4">
                <div className="mb-1 flex flex-wrap items-center gap-2">
                  <span className="font-semibold">What holds {diagnosis.conceptName} back</span>
                  <StatusBadge status={diagnosis.severity} /><span className="mono-metric text-xs text-ink-2">Mastery {diagnosis.masteryPct}%</span>
                </div>
                <p>{diagnosis.diagnosis}</p>
                {diagnosis.rootCauses?.length > 0 && (
                  <div className="mt-2.5 flex flex-wrap gap-1.5">
                    {diagnosis.rootCauses.slice(0, 4).map((rc: any) => (
                      <button key={rc.id} onClick={() => setSelectedConceptId(rc.id)} className="btn-secondary btn-sm">Start with {rc.name} <span className="mono-metric text-ink-3">{rc.masteryPct}%</span></button>
                    ))}
                  </div>
                )}
              </Notice>
            )}

            {loadingPath || (!pathData && !pathFailed && !loadFailed) ? <div className="mt-6"><Skeleton rows={4} className="h-24" /></div> : (
              <ol className="mt-6">
                {steps.map((step: any, index: number) => {
                  const isCovered = step.resources && step.resources.length > 0;
                  const isTarget = index === steps.length - 1;
                  return (
                    <li key={step.id} className="relative flex gap-4 pb-7 last:pb-0">
                      {!isTarget && <span aria-hidden="true" className="absolute bottom-0 left-[13px] top-7 w-px bg-strong" />}
                      <span className={`mono-metric z-[1] flex h-7 w-7 shrink-0 items-center justify-center rounded-full border text-xs font-semibold ${
                        isTarget ? 'border-accent-button bg-accent-button text-white' : isCovered ? 'border-ok-line bg-ok-tint text-ok' : 'border-warn-line bg-warn-tint text-warn'}`}
                      >
                        {index + 1}
                      </span>
                      <div className="min-w-0 flex-1">
                        <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
                          <h3 className="text-sm font-semibold leading-7">{step.name}</h3>
                          {isTarget && <Badge tone="accent">Target</Badge>}
                          {isCovered ? <Badge tone="ok" icon={CircleCheck}>Covered</Badge> : <Badge tone="warn" icon={CircleAlert}>Missing material</Badge>}
                        </div>
                        <p className="text-xs text-ink-3">{step.domain}, {(step.difficulty || 'intermediate').toLowerCase()}, about <span className="tabular-nums">{step.estimatedMinutes || 10}</span> min</p>
                        {step.description && <p className="mt-1.5 text-[13px] leading-relaxed text-ink-2">{step.description}</p>}
                        <div className="mt-2 flex flex-wrap gap-1.5"><TelemetryPills mastery={step.masteryPct ?? 20} recall={step.retrievabilityPct ?? 100} /></div>
                        {isCovered && (
                          <div className="mt-2 flex flex-wrap gap-x-4 gap-y-1 text-[13px]">
                            {step.resources.map((r: any) => <Link key={r.id} to={`/resources/${r.id}`} className="text-link inline-flex items-center gap-1.5"><BookOpen className="h-3.5 w-3.5" /> {r.title}</Link>)}
                          </div>
                        )}
                        {step.sampleChunks?.length > 0 && (
                          <details className="group mt-2">
                            <summary className="inline-flex items-center gap-1 text-[13px] font-medium text-ink-2 hover:text-ink">
                              <ChevronDown className="h-3.5 w-3.5 transition-transform duration-150 group-open:rotate-180" /> Preview {step.sampleChunks.length} {step.sampleChunks.length === 1 ? 'passage' : 'passages'}
                            </summary>
                            <div className="mt-2 space-y-3 rounded-lg bg-subtle p-3.5">
                              {step.sampleChunks.map((chunk: any) => (
                                <figure key={chunk.chunkId} className="text-[13px] leading-relaxed">
                                  <blockquote className="break-words">{chunk.snippet}…</blockquote>
                                  <figcaption className="mt-1 text-xs text-ink-3">
                                    {chunk.resourceId ? (
                                      <Link to={`/resources/${chunk.resourceId}?page=${chunk.pageNumber || 1}`} className="text-link">
                                        {chunk.resourceTitle}, <span className="mono-metric">p. {chunk.pageNumber}</span>
                                      </Link>
                                    ) : (
                                      <>{chunk.resourceTitle}, <span className="mono-metric">p. {chunk.pageNumber}</span></>
                                    )}
                                  </figcaption>
                                </figure>
                              ))}
                            </div>
                          </details>
                        )}
                        <div className="no-print -ml-px mt-3">
                          <ConceptActions
                            onStudy={() => setStudyTarget({ conceptId: step.id, title: step.name, domain: step.domain })}
                            onExplain={() => openExplain(step.id, step.name)} onQuiz={() => handleOpenMicroQuiz(step.id, step.name)}
                            onMark={(action) => handleMarkMastery(step.id, step.name, action)}
                          />
                        </div>
                      </div>
                    </li>
                  );
                })}
              </ol>
            )}
            {!loadingPath && pathData && steps.length === 0 && <EmptyState icon={CircleCheck} title="Nothing left on this path">You know this concept and everything it builds on.</EmptyState>}
          </Card>
        </div>

        {/* Recommendations and readiness */}
        <div className="no-print min-w-0 space-y-6 lg:col-span-5">
          <Card
            icon={Sparkles} title="Recommended next" hint="From your searches, what you looked at in the graph, and which prerequisites you know."
            action={<span className="text-xs tabular-nums text-ink-3">{behaviorEvents} signals</span>}
          >
            {recsError && <Notice tone="risk" icon={CircleAlert} role="alert" className="mb-4">{recsError}</Notice>}
            {recsLoading ? <Skeleton rows={4} className="h-24" /> : recommendations.length === 0 ? (
              <EmptyState icon={Sparkles} title="No recommendations">Either everything is mastered, or there is nothing to go by yet.</EmptyState>
            ) : (
              <ul className="-my-4 max-h-[720px] divide-y overflow-y-auto pr-1">
                {recommendations.map((rec: any, rankIdx: number) => (
                  <li key={rec.id} className="space-y-2 py-4">
                    <div className="flex items-start justify-between gap-3">
                      <button type="button" onClick={() => handleAcceptRecommendation(rec, rankIdx)} title="Show the path to this concept" className="min-w-0 text-left text-sm font-semibold hover:text-accent-text">{rec.name}</button>
                      {rec.matchPercent != null && <span className="mono-metric shrink-0 text-xs text-ink-2">{rec.matchPercent}% match</span>}
                    </div>
                    {rec.reasons?.length > 0 && <p className="text-[13px] leading-relaxed text-ink-2">{rec.reasons.join('. ')}</p>}
                    {rec.conflictAlert && <p className="text-[13px] leading-relaxed text-risk">{rec.conflictAlert}</p>}
                    <div className="flex flex-wrap gap-1.5">
                      {rec.channel && <Badge tone="accent">{humanize(rec.channel)}</Badge>}
                      <TelemetryPills mastery={rec.masteryPct ?? 20} recall={rec.retrievabilityPct ?? 100} />
                      <Badge mono>{rec.estimatedMinutes || 10} min</Badge>
                    </div>
                    <ConceptActions
                      onStudy={() => setStudyTarget({ conceptId: rec.id, title: rec.name, domain: rec.domain })}
                      onExplain={() => openExplain(rec.id, rec.name)} onQuiz={() => handleOpenMicroQuiz(rec.id, rec.name)}
                      onMark={(action) => handleMarkMastery(rec.id, rec.name, action)}
                    />
                  </li>
                ))}
              </ul>
            )}
          </Card>

          {topicReadiness.length > 0 && (
            <Card icon={Library} title="Topic readiness">
              <ul className="space-y-3.5">
                {topicReadiness.slice(0, 5).map((tr: any) => (
                  <li key={tr.domain}>
                    <div className="mb-1.5 flex justify-between gap-3 text-[13px]">
                      <span className="font-medium">{tr.domain}</span>
                      <span className="text-ink-2">
                        {tr.masteredCount} mastered{tr.avgMasteryPct != null && ` · ${tr.avgMasteryPct}% avg`}
                        <span className="mono-metric ml-2 font-semibold text-ink">{tr.readinessPct}%</span>
                      </span>
                    </div>
                    <Meter label={`${tr.domain} readiness`} parts={[{ value: tr.readinessPct, tone: 'ok', label: 'Ready' }]} />
                  </li>
                ))}
              </ul>
            </Card>
          )}
          {metrics && (
            <Card title="Study momentum">
              <div className="grid grid-cols-3 gap-2">
                <Stat label="Avg mastery" value={`${metrics.avgMasteryPct}%`} />
                <Stat label="Memory health" value={`${metrics.retentionHealthPct}%`} />
                <Stat label="Tracked" value={metrics.trackedConcepts ?? 0} />
              </div>
            </Card>
          )}
        </div>
      </div>

      {/* What-if learning simulator */}
      <Card
        icon={SlidersHorizontal} title="What-if study simulator" className="no-print"
        hint="Try a strategy and a daily budget, and see where your mastery, your recall and your readiness would end up."
        action={<button onClick={() => handleRunSimulation()} disabled={simulating} className="btn-secondary">{simulating && <Spinner />}{simulating ? 'Simulating' : 'Run the simulation'}</button>}
      >
        <div className="grid items-end gap-x-6 gap-y-4 md:grid-cols-[minmax(14rem,1.25fr)_1fr_1fr]">
          <Labeled label="Strategy">
            <select value={simStrategy} onChange={(e) => setSimStrategy(e.target.value)} className="field">
              <option value="ROOT_CAUSE_FIRST">Root causes first</option>
              <option value="ZPD_FRONTIER">What I am ready for (ZPD)</option>
              <option value="FSRS_RETENTION_FOCUS">Keep what I know (FSRS)</option>
              <option value="EXAM_CRAM">Exam cram, skip prerequisites</option>
            </select>
          </Labeled>
          <Labeled label="Per day" value={`${simMinutes} min`}>
            <input type="range" min={15} max={180} step={15} value={simMinutes} onChange={(e) => setSimMinutes(Number(e.target.value))} className="mt-2 block w-full" />
          </Labeled>
          <Labeled label="For" value={`${simDays} days`}>
            <input type="range" min={7} max={30} step={1} value={simDays} onChange={(e) => setSimDays(Number(e.target.value))} className="mt-2 block w-full" />
          </Labeled>
        </div>

        {simError && <Notice tone="risk" icon={CircleAlert} role="alert" className="mt-4">{simError}</Notice>}
        {simResult && (
          <div className="mt-6 space-y-6">
            <div className="grid grid-cols-2 gap-2 md:grid-cols-4">
              <Stat label="Projected mastery" value={<>{simResult.projectedMasteryPct}% <span className="text-xs text-ok">+{simResult.masteryGainPct}%</span></>} />
              <Stat label="Projected recall" value={`${simResult.projectedRetrievabilityPct}%`} />
              <Stat label="Prerequisites ready" value={`${simResult.projectedPrereqReadinessPct}%`} />
              <Stat label="Mastered concepts" value={`${simResult.conceptsMasteredCount} / ${simResult.totalConcepts}`} />
            </div>
            {simResult.revisionSchedule?.length > 0 && (
              <div className="overflow-x-auto">
                <table className="data-table">
                  <thead><tr><th>Projected revision</th><th>Mastery</th><th>Recall</th><th>What to do</th></tr></thead>
                  <tbody>
                    {simResult.revisionSchedule.map((item: any) => (
                      <tr key={item.id}>
                        <td className="font-medium">{item.name}</td>
                        <td className="mono-metric">{item.projectedMasteryPct}%</td>
                        <td className="mono-metric">{item.projectedRetrievabilityPct}%</td>
                        <td className="text-ink-2">{item.action}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        )}
      </Card>

      {activeQuiz && (
        <Modal wide title={`Quiz: ${activeQuiz.conceptName}`} onClose={closeQuiz}>
          {loadingQuiz ? (
            <><p role="status" className="text-[13px] text-ink-2">Writing questions from your notes</p><Skeleton rows={3} className="h-24" /></>
          ) : activeQuiz.failed ? (
            <Notice tone="risk" icon={CircleAlert} role="alert">{quizError || 'The questions could not be made. Close this and try again.'}</Notice>
          ) : activeQuiz.questions.length === 0 ? (
            <EmptyState icon={BookOpen} title="No material on this concept yet" action={<Link to="/resources?upload=1" className="btn-primary">Add material</Link>}>Questions are made from passages in your library.</EmptyState>
          ) : (
            <>
              {activeQuiz.questions.map((q: any, qIdx: number) => (
                <div key={qIdx} role="group" aria-label={`Question ${qIdx + 1}`} className="space-y-2.5 pb-2">
                  <p className="text-sm font-medium leading-relaxed">{qIdx + 1}. {q.question}</p>
                  <div className="grid gap-2">
                    {q.options.map((opt: string, oIdx: number) => {
                      const picked = quizAnswers[qIdx] === oIdx;
                      const look = quizResult ? (oIdx === q.correctIndex ? 'choice-right' : picked ? 'choice-wrong' : 'opacity-60') : picked ? 'choice-picked' : '';
                      return (
                        <button key={oIdx} type="button" aria-pressed={picked} disabled={!!quizResult} onClick={() => setQuizAnswers((prev) => ({ ...prev, [qIdx]: oIdx }))} className={`choice ${look}`}>{opt}</button>
                      );
                    })}
                  </div>
                  {quizResult && <p className="text-[13px] leading-relaxed text-ink-2">{q.explanation} <span className="text-ink-3">({q.resourceTitle}, p. {q.pageNumber})</span></p>}
                </div>
              ))}
              {quizError && <Notice tone="risk" icon={CircleAlert} role="alert">{quizError}</Notice>}
              {!quizResult ? <button onClick={handleSubmitMicroQuiz} disabled={submittingQuiz} className="btn-primary w-full">{submittingQuiz && <Spinner />}{submittingQuiz ? 'Submitting' : 'Submit my answers'}</button> : (
                <Notice tone={quizResult.correct === quizResult.total ? 'ok' : 'warn'} role="status" title={`${quizResult.correct} of ${quizResult.total} correct`}>
                  Mastery is now <span className="mono-metric">{quizResult.state?.masteryPct}%</span>, recall <span className="mono-metric">{quizResult.state?.retrievabilityPct}%</span>.
                  {quizResult.state?.flaggedUpstreamPrerequisites?.length > 0 && <p className="mt-1">Worth another look first: {quizResult.state.flaggedUpstreamPrerequisites.join(', ')}</p>}
                </Notice>
              )}
            </>
          )}
        </Modal>
      )}

      {diagOpen && (
        <Modal title="Calibrate what you know" onClose={() => { setDiagOpen(false); setDiagSession(null); setDiagError(null); }}>
          {diagError && <Notice tone="risk" icon={CircleAlert} role="alert">{diagError}</Notice>}
          {diagLoading ? <div className="flex items-center gap-2 py-6 text-[13px] text-ink-2" role="status"><Spinner /> Finding the next question</div>
          : !diagSession ? (
            <>
              <p className="text-[13px] leading-relaxed text-ink-2">A few questions along the prerequisites find out where you stand, so that your path starts at the right place.</p>
              <Labeled label="Domain">
                <select value={diagDomain} onChange={(e) => setDiagDomain(e.target.value)} className="field">
                  <option value="ALL">All domains</option>
                  {Array.from(new Set(concepts.map((c: any) => c.domain || 'General'))).sort().map((d: string) => <option key={d} value={d}>{d}</option>)}
                </select>
              </Labeled>
              <button onClick={() => handleStartDiagnostic()} className="btn-primary w-full">Start the pre-test</button>
            </>
          ) : diagSession.done ? (
            <>
              <Notice tone="ok" icon={CircleCheck} title="You are calibrated">{diagSession.summary || diagSession.message}</Notice>
              {diagSession.calibratedKnown?.length > 0 && <p className="text-[13px] leading-relaxed"><span className="font-semibold text-ok">You know:</span> {diagSession.calibratedKnown.join(', ')}</p>}
              {diagSession.calibratedWeak?.length > 0 && <p className="text-[13px] leading-relaxed"><span className="font-semibold text-warn">To strengthen:</span> {diagSession.calibratedWeak.join(', ')}</p>}
            </>
          ) : diagSession.question ? (
            <>
              <div className="flex justify-between gap-3 text-xs tabular-nums text-ink-2">
                <span>Question {diagSession.stepNumber} of {diagSession.maxSteps}</span>
                <span>{diagSession.conceptName}, concept {diagSession.dagIndex} of {diagSession.totalConceptsInDag}</span>
              </div>
              <Meter label="Progress" total={diagSession.maxSteps} parts={[{ value: diagSession.stepNumber, tone: 'accent', label: 'Question' }]} />
              <p className="text-[15px] font-medium leading-relaxed">{diagSession.question.question}</p>
              <div className="grid gap-2">
                {(diagSession.question.options || []).map((opt: string, idx: number) => <button key={idx} onClick={() => handleAnswerDiagnostic(idx)} className="choice">{opt}</button>)}
              </div>
            </>
          ) : <p className="text-[13px] text-ink-2">{diagSession.message || 'There is no question for this domain yet.'}</p>}
        </Modal>
      )}

      {explainTarget && (
        <Modal title={`Explain: ${explainTarget.name}`} onClose={() => setExplainTarget(null)}>
          <p className="text-[13px] leading-relaxed text-ink-2">Write one to three sentences from memory. They are compared with your material: what you covered, what is missing, and what contradicts it.</p>
          <form onSubmit={handleSubmitExplanation} className="space-y-3">
            <textarea rows={4} autoFocus aria-label={`Explain ${explainTarget.name}`} value={explainText} onChange={(e) => setExplainText(e.target.value)} className="field !text-[15px]" />
            <button type="submit" disabled={explaining || explainText.trim().length < 3} className="btn-primary w-full">{explaining && <Spinner />}{explaining ? 'Checking against your material' : 'Check my explanation'}</button>
          </form>
          {explainError && <Notice tone="risk" icon={CircleAlert} role="alert">{explainError}</Notice>}
          {explainResult?.verification && (
            <div role="status" className="space-y-4 border-t pt-4">
              <div className="text-[15px] font-semibold">{humanize(explainResult.verification.verdict)}</div>
              <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
                <Stat label="Score" value={`${Math.round((explainResult.verification.comprehensionScore || 0) * 100)}%`} />
                <Stat label="Coverage" value={`${explainResult.verification.semanticCoveragePct ?? 0}%`} />
                <Stat label="Accuracy" value={`${explainResult.verification.nliAccuracyPct ?? 0}%`} />
                <Stat label="Mastery" value={explainResult.updatedState ? `${explainResult.updatedState.masteryPct}%` : 'unchanged'} />
              </div>
              <Points title="Covered" points={explainResult.verification.coveredPoints} color="text-ok" />
              <Points title="Missing" points={explainResult.verification.missingPoints} color="text-warn" />
              <Points title="Contradicts your material" points={explainResult.verification.misconceptions} color="text-risk" />
              <Points title="Could not be checked with your material, may still be right" points={explainResult.verification.unverifiedPoints} color="text-ink-2" />
            </div>
          )}
        </Modal>
      )}

      {studyTarget && (
        <StudyDrawer
          target={studyTarget}
          onClose={() => setStudyTarget(null)}
          onQuiz={handleOpenMicroQuiz}
          onMaterialAdded={() => {
            refreshRecommendations();
            loadInitial();
          }}
        />
      )}
    </Page>
  );
}
