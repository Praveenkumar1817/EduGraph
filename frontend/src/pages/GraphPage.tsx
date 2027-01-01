import { useState, useEffect, useMemo, useReducer, useCallback, useRef, type MouseEvent } from 'react';
import {
  ReactFlow,
  Controls,
  Background,
  BackgroundVariant,
  MiniMap,
  Panel,
  useNodesState,
  useEdgesState,
  useNodesInitialized,
  useReactFlow,
  type FitViewOptions,
  MarkerType,
  type Edge,
  type Node,
  type ReactFlowInstance
} from '@xyflow/react';
import '@xyflow/react/dist/style.css';
import axios from 'axios';
import { Link, useSearchParams } from 'react-router-dom';
import CustomNode from '../components/CustomNode';
import { GraphSimulationContext, type GraphSimulation } from '../components/GraphSimulationContext';
import { HeaderActions, useGlobalLearner } from '../components/shell';
import { learnerHeaders } from '../auth';
import { navItem } from '../components/ui';
import { Badge, humanize, Notice, reasonOf, StatusBadge } from '../components/kit';
import { ForecastControls, GraphLegend, WhatIfSummary } from '../components/GraphSimulator';
import { layoutConcepts } from '../learning/graphLayout';
import { hasMastered, prerequisiteEdges, secondaryEdges, type ConceptNode } from '../learning/concepts';
import { CONFIDENCE_STYLE, RISK_STYLE } from '../learning/nodeStyle';
import { parseReviewDate, projectRetention, UNAVAILABLE_TEXT, type RetentionRisk } from '../learning/retention';
import { dayLabel, NO_SIMULATION, simulationReducer } from '../learning/simulation';
import { edgeKey, idsInState, simulateMastery } from '../learning/whatIf';
import { CircleAlert, FileText, Lightbulb, Loader2, Maximize, Search, X } from 'lucide-react';

/** The space the panels leave: the search on top, the dock at the bottom (it is taller on a phone) */
const fitPadding = () => window.innerWidth < 768
  ? { left: '16px', right: '16px', top: '116px', bottom: '296px' } as const
  : { left: '32px', right: '32px', top: '116px', bottom: '176px' } as const;

/** Everything, but on a phone not smaller than names can be read: the rest is a swipe away */
const fitAll = (): FitViewOptions => ({ padding: fitPadding(), maxZoom: 1, minZoom: window.innerWidth < 768 ? 0.36 : undefined });

/** The shape of that space, for a layout that fills it */
const freeAspect = () => window.innerWidth < 768 ? 0.9 : Math.max(1, (window.innerWidth - 300) / Math.max(320, window.innerHeight - 394));

/** Shows the whole layout each time there is a new one, once React Flow knows the size of its nodes */
function FitToLayout({ layout, options }: { layout: object; options: FitViewOptions }) {
  const measured = useNodesInitialized();
  const { fitView } = useReactFlow();
  const latest = useRef(options);
  latest.current = options;
  useEffect(() => {
    if (measured) fitView(latest.current);
  }, [measured, layout, fitView]);
  return null;
}

