import { useState, useEffect, useMemo, useReducer, useCallback, type MouseEvent } from 'react';
import {
  ReactFlow,
  Controls,
  Background,
  MiniMap,
  Panel,
  useNodesState,
  useEdgesState,
  MarkerType,
  type Edge,
  type Node,
  type ReactFlowInstance
} from '@xyflow/react';
import '@xyflow/react/dist/style.css';
import axios from 'axios';
import dagre from 'dagre';
import { Link, useSearchParams } from 'react-router-dom';
import CustomNode from '../components/CustomNode';
import { GraphSimulationContext, type GraphSimulation } from '../components/GraphSimulationContext';
import { ForecastControls, WhatIfSummary } from '../components/GraphSimulator';
import { hasMastered, prerequisiteEdges, type ConceptNode } from '../learning/concepts';
import { RISK_STYLE } from '../learning/nodeStyle';
import { parseReviewDate, projectRetention, UNAVAILABLE_TEXT, type RetentionRisk } from '../learning/retention';
import { dayLabel, NO_SIMULATION, simulationReducer } from '../learning/simulation';
import { edgeKey, simulateMastery } from '../learning/whatIf';
import { Layers, X, BookOpen, Network, FileText, LayoutDashboard, Activity, Lightbulb } from 'lucide-react';

const NODE_WIDTH = 210;
const NODE_HEIGHT = 110;

const getLayoutedElements = (nodes: any[], edges: any[], direction = 'TB') => {
  const isHorizontal = direction === 'LR';
  const dagreGraph = new dagre.graphlib.Graph();
  dagreGraph.setDefaultEdgeLabel(() => ({}));
  dagreGraph.setGraph({ rankdir: direction });

  nodes.forEach((node) => {
    dagreGraph.setNode(node.id, { width: NODE_WIDTH, height: NODE_HEIGHT });
  });

  edges.forEach((edge) => {
    dagreGraph.setEdge(edge.source, edge.target);
  });

  dagre.layout(dagreGraph);

  const newNodes = nodes.map((node) => {
    const nodeWithPosition = dagreGraph.node(node.id);
    return {
      ...node,
      targetPosition: isHorizontal ? 'left' : 'top',
      sourcePosition: isHorizontal ? 'right' : 'bottom',
      position: {
        x: nodeWithPosition.x - NODE_WIDTH / 2,
        y: nodeWithPosition.y - NODE_HEIGHT / 2,
      },
    };
  });

  return { nodes: newNodes, edges };
};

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
    <div className="mb-6">
      <h3 className="text-xs font-bold text-slate-500 uppercase tracking-widest mb-3 flex items-center gap-2"><Activity className="w-3.5 h-3.5" /> Mastery &amp; Memory</h3>
      <dl className="space-y-1.5 rounded-xl border border-slate-800/50 bg-slate-950/50 p-4 text-sm">
        {rows.map(([label, value]) => (
          <div key={label} className="flex justify-between gap-3">
            <dt className="text-slate-400">{label}</dt>
            <dd className="text-right font-semibold text-slate-100 tabular-nums">{value}</dd>
          </div>
        ))}
      </dl>
      {!hasMastered(concept) && (
        <button
          type="button"
          aria-pressed={assumed}
          onClick={() => simulation.toggleMastered(concept.id)}
          className={`mt-3 flex w-full items-center justify-center gap-2 rounded-lg border px-3 py-2 text-xs font-semibold transition-colors ${
            assumed ? 'border-fuchsia-500 bg-fuchsia-500/20 text-white' : 'border-slate-700 bg-slate-800 text-slate-200 hover:border-fuchsia-500'
          }`}
        >
          <Lightbulb className="w-3.5 h-3.5" /> {assumed ? 'Assumed mastered: click to undo' : 'What if I mastered this?'}
        </button>
      )}
    </div>
  );
}

