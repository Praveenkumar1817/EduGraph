import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import axios from 'axios';
import { ArrowRight, CircleAlert, CircleCheck, Combine, GitBranch, GitCompare, RefreshCw, Scale, Search } from 'lucide-react';
import { HeaderActions } from '../components/shell';
import { Badge, Card, Count, EmptyState, Kpi, LoadError, Meter, Notice, Page, plural, reasonOf, Skeleton, Spinner, Stat, StatusBadge, toneOf } from '../components/kit';
import { navItem, segment, segmentGroup } from '../components/ui';

const CONFIDENCE_LEVELS = [
  { level: 'ALL', label: 'All' },
  { level: 'HIGH', label: 'High confidence' },
  { level: 'SINGLE_SOURCE', label: 'Single source' },
  { level: 'CONTESTED', label: 'Contested' },
  { level: 'ORPHAN', label: 'No material' },
];
/** Ten pairs each. What is left after that is compared on the next visit. */
const MAX_COMPARISON_ROUNDS = 30;
const levelLabel = (level: string) => CONFIDENCE_LEVELS.find((l) => l.level === level)?.label ?? 'No material';

const None = ({ children }: { children: ReactNode }) => <p className="text-[13px] leading-relaxed text-ink-2">{children}</p>;

/** One side of a conflict: where the claim stands, and the claim */
const Side = ({ name, id, title, topic, page, snippet, sentence }: { name: string; id: string; title: string; topic: string; page: number; snippet: string; sentence?: string | null }) => (
  <div className="min-w-0 p-4">
    <div className="flex items-baseline justify-between gap-3 text-xs">
      <span className="min-w-0 truncate"><span className="mr-2 font-semibold text-ink">{name}</span><Link to={`/resources/${id}`} className="text-link" title={title}>{title}</Link></span>
      <span className="shrink-0 text-ink-3">{topic}, <span className="mono-metric">p. {page}</span></span>
    </div>
    <p className="mt-2 break-words text-[13px] leading-relaxed">{sentence || `${snippet}…`}</p>
  </div>
);