/** What is stored about the student's memory of a concept, and what the simulated day makes of it. */
function LearningStatePanel({ concept, simulation }: { concept: ConceptNode; simulation: GraphSimulation }) {
  const retention = projectRetention(concept, simulation.dayOffset, simulation.now);
  const node = simulation.whatIf.nodes.get(concept.id);
  const reviewed = concept.learningState === 'REVIEWED' && concept.lastReviewedAt ? parseReviewDate(concept.lastReviewedAt) : NaN;
  const rows: [string, string][] = [
    ['Current mastery', concept.pMastery == null ? 'Unknown'
      : `${Math.round(concept.pMastery * 100)}%${concept.learningState === 'REVIEWED' ? '' : ' (estimate, not yet assessed)'}`],
    ['Memory stability', concept.learningState === 'REVIEWED' && concept.stability != null ? `${concept.stability.toFixed(1)} days` : 'Unknown'],
    ['Last reviewed', Number.isNaN(reviewed) ? 'Never' : new Date(reviewed).toLocaleDateString()],
    [`Projected recall, ${dayLabel(simulation.dayOffset).toLowerCase()}`, retention.available
      ? `${Math.round(retention.retrievability * 100)}% (${RISK_STYLE[retention.risk].label})` : UNAVAILABLE_TEXT[retention.reason]],
  ];
  const assumed = node?.state === 'hypothetical';
  return (
    <section>
      <h3 className="label-text">Mastery and memory</h3>
      <dl className="mt-1 divide-y text-[13px]">
        {rows.map(([label, value]) => (
          <div key={label} className="flex justify-between gap-3 py-2">
            <dt className="text-ink-2">{label}</dt>
            <dd className="text-right font-medium tabular-nums">{value}</dd>
          </div>
        ))}
      </dl>
      {!hasMastered(concept) && (
        <button
          type="button"
          aria-pressed={assumed}
          onClick={() => simulation.toggleMastered(concept.id)}
          className={`mt-2 w-full ${assumed ? 'btn-primary' : 'btn-secondary'}`}
        >
          <Lightbulb className="h-4 w-4" /> {assumed ? 'Assumed mastered: click to undo' : 'What if I mastered this?'}
        </button>
      )}
    </section>
  );
}

