import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import axios from 'axios';
import {
  Compass,
  Search,
  Sparkles,
  CheckCircle2,
  AlertCircle,
  BookOpen,
  ArrowRight,
  Route,
  FileText,
  Download,
  Printer
} from 'lucide-react';

export default function LearningPage() {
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

  const refreshRecommendations = async () => {
    try {
      const [recRes, metRes] = await Promise.all([
        axios.get('/api/learning/behavior-recommendations'),
        axios.get('/api/learning/recommender-metrics')
      ]);
      setRecommendations(recRes.data?.recommendations || []);
      setTopicReadiness(recRes.data?.topicReadiness || []);
      setBehaviorEvents(recRes.data?.eventCount || 0);
      setMetrics(metRes.data || null);
    } catch (err) {
      console.error(err);
    }
  };

  useEffect(() => {
    const loadInitial = async () => {
      try {
        const [conceptsRes] = await Promise.all([
          axios.get('/api/concepts'),
          refreshRecommendations()
        ]);
        const sorted = (conceptsRes.data || []).sort((a: any, b: any) =>
          (a.name || '').localeCompare(b.name || '')
        );
        setConcepts(sorted);
        if (sorted.length > 0) {
          const defaultTarget = sorted.find((c: any) => c.name === 'Transactions') || sorted[0];
          setSelectedConceptId(defaultTarget.id);
        }
      } catch (err) {
        console.error(err);
      }
    };
    loadInitial();
  }, []);

  const handleMarkMastery = async (conceptId: string, conceptName: string, actionType: 'MARK_MASTERED' | 'MARK_NEEDS_REVIEW') => {
    try {
      await axios.post('/api/learning/behavior', {
        actionType,
        targetId: conceptId,
        targetName: conceptName
      });
      refreshRecommendations();
    } catch (err) {
      console.error(err);
    }
  };

  useEffect(() => {
    if (!selectedConceptId) return;
    const fetchPath = async () => {
      setLoadingPath(true);
      try {
        const [pathRes, diagRes] = await Promise.all([
          axios.get(`/api/learning/path/${selectedConceptId}`, {
            params: {
              pruneMastered,
              maxMinutes: maxMinutes ? Number(maxMinutes) : undefined
            }
          }),
          axios.get(`/api/learning/diagnose/${selectedConceptId}`)
        ]);
        setPathData(pathRes.data);
        setDiagnosis(diagRes.data);
      } catch (err) {
        console.error(err);
      } finally {
        setLoadingPath(false);
      }
    };
    fetchPath();
  }, [selectedConceptId, pruneMastered, maxMinutes]);

  const handleRunSimulation = async (overrideStrategy?: string) => {
    setSimulating(true);
    try {
      const res = await axios.post('/api/learning/simulate', {
        strategy: overrideStrategy || simStrategy,
        dailyMinutes: simMinutes,
        horizonDays: simDays,
        targetConceptId: selectedConceptId || undefined
      });
      setSimResult(res.data);
    } catch (err) {
      console.error(err);
    } finally {
      setSimulating(false);
    }
  };

  const handleStartDiagnostic = async (overrideDomain?: string) => {
    const dom = overrideDomain ?? diagDomain;
    setDiagLoading(true);
    try {
      const res = await axios.post('/api/learning/diagnostic-test/start', { domain: dom });
      setDiagSession(res.data);
    } catch (err) {
      console.error(err);
    } finally {
      setDiagLoading(false);
    }
  };

  const handleAnswerDiagnostic = async (pickedIdx: number) => {
    if (!diagSession?.sessionId || !diagSession?.question) return;
    setDiagLoading(true);
    try {
      const res = await axios.post('/api/learning/diagnostic-test/answer', {
        sessionId: diagSession.sessionId,
        stepNumber: diagSession.stepNumber,
        selectedIndex: pickedIdx
      });
      setDiagSession(res.data);
      if (res.data?.done) {
        refreshRecommendations();
      }
    } catch (err) {
      console.error(err);
    } finally {
      setDiagLoading(false);
    }
  };

  const handleSubmitExplanation = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!explainTarget || explainText.trim().length < 3) return;
    setExplaining(true);
    try {
      const res = await axios.post(`/api/learning/concepts/${explainTarget.id}/verify-explanation`, {
        explanation: explainText.trim()
      });
      setExplainResult(res.data);
      refreshRecommendations();
    } catch (err) {
      console.error(err);
    } finally {
      setExplaining(false);
    }
  };

  const handleAcceptRecommendation = async (rec: any, rankIdx: number) => {
    setSelectedConceptId(rec.id);
    try {
      await axios.post('/api/learning/behavior', {
        actionType: 'REC_ACCEPTED',
        targetId: rec.id,
        targetName: rec.channel || 'ZPD_FRONTIER',
        queryText: String(rankIdx + 1)
      });
      refreshRecommendations();
    } catch (err) {
      console.error(err);
    }
  };

  const handleOpenMicroQuiz = async (conceptId: string, conceptName: string) => {
    setLoadingQuiz(true);
    setQuizAnswers({});
    setQuizResult(null);
    try {
      const res = await axios.post(`/api/learning/concepts/${conceptId}/micro-quiz`);
      setActiveQuiz(res.data?.questions?.length ? res.data : { conceptId, conceptName, questions: [] });
    } catch (err) {
      console.error(err);
    } finally {
      setLoadingQuiz(false);
    }
  };

  const handleSubmitMicroQuiz = async () => {
    if (!activeQuiz || !activeQuiz.questions?.length) return;
    let correct = 0;
    activeQuiz.questions.forEach((q: any, idx: number) => {
      if (quizAnswers[idx] === q.correctIndex) correct++;
    });
    try {
      const res = await axios.post(`/api/learning/concepts/${activeQuiz.conceptId}/quiz-submit`, {
        attemptId: activeQuiz.attemptId,
        answers: activeQuiz.questions.map((_: any, idx: number) => quizAnswers[idx] ?? null)
      });
      setQuizResult({ correct, total: activeQuiz.questions.length, state: res.data });
      refreshRecommendations();
    } catch (err) {
      console.error(err);
    }
  };

  const runSearch = async (qText: string) => {
    const trimmed = qText.trim();
    if (!trimmed) return;
    setQuery(trimmed);
    setSearching(true);
    try {
      const res = await axios.get('/api/learning/search', { params: { q: trimmed } });
      setSearchResults(res.data);
    } catch (err) {
      console.error(err);
    } finally {
      setSearching(false);
    }
  };

  const handleSearch = async (e: React.FormEvent) => {
    e.preventDefault();
    runSearch(query);
  };

  const highlightText = (text: string, q: string) => {
    const tokens = (q || '')
      .toLowerCase()
      .split(/[^a-z0-9]+/)
      .filter((t) => t.length >= 3);
    if (!tokens.length) return text;
    const regex = new RegExp(`(${tokens.map((t) => t.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|')})`, 'gi');
    return text.split(regex).map((part, i) =>
      tokens.includes(part.toLowerCase()) ? (
        <mark key={i} className="bg-indigo-500/30 text-indigo-100 rounded px-0.5">{part}</mark>
      ) : (
        part
      )
    );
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

  return (
    <div className="p-8 h-full overflow-y-auto bg-slate-950 text-slate-200">
      <div className="max-w-7xl mx-auto space-y-8">
        {/* Header */}
        <div>
          <h1 className="text-3xl font-bold tracking-tight text-white flex items-center gap-3">
            <Compass className="w-8 h-8 text-indigo-400" />
            Study Paths & Hybrid Graph Search
          </h1>
          <p className="text-slate-400 text-sm mt-1">
            Traverse prerequisite chains in Neo4j, discover what to study next, and run grounded semantic + graph retrieval across your materials.
          </p>
        </div>

        {/* Hybrid GraphRAG Search */}
        <div className="bg-slate-900/50 border border-slate-800 rounded-2xl p-6">
          <h2 className="text-xl font-bold text-white flex items-center gap-2 mb-4">
            <Search className="w-5 h-5 text-sky-400" />
            Grounded Hybrid Search (Vector + Graph)
          </h2>
          <form onSubmit={handleSearch} className="flex flex-col sm:flex-row gap-3 mb-5">
            <input
              type="text"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder="Ask a technical question (e.g., How do joins or process scheduling work?)..."
              className="flex-1 bg-slate-950 border border-slate-800 rounded-xl px-4 py-3 text-slate-200 focus:outline-none focus:border-indigo-500"
            />
            <button
              type="submit"
              disabled={searching}
              className="flex items-center justify-center gap-2 bg-indigo-600 hover:bg-indigo-500 disabled:bg-indigo-600/50 text-white px-6 py-3 rounded-xl font-semibold transition-all"
            >
              {searching ? <div className="animate-spin rounded-full h-4 w-4 border-b-2 border-white"></div> : <Sparkles className="w-4 h-4" />}
              {searching ? 'Searching...' : 'Search Graph'}
            </button>
          </form>

          {searchResults && (
            <div className="space-y-4">
              {searchResults.answer && (
                <div className={`rounded-xl p-4 border ${searchResults.grounded ? 'bg-indigo-950/35 border-indigo-500/35' : 'bg-amber-950/25 border-amber-500/30'}`}>
                  <div className="flex flex-wrap items-center justify-between gap-2 mb-2">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className={`text-xs font-bold uppercase tracking-wider px-2.5 py-0.5 rounded-full ${searchResults.grounded ? 'bg-emerald-500/15 text-emerald-300 border border-emerald-500/30' : 'bg-amber-500/15 text-amber-300 border border-amber-500/30'}`}>
                        {searchResults.grounded ? 'Grounded Answer' : 'Not Covered in Notes'}
                      </span>
                      {searchResults.nliVerified && (
                        <span className="text-[11px] font-semibold px-2 py-0.5 rounded-full bg-sky-500/15 text-sky-300 border border-sky-500/30">
                          NLI Verified {searchResults.nliScore > 0 ? `• ${Math.round(searchResults.nliScore * 100)}%` : ''}
                        </span>
                      )}
                    </div>
                    {typeof searchResults.confidence === 'number' && searchResults.confidence > 0 && (
                      <span className="text-xs text-slate-400">
                        Confidence: <strong className="text-slate-200">{Math.round(searchResults.confidence * 100)}%</strong>
                      </span>
                    )}
                  </div>
                  <p className="text-sm text-slate-100 leading-relaxed">{searchResults.answer}</p>
                  {searchResults.keyPoints?.length > 1 && (
                    <ul className="mt-2.5 space-y-1.5 pl-4 list-disc text-xs text-slate-300">
                      {searchResults.keyPoints.slice(0, 3).map((kp: string, kIdx: number) => (
                        <li key={kIdx}>{kp}</li>
                      ))}
                    </ul>
                  )}
                  {searchResults.citations?.length > 0 && (
                    <div className="flex flex-wrap gap-1.5 mt-3 pt-2.5 border-t border-slate-800/70">
                      {searchResults.citations.map((cit: any) => (
                        <Link
                          key={`${cit.index}-${cit.chunkId}`}
                          to={`/resources/${cit.resourceId}`}
                          className="text-xs px-2 py-0.5 rounded-md bg-slate-900 border border-slate-700 text-indigo-300 hover:border-indigo-400"
                        >
                          [{cit.index}] {cit.resourceTitle} • p.{cit.pageNumber}
                        </Link>
                      ))}
                    </div>
                  )}
                  {searchResults.followUpQuestions?.length > 0 && (
                    <div className="flex flex-wrap items-center gap-1.5 mt-3 pt-2.5 border-t border-slate-800/70">
                      <span className="text-[11px] text-slate-400 mr-1">Follow-up:</span>
                      {searchResults.followUpQuestions.map((fq: string, fIdx: number) => (
                        <button
                          key={fIdx}
                          type="button"
                          onClick={() => runSearch(fq)}
                          className="text-xs px-2.5 py-1 rounded-full bg-slate-900/90 border border-slate-700 text-slate-300 hover:border-indigo-400 hover:text-white transition-colors"
                        >
                          {fq}
                        </button>
                      ))}
                    </div>
                  )}
                </div>
              )}

              {searchResults.relatedConcepts?.length > 0 && (
                <div className="flex flex-wrap items-center gap-2 pb-2 border-b border-slate-800/80">
                  <span className="text-xs font-semibold uppercase text-slate-500 mr-1">Graph Concepts:</span>
                  {searchResults.relatedConcepts.map((rc: any) => (
                    <button
                      key={rc.id}
                      onClick={() => setSelectedConceptId(rc.id)}
                      className="text-xs px-2.5 py-1 rounded-full bg-indigo-500/15 text-indigo-300 border border-indigo-500/30 hover:bg-indigo-500/25 transition-colors"
                    >
                      {rc.name}
                    </button>
                  ))}
                </div>
              )}

              {searchResults.results?.length === 0 ? (
                <p className="text-sm text-slate-400">No matching passages found in your uploaded resources.</p>
              ) : (
                <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                  {searchResults.results.map((r: any, idx: number) => (
                    <div key={r.chunkId} className="bg-slate-950 border border-slate-800 rounded-xl p-4 flex flex-col justify-between">
                      <div>
                        <div className="flex items-center justify-between gap-2 mb-2">
                          <Link to={`/resources/${r.resourceId}`} className="text-sm font-bold text-indigo-400 hover:underline flex items-center gap-1.5">
                            <span className="text-xs px-1.5 py-0.5 rounded bg-indigo-500/20 text-indigo-300">[{idx + 1}]</span>
                            <FileText className="w-4 h-4" />
                            {r.resourceTitle}
                          </Link>
                          <span className="text-xs px-2 py-0.5 rounded bg-emerald-500/15 text-emerald-400 border border-emerald-500/20 font-semibold">
                            Score: {r.score}
                          </span>
                        </div>
                        <p className="text-xs text-slate-300 leading-relaxed line-clamp-5 mb-3">{highlightText(r.content, searchResults.query)}</p>
                      </div>
                      <div className="flex flex-wrap items-center justify-between gap-2 pt-2 border-t border-slate-800/60 text-xs text-slate-500">
                        <span>{r.topic} • Page {r.pageNumber}</span>
                        <div className="flex flex-wrap gap-1">
                          {r.concepts?.slice(0, 3).map((cn: string) => (
                            <span key={cn} className="px-2 py-0.5 rounded bg-slate-900 text-slate-300 border border-slate-800">{cn}</span>
                          ))}
                        </div>
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}
        </div>

        {/* Learning Path & Recommendations */}
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
          {/* Left: Prerequisite Learning Path */}
          <div className="lg:col-span-7 bg-slate-900/40 border border-slate-800 rounded-2xl p-6">
            <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 mb-5">
              <h2 className="text-xl font-bold text-white flex items-center gap-2">
                <Route className="w-5 h-5 text-indigo-400" />
                Prerequisite Learning Path
              </h2>
              <div className="flex flex-wrap items-center gap-2">
                <select
                  value={diagDomain}
                  onChange={(e) => setDiagDomain(e.target.value)}
                  className="bg-slate-950 border border-slate-800 rounded-xl px-2.5 py-2 text-xs text-slate-300 focus:outline-none focus:border-sky-500"
                >
                  <option value="ALL">All Domains</option>
                  {Array.from(new Set(concepts.map((c: any) => c.domain || 'General'))).sort().map((d: string) => (
                    <option key={d} value={d}>{d}</option>
                  ))}
                </select>
                <button
                  onClick={() => handleStartDiagnostic()}
                  className="text-xs px-3 py-2 rounded-xl bg-sky-500/15 hover:bg-sky-500/30 text-sky-300 border border-sky-500/30 font-semibold transition-colors"
                >
                  Calibrate (Pre-Test)
                </button>
                <label className="inline-flex items-center gap-1.5 text-xs text-slate-300 bg-slate-950 border border-slate-800 px-2.5 py-2 rounded-xl cursor-pointer">
                  <input
                    type="checkbox"
                    checked={pruneMastered}
                    onChange={(e) => setPruneMastered(e.target.checked)}
                    className="rounded border-slate-700"
                  />
                  Prune Mastered
                </label>
                <input
                  type="number"
                  min={5}
                  placeholder="Max min"
                  value={maxMinutes}
                  onChange={(e) => setMaxMinutes(e.target.value)}
                  className="w-24 bg-slate-950 border border-slate-800 rounded-xl px-2.5 py-2 text-xs text-slate-200 focus:outline-none focus:border-indigo-500"
                />
                <select
                  value={selectedConceptId}
                  onChange={(e) => setSelectedConceptId(e.target.value)}
                  className="bg-slate-950 border border-slate-800 rounded-xl px-3 py-2 text-sm text-slate-200 focus:outline-none focus:border-indigo-500"
                >
                  {concepts.map((c: any) => (
                    <option key={c.id} value={c.id}>
                      {c.name} ({c.domain || 'General'})
                    </option>
                  ))}
                </select>
              </div>
            </div>

            {pathData && (
              <div className="space-y-3 mb-5">
                <div className="flex flex-wrap items-center justify-between gap-3 text-xs">
                  <div className="flex flex-wrap gap-2">
                    <span className="px-3 py-1 rounded-lg bg-slate-950 border border-slate-800 text-slate-300">
                      Active Steps: <strong>{pathData.totalSteps}</strong>
                    </span>
                    <span className="px-3 py-1 rounded-lg bg-indigo-500/10 border border-indigo-500/20 text-indigo-300">
                      Est. Time: <strong>{pathData.totalMinutes || 0} min</strong>
                    </span>
                    <span className="px-3 py-1 rounded-lg bg-emerald-500/10 border border-emerald-500/20 text-emerald-400">
                      Covered: <strong>{pathData.coveredSteps}</strong>
                    </span>
                    <span className="px-3 py-1 rounded-lg bg-amber-500/10 border border-amber-500/20 text-amber-400">
                      Missing: <strong>{pathData.missingSteps}</strong>
                    </span>
                  </div>
                  <div className="flex gap-2">
                    <button
                      onClick={handleExportPathMarkdown}
                      className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-indigo-600/20 hover:bg-indigo-600/40 text-indigo-300 border border-indigo-500/30 font-semibold transition-colors"
                    >
                      <Download className="w-3.5 h-3.5" /> Export .md
                    </button>
                    <button
                      onClick={() => window.print()}
                      className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-200 border border-slate-700 font-semibold transition-colors"
                    >
                      <Printer className="w-3.5 h-3.5" /> Print
                    </button>
                  </div>
                </div>
                {pathData.skippedMasteredSteps?.length > 0 && (
                  <div className="text-xs bg-emerald-950/25 border border-emerald-500/25 rounded-xl px-3.5 py-2 text-emerald-300">
                    Pruned {pathData.skippedMasteredSteps.length} mastered &amp; fresh prerequisite(s):{' '}
                    <span className="text-emerald-200/90">
                      {pathData.skippedMasteredSteps.map((s: any) => s.name).join(', ')}
                    </span>
                  </div>
                )}
              </div>
            )}

            {diagnosis && (
              <div className={`mb-5 rounded-xl p-4 border ${diagnosis.severity === 'CRITICAL' ? 'bg-rose-950/30 border-rose-500/35' : diagnosis.severity === 'MODERATE' ? 'bg-amber-950/25 border-amber-500/30' : 'bg-emerald-950/20 border-emerald-500/25'}`}>
                <div className="flex flex-wrap items-center justify-between gap-2 mb-1.5">
                  <span className="text-xs font-bold uppercase tracking-wider text-white">
                    Knowledge Gap Diagnosis • {diagnosis.conceptName}
                  </span>
                  <span className={`text-[11px] font-semibold px-2 py-0.5 rounded-full ${diagnosis.severity === 'CRITICAL' ? 'bg-rose-500/20 text-rose-300' : diagnosis.severity === 'MODERATE' ? 'bg-amber-500/20 text-amber-300' : 'bg-emerald-500/20 text-emerald-300'}`}>
                    {diagnosis.severity} • Mastery {diagnosis.masteryPct}%
                  </span>
                </div>
                <p className="text-xs text-slate-200 leading-relaxed">{diagnosis.diagnosis}</p>
                {diagnosis.rootCauses?.length > 0 && (
                  <div className="flex flex-wrap gap-1.5 mt-2.5">
                    {diagnosis.rootCauses.slice(0, 4).map((rc: any) => (
                      <button
                        key={rc.id}
                        onClick={() => setSelectedConceptId(rc.id)}
                        className="text-[11px] px-2.5 py-1 rounded-lg bg-slate-950/90 border border-slate-700 text-amber-200 hover:border-indigo-400"
                      >
                        Fix {rc.name} ({rc.masteryPct}%)
                      </button>
                    ))}
                  </div>
                )}
              </div>
            )}

            {loadingPath ? (
              <div className="py-12 flex justify-center">
                <div className="animate-spin rounded-full h-8 w-8 border-b-2 border-indigo-500"></div>
              </div>
            ) : (
              <div className="space-y-3">
                {(pathData?.steps || []).map((step: any, index: number) => {
                  const isCovered = step.resources && step.resources.length > 0;
                  return (
                    <div key={step.id} className="bg-slate-950 border border-slate-800 rounded-xl p-4">
                      <div className="flex items-start justify-between gap-3">
                        <div className="flex items-center gap-3">
                          <div className={`w-7 h-7 rounded-full flex items-center justify-center text-xs font-bold ${isCovered ? 'bg-emerald-500/20 text-emerald-400 border border-emerald-500/30' : 'bg-amber-500/20 text-amber-400 border border-amber-500/30'}`}>
                            {index + 1}
                          </div>
                          <div>
                            <div className="font-bold text-white text-sm flex items-center gap-2">
                              {step.name}
                              {index === (pathData?.steps?.length || 1) - 1 && (
                                <span className="text-[10px] uppercase px-2 py-0.5 rounded bg-indigo-500/20 text-indigo-300 border border-indigo-500/30">Target</span>
                              )}
                            </div>
                            <div className="text-xs text-slate-500">
                              {step.domain} • {step.difficulty} • ~{step.estimatedMinutes || 10}m • Mastery {step.masteryPct ?? 20}% • Ret. {step.retrievabilityPct ?? 100}%
                            </div>
                          </div>
                        </div>
                        {isCovered ? (
                          <span className="inline-flex items-center gap-1 text-xs font-semibold text-emerald-400">
                            <CheckCircle2 className="w-3.5 h-3.5" /> Covered
                          </span>
                        ) : (
                          <span className="inline-flex items-center gap-1 text-xs font-semibold text-amber-400">
                            <AlertCircle className="w-3.5 h-3.5" /> Missing Material
                          </span>
                        )}
                      </div>

                      {step.description && (
                        <p className="text-xs text-slate-400 mt-2">{step.description}</p>
                      )}

                      <div className="mt-3 pt-2.5 border-t border-slate-800/60 flex flex-wrap items-center justify-between gap-2">
                        <div className="flex flex-wrap gap-1.5">
                          {isCovered && step.resources.map((r: any) => (
                            <Link
                              key={r.id}
                              to={`/resources/${r.id}`}
                              className="inline-flex items-center gap-1 text-xs px-2.5 py-1 rounded-lg bg-indigo-500/10 text-indigo-300 border border-indigo-500/20 hover:bg-indigo-500/20"
                            >
                              <BookOpen className="w-3 h-3" /> {r.title}
                            </Link>
                          ))}
                        </div>
                        <div className="flex gap-1.5">
                          <button
                            onClick={() => { setExplainTarget({ id: step.id, name: step.name }); setExplainText(''); setExplainResult(null); }}
                            className="text-[11px] px-2 py-1 rounded bg-sky-500/15 hover:bg-sky-500/30 text-sky-300 border border-sky-500/25"
                          >
                            Explain
                          </button>
                          <button
                            onClick={() => handleOpenMicroQuiz(step.id, step.name)}
                            className="text-[11px] px-2 py-1 rounded bg-indigo-500/15 hover:bg-indigo-500/30 text-indigo-300 border border-indigo-500/25"
                          >
                            Quiz (3 Qs)
                          </button>
                          <button
                            onClick={() => handleMarkMastery(step.id, step.name, 'MARK_MASTERED')}
                            className="text-[11px] px-2 py-1 rounded bg-emerald-500/10 hover:bg-emerald-500/25 text-emerald-300 border border-emerald-500/20"
                          >
                            Mastered
                          </button>
                          <button
                            onClick={() => handleMarkMastery(step.id, step.name, 'MARK_NEEDS_REVIEW')}
                            className="text-[11px] px-2 py-1 rounded bg-amber-500/10 hover:bg-amber-500/25 text-amber-300 border border-amber-500/20"
                          >
                            Needs Review
                          </button>
                        </div>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </div>

          {/* Right: Behavior-Based Recommendations & Topic Readiness */}
          <div className="lg:col-span-5 bg-slate-900/40 border border-slate-800 rounded-2xl p-6">
            <div className="flex items-center justify-between gap-2 mb-2">
              <h2 className="text-xl font-bold text-white flex items-center gap-2">
                <Sparkles className="w-5 h-5 text-amber-400" />
                Recommended Next
              </h2>
              <span className="text-xs px-2.5 py-1 rounded-full bg-indigo-500/15 text-indigo-300 border border-indigo-500/25">
                {behaviorEvents} behavior signals
              </span>
            </div>
            <p className="text-xs text-slate-400 mb-4">
              Ranked dynamically from your searches, graph views, prerequisite readiness, and mastery feedback.
            </p>

            {metrics && (
              <div className="mb-4 grid grid-cols-3 gap-2 text-center">
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-2">
                  <div className="text-[10px] uppercase text-slate-500">Retention</div>
                  <div className="text-sm font-bold text-emerald-400">{metrics.retentionHealthPct}%</div>
                </div>
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-2">
                  <div className="text-[10px] uppercase text-slate-500">Rec CTR</div>
                  <div className="text-sm font-bold text-sky-400">{metrics.overallCtrPct}%</div>
                </div>
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-2">
                  <div className="text-[10px] uppercase text-slate-500">NDCG@5</div>
                  <div className="text-sm font-bold text-indigo-300">{metrics.ndcgAt5}</div>
                </div>
              </div>
            )}

            {topicReadiness.length > 0 && (
              <div className="mb-5 bg-slate-950 border border-slate-800 rounded-xl p-3.5 space-y-2">
                <div className="text-xs font-semibold uppercase tracking-wider text-slate-400">Topic Readiness</div>
                {topicReadiness.slice(0, 5).map((tr: any) => (
                  <div key={tr.domain} className="space-y-1">
                    <div className="flex justify-between text-xs text-slate-300">
                      <span>{tr.domain}</span>
                      <span>{tr.readinessPct}% ({tr.masteredCount} mastered)</span>
                    </div>
                    <div className="w-full h-1.5 bg-slate-800 rounded-full overflow-hidden">
                      <div className="h-full bg-emerald-500 transition-all" style={{ width: `${tr.readinessPct}%` }} />
                    </div>
                  </div>
                ))}
              </div>
            )}

            {recommendations.length === 0 ? (
              <p className="text-sm text-slate-400 bg-slate-950 border border-slate-800 rounded-xl p-4">
                All concepts are mastered or no recommendations yet!
              </p>
            ) : (
              <div className="space-y-3 max-h-[600px] overflow-y-auto pr-1">
                {recommendations.map((rec: any, rankIdx: number) => (
                  <div
                    key={rec.id}
                    onClick={() => handleAcceptRecommendation(rec, rankIdx)}
                    className="cursor-pointer bg-slate-950 border border-slate-800 hover:border-indigo-500/50 rounded-xl p-4 transition-all"
                  >
                    <div className="flex items-center justify-between gap-2 mb-1">
                      <div className="flex items-center gap-2 min-w-0">
                        <span className="font-bold text-white text-sm truncate">{rec.name}</span>
                        {rec.channel && (
                          <span className="text-[10px] px-1.5 py-0.5 rounded bg-sky-500/15 text-sky-300 border border-sky-500/25 shrink-0">
                            {rec.channel.replaceAll('_', ' ')}
                          </span>
                        )}
                      </div>
                      <span className="text-xs font-semibold px-2 py-0.5 rounded bg-indigo-500/20 text-indigo-300 border border-indigo-500/30 shrink-0">
                        {rec.matchPercent}% match
                      </span>
                    </div>
                    <div className="text-xs text-slate-500 mb-2">
                      {rec.domain} • ~{rec.estimatedMinutes || 10}m • Mastery {rec.masteryPct ?? 20}% • Ret. {rec.retrievabilityPct ?? 100}%
                    </div>
                    {rec.conflictAlert && (
                      <div className="text-[11px] text-rose-300 bg-rose-950/30 border border-rose-500/30 rounded-lg px-2.5 py-1 mb-2">
                        {rec.conflictAlert}
                      </div>
                    )}
                    {rec.reasons?.length > 0 && (
                      <div className="flex flex-wrap gap-1 mb-2.5">
                        {rec.reasons.map((rs: string, i: number) => (
                          <span key={i} className="text-[11px] px-2 py-0.5 rounded bg-slate-900 text-slate-300 border border-slate-800">
                            {rs}
                          </span>
                        ))}
                      </div>
                    )}
                    <div className="flex items-center justify-between gap-2 pt-2 border-t border-slate-800/60">
                      <div className="flex gap-1.5" onClick={(e) => e.stopPropagation()}>
                        <button
                          onClick={() => { setExplainTarget({ id: rec.id, name: rec.name }); setExplainText(''); setExplainResult(null); }}
                          className="text-[11px] px-2 py-0.5 rounded bg-sky-500/15 hover:bg-sky-500/30 text-sky-300 border border-sky-500/25"
                        >
                          Explain
                        </button>
                        <button
                          onClick={() => handleOpenMicroQuiz(rec.id, rec.name)}
                          className="text-[11px] px-2 py-0.5 rounded bg-indigo-500/15 hover:bg-indigo-500/30 text-indigo-300 border border-indigo-500/25"
                        >
                          Micro-Quiz
                        </button>
                        <button
                          onClick={() => handleMarkMastery(rec.id, rec.name, 'MARK_MASTERED')}
                          className="text-[11px] px-2 py-0.5 rounded bg-emerald-500/10 hover:bg-emerald-500/25 text-emerald-300 border border-emerald-500/20"
                        >
                          Mastered
                        </button>
                        <button
                          onClick={() => handleMarkMastery(rec.id, rec.name, 'MARK_NEEDS_REVIEW')}
                          className="text-[11px] px-2 py-0.5 rounded bg-amber-500/10 hover:bg-amber-500/25 text-amber-300 border border-amber-500/20"
                        >
                          Needs Review
                        </button>
                      </div>
                      <span className="text-xs text-indigo-300 flex items-center gap-1">
                        Path <ArrowRight className="w-3.5 h-3.5 shrink-0" />
                      </span>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>

        {/* Flagship Feature 3: What-If Learning Simulator */}
        <div className="bg-slate-900/50 border border-slate-800 rounded-2xl p-6 space-y-4">
          <div className="flex flex-col md:flex-row md:items-center justify-between gap-3">
            <div>
              <h2 className="text-xl font-bold text-white flex items-center gap-2">
                <Sparkles className="w-5 h-5 text-indigo-400" />
                What-If Learning Simulator
              </h2>
              <p className="text-xs text-slate-400 mt-0.5">
                Experiment with study strategies and daily time budgets to project BKT mastery, prerequisite readiness, and FSRS revision schedules.
              </p>
            </div>
            <button
              onClick={() => handleRunSimulation()}
              disabled={simulating}
              className="px-5 py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 disabled:bg-indigo-600/50 text-white text-sm font-semibold shrink-0"
            >
              {simulating ? 'Simulating...' : 'Run Simulation'}
            </button>
          </div>

          <div className="grid grid-cols-1 md:grid-cols-3 gap-4 bg-slate-950 border border-slate-800 rounded-xl p-4">
            <div>
              <label className="block text-xs text-slate-400 mb-1">Study Strategy</label>
              <select
                value={simStrategy}
                onChange={(e) => setSimStrategy(e.target.value)}
                className="w-full bg-slate-900 border border-slate-700 rounded-lg px-3 py-2 text-xs text-white"
              >
                <option value="ROOT_CAUSE_FIRST">Root-Cause Remediation First</option>
                <option value="ZPD_FRONTIER">ZPD Frontier Progression</option>
                <option value="FSRS_RETENTION_FOCUS">FSRS Memory Retention Focus</option>
                <option value="EXAM_CRAM">Exam Cram (Skip Prerequisites)</option>
              </select>
            </div>
            <div>
              <label className="block text-xs text-slate-400 mb-1">Daily Study Budget: <strong className="text-white">{simMinutes} min/day</strong></label>
              <input
                type="range"
                min={15}
                max={180}
                step={15}
                value={simMinutes}
                onChange={(e) => setSimMinutes(Number(e.target.value))}
                className="w-full accent-indigo-500"
              />
            </div>
            <div>
              <label className="block text-xs text-slate-400 mb-1">Horizon: <strong className="text-white">{simDays} days</strong></label>
              <input
                type="range"
                min={7}
                max={30}
                step={1}
                value={simDays}
                onChange={(e) => setSimDays(Number(e.target.value))}
                className="w-full accent-indigo-500"
              />
            </div>
          </div>

          {simResult && (
            <div className="space-y-4">
              <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-3">
                  <div className="text-[11px] text-slate-400">Projected Mastery</div>
                  <div className="text-xl font-bold text-indigo-300">
                    {simResult.projectedMasteryPct}%{' '}
                    <span className="text-xs text-emerald-400">(+{simResult.masteryGainPct}%)</span>
                  </div>
                </div>
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-3">
                  <div className="text-[11px] text-slate-400">Projected Retention</div>
                  <div className="text-xl font-bold text-emerald-400">{simResult.projectedRetrievabilityPct}%</div>
                </div>
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-3">
                  <div className="text-[11px] text-slate-400">Prereq Readiness</div>
                  <div className="text-xl font-bold text-sky-400">{simResult.projectedPrereqReadinessPct}%</div>
                </div>
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-3">
                  <div className="text-[11px] text-slate-400">Mastered Concepts</div>
                  <div className="text-xl font-bold text-amber-300">
                    {simResult.conceptsMasteredCount} / {simResult.totalConcepts}
                  </div>
                </div>
              </div>

              {simResult.revisionSchedule?.length > 0 && (
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-4">
                  <div className="text-xs font-semibold uppercase text-slate-400 mb-2.5">Projected FSRS Revision Schedule</div>
                  <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-2">
                    {simResult.revisionSchedule.map((item: any) => (
                      <div key={item.id} className="bg-slate-900 border border-slate-800 rounded-lg p-2.5 text-xs">
                        <div className="font-semibold text-white truncate">{item.name}</div>
                        <div className="text-slate-400 mt-0.5">
                          M: {item.projectedMasteryPct}% • R: {item.projectedRetrievabilityPct}%
                        </div>
                        <div className="text-[11px] text-indigo-300 mt-1">{item.action}</div>
                      </div>
                    ))}
                  </div>
                </div>
              )}
            </div>
          )}
        </div>

        {/* Grounded Micro-Quiz Modal */}
        {(activeQuiz || loadingQuiz) && (
          <div className="fixed inset-0 z-50 bg-black/70 backdrop-blur-sm flex items-center justify-center p-4">
            <div className="bg-slate-900 border border-slate-700 rounded-2xl max-w-2xl w-full p-6 max-h-[85vh] overflow-y-auto space-y-4">
              <div className="flex items-center justify-between">
                <h3 className="text-lg font-bold text-white">
                  Grounded Micro-Quiz: {activeQuiz?.conceptName || 'Loading...'}
                </h3>
                <button
                  onClick={() => { setActiveQuiz(null); setQuizResult(null); }}
                  className="text-xs px-3 py-1 rounded-lg bg-slate-800 text-slate-300 hover:text-white"
                >
                  Close
                </button>
              </div>
              {loadingQuiz ? (
                <div className="py-10 text-center text-sm text-slate-400">Generating grounded questions from your notes...</div>
              ) : activeQuiz?.questions?.length === 0 ? (
                <div className="py-6 text-sm text-amber-300">No source chunks are linked to this concept yet. Upload material first.</div>
              ) : (
                <>
                  {activeQuiz.questions.map((q: any, qIdx: number) => (
                    <div key={qIdx} className="bg-slate-950 border border-slate-800 rounded-xl p-4 space-y-2.5">
                      <div className="text-sm font-semibold text-white">
                        {qIdx + 1}. {q.question}
                      </div>
                      <div className="grid grid-cols-1 gap-1.5">
                        {q.options.map((opt: string, oIdx: number) => {
                          const picked = quizAnswers[qIdx] === oIdx;
                          const isCorrect = oIdx === q.correctIndex;
                          let cls = 'bg-slate-900 border-slate-800 text-slate-300 hover:border-indigo-500';
                          if (quizResult) {
                            if (isCorrect) cls = 'bg-emerald-500/20 border-emerald-500/50 text-emerald-200';
                            else if (picked) cls = 'bg-rose-500/20 border-rose-500/50 text-rose-200';
                          } else if (picked) {
                            cls = 'bg-indigo-600/30 border-indigo-400 text-white';
                          }
                          return (
                            <button
                              key={oIdx}
                              disabled={!!quizResult}
                              onClick={() => setQuizAnswers((prev) => ({ ...prev, [qIdx]: oIdx }))}
                              className={`text-left text-xs px-3 py-2 rounded-lg border transition-colors ${cls}`}
                            >
                              {opt}
                            </button>
                          );
                        })}
                      </div>
                      {quizResult && (
                        <div className="text-xs text-slate-400 pt-1">
                          <span className="text-indigo-300 font-semibold">{q.resourceTitle} (p.{q.pageNumber}):</span> {q.explanation}
                        </div>
                      )}
                    </div>
                  ))}
                  {!quizResult ? (
                    <button
                      onClick={handleSubmitMicroQuiz}
                      className="w-full py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 text-white text-sm font-semibold"
                    >
                      Submit &amp; Update BKT/FSRS Mastery
                    </button>
                  ) : (
                    <div className="bg-emerald-950/30 border border-emerald-500/30 rounded-xl p-4 text-xs text-emerald-200 space-y-1">
                      <div className="font-bold text-sm">
                        Score: {quizResult.correct} / {quizResult.total} • Updated Mastery: {quizResult.state?.masteryPct}% • Retrievability: {quizResult.state?.retrievabilityPct}%
                      </div>
                      {quizResult.state?.flaggedUpstreamPrerequisites?.length > 0 && (
                        <div className="text-amber-300">
                          Diagnostic remediation flagged weak prerequisites: {quizResult.state.flaggedUpstreamPrerequisites.join(', ')}
                        </div>
                      )}
                    </div>
                  )}
                </>
              )}
            </div>
          </div>
        )}

        {/* Adaptive DAG Diagnostic Pre-Test Modal */}
        {(diagSession || diagLoading) && (
          <div className="fixed inset-0 z-50 bg-black/70 backdrop-blur-sm flex items-center justify-center p-4">
            <div className="bg-slate-900 border border-slate-700 rounded-2xl max-w-xl w-full p-6 space-y-4">
              <div className="flex items-center justify-between">
                <h3 className="text-lg font-bold text-white">Adaptive DAG Diagnostic Pre-Test</h3>
                <button
                  onClick={() => setDiagSession(null)}
                  className="text-xs px-3 py-1 rounded-lg bg-slate-800 text-slate-300 hover:text-white"
                >
                  Close
                </button>
              </div>
              {diagLoading ? (
                <div className="py-8 text-center text-sm text-slate-400">Calibrating prerequisite frontier...</div>
              ) : diagSession?.done ? (
                <div className="space-y-3 text-xs">
                  <div className="bg-emerald-950/30 border border-emerald-500/30 rounded-xl p-4 text-emerald-200">
                    <div className="font-bold text-sm mb-1">Calibration Complete</div>
                    <p>{diagSession.summary || diagSession.message}</p>
                  </div>
                  {diagSession.calibratedKnown?.length > 0 && (
                    <div className="text-slate-300">
                      <strong className="text-emerald-400">Verified Known:</strong> {diagSession.calibratedKnown.join(', ')}
                    </div>
                  )}
                  {diagSession.calibratedWeak?.length > 0 && (
                    <div className="text-slate-300">
                      <strong className="text-amber-400">Needs Strengthening:</strong> {diagSession.calibratedWeak.join(', ')}
                    </div>
                  )}
                </div>
              ) : diagSession?.question ? (
                <div className="space-y-3">
                  <div className="flex justify-between text-xs text-slate-400">
                    <span>Question {diagSession.stepNumber} of {diagSession.maxSteps}</span>
                    <span>DAG Node #{diagSession.dagIndex} / {diagSession.totalConceptsInDag} ({diagSession.conceptName})</span>
                  </div>
                  <div className="text-sm font-semibold text-white bg-slate-950 border border-slate-800 rounded-xl p-4">
                    {diagSession.question.question}
                  </div>
                  <div className="grid grid-cols-1 gap-2">
                    {(diagSession.question.options || []).map((opt: string, idx: number) => (
                      <button
                        key={idx}
                        onClick={() => handleAnswerDiagnostic(idx)}
                        className="text-left text-xs px-3.5 py-2.5 rounded-xl bg-slate-950 border border-slate-800 text-slate-200 hover:border-sky-400 hover:bg-sky-500/10 transition-colors"
                      >
                        {opt}
                      </button>
                    ))}
                  </div>
                </div>
              ) : null}
            </div>
          </div>
        )}

        {/* Explain-It-Back NLI Verification Modal */}
        {explainTarget && (
          <div className="fixed inset-0 z-50 bg-black/70 backdrop-blur-sm flex items-center justify-center p-4">
            <div className="bg-slate-900 border border-slate-700 rounded-2xl max-w-xl w-full p-6 space-y-4">
              <div className="flex items-center justify-between">
                <h3 className="text-lg font-bold text-white">Explain-It-Back: {explainTarget.name}</h3>
                <button
                  onClick={() => setExplainTarget(null)}
                  className="text-xs px-3 py-1 rounded-lg bg-slate-800 text-slate-300 hover:text-white"
                >
                  Close
                </button>
              </div>
              <p className="text-xs text-slate-400">
                Write 1–3 sentences explaining <strong className="text-slate-200">{explainTarget.name}</strong> in your own words. DeBERTa-v3 NLI will check what you covered, missed, or contradicted.
              </p>
              <form onSubmit={handleSubmitExplanation} className="space-y-3">
                <textarea
                  rows={4}
                  value={explainText}
                  onChange={(e) => setExplainText(e.target.value)}
                  placeholder={`Explain ${explainTarget.name} in your own words...`}
                  className="w-full bg-slate-950 border border-slate-800 rounded-xl p-3 text-xs text-white focus:outline-none focus:border-sky-500"
                />
                <button
                  type="submit"
                  disabled={explaining || explainText.trim().length < 3}
                  className="w-full py-2.5 rounded-xl bg-sky-600 hover:bg-sky-500 disabled:bg-sky-600/50 text-white text-sm font-semibold"
                >
                  {explaining ? 'Verifying with DeBERTa-v3 NLI...' : 'Verify My Understanding'}
                </button>
              </form>
              {explainResult?.verification && (
                <div className="space-y-2.5 text-xs bg-slate-950 border border-slate-800 rounded-xl p-4">
                  <div className="flex items-center justify-between">
                    <span className="font-bold text-white">
                      Verdict: <span className="text-sky-300">{explainResult.verification.verdict}</span>
                    </span>
                    <span className="text-emerald-400 font-semibold">
                      Score: {Math.round((explainResult.verification.comprehensionScore || 0) * 100)}% • Coverage: {explainResult.verification.semanticCoveragePct ?? 0}% • NLI: {explainResult.verification.nliAccuracyPct ?? 0}% • Mastery: {explainResult.updatedState ? `${explainResult.updatedState.masteryPct}%` : 'not updated'}
                    </span>
                  </div>
                  {explainResult.verification.coveredPoints?.length > 0 && (
                    <div>
                      <div className="font-semibold text-emerald-400 mb-1">Covered Accurately:</div>
                      <ul className="list-disc pl-4 space-y-0.5 text-slate-300">
                        {explainResult.verification.coveredPoints.map((p: string, i: number) => <li key={i}>{p}</li>)}
                      </ul>
                    </div>
                  )}
                  {explainResult.verification.missingPoints?.length > 0 && (
                    <div>
                      <div className="font-semibold text-amber-400 mb-1">Missing Key Ideas:</div>
                      <ul className="list-disc pl-4 space-y-0.5 text-slate-300">
                        {explainResult.verification.missingPoints.map((p: string, i: number) => <li key={i}>{p}</li>)}
                      </ul>
                    </div>
                  )}
                  {explainResult.verification.misconceptions?.length > 0 && (
                    <div>
                      <div className="font-semibold text-rose-400 mb-1">Misconceptions Detected (NLI Contradiction):</div>
                      <ul className="list-disc pl-4 space-y-0.5 text-rose-200">
                        {explainResult.verification.misconceptions.map((p: string, i: number) => <li key={i}>{p}</li>)}
                      </ul>
                    </div>
                  )}
                </div>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