export default function GraphPage() {
  const [searchParams] = useSearchParams();
  const [nodes, setNodes, onNodesChange] = useNodesState<Node>([]);
  const [edges, setEdges, onEdgesChange] = useEdgesState<Edge>([]);
  const [concepts, setConcepts] = useState<ConceptNode[]>([]);
  const [confidence, setConfidence] = useState<Record<string, string>>({});
  const [loadError, setLoadError] = useState(false);
  const [selectedConcept, setSelectedConcept] = useState<any>(null);
  const [filterDomain, setFilterDomain] = useState<string>('All');
  const [searchQuery, setSearchQuery] = useState('');

  // The simulation: local to this page, and computed from the concepts that were loaded once
  const [now] = useState(() => Date.now());
  const [linkedConcept] = useState(() => searchParams.get('whatIf'));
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

  const domains = ['All', 'OS', 'DBMS', 'Computer Networks', 'OOP', 'DSA'];

  useEffect(() => {
    fetchConcepts();
  }, []);

  const fetchConcepts = async () => {
    try {
      const [res, analysisRes] = await Promise.all([
        axios.get('/api/concepts'),
        axios.get('/api/analysis/overview').catch(() => ({ data: { concepts: [] } }))
      ]);
      const confidenceMap: Record<string, string> = {};
      (analysisRes.data?.concepts || []).forEach((ac: any) => {
        confidenceMap[ac.id] = ac.confidenceLevel;
      });
      setConfidence(confidenceMap);
      setConcepts(res.data);
    } catch (err) {
      console.error(err);
      setLoadError(true);
    }
  };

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
    const initialEdges = prerequisiteEdges(visibleConcepts).map((e) => ({
      id: edgeKey(e),
      source: e.prerequisite,
      target: e.dependent,
      type: 'smoothstep',
      animated: true,
      style: { stroke: '#6366f1', strokeWidth: 2 },
      markerEnd: { type: MarkerType.ArrowClosed, color: '#6366f1' },
    }));
    const layouted = getLayoutedElements(initialNodes, initialEdges);
    setNodes(layouted.nodes);
    setEdges(layouted.edges);
  }, [visibleConcepts, confidence]);

  // A link to a What-If question opens the graph at that concept and what it leads to
  const loaded = nodes.length > 0;
  useEffect(() => {
    if (!flow || !loaded || !linkedConcept) return;
    const next = prerequisiteEdges(concepts).filter((e) => e.prerequisite === linkedConcept).map((e) => e.dependent);
    flow.fitView({
      nodes: [linkedConcept, ...next].map((id) => ({ id })),
      maxZoom: 1,
      padding: window.innerWidth < 768 ? 0.2 : { left: '360px', top: '40px', right: '60px', bottom: '200px' }, // the panels
    });
  }, [flow, loaded, linkedConcept, concepts]);

  const shownEdges = useMemo(() => !assuming ? edges : edges.map((edge) => {
    const onPath = whatIf.path.has(edge.id);
    const color = onPath ? '#d946ef' : '#334155';
    return {
      ...edge,
      animated: onPath,
      zIndex: onPath ? 1 : 0,
      style: { stroke: color, strokeWidth: onPath ? 3 : 1.5 },
      markerEnd: { type: MarkerType.ArrowClosed, color },
    };
  }), [edges, assuming, whatIf]);

  const retentionCounts = useMemo(() => {
    const counts: Record<RetentionRisk | 'unavailable', number> = { healthy: 0, warning: 0, high: 0, unavailable: 0 };
    visibleConcepts.forEach((c) => {
      const retention = projectRetention(c, simulation.dayOffset, now);
      counts[retention.available ? retention.risk : 'unavailable']++;
    });
    return counts;
  }, [visibleConcepts, simulation.dayOffset, now]);

  const onNodeClick = async (_event: MouseEvent, node: any) => {
    if (node.data.type === 'Concept') {
      try {
        const response = await axios.get(`/api/concepts/${node.id}/graph`);
        setSelectedConcept(response.data);
        axios.post('/api/learning/behavior', {
          actionType: 'VIEW_CONCEPT',
          targetId: node.id,
          targetName: node.data.label
        }).catch(() => {});
      } catch (err) {
        console.error(err);
      }
    }
  };

  const clearSelection = () => setSelectedConcept(null);
  const selectedState = conceptsById.get(selectedConcept?.concept?.id);

  return (
    <div className="w-full h-full relative bg-slate-950">
      <GraphSimulationContext.Provider value={graphSimulation}>
      <ReactFlow
        nodes={nodes}
        edges={shownEdges}
        onNodesChange={onNodesChange}
        onEdgesChange={onEdgesChange}
        onNodeClick={onNodeClick}
        onInit={setFlow}
        nodeTypes={nodeTypes}
        fitView
        className="bg-slate-950"
      >
        <Background color="#1e293b" gap={20} size={1.5} />
        <Controls className="bg-slate-900 border-slate-800 fill-slate-300" />
        <MiniMap 
          nodeColor="#6366f1" 
          maskColor="rgba(2, 6, 23, 0.8)" 
          className="bg-slate-900 border border-slate-800 rounded-lg" 
        />
        
        <Panel position="top-left" className="bg-slate-900/80 backdrop-blur-md p-4 rounded-xl border border-slate-800 shadow-xl m-4 w-80 max-w-[calc(100vw-2rem)] max-h-[calc(100%-13rem)] overflow-y-auto custom-scrollbar">
          <h2 className="text-sm font-bold text-slate-300 uppercase tracking-widest mb-4 flex items-center gap-2">
            <LayoutDashboard className="w-4 h-4" /> Graph Controls
          </h2>
          
          <div className="mb-4">
            <label className="block text-xs font-semibold text-slate-500 mb-2 uppercase tracking-wider">Search Concepts</label>
            <input
              type="text"
              placeholder="E.g., Deadlock, Mutex..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              className="w-full bg-slate-950 border border-slate-800 rounded-lg px-3 py-2 text-sm text-slate-200 focus:outline-none focus:border-indigo-500 transition-colors"
            />
          </div>
          
          <div>
            <label className="block text-xs font-semibold text-slate-500 mb-2 uppercase tracking-wider">Filter by Domain</label>
            <div className="flex flex-wrap gap-2">
              {domains.map(d => (
                <button
                  key={d}
                  onClick={() => setFilterDomain(d)}
                  className={`px-3 py-1.5 rounded-md text-xs font-bold transition-all ${filterDomain === d ? "bg-indigo-500 text-white shadow-md shadow-indigo-500/20" : "bg-slate-800 text-slate-400 hover:bg-slate-700 hover:text-slate-200 border border-slate-700"}`}
                >
                  {d}
                </button>
              ))}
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

        <Panel position="bottom-center" className="m-4">
          <ForecastControls
            dayOffset={simulation.dayOffset}
            assuming={assuming}
            counts={retentionCounts}
            onDayChange={(day) => dispatch({ type: 'set-day', day })}
            onReset={() => dispatch({ type: 'reset' })}
          />
        </Panel>

        {loadError && (
          <Panel position="top-center" className="m-4 rounded-xl border border-rose-500/40 bg-slate-900 px-4 py-3 text-sm text-slate-200" role="alert">
            The concept graph could not be loaded. Check that the backend is running, then reload the page.
          </Panel>
        )}

        {selectedConcept && (
          <Panel position="top-right" className="m-4 w-96 max-w-[calc(100vw-2rem)] bg-slate-900/90 backdrop-blur-xl border border-slate-700/50 rounded-2xl shadow-2xl flex flex-col max-h-[90vh] overflow-hidden">
            <div className="flex items-center justify-between p-5 border-b border-slate-800 bg-slate-950/50">
              <div className="flex items-center gap-3">
                <div className="p-2 bg-indigo-500/20 rounded-lg">
                  <Network className="w-5 h-5 text-indigo-400" />
                </div>
                <div>
                  <h2 className="text-lg font-extrabold text-white leading-tight">{selectedConcept.concept.name}</h2>
                  <span className="text-[10px] uppercase font-bold tracking-wider text-slate-400 bg-slate-800 px-2 py-0.5 rounded-sm">{selectedConcept.concept.domain}</span>
                </div>
              </div>
              <button onClick={clearSelection} aria-label="Close details" className="p-2 hover:bg-slate-800 rounded-full text-slate-400 hover:text-white transition-colors">
                <X className="w-5 h-5" />
              </button>
            </div>
            
            <div className="p-5 overflow-y-auto custom-scrollbar">
              <div className="mb-6">
                <h3 className="text-xs font-bold text-slate-500 uppercase tracking-widest mb-2">Description</h3>
                <p className="text-sm text-slate-300 leading-relaxed bg-slate-950/50 p-4 rounded-xl border border-slate-800/50">{selectedConcept.concept.description}</p>
              </div>

              {selectedState && <LearningStatePanel concept={selectedState} simulation={graphSimulation} />}

              {selectedConcept.prerequisites && selectedConcept.prerequisites.length > 0 && (
                <div className="mb-6">
                  <h3 className="text-xs font-bold text-slate-500 uppercase tracking-widest mb-3 flex items-center gap-2"><Layers className="w-3.5 h-3.5" /> Prerequisites</h3>
                  <div className="flex flex-wrap gap-2">
                    {selectedConcept.prerequisites.map((p: any) => (
                      <span key={p.id} className="bg-slate-800 border border-slate-700 text-slate-300 px-2.5 py-1 rounded-md text-xs font-medium hover:border-indigo-500 transition-colors cursor-pointer">{p.name}</span>
                    ))}
                  </div>
                </div>
              )}

              {selectedConcept?.resources && selectedConcept.resources.length > 0 && (
                <div className="mb-2">
                  <h3 className="text-xs font-bold text-slate-500 uppercase tracking-widest mb-3 flex items-center gap-2"><BookOpen className="w-3.5 h-3.5" /> Learning Resources</h3>
                  <ul className="space-y-3">
                    {selectedConcept.resources.map((r: any) => (
                      <li key={r.id}>
                        <Link to={`/resources/${r.id}`} className="group flex items-start gap-3 rounded-xl border border-slate-800 bg-slate-950/50 p-3 hover:bg-slate-800 hover:border-indigo-500/50 transition-all shadow-sm hover:shadow-indigo-500/10">
                          <div className="p-1.5 bg-emerald-500/10 rounded-md border border-emerald-500/20 mt-0.5">
                            <FileText className="w-4 h-4 text-emerald-400" />
                          </div>
                          <div className="flex-1">
                            <div className="font-bold text-sm text-slate-200 group-hover:text-indigo-400 transition-colors mb-0.5">{r.title}</div>
                            <div className="text-[10px] font-bold tracking-wider uppercase text-slate-500">{r.resourceType} • {r.difficulty}</div>
                          </div>
                        </Link>
                      </li>
                    ))}
                  </ul>
                </div>
              )}
            </div>
          </Panel>
        )}
      </ReactFlow>
      </GraphSimulationContext.Provider>
    </div>
  );
}