export default function InsightsPage() {
  const [data, setData] = useState<any>(null);
  const [curation, setCuration] = useState<any>({ candidates: [], duplicates: [] });
  const [benchmark, setBenchmark] = useState<any>(null);
  const [runningBenchmark, setRunningBenchmark] = useState(false);
  const [nliLoadingKey, setNliLoadingKey] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [filter, setFilter] = useState<string>('ALL');
  const [search, setSearch] = useState<string>('');
  const [activeSection, setActiveSection] = useState<'conflicts' | 'curation' | 'gaps' | 'benchmark'>('conflicts');
  const [gapTab, setGapTab] = useState<'UNCOVERED' | 'WEAK'>('UNCOVERED');
  const [failed, setFailed] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  /** Pairs of passages that are still to be compared, or null when nothing runs */
  const [comparing, setComparing] = useState<number | null>(null);
  const comparisonStarted = useRef(false);

  const fetchOverview = async () => {
    setLoading(true);
    try {
      const [overviewRes, curationRes] = await Promise.all([
        axios.get('/api/analysis/overview'),
        axios.get('/api/analysis/curation')
      ]);
      setData(overviewRes.data);
      setCuration(curationRes.data || { candidates: [], duplicates: [] });
      setFailed(false);
    } catch (err) {
      console.error(err);
      setFailed(true);
    } finally {
      setLoading(false);
    }
  };

  const handlePromoteCandidate = async (id: string) => {
    setActionError(null);
    try {
      await axios.post(`/api/analysis/concepts/${id}/promote`, {});
      fetchOverview();
    } catch (err) {
      console.error(err);
      setActionError(reasonOf(err, 'That did not work. Please try again.'));
    }
  };

  const handleDeleteCandidate = async (id: string) => {
    setActionError(null);
    try {
      await axios.delete(`/api/analysis/concepts/${id}`);
      fetchOverview();
    } catch (err) {
      console.error(err);
      setActionError(reasonOf(err, 'That did not work. Please try again.'));
    }
  };

  const handleMergeConcepts = async (keepId: string, mergeId: string) => {
    setActionError(null);
    try {
      await axios.post('/api/analysis/concepts/merge', { keepId, mergeId });
      fetchOverview();
    } catch (err) {
      console.error(err);
      setActionError(reasonOf(err, 'That did not work. Please try again.'));
    }
  };

  const handleRunNli = async (chunkAId: string, chunkBId: string) => {
    const key = `${chunkAId}-${chunkBId}`;
    setNliLoadingKey(key);
    setActionError(null);
    try {
      await axios.post('/api/analysis/conflicts/nli', { chunkAId, chunkBId });
      fetchOverview();
    } catch (err) {
      console.error(err);
      setActionError(reasonOf(err, 'That did not work. Please try again.'));
    } finally {
      setNliLoadingKey(null);
    }
  };

  const handleRunBenchmark = async () => {
    setRunningBenchmark(true);
    setActionError(null);
    try {
      const res = await axios.get('/api/analysis/benchmark');
      setBenchmark(res.data);
    } catch (err) {
      console.error(err);
      setActionError(reasonOf(err, 'That did not work. Please try again.'));
    } finally {
      setRunningBenchmark(false);
    }
  };

  const handleReviewConflict = async (chunkAId: string, chunkBId: string, status: string) => {
    setActionError(null);
    try {
      await axios.post('/api/analysis/conflicts/review', { chunkAId, chunkBId, status });
      fetchOverview();
    } catch (err) {
      console.error(err);
      setActionError(reasonOf(err, 'That did not work. Please try again.'));
    }
  };

  const handleApproveLink = async (sourceId: string, targetId: string) => {
    setActionError(null);
    try {
      await axios.post('/api/analysis/links/approve', { sourceId, targetId });
      fetchOverview();
    } catch (err) {
      console.error(err);
      setActionError(reasonOf(err, 'That did not work. Please try again.'));
    }
  };

  const handleApprovePrerequisite = async (sourceId: string, targetId: string, confidence: number) => {
    setActionError(null);
    try {
      await axios.post('/api/analysis/prerequisites/approve', { sourceId, targetId, confidence });
      fetchOverview();
    } catch (err) {
      setActionError(reasonOf(err, 'The prerequisite could not be approved.'));
    }
  };

  useEffect(() => {
    fetchOverview();
  }, []);

  /** New material is compared with the rest here, a few passages at a time, because the language model needs a while. */
  const compareSources = async (pending: number) => {
    setComparing(pending);
    let found = 0;
    try {
      for (let round = 0; round < MAX_COMPARISON_ROUNDS; round++) {
        const { data: result } = await axios.post('/api/analysis/conflicts/compare');
        found += result.found;
        setComparing(result.remaining);
        if (!result.available) setActionError('Your sources could not all be compared, because the AI service did not answer.');
        if (!result.available || result.remaining === 0) break;
      }
      if (found > 0) await fetchOverview();
    } catch (err) {
      console.error(err);
      setActionError(reasonOf(err, 'Your sources could not be compared. Please try again.'));
    } finally {
      setComparing(null);
    }
  };

  const pendingComparisons = data?.summary?.pendingComparisons ?? 0;
  useEffect(() => {
    if (pendingComparisons === 0 || comparisonStarted.current) return;
    comparisonStarted.current = true;
    compareSources(pendingComparisons);
  }, [pendingComparisons]);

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

  const prerequisites = data?.suggestedPrerequisites || [];
  const candidates = curation.candidates || [];
  const duplicates = curation.duplicates || [];

  return (
    <Page>
      <HeaderActions>
        <button onClick={fetchOverview} disabled={loading} aria-label="Refresh analysis" className="btn-secondary"><RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} /><span className="max-sm:hidden">Refresh analysis</span></button>
      </HeaderActions>

      {failed && <LoadError what="The analysis" onRetry={fetchOverview} />}
      {actionError && <Notice tone="risk" icon={CircleAlert} role="alert">{actionError}</Notice>}

      {!data ? !failed && <Skeleton rows={3} className="h-40" /> : (
        <>
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-5">
            <Kpi label="Consistency" value={`${summary.globalConsistencyIndex ?? 0}%`} insight={`${plural(summary.totalResources ?? 0, 'resource')}, ${plural(summary.totalChunks ?? 0, 'passage')}`} />
            <Kpi label="High confidence" tone="ok" value={summary.highConfidenceCount ?? 0} insight="Two or more sources agree" />
            <Kpi label="Single source" tone="warn" value={summary.singleSourceCount ?? 0} insight="Needs a second source" />
            <Kpi label="Contested" tone="risk" value={summary.contestedCount ?? 0} insight={plural(conflicts.length, 'contradiction')} />
            <Kpi label="No material" tone="none" value={summary.orphanCount ?? 0} insight="No source covers them" />
          </div>

          <div className="flex flex-wrap items-center gap-1.5 border-b pb-3" role="tablist" aria-label="Insights sections">
            <button type="button" role="tab" aria-selected={activeSection === 'conflicts'} onClick={() => setActiveSection('conflicts')} className={`h-8 px-3 text-[13px] ${navItem(activeSection === 'conflicts')}`}>
              Conflicts <Count>{conflicts.length}</Count>
            </button>
            <button type="button" role="tab" aria-selected={activeSection === 'curation'} onClick={() => setActiveSection('curation')} className={`h-8 px-3 text-[13px] ${navItem(activeSection === 'curation')}`}>
              Curation &amp; Links <Count>{duplicates.length + prerequisites.length + missingLinks.length + candidates.length}</Count>
            </button>
            <button type="button" role="tab" aria-selected={activeSection === 'gaps'} onClick={() => setActiveSection('gaps')} className={`h-8 px-3 text-[13px] ${navItem(activeSection === 'gaps')}`}>
              Gaps &amp; Concepts <Count>{gaps.length + weaklyConnected.length}</Count>
            </button>
            <button type="button" role="tab" aria-selected={activeSection === 'benchmark'} onClick={() => setActiveSection('benchmark')} className={`h-8 px-3 text-[13px] ${navItem(activeSection === 'benchmark')}`}>
              NLI Benchmark
            </button>
          </div>

          {activeSection === 'conflicts' && (
          <Card icon={GitCompare} title={<>Where your sources disagree <Count>{conflicts.length}</Count></>}>
            {comparing !== null && (
              <p role="status" className="mb-4 flex items-center gap-2 text-[13px] text-ink-2"><Spinner /> Comparing your sources, {plural(comparing, 'pair')} of passages left</p>
            )}
            {conflicts.length === 0 ? comparing === null && (
              <EmptyState icon={CircleCheck} title="No conflicts found" action={<Link to="/resources?upload=1" className="btn-secondary">Add material</Link>}>
                Claims are compared once two sources cover the same concept. Add a second one on a topic you already have.
              </EmptyState>
            ) : (
              <ul className="space-y-4">
                {conflicts.map((cf: any) => {
                  const key = `${cf.chunkAId}-${cf.chunkBId}`;
                  return (
                    <li key={`${key}-${cf.conceptName}`} className="rounded-xl border">
                      <div className="flex flex-wrap items-center gap-2 px-4 py-3">
                        <h3 className="text-sm font-semibold">{cf.conceptName}</h3>
                        <StatusBadge status="CONTESTED" />
                        {cf.nliLabel && (
                          <Badge tone={toneOf(cf.nliLabel)} title="What the language model makes of the two claims">
                            {cf.nliLabel.charAt(0) + cf.nliLabel.slice(1).toLowerCase()} <span className="mono-metric">{(cf.nliConfidence || 0).toFixed(2)}</span>
                          </Badge>
                        )}
                        {cf.reviewStatus === 'CONFIRMED_CONFLICT' && <Badge tone="risk">Confirmed conflict</Badge>}
                        {cf.reviewStatus === 'ALTERNATIVE_EXPLANATION' && <Badge tone="ok">Valid alternative</Badge>}
                        <span className="ml-auto text-xs text-ink-3">Similarity <span className="mono-metric">{cf.similarity}</span></span>
                      </div>
                      <div className="grid border-y max-md:divide-y md:grid-cols-2 md:divide-x">
                        <Side name="Source A" id={cf.resAId} title={cf.resATitle} topic={cf.resATopic} page={cf.pageA} snippet={cf.snippetA} sentence={cf.sentenceA} />
                        <Side name="Source B" id={cf.resBId} title={cf.resBTitle} topic={cf.resBTopic} page={cf.pageB} snippet={cf.snippetB} sentence={cf.sentenceB} />
                      </div>
                      <div className="flex flex-wrap items-center gap-2 px-4 py-3">
                        <button onClick={() => handleReviewConflict(cf.chunkAId, cf.chunkBId, 'CONFIRMED_CONFLICT')} aria-pressed={cf.reviewStatus === 'CONFIRMED_CONFLICT'} className="btn-secondary btn-sm">Confirm Conflict</button>
                        <button onClick={() => handleReviewConflict(cf.chunkAId, cf.chunkBId, 'ALTERNATIVE_EXPLANATION')} aria-pressed={cf.reviewStatus === 'ALTERNATIVE_EXPLANATION'} className="btn-secondary btn-sm">Valid Alternative</button>
                        <button onClick={() => handleRunNli(cf.chunkAId, cf.chunkBId)} disabled={nliLoadingKey === key} className="btn-ghost btn-sm sm:ml-auto">
                          {nliLoadingKey === key ? <Spinner /> : <Scale className="h-3.5 w-3.5" />} {nliLoadingKey === key ? 'Checking' : cf.nliLabel ? 'Check again' : 'Check for contradiction'}
                        </button>
                      </div>
                    </li>
                  );
                })}
              </ul>
            )}
          </Card>
          )}

          {activeSection === 'gaps' && (
          <Card
            title="Gaps in your material"
            action={
              <div className={segmentGroup}>
                <button aria-pressed={gapTab === 'UNCOVERED'} onClick={() => setGapTab('UNCOVERED')} className={segment(gapTab === 'UNCOVERED')}>No material <Count>{gaps.length}</Count></button>
                <button aria-pressed={gapTab === 'WEAK'} onClick={() => setGapTab('WEAK')} className={segment(gapTab === 'WEAK')}>Weakly connected <Count>{weaklyConnected.length}</Count></button>
              </div>
            }
          >
            {(gapTab === 'UNCOVERED' ? gaps : weaklyConnected).length === 0 ? (
              <None>{gapTab === 'UNCOVERED' ? 'Every concept in your graph has material.' : 'Every concept is well connected.'}</None>
            ) : (
              <div className="max-h-80 overflow-auto">
                <table className="data-table">
                  <thead className="sticky top-0 bg-surface">
                    {gapTab === 'UNCOVERED' ? <tr><th>Concept</th><th>Domain</th><th>Status</th></tr>
                      : <tr><th>Concept</th><th>Domain</th><th>Passages</th><th>Links</th><th>Why</th></tr>}
                  </thead>
                  <tbody>
                    {gapTab === 'UNCOVERED' ? gaps.map((g: any) => (
                      <tr key={g.id}><td className="font-medium">{g.name}</td><td className="text-ink-2">{g.domain}</td><td><StatusBadge status="ORPHAN" label="No material" /></td></tr>
                    )) : weaklyConnected.map((w: any) => (
                      <tr key={w.id}><td className="font-medium">{w.name}</td><td className="text-ink-2">{w.domain}</td><td className="mono-metric">{w.chunkCount}</td><td className="mono-metric">{w.conceptDegree}</td><td className="text-ink-2">{w.reason}</td></tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </Card>
          )}

          {activeSection === 'curation' && (
          <>
          <Card icon={Combine} title={<>Duplicate concepts <Count>{duplicates.length}</Count></>} hint="Two names for one thing split your progress. Merging keeps the first name and moves everything over.">
            {duplicates.length === 0 ? <None>No concepts look like duplicates.</None> : (
              <div className="max-h-80 overflow-auto">
                <table className="data-table">
                  <thead className="sticky top-0 bg-surface"><tr><th>Keep</th><th>Merge into it</th><th>Similarity</th><th><span className="sr-only">Action</span></th></tr></thead>
                  <tbody>
                    {duplicates.map((dup: any) => (
                      <tr key={`${dup.keepId}-${dup.mergeId}`}>
                        <td className="font-medium">{dup.keepName}</td><td>{dup.mergeName}</td><td className="mono-metric">{dup.similarity}</td>
                        <td className="text-right"><button onClick={() => handleMergeConcepts(dup.keepId, dup.mergeId)} aria-label={`Merge ${dup.mergeName} into ${dup.keepName}`} className="btn-secondary btn-sm">Merge</button></td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </Card>

          <div className="grid items-start gap-6 lg:grid-cols-2">
            <Card icon={GitBranch} title={<>Suggested prerequisites <Count>{prerequisites.length}</Count></>} hint="From the order in your textbooks and from which definition needs which. A suggestion never closes a circle.">
              {prerequisites.length === 0 ? <None>Nothing to suggest yet. Textbooks and lecture notes of several pages show the order best.</None> : (
                <ul className="-my-3 max-h-80 divide-y overflow-y-auto">
                  {prerequisites.map((sp: any) => (
                    <li key={`${sp.sourceId}-${sp.targetId}`} className="flex items-center justify-between gap-3 py-3">
                      <div className="min-w-0">
                        <div className="flex flex-wrap items-center gap-1.5 text-[13px] font-medium">{sp.sourceName} <ArrowRight aria-label="leads to" className="h-3.5 w-3.5 text-ink-3" /> {sp.targetName} <span className="mono-metric text-xs font-normal text-ink-3">{sp.confidencePct}%</span></div>
                        <div className="mt-0.5 text-xs leading-relaxed text-ink-3">{sp.rationale}</div>
                      </div>
                      <button onClick={() => handleApprovePrerequisite(sp.sourceId, sp.targetId, sp.confidence)} aria-label={`Approve ${sp.sourceName} as a prerequisite of ${sp.targetName}`} className="btn-secondary btn-sm">Approve</button>
                    </li>
                  ))}
                </ul>
              )}
            </Card>

            <Card icon={GitBranch} title={<>Suggested links <Count>{missingLinks.length}</Count></>} hint="Concepts that keep appearing in the same passages, but are not linked in the graph.">
              {missingLinks.length === 0 ? <None>Nothing to suggest yet.</None> : (
                <ul className="-my-3 max-h-80 divide-y overflow-y-auto">
                  {missingLinks.map((ml: any) => (
                    <li key={`${ml.sourceId}-${ml.targetId}`} className="flex items-center justify-between gap-3 py-3">
                      <div className="min-w-0">
                        <div className="text-[13px] font-medium">{ml.sourceName} and {ml.targetName}</div>
                        <div className="text-xs tabular-nums text-ink-3">Together in {ml.coOccurrences} passages</div>
                      </div>
                      <button onClick={() => handleApproveLink(ml.sourceId, ml.targetId)} aria-label={`Link ${ml.sourceName} and ${ml.targetName}`} className="btn-secondary btn-sm">Link</button>
                    </li>
                  ))}
                </ul>
              )}
            </Card>

            <Card title={<>New concepts to verify <Count>{candidates.length}</Count></>}>
              {candidates.length === 0 ? <None>Nothing is waiting for you. Concepts found in new material will be listed here.</None> : (
                <ul className="-my-3 max-h-80 divide-y overflow-y-auto">
                  {candidates.map((cand: any) => (
                    <li key={cand.id} className="flex items-center justify-between gap-3 py-3">
                      <div className="min-w-0">
                        <div className="text-[13px] font-medium">{cand.name}</div>
                        <div className="truncate text-xs text-ink-3">{cand.chunkCount} passages{cand.resourceTitles?.length > 0 && ` in ${cand.resourceTitles.join(', ')}`}</div>
                      </div>
                      <div className="flex shrink-0 gap-1.5">
                        <button onClick={() => handlePromoteCandidate(cand.id)} className="btn-secondary btn-sm">Verify</button>
                        <button onClick={() => handleDeleteCandidate(cand.id)} className="btn-ghost btn-sm hover:!text-risk">Reject</button>
                      </div>
                    </li>
                  ))}
                </ul>
              )}
            </Card>

            <Card title={<>Bridges between topics <Count>{bridges.length}</Count></>}>
              {bridges.length === 0 ? <None>No concept spans several topics yet.</None> : (
                <ul className="-my-3 max-h-80 divide-y overflow-y-auto">
                  {bridges.map((b: any) => (
                    <li key={b.id} className="flex items-center justify-between gap-3 py-3">
                      <div className="min-w-0"><div className="text-[13px] font-medium">{b.name}</div><div className="text-xs text-ink-3">{b.domain}, {plural(b.resourceCount ?? 0, 'resource')}</div></div>
                      <div className="flex flex-wrap justify-end gap-1.5">{b.topics.map((t: string) => <Badge key={t}>{t}</Badge>)}</div>
                    </li>
                  ))}
                </ul>
              )}
            </Card>
          </div>
          </>
          )}

          {activeSection === 'gaps' && (
          <Card title={<>Concepts by confidence <Count>{filteredConcepts.length}</Count></>}>
            <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
              <div role="group" aria-label="Confidence" className="flex max-w-full gap-1 overflow-x-auto">
                {CONFIDENCE_LEVELS.map(({ level, label }) => <button key={level} aria-pressed={filter === level} onClick={() => setFilter(level)} className={`h-8 px-3 text-xs ${navItem(filter === level)}`}>{label}</button>)}
              </div>
              <div className="relative w-full sm:w-56">
                <Search className="pointer-events-none absolute left-2.5 top-2.5 h-4 w-4 text-ink-3" />
                <input type="search" aria-label="Filter concepts" value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Concept or domain" className="field !pl-8" />
              </div>
            </div>
            <div className="max-h-[560px] overflow-auto">
              <table className="data-table">
                <thead className="sticky top-0 bg-surface"><tr><th>Concept</th><th>Domain</th><th>Confidence</th><th>Sources</th><th>Passages</th><th>Agreement</th></tr></thead>
                <tbody>
                  {filteredConcepts.map((c: any) => (
                    <tr key={c.id}>
                      <td className="font-medium">{c.name}</td>
                      <td className="text-ink-2">{c.domain}</td>
                      <td><StatusBadge status={c.confidenceLevel} label={levelLabel(c.confidenceLevel)} /></td>
                      <td className="max-w-64">
                        <div className="flex flex-wrap gap-x-3 gap-y-0.5">
                          {c.sources?.length > 0 ? c.sources.map((s: any) => <Link key={s.id} to={`/resources/${s.id}`} className="text-link">{s.title}</Link>) : <span className="text-ink-3">–</span>}
                        </div>
                      </td>
                      <td className="mono-metric">{c.chunkCount}</td>
                      <td className="mono-metric">{c.avgCrossResourceSimilarity ?? '–'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              {filteredConcepts.length === 0 && <p className="py-8 text-center text-[13px] text-ink-2">No concept matches this filter.</p>}
            </div>
          </Card>
          )}

          {activeSection === 'benchmark' && (
          <Card
            title="Conflict detection benchmark" hint="Runs the local language model on six labelled pairs of contradictions and paraphrases."
            action={<button onClick={handleRunBenchmark} disabled={runningBenchmark} className="btn-secondary">{runningBenchmark && <Spinner />}{runningBenchmark ? 'Running' : 'Run the benchmark'}</button>}
          >
            {benchmark && (
              <div className="space-y-5">
                <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
                  {([['Accuracy', 'accuracy'], ['Precision', 'precision'], ['Recall', 'recall'], ['F1 score', 'f1']] as const).map(([label, key]) => <Stat key={key} label={label} value={`${benchmark.metrics?.[key]}%`} />)}
                </div>
                <Meter label="Accuracy" parts={[{ value: benchmark.metrics?.accuracy ?? 0, tone: 'ok', label: 'Right' }]} />
                <div className="overflow-x-auto">
                  <table className="data-table">
                    <thead><tr><th>Topic</th><th>Expected</th><th>Predicted</th><th>Confidence</th><th>Result</th></tr></thead>
                    <tbody>
                      {(benchmark.results || []).map((row: any, i: number) => (
                        <tr key={i}>
                          <td className="font-medium">{row.topic}</td><td className="text-ink-2">{row.expected}</td><td className="text-ink-2">{row.predicted}</td>
                          <td className="mono-metric">{Math.round((row.confidence || 0) * 100)}%</td><td><StatusBadge status={row.passed ? 'PASS' : 'FAIL'} /></td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </div>
            )}
          </Card>
          )}
        </>
      )}
    </Page>
  );
}
