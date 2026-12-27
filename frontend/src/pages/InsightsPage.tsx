import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import axios from 'axios';
import {
  ShieldCheck,
  AlertTriangle,
  CheckCircle2,
  HelpCircle,
  GitBranch,
  Search,
  RefreshCw,
  BookOpen,
  Layers
} from 'lucide-react';

export default function InsightsPage() {
  const [data, setData] = useState<any>(null);
  const [curation, setCuration] = useState<any>({ candidates: [], duplicates: [] });
  const [benchmark, setBenchmark] = useState<any>(null);
  const [runningBenchmark, setRunningBenchmark] = useState(false);
  const [nliLoadingKey, setNliLoadingKey] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [filter, setFilter] = useState<string>('ALL');
  const [search, setSearch] = useState<string>('');
  const [gapTab, setGapTab] = useState<'UNCOVERED' | 'WEAK'>('UNCOVERED');

  const fetchOverview = async () => {
    setLoading(true);
    try {
      const [overviewRes, curationRes] = await Promise.all([
        axios.get('/api/analysis/overview'),
        axios.get('/api/analysis/curation')
      ]);
      setData(overviewRes.data);
      setCuration(curationRes.data || { candidates: [], duplicates: [] });
    } catch (err) {
      console.error(err);
    } finally {
      setLoading(false);
    }
  };

  const handlePromoteCandidate = async (id: string) => {
    try {
      await axios.post(`/api/analysis/concepts/${id}/promote`, {});
      fetchOverview();
    } catch (err) {
      console.error(err);
    }
  };

  const handleDeleteCandidate = async (id: string) => {
    try {
      await axios.delete(`/api/analysis/concepts/${id}`);
      fetchOverview();
    } catch (err) {
      console.error(err);
    }
  };

  const handleMergeConcepts = async (keepId: string, mergeId: string) => {
    try {
      await axios.post('/api/analysis/concepts/merge', { keepId, mergeId });
      fetchOverview();
    } catch (err) {
      console.error(err);
    }
  };

  const handleRunNli = async (chunkAId: string, chunkBId: string) => {
    const key = `${chunkAId}-${chunkBId}`;
    setNliLoadingKey(key);
    try {
      await axios.post('/api/analysis/conflicts/nli', { chunkAId, chunkBId });
      fetchOverview();
    } catch (err) {
      console.error(err);
    } finally {
      setNliLoadingKey(null);
    }
  };

  const handleRunBenchmark = async () => {
    setRunningBenchmark(true);
    try {
      const res = await axios.get('/api/analysis/benchmark');
      setBenchmark(res.data);
    } catch (err) {
      console.error(err);
    } finally {
      setRunningBenchmark(false);
    }
  };

  const handleReviewConflict = async (chunkAId: string, chunkBId: string, status: string) => {
    try {
      await axios.post('/api/analysis/conflicts/review', { chunkAId, chunkBId, status });
      fetchOverview();
    } catch (err) {
      console.error(err);
    }
  };

  const handleApproveLink = async (sourceId: string, targetId: string) => {
    try {
      await axios.post('/api/analysis/links/approve', { sourceId, targetId });
      fetchOverview();
    } catch (err) {
      console.error(err);
    }
  };

  const handleApprovePrerequisite = async (sourceId: string, targetId: string, confidence: number) => {
    try {
      await axios.post('/api/analysis/prerequisites/approve', { sourceId, targetId, confidence });
      fetchOverview();
    } catch (err: any) {
      alert(err?.response?.data?.error || 'Could not approve prerequisite.');
    }
  };

  useEffect(() => {
    fetchOverview();
  }, []);

  if (loading && !data) {
    return (
      <div className="flex h-full items-center justify-center bg-slate-950">
        <div className="animate-spin rounded-full h-10 w-10 border-b-2 border-indigo-500"></div>
      </div>
    );
  }

  const summary = data?.summary || {};
  const concepts = data?.concepts || [];
  const conflicts = data?.conflicts || [];
  const bridges = data?.crossTopicBridges || [];
  const gaps = data?.knowledgeGaps || [];
  const weaklyConnected = data?.weaklyConnected || [];
  const missingLinks = data?.missingLinks || [];

  const filteredConcepts = concepts
    .filter((c: any) => filter === 'ALL' || c.confidenceLevel === filter)
    .filter((c: any) => {
      const q = search.trim().toLowerCase();
      if (!q) return true;
      return (
        (c.name || '').toLowerCase().includes(q) ||
        (c.domain || '').toLowerCase().includes(q)
      );
    });

  const badgeFor = (level: string) => {
    switch (level) {
      case 'HIGH':
        return (
          <span className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-semibold bg-emerald-500/15 text-emerald-400 border border-emerald-500/30">
            <CheckCircle2 className="w-3.5 h-3.5" /> High Confidence
          </span>
        );
      case 'CONTESTED':
        return (
          <span className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-semibold bg-rose-500/15 text-rose-400 border border-rose-500/30">
            <AlertTriangle className="w-3.5 h-3.5" /> Contested
          </span>
        );
      case 'SINGLE_SOURCE':
        return (
          <span className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-semibold bg-amber-500/15 text-amber-400 border border-amber-500/30">
            <HelpCircle className="w-3.5 h-3.5" /> Single Source
          </span>
        );
      default:
        return (
          <span className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-semibold bg-slate-800 text-slate-400 border border-slate-700">
            Uncovered Gap
          </span>
        );
    }
  };

  return (
    <div className="p-8 h-full overflow-y-auto bg-slate-950 text-slate-200">
      <div className="max-w-7xl mx-auto space-y-8">
        {/* Header */}
        <div className="flex flex-col md:flex-row justify-between items-start md:items-center gap-4">
          <div>
            <h1 className="text-3xl font-bold tracking-tight text-white flex items-center gap-3">
              <ShieldCheck className="w-8 h-8 text-indigo-400" />
              Knowledge Validation & Insights
            </h1>
            <p className="text-slate-400 text-sm mt-1">
              Confidence scoring, cross-source semantic conflict detection, cross-topic bridges, and coverage gaps computed directly from Neo4j.
            </p>
          </div>
          <button
            onClick={fetchOverview}
            disabled={loading}
            className="flex items-center gap-2 bg-slate-900 border border-slate-800 hover:bg-slate-800 text-slate-200 px-4 py-2.5 rounded-xl text-sm font-semibold transition-all"
          >
            <RefreshCw className={`w-4 h-4 ${loading ? 'animate-spin' : ''}`} />
            Refresh Analysis
          </button>
        </div>

        {/* Summary KPI Cards */}
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-4">
          <div className="bg-slate-900/60 border border-slate-800 rounded-2xl p-5">
            <div className="text-xs font-semibold uppercase tracking-wider text-slate-400">Consistency Index</div>
            <div className="text-3xl font-bold text-indigo-400 mt-2">{summary.globalConsistencyIndex ?? 0}%</div>
            <div className="text-xs text-slate-500 mt-1">{summary.totalResources ?? 0} resources • {summary.totalChunks ?? 0} chunks</div>
          </div>
          <div className="bg-slate-900/60 border border-emerald-500/20 rounded-2xl p-5">
            <div className="text-xs font-semibold uppercase tracking-wider text-emerald-400">High Confidence</div>
            <div className="text-3xl font-bold text-white mt-2">{summary.highConfidenceCount ?? 0}</div>
            <div className="text-xs text-slate-500 mt-1">Corroborated by 2+ sources</div>
          </div>
          <div className="bg-slate-900/60 border border-amber-500/20 rounded-2xl p-5">
            <div className="text-xs font-semibold uppercase tracking-wider text-amber-400">Single Source</div>
            <div className="text-3xl font-bold text-white mt-2">{summary.singleSourceCount ?? 0}</div>
            <div className="text-xs text-slate-500 mt-1">Needs 2nd source verification</div>
          </div>
          <div className="bg-slate-900/60 border border-rose-500/20 rounded-2xl p-5">
            <div className="text-xs font-semibold uppercase tracking-wider text-rose-400">Contested / Deviations</div>
            <div className="text-3xl font-bold text-white mt-2">{summary.contestedCount ?? 0}</div>
            <div className="text-xs text-slate-500 mt-1">{conflicts.length} diverging chunk pairs</div>
          </div>
          <div className="bg-slate-900/60 border border-slate-800 rounded-2xl p-5">
            <div className="text-xs font-semibold uppercase tracking-wider text-slate-400">Knowledge Gaps</div>
            <div className="text-3xl font-bold text-white mt-2">{summary.orphanCount ?? 0}</div>
            <div className="text-xs text-slate-500 mt-1">Concepts with 0 resources</div>
          </div>
        </div>

        {/* Cross-Source Conflicts / Semantic Deviations */}
        <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-6">
          <h2 className="text-xl font-bold text-white flex items-center gap-2 mb-4">
            <AlertTriangle className="w-5 h-5 text-rose-400" />
            Cross-Source Semantic Deviations ({conflicts.length})
          </h2>
          {conflicts.length === 0 ? (
            <p className="text-sm text-slate-400 bg-slate-950/60 border border-slate-800/80 rounded-xl p-4">
              No cross-source semantic deviations detected yet. Upload a second resource covering overlapping concepts (e.g., another SQL or OS PDF/notes) to compare claims across sources.
            </p>
          ) : (
            <div className="space-y-4">
              {conflicts.map((cf: any, idx: number) => (
                <div key={idx} className="bg-slate-950 border border-rose-500/25 rounded-xl p-4">
                  <div className="flex flex-wrap items-center justify-between gap-2 mb-3">
                    <div className="flex items-center gap-2.5">
                      <span className="font-bold text-white text-base">Concept: {cf.conceptName}</span>
                      {cf.reviewStatus === 'CONFIRMED_CONFLICT' && (
                        <span className="text-xs font-semibold px-2 py-0.5 rounded bg-rose-500/20 text-rose-300 border border-rose-500/30">
                          Confirmed Conflict
                        </span>
                      )}
                      {cf.reviewStatus === 'ALTERNATIVE_EXPLANATION' && (
                        <span className="text-xs font-semibold px-2 py-0.5 rounded bg-emerald-500/20 text-emerald-300 border border-emerald-500/30">
                          Valid Alternative
                        </span>
                      )}
                      {cf.nliLabel && (
                        <span className={`text-xs font-semibold px-2 py-0.5 rounded border ${
                          cf.nliLabel === 'CONTRADICTION'
                            ? 'bg-rose-500/20 text-rose-300 border-rose-500/30'
                            : cf.nliLabel === 'ENTAILMENT'
                            ? 'bg-emerald-500/20 text-emerald-300 border-emerald-500/30'
                            : 'bg-sky-500/20 text-sky-300 border-sky-500/30'
                        }`}>
                          NLI: {cf.nliLabel} ({Math.round((cf.nliConfidence || 0) * 100)}%)
                        </span>
                      )}
                    </div>
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="text-xs font-semibold px-2.5 py-1 rounded-full bg-rose-500/15 text-rose-400 border border-rose-500/30">
                        Similarity: {cf.similarity} (Below 0.55)
                      </span>
                      <button
                        onClick={() => handleRunNli(cf.chunkAId, cf.chunkBId)}
                        disabled={nliLoadingKey === `${cf.chunkAId}-${cf.chunkBId}`}
                        className="text-xs px-2.5 py-1 rounded-lg bg-indigo-600/20 hover:bg-indigo-600/40 text-indigo-300 border border-indigo-500/30 transition-colors"
                      >
                        {nliLoadingKey === `${cf.chunkAId}-${cf.chunkBId}` ? 'Running NLI...' : 'Run AI NLI'}
                      </button>
                      <button
                        onClick={() => handleReviewConflict(cf.chunkAId, cf.chunkBId, 'CONFIRMED_CONFLICT')}
                        className="text-xs px-2.5 py-1 rounded-lg bg-rose-600/20 hover:bg-rose-600/40 text-rose-300 border border-rose-500/30 transition-colors"
                      >
                        Confirm Conflict
                      </button>
                      <button
                        onClick={() => handleReviewConflict(cf.chunkAId, cf.chunkBId, 'ALTERNATIVE_EXPLANATION')}
                        className="text-xs px-2.5 py-1 rounded-lg bg-emerald-600/20 hover:bg-emerald-600/40 text-emerald-300 border border-emerald-500/30 transition-colors"
                      >
                        Valid Alternative
                      </button>
                    </div>
                  </div>
                  <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                    <div className="bg-slate-900/60 border border-slate-800 rounded-lg p-3">
                      <div className="flex items-center justify-between text-xs text-indigo-400 font-semibold mb-1">
                        <Link to={`/resources/${cf.resAId}`} className="hover:underline">{cf.resATitle}</Link>
                        <span className="text-slate-500">{cf.resATopic} • p.{cf.pageA}</span>
                      </div>
                      <p className="text-xs text-slate-300 leading-relaxed">{cf.snippetA}...</p>
                    </div>
                    <div className="bg-slate-900/60 border border-slate-800 rounded-lg p-3">
                      <div className="flex items-center justify-between text-xs text-indigo-400 font-semibold mb-1">
                        <Link to={`/resources/${cf.resBId}`} className="hover:underline">{cf.resBTitle}</Link>
                        <span className="text-slate-500">{cf.resBTopic} • p.{cf.pageB}</span>
                      </div>
                      <p className="text-xs text-slate-300 leading-relaxed">{cf.snippetB}...</p>
                    </div>
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>

        {/* Cross-Topic Bridges & Knowledge Gaps */}
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
          <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-6">
            <h2 className="text-xl font-bold text-white flex items-center gap-2 mb-4">
              <GitBranch className="w-5 h-5 text-sky-400" />
              Cross-Topic Bridges ({bridges.length})
            </h2>
            {bridges.length === 0 ? (
              <p className="text-sm text-slate-400">No concepts currently span multiple topics.</p>
            ) : (
              <div className="space-y-3 max-h-80 overflow-y-auto pr-1">
                {bridges.map((b: any) => (
                  <div key={b.id} className="flex items-center justify-between bg-slate-950 border border-slate-800 rounded-xl p-3">
                    <div>
                      <div className="font-semibold text-white text-sm">{b.name}</div>
                      <div className="text-xs text-slate-500">{b.domain} • {b.resourceCount} resources</div>
                    </div>
                    <div className="flex flex-wrap gap-1.5 justify-end">
                      {b.topics.map((t: string) => (
                        <span key={t} className="px-2 py-0.5 text-xs font-medium rounded-md bg-sky-500/10 text-sky-400 border border-sky-500/20">
                          {t}
                        </span>
                      ))}
                    </div>
                  </div>
                ))}
              </div>
            )}
          </div>

          <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-6">
            <div className="flex items-center justify-between gap-2 mb-4">
              <h2 className="text-xl font-bold text-white flex items-center gap-2">
                <Layers className="w-5 h-5 text-amber-400" />
                Gaps & Weak Concepts
              </h2>
              <div className="flex gap-1.5 bg-slate-950 p-1 rounded-lg border border-slate-800">
                <button
                  onClick={() => setGapTab('UNCOVERED')}
                  className={`px-2.5 py-1 rounded text-xs font-semibold ${gapTab === 'UNCOVERED' ? 'bg-indigo-600 text-white' : 'text-slate-400 hover:text-white'}`}
                >
                  Uncovered ({gaps.length})
                </button>
                <button
                  onClick={() => setGapTab('WEAK')}
                  className={`px-2.5 py-1 rounded text-xs font-semibold ${gapTab === 'WEAK' ? 'bg-indigo-600 text-white' : 'text-slate-400 hover:text-white'}`}
                >
                  Weakly Connected ({weaklyConnected.length})
                </button>
              </div>
            </div>
            {gapTab === 'UNCOVERED' ? (
              gaps.length === 0 ? (
                <p className="text-sm text-slate-400">Every concept in your graph has supporting material!</p>
              ) : (
                <div className="space-y-2.5 max-h-80 overflow-y-auto pr-1">
                  {gaps.map((g: any) => (
                    <div key={g.id} className="flex items-center justify-between bg-slate-950 border border-slate-800 rounded-xl p-3">
                      <div>
                        <div className="font-semibold text-slate-200 text-sm">{g.name}</div>
                        <div className="text-xs text-slate-500">{g.domain}</div>
                      </div>
                      <span className="text-xs text-amber-400 bg-amber-500/10 border border-amber-500/20 px-2.5 py-1 rounded-md">
                        Missing Material
                      </span>
                    </div>
                  ))}
                </div>
              )
            ) : weaklyConnected.length === 0 ? (
              <p className="text-sm text-slate-400">No weakly connected concepts detected.</p>
            ) : (
              <div className="space-y-2.5 max-h-80 overflow-y-auto pr-1">
                {weaklyConnected.map((w: any) => (
                  <div key={w.id} className="flex items-center justify-between bg-slate-950 border border-slate-800 rounded-xl p-3">
                    <div>
                      <div className="font-semibold text-slate-200 text-sm">{w.name}</div>
                      <div className="text-xs text-slate-500">{w.domain} • {w.chunkCount} chunks • {w.conceptDegree} links</div>
                    </div>
                    <span className="text-xs text-sky-400 bg-sky-500/10 border border-sky-500/20 px-2.5 py-1 rounded-md">
                      {w.reason}
                    </span>
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>

        {/* Inferred Directed Prerequisites (Multi-Criteria + Cycle Guard) */}
        <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-6">
          <div className="flex flex-wrap items-center justify-between gap-2 mb-4">
            <h2 className="text-xl font-bold text-white flex items-center gap-2">
              <GitBranch className="w-5 h-5 text-indigo-400" />
              Inferred Directed Prerequisites ({(data?.suggestedPrerequisites || []).length})
            </h2>
            <span className="text-xs px-2.5 py-1 rounded-full bg-indigo-500/15 text-indigo-300 border border-indigo-500/25">
              Textbook Order + Definitional Asymmetry • DAG Cycle-Guarded
            </span>
          </div>
          {(!data?.suggestedPrerequisites || data.suggestedPrerequisites.length === 0) ? (
            <p className="text-sm text-slate-400">No new directed prerequisite edges inferred yet. Upload multi-page textbooks or lecture notes to discover curriculum order.</p>
          ) : (
            <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
              {data.suggestedPrerequisites.map((sp: any, idx: number) => (
                <div key={idx} className="flex items-center justify-between gap-3 bg-slate-950 border border-slate-800 rounded-xl p-4">
                  <div className="min-w-0 space-y-1">
                    <div className="flex items-center gap-2">
                      <span className="text-sm font-semibold text-white truncate">
                        {sp.sourceName} &rarr; {sp.targetName}
                      </span>
                      <span className="text-[11px] px-2 py-0.5 rounded bg-indigo-500/20 text-indigo-300 border border-indigo-500/30 shrink-0">
                        {sp.confidencePct}% conf
                      </span>
                    </div>
                    <div className="text-xs text-slate-400">{sp.rationale}</div>
                  </div>
                  <button
                    onClick={() => handleApprovePrerequisite(sp.sourceId, sp.targetId, sp.confidence)}
                    className="shrink-0 text-xs font-semibold px-3 py-1.5 rounded-lg bg-indigo-600/25 hover:bg-indigo-600/45 text-indigo-200 border border-indigo-500/40 transition-colors"
                  >
                    + Approve PREREQ
                  </button>
                </div>
              ))}
            </div>
          )}
        </div>

        {/* Suggested Missing Relationships (Co-Occurrence) */}
        <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-6">
          <h2 className="text-xl font-bold text-white flex items-center gap-2 mb-4">
            <GitBranch className="w-5 h-5 text-emerald-400" />
            Suggested Missing Relationships ({missingLinks.length})
          </h2>
          {missingLinks.length === 0 ? (
            <p className="text-sm text-slate-400">No unlinked co-occurring concept pairs detected yet.</p>
          ) : (
            <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-3">
              {missingLinks.map((ml: any, idx: number) => (
                <div key={idx} className="flex items-center justify-between gap-3 bg-slate-950 border border-slate-800 rounded-xl p-3.5">
                  <div className="min-w-0">
                    <div className="text-sm font-semibold text-white truncate">
                      {ml.sourceName} ↔ {ml.targetName}
                    </div>
                    <div className="text-xs text-slate-500 mt-0.5">
                      Co-occur in {ml.coOccurrences} chunks
                    </div>
                  </div>
                  <button
                    onClick={() => handleApproveLink(ml.sourceId, ml.targetId)}
                    className="shrink-0 text-xs font-semibold px-3 py-1.5 rounded-lg bg-emerald-600/20 hover:bg-emerald-600/40 text-emerald-300 border border-emerald-500/30 transition-colors"
                  >
                    + Link
                  </button>
                </div>
              ))}
            </div>
          )}
        </div>

        {/* Concept Curation & Deduplication */}
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
          <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-6">
            <h2 className="text-xl font-bold text-white mb-4">
              Candidate Concepts ({curation.candidates?.length || 0})
            </h2>
            {(!curation.candidates || curation.candidates.length === 0) ? (
              <p className="text-sm text-slate-400">No pending candidate concepts to review.</p>
            ) : (
              <div className="space-y-2.5 max-h-72 overflow-y-auto pr-1">
                {curation.candidates.map((cand: any) => (
                  <div key={cand.id} className="flex items-center justify-between gap-3 bg-slate-950 border border-slate-800 rounded-xl p-3">
                    <div>
                      <div className="font-semibold text-white text-sm">{cand.name}</div>
                      <div className="text-xs text-slate-500">{cand.chunkCount} chunks • {(cand.resourceTitles || []).join(', ')}</div>
                    </div>
                    <div className="flex gap-1.5 shrink-0">
                      <button
                        onClick={() => handlePromoteCandidate(cand.id)}
                        className="text-xs px-2.5 py-1 rounded-lg bg-emerald-600/20 hover:bg-emerald-600/40 text-emerald-300 border border-emerald-500/30"
                      >
                        Verify
                      </button>
                      <button
                        onClick={() => handleDeleteCandidate(cand.id)}
                        className="text-xs px-2.5 py-1 rounded-lg bg-rose-600/20 hover:bg-rose-600/40 text-rose-300 border border-rose-500/30"
                      >
                        Reject
                      </button>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </div>

          <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-6">
            <h2 className="text-xl font-bold text-white mb-4">
              Near-Duplicate Concepts ({curation.duplicates?.length || 0})
            </h2>
            {(!curation.duplicates || curation.duplicates.length === 0) ? (
              <p className="text-sm text-slate-400">No near-duplicate concepts (similarity &ge; 0.82) detected.</p>
            ) : (
              <div className="space-y-2.5 max-h-72 overflow-y-auto pr-1">
                {curation.duplicates.map((dup: any, idx: number) => (
                  <div key={idx} className="flex items-center justify-between gap-3 bg-slate-950 border border-slate-800 rounded-xl p-3">
                    <div>
                      <div className="font-semibold text-white text-sm">{dup.keepName} &harr; {dup.mergeName}</div>
                      <div className="text-xs text-slate-500">Similarity: {dup.similarity}</div>
                    </div>
                    <button
                      onClick={() => handleMergeConcepts(dup.keepId, dup.mergeId)}
                      className="shrink-0 text-xs px-3 py-1.5 rounded-lg bg-indigo-600/20 hover:bg-indigo-600/40 text-indigo-300 border border-indigo-500/30"
                    >
                      Merge into {dup.keepName}
                    </button>
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>

        {/* Confidence-Weighted Concept Table */}
        <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-6">
          <div className="flex flex-col md:flex-row justify-between items-start md:items-center gap-4 mb-5">
            <h2 className="text-xl font-bold text-white flex items-center gap-2">
              <BookOpen className="w-5 h-5 text-indigo-400" />
              Confidence-Weighted Concepts ({filteredConcepts.length})
            </h2>
            <div className="flex flex-wrap items-center gap-2">
              <div className="relative">
                <Search className="w-4 h-4 absolute left-3 top-2.5 text-slate-500" />
                <input
                  type="text"
                  value={search}
                  onChange={(e) => setSearch(e.target.value)}
                  placeholder="Filter concepts..."
                  className="bg-slate-950 border border-slate-800 rounded-lg py-1.5 pl-9 pr-3 text-sm text-slate-200 focus:outline-none focus:border-indigo-500"
                />
              </div>
              {['ALL', 'HIGH', 'SINGLE_SOURCE', 'CONTESTED', 'ORPHAN'].map((lvl) => (
                <button
                  key={lvl}
                  onClick={() => setFilter(lvl)}
                  className={`px-3 py-1.5 rounded-lg text-xs font-semibold border transition-all ${
                    filter === lvl
                      ? 'bg-indigo-600 text-white border-indigo-500'
                      : 'bg-slate-950 text-slate-400 border-slate-800 hover:text-white'
                  }`}
                >
                  {lvl.replace('_', ' ')}
                </button>
              ))}
            </div>
          </div>

          <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-800 text-xs uppercase text-slate-400">
                  <th className="py-3 px-4">Concept</th>
                  <th className="py-3 px-4">Domain</th>
                  <th className="py-3 px-4">Confidence</th>
                  <th className="py-3 px-4">Sources</th>
                  <th className="py-3 px-4">Chunks</th>
                  <th className="py-3 px-4">Cross-Source Sim</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800/60 text-sm">
                {filteredConcepts.map((c: any) => (
                  <tr key={c.id} className="hover:bg-slate-900/60">
                    <td className="py-3 px-4 font-semibold text-white">{c.name}</td>
                    <td className="py-3 px-4 text-slate-400">{c.domain}</td>
                    <td className="py-3 px-4">{badgeFor(c.confidenceLevel)}</td>
                    <td className="py-3 px-4">
                      <div className="flex flex-wrap gap-1">
                        {c.sources?.length > 0 ? (
                          c.sources.map((s: any) => (
                            <Link
                              key={s.id}
                              to={`/resources/${s.id}`}
                              className="text-xs px-2 py-0.5 rounded bg-slate-800 text-indigo-300 hover:bg-indigo-500/20"
                            >
                              {s.title}
                            </Link>
                          ))
                        ) : (
                          <span className="text-xs text-slate-600">—</span>
                        )}
                      </div>
                    </td>
                    <td className="py-3 px-4 text-slate-300">{c.chunkCount}</td>
                    <td className="py-3 px-4 text-slate-300">
                      {c.avgCrossResourceSimilarity != null ? c.avgCrossResourceSimilarity : '—'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>

        {/* Evaluation Benchmark */}
        <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-6">
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 mb-4">
            <div>
              <h2 className="text-xl font-bold text-white">Local NLI & Conflict Detection Benchmark</h2>
              <p className="text-xs text-slate-400 mt-1">
                Evaluates local Cross-Encoder NLI accuracy, precision, recall, and F1 on 6 labeled CS contradiction vs. paraphrase pairs.
              </p>
            </div>
            <button
              onClick={handleRunBenchmark}
              disabled={runningBenchmark}
              className="px-4 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-500 disabled:bg-indigo-600/50 text-white text-sm font-semibold transition-colors"
            >
              {runningBenchmark ? 'Running Benchmark...' : 'Run Benchmark'}
            </button>
          </div>
          {benchmark && (
            <div className="space-y-4">
              <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-3">
                  <div className="text-xs text-slate-400">Accuracy</div>
                  <div className="text-2xl font-bold text-indigo-400">{benchmark.metrics?.accuracy}%</div>
                </div>
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-3">
                  <div className="text-xs text-slate-400">Precision</div>
                  <div className="text-2xl font-bold text-emerald-400">{benchmark.metrics?.precision}%</div>
                </div>
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-3">
                  <div className="text-xs text-slate-400">Recall</div>
                  <div className="text-2xl font-bold text-sky-400">{benchmark.metrics?.recall}%</div>
                </div>
                <div className="bg-slate-950 border border-slate-800 rounded-xl p-3">
                  <div className="text-xs text-slate-400">F1 Score</div>
                  <div className="text-2xl font-bold text-white">{benchmark.metrics?.f1}%</div>
                </div>
              </div>
              <div className="overflow-x-auto">
                <table className="w-full text-left text-xs border-collapse">
                  <thead>
                    <tr className="border-b border-slate-800 text-slate-400 uppercase">
                      <th className="py-2 px-3">Topic</th>
                      <th className="py-2 px-3">Expected</th>
                      <th className="py-2 px-3">Predicted</th>
                      <th className="py-2 px-3">Confidence</th>
                      <th className="py-2 px-3">Result</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-800/60">
                    {(benchmark.results || []).map((row: any, i: number) => (
                      <tr key={i}>
                        <td className="py-2 px-3 font-semibold text-white">{row.topic}</td>
                        <td className="py-2 px-3 text-slate-300">{row.expected}</td>
                        <td className="py-2 px-3 text-slate-300">{row.predicted}</td>
                        <td className="py-2 px-3 text-slate-400">{Math.round((row.confidence || 0) * 100)}%</td>
                        <td className="py-2 px-3">
                          <span className={`px-2 py-0.5 rounded font-semibold ${row.passed ? 'bg-emerald-500/20 text-emerald-300' : 'bg-rose-500/20 text-rose-300'}`}>
                            {row.passed ? 'PASS' : 'FAIL'}
                          </span>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