export default function GraphPage() {
  const [userId] = useGlobalLearner();
  const [searchParams] = useSearchParams();
  const [nodes, setNodes, onNodesChange] = useNodesState<Node>([]);
  const [edges, setEdges, onEdgesChange] = useEdgesState<Edge>([]);
  const [layout, setLayout] = useState<ReturnType<typeof layoutConcepts>>(new Map());
  const [concepts, setConcepts] = useState<ConceptNode[]>([]);
  const [confidence, setConfidence] = useState<Record<string, string>>({});
  const [loadError, setLoadError] = useState(false);
  const [loadErrorReason, setLoadErrorReason] = useState<string | null>(null);
  const [selectionError, setSelectionError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [selectedConcept, setSelectedConcept] = useState<any>(null);
  const currentUser = useRef(userId);
  const [filterDomain, setFilterDomain] = useState<string>('All');
  const [searchQuery, setSearchQuery] = useState('');
  const [showRelated, setShowRelated] = useState(false);
  const [showPartSimilar, setShowPartSimilar] = useState(false);

  // The simulation: local to this page, and computed from the concepts that were loaded once
  const [now] = useState(() => Date.now());
  const [linkedConcept] = useState(() => searchParams.get('whatIf'));
  const [forecastOpen, setForecastOpen] = useState(() => Boolean(searchParams.get('whatIf')));
  const [flow, setFlow] = useState<ReactFlowInstance | null>(null);
  const [simulation, dispatch] = useReducer(simulationReducer, linkedConcept, (id) =>
    id ? simulationReducer(NO_SIMULATION, { type: 'toggle-mastered', conceptId: id }) : NO_SIMULATION);
  const conceptsById = useMemo(() => new Map(concepts.map((c) => [c.id, c])), [concepts]);
  const whatIf = useMemo(() => simulateMastery(concepts, simulation.assumed), [concepts, simulation.assumed]);
  const toggleMastered = useCallback((conceptId: string) => dispatch({ type: 'toggle-mastered', conceptId }), []);
  const assuming = [...simulation.assumed].some((id) => conceptsById.has(id));
  const graphSimulation = useMemo(
    () => ({ now, dayOffset: simulation.dayOffset, whatIf, assuming, toggleMastered }),
    [now, simulation.dayOffset, whatIf, assuming, toggleMastered]);

  const nodeTypes = useMemo(() => ({ custom: CustomNode }), []);

  const domains = useMemo(() => ['All', ...[...new Set(concepts.map((c) => c.domain).filter((d) => d != null))].sort()], [concepts]);

  const fetchConcepts = useCallback(async (targetUser: string) => {
    setLoading(true);
    setLoadError(false);
    setLoadErrorReason(null);
    setSelectionError(null);
    try {
      const headers = learnerHeaders(targetUser);
      const [res, analysisRes] = await Promise.all([
        axios.get('/api/concepts', { headers }),
        axios.get('/api/analysis/overview').catch(() => ({ data: { concepts: [] } }))
      ]);
      if (currentUser.current !== targetUser) return;
      if (!Array.isArray(res.data)) {
        setConcepts([]);
        setLoadError(true);
        setLoadErrorReason('Unexpected concept graph response from server.');
        return;
      }
      const confidenceMap: Record<string, string> = {};
      (analysisRes.data?.concepts || []).forEach((ac: any) => {
        confidenceMap[ac.id] = ac.confidenceLevel;
      });
      setConfidence(confidenceMap);
      setConcepts(res.data);
    } catch (err) {
      if (currentUser.current !== targetUser) return;
      console.error(err);
      setConcepts([]);
      setLoadError(true);
      setLoadErrorReason(reasonOf(err, 'The concept graph could not be loaded. Check that the backend is running, then reload the page.'));
    } finally {
      if (currentUser.current === targetUser) setLoading(false);
    }
  }, []);

  useEffect(() => {
    currentUser.current = userId;
    setSelectedConcept(null);
    setConcepts([]);
    dispatch({ type: 'reset' });
    fetchConcepts(userId);
  }, [userId, fetchConcepts]);

  const visibleConcepts = useMemo(() => concepts.filter((c) =>
    (filterDomain === 'All' || c.domain === filterDomain) && c.name.toLowerCase().includes(searchQuery.toLowerCase())
  ), [concepts, filterDomain, searchQuery]);

  useEffect(() => {
    const initialNodes = visibleConcepts.map((c) => ({
      id: c.id,
      type: 'custom',
      data: { label: c.name, domain: c.domain, type: 'Concept', confidenceLevel: confidence[c.id] || 'ORPHAN', concept: c },
      position: { x: 0, y: 0 },
    }));
    // Arrows point from a prerequisite to what it leads to
    const prereqEdges = prerequisiteEdges(visibleConcepts).map((e) => ({
      id: edgeKey(e),
      source: e.prerequisite,
      target: e.dependent,
      type: 'smoothstep',
      style: { stroke: 'var(--edge)', strokeWidth: 1.5 },
      markerEnd: { type: MarkerType.ArrowClosed, color: 'var(--edge)' },
    }));
    const extraEdges = secondaryEdges(visibleConcepts)
      .filter((e) => (e.kind === 'RELATED_TO' ? showRelated : showPartSimilar))
      .map((e) => ({
        id: `${e.kind}:${e.source}-${e.target}`,
        source: e.source,
        target: e.target,
        type: 'smoothstep',
        style: {
          stroke: e.kind === 'RELATED_TO' ? 'var(--ok)' : 'var(--warn)',
          strokeWidth: 1.25,
          strokeDasharray: e.kind === 'RELATED_TO' ? '5 4' : '2 4',
          opacity: 0.75,
        },
      }));
    const positions = layoutConcepts(visibleConcepts.map((c) => c.id), prereqEdges, freeAspect());
    setNodes(initialNodes.map((node) => ({ ...node, position: positions.get(node.id)! })));
    setEdges([...prereqEdges, ...extraEdges]);
    setLayout(positions);
  }, [visibleConcepts, confidence, showRelated, showPartSimilar]);

  // All of what the search and the filter leave. A link to a What-If question opens at that concept and what it leads to.
  const fitOptions = useMemo<FitViewOptions>(() => {
    if (!linkedConcept || visibleConcepts.length !== concepts.length) return fitAll();
    const next = prerequisiteEdges(concepts).filter((e) => e.prerequisite === linkedConcept).map((e) => e.dependent);
    return {
      nodes: [linkedConcept, ...next].map((id) => ({ id })),
      maxZoom: 1,
      padding: window.innerWidth < 768 ? fitPadding() : { left: '360px', top: '40px', right: '60px', bottom: '200px' }, // the panels
    };
  }, [linkedConcept, visibleConcepts, concepts]);

  // The dashes flow along what leads on from the assumptions, or else along the edges of the selected concept
  const selectedId: string | undefined = selectedConcept?.concept?.id;
  const shownEdges = useMemo(() => !assuming && !selectedId ? edges : edges.map((edge) => {
    const onPath = assuming ? whatIf.path.has(edge.id) : edge.source === selectedId || edge.target === selectedId;
    const color = onPath ? 'var(--accent-primary)' : 'var(--edge)';
    return {
      ...edge,
      animated: onPath,
      zIndex: onPath ? 1 : 0,
      style: { stroke: color, strokeWidth: onPath ? 2 : 1.5, opacity: onPath ? 1 : 0.5 },
      markerEnd: { type: MarkerType.ArrowClosed, color },
    };
  }), [edges, assuming, whatIf, selectedId]);

  const retentionCounts = useMemo(() => {
    const counts: Record<RetentionRisk | 'unavailable', number> = { healthy: 0, warning: 0, high: 0, unavailable: 0 };
    visibleConcepts.forEach((c) => {
      const retention = projectRetention(c, simulation.dayOffset, now);
      counts[retention.available ? retention.risk : 'unavailable']++;
    });
    return counts;
  }, [visibleConcepts, simulation.dayOffset, now]);

  const selectAndLoadConcept = useCallback(async (conceptId: string, label?: string, panToNode = false) => {
    const capturedUser = currentUser.current;
    setSelectionError(null);
    try {
      const response = await axios.get(`/api/concepts/${conceptId}/graph`);
      if (currentUser.current !== capturedUser) return;
      if (!response.data?.concept) {
        setSelectionError('Concept details returned an empty response.');
        return;
      }
      setSelectedConcept(response.data);
      if (panToNode && flow) {
        flow.fitView({ nodes: [{ id: conceptId }], maxZoom: 1.15, duration: 350, padding: 0.4 });
      }
      axios.post('/api/learning/behavior', {
        actionType: 'VIEW_CONCEPT',
        targetId: conceptId,
        targetName: label ?? response.data?.concept?.name ?? conceptId,
      }, { headers: learnerHeaders(capturedUser) }).catch(() => {});
    } catch (err) {
      if (currentUser.current !== capturedUser) return;
      console.error(err);
      setSelectionError(reasonOf(err, 'Concept details could not be loaded. Please try again.'));
    }
  }, [flow]);

  const onNodeClick = async (_event: MouseEvent, node: any) => {
    if (node.data.type === 'Concept') {
      await selectAndLoadConcept(node.id, node.data.label);
    }
  };

  const clearSelection = () => setSelectedConcept(null);
  const selectedState = selectedId ? conceptsById.get(selectedId) : undefined;
  const askable = selectedState && !hasMastered(selectedState) ? selectedState : undefined;

  return (
    <div className="@container relative h-full w-full">
      <HeaderActions>
        <button type="button" onClick={() => flow?.fitView({ ...fitAll(), duration: 300 })} className="btn-secondary max-sm:hidden"><Maximize className="h-4 w-4" /> Fit view</button>
      </HeaderActions>
      <GraphSimulationContext.Provider value={graphSimulation}>
      <ReactFlow
        nodes={nodes}
        edges={shownEdges}
        onNodesChange={onNodesChange}
        onEdgesChange={onEdgesChange}
        onNodeClick={onNodeClick}
        onPaneClick={clearSelection}
        onInit={setFlow}
        nodeTypes={nodeTypes}
        minZoom={0.08}
      >
        <FitToLayout layout={layout} options={fitOptions} />
        <Background variant={BackgroundVariant.Dots} color="var(--canvas-dot)" gap={22} size={1.5} />
        <Controls position="bottom-right" showInteractive={false} className="!mb-7 max-sm:!hidden" />
        <MiniMap
          position="bottom-right"
          pannable
          nodeColor="var(--none-bar)"
          nodeBorderRadius={12}
          maskColor="color-mix(in srgb, var(--bg-subtle) 75%, transparent)"
          className="!mb-7 !mr-14 hidden !h-24 !w-36 overflow-hidden rounded-lg border @6xl:block"
        />

        <Panel position="top-left" className="!m-3 flex max-h-[calc(100%-15rem)] w-[min(360px,calc(100vw-1.5rem))] flex-col gap-2 overflow-y-auto sm:!m-4">
          <div className="glass p-2">
            <div className="relative">
              <Search className="pointer-events-none absolute left-2.5 top-2.5 h-4 w-4 text-ink-3" />
              <input
                type="search"
                aria-label="Search concepts"
                placeholder="Find a concept"
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                className="field !pl-8"
              />
            </div>
            <div role="group" aria-label="Filter by domain" className="mt-2 flex flex-wrap gap-1">
              {domains.map((d) => (
                <button key={d} type="button" aria-pressed={filterDomain === d} onClick={() => setFilterDomain(d)} className={`h-7 px-2.5 text-xs ${navItem(filterDomain === d)}`}>
                  {d}
                </button>
              ))}
            </div>
            <div role="group" aria-label="Edge types" className="mt-2 flex flex-wrap items-center gap-1.5 border-t pt-2 text-[11px]">
              <span className="text-ink-3">Links:</span>
              <span className="rounded-md bg-subtle px-2 py-0.5 font-medium text-ink-2">Prerequisites</span>
              <button
                type="button"
                aria-pressed={showRelated}
                onClick={() => setShowRelated((v) => !v)}
                className={`rounded-md border px-2 py-0.5 font-medium transition-colors ${showRelated ? 'border-ok-line bg-ok-tint text-ok' : 'border-transparent text-ink-3 hover:bg-subtle hover:text-ink'}`}
              >
                Related
              </button>
              <button
                type="button"
                aria-pressed={showPartSimilar}
                onClick={() => setShowPartSimilar((v) => !v)}
                className={`rounded-md border px-2 py-0.5 font-medium transition-colors ${showPartSimilar ? 'border-warn-line bg-warn-tint text-warn' : 'border-transparent text-ink-3 hover:bg-subtle hover:text-ink'}`}
              >
                Part of / Similar
              </button>
            </div>
          </div>

          {assuming && (
            <WhatIfSummary
              result={whatIf}
              concepts={conceptsById}
              onToggle={toggleMastered}
              onReset={() => dispatch({ type: 'reset-what-if' })}
            />
          )}
        </Panel>

        {/* Narrow: one column at the bottom. Wide: the legend in the corner, the dock in the centre */}
        <div className="pointer-events-none absolute inset-x-3 bottom-4 z-[5] flex flex-col items-start gap-2 *:pointer-events-auto @6xl:inset-x-4 @6xl:items-center">
          <div className="@6xl:absolute @6xl:bottom-0 @6xl:left-0"><GraphLegend dayOffset={simulation.dayOffset} assuming={assuming} /></div>
          <ForecastControls
            dayOffset={simulation.dayOffset}
            assuming={assuming}
            counts={retentionCounts}
            unlocked={idsInState(whatIf, 'unlocked').length}
            selected={askable}
            selectedAssumed={askable !== undefined && simulation.assumed.has(askable.id)}
            open={forecastOpen}
            onToggleOpen={() => setForecastOpen((o) => !o)}
            onDayChange={(day) => dispatch({ type: 'set-day', day })}
            onToggleSelected={() => askable && toggleMastered(askable.id)}
            onReset={() => dispatch({ type: 'reset' })}
          />
        </div>

        {loading && (
          <Panel position="top-center" className="glass !mt-24 flex items-center gap-2 px-4 py-3 text-[13px] text-ink-2" role="status">
            <Loader2 className="h-4 w-4 animate-spin" /> Loading the graph
          </Panel>
        )}
        {loadError && (
          <Panel position="top-center" className="!mt-24">
            <Notice tone="risk" icon={CircleAlert} role="alert">
              {loadErrorReason || 'The concept graph could not be loaded. Check that the backend is running, then reload the page.'}
            </Notice>
          </Panel>
        )}
        {selectionError && (
          <Panel position="top-center" className="!mt-24">
            <Notice tone="risk" icon={CircleAlert} role="alert">
              {selectionError}
            </Notice>
          </Panel>
        )}
        {!loading && !loadError && visibleConcepts.length === 0 && (
          <Panel position="top-center" className="glass !mt-24 px-4 py-3 text-[13px] text-ink-2">
            {concepts.length === 0 ? 'There are no concepts yet. Add material to your library first.' : 'No concept matches this search and domain.'}
          </Panel>
        )}

        {selectedConcept && (
          <Panel position="top-right" className="glass !m-3 flex max-h-[calc(100%-1.5rem)] w-[min(360px,calc(100vw-1.5rem))] flex-col overflow-hidden sm:!m-4 sm:max-h-[calc(100%-12rem)]">
            <div className="flex items-start justify-between gap-3 border-b px-4 py-3">
              <div className="min-w-0">
                <h2 className="text-[15px] font-semibold tracking-tight">{selectedConcept.concept.name}</h2>
                <div className="mt-1.5 flex flex-wrap gap-1.5">
                  <Badge>{selectedConcept.concept.domain}</Badge>
                  <StatusBadge status={confidence[selectedConcept.concept.id] || 'ORPHAN'} label={CONFIDENCE_STYLE[confidence[selectedConcept.concept.id] || 'ORPHAN']?.label} />
                </div>
              </div>
              <button type="button" onClick={clearSelection} aria-label="Close details" className="btn-ghost btn-icon btn-sm"><X className="h-4 w-4" /></button>
            </div>

            <div className="space-y-5 overflow-y-auto p-4">
              {selectedConcept.concept.description && <p className="text-[13px] leading-relaxed text-ink-2">{selectedConcept.concept.description}</p>}

              {selectedState && <LearningStatePanel concept={selectedState} simulation={graphSimulation} />}

              {selectedConcept.prerequisites && selectedConcept.prerequisites.length > 0 && (
                <section>
                  <h3 className="label-text">Prerequisites</h3>
                  <div className="mt-2 flex flex-wrap gap-1.5">
                    {selectedConcept.prerequisites.map((p: any) => (
                      <button
                        key={p.id}
                        type="button"
                        onClick={() => selectAndLoadConcept(p.id, p.name, true)}
                        title={`Focus ${p.name} in graph`}
                        className="badge-pill cursor-pointer transition-colors hover:border-accent hover:bg-accent-tint hover:text-accent-text"
                      >
                        {p.name}
                      </button>
                    ))}
                  </div>
                </section>
              )}

              {selectedConcept?.resources && selectedConcept.resources.length > 0 && (
                <section>
                  <h3 className="label-text">Learning resources</h3>
                  <ul className="-mx-2 mt-1">
                    {selectedConcept.resources.map((r: any) => (
                      <li key={r.id}>
                        <Link to={`/resources/${r.id}`} className="flex items-center gap-2.5 rounded-lg px-2 py-2 transition-colors duration-150 hover:bg-subtle">
                          <FileText className="h-4 w-4 shrink-0 text-ink-3" />
                          <span className="min-w-0">
                            <span className="block truncate text-[13px] font-medium">{r.title}</span>
                            <span className="block text-xs text-ink-3">{humanize(r.resourceType)}, {(r.difficulty || '').toLowerCase()}</span>
                          </span>
                        </Link>
                      </li>
                    ))}
                  </ul>
                </section>
              )}
              <Link to={`/learn?concept=${encodeURIComponent(selectedConcept.concept.id)}`} className="btn-secondary w-full">See the path to this concept</Link>
            </div>
          </Panel>
        )}
      </ReactFlow>
      </GraphSimulationContext.Provider>
    </div>
  );
}
