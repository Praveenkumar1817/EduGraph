import { lazy, Suspense } from 'react';
import { BrowserRouter as Router, Routes, Route, NavLink, Link, useLocation } from 'react-router-dom';
import { ArrowLeftRight, Network, FileText, Sparkles, ShieldCheck, Compass, GraduationCap, BookOpen, Layers, Brain, Loader2 } from 'lucide-react';

const StudentHub = lazy(() => import('./pages/StudentHub'));
const GraphPage = lazy(() => import('./pages/GraphPage'));
const ResourceManagement = lazy(() => import('./pages/ResourceManagement'));
const ResourceDetails = lazy(() => import('./pages/ResourceDetails'));
const InsightsPage = lazy(() => import('./pages/InsightsPage'));
const LearningPage = lazy(() => import('./pages/LearningPage'));
const GovernanceStudio = lazy(() => import('./pages/GovernanceStudio'));
const CurriculumPage = lazy(() => import('./pages/CurriculumPage'));
const IntelligencePage = lazy(() => import('./pages/IntelligencePage'));

function PageLoader() {
  return (
    <div role="status" aria-label="Loading page" className="flex h-full items-center justify-center">
      <Loader2 className="h-8 w-8 animate-spin text-indigo-400" />
    </div>
  );
}

function AppShell() {
  const location = useLocation();
  const isObePortal = location.pathname.startsWith('/governance');

  const navClass = ({ isActive }: { isActive: boolean }) =>
    "flex items-center gap-2 rounded-lg px-3.5 py-2 text-sm font-medium transition-all duration-200 " +
    (isActive ? 'bg-indigo-500/15 text-indigo-400' : 'text-slate-400 hover:bg-slate-800 hover:text-slate-200');

  return (
    <div className="flex h-screen flex-col bg-slate-950 text-slate-200 font-sans selection:bg-indigo-500/30">
      <header className={`sticky top-0 z-50 flex h-16 items-center justify-between border-b px-6 backdrop-blur-md ${isObePortal ? 'border-emerald-500/25 bg-slate-950/90' : 'border-slate-800/60 bg-slate-950/80'}`}>
        <div className="flex items-center gap-3">
          <div className={`flex h-10 w-10 items-center justify-center rounded-xl shadow-lg ${isObePortal ? 'bg-gradient-to-br from-emerald-500 to-teal-600 shadow-emerald-500/20' : 'bg-gradient-to-br from-indigo-500 to-purple-600 shadow-indigo-500/20'}`}>
            {isObePortal ? <GraduationCap className="h-6 w-6 text-white" /> : <Network className="h-6 w-6 text-white" />}
          </div>
          <div>
            <h1 className="text-lg font-bold tracking-tight text-white flex items-center gap-2">
              {isObePortal ? 'EduGraph OBE' : 'EduGraph'} <Sparkles className="w-4 h-4 text-amber-400" />
            </h1>
            <p className={`text-xs font-medium tracking-wide ${isObePortal ? 'text-emerald-400' : 'text-slate-400'}`}>
              {isObePortal ? 'FACULTY EXAM & OBE PORTAL' : 'STUDENT STUDY WORKSPACE'}
            </p>
          </div>
        </div>

        {!isObePortal ? (
          <nav className="flex gap-1.5 overflow-x-auto">
            <NavLink to="/" end className={navClass}>
              <BookOpen className="h-4 w-4" /> Study Hub
            </NavLink>
            <NavLink to="/resources" className={navClass}>
              <FileText className="h-4 w-4" /> Library
            </NavLink>
            <NavLink to="/learn" className={navClass}>
              <Compass className="h-4 w-4" /> Study Paths
            </NavLink>
            <NavLink to="/curriculum" className={navClass}>
              <Layers className="h-4 w-4" /> Curriculum
            </NavLink>
            <NavLink to="/intelligence" className={navClass}>
              <Brain className="h-4 w-4" /> Intelligence
            </NavLink>
            <NavLink to="/graph" className={navClass}>
              <Network className="h-4 w-4" /> Graph
            </NavLink>
            <NavLink to="/insights" className={navClass}>
              <ShieldCheck className="h-4 w-4" /> Insights
            </NavLink>
          </nav>
        ) : (
          <div className="hidden md:flex items-center gap-2 text-xs font-semibold text-emerald-300 bg-emerald-500/10 border border-emerald-500/25 px-3.5 py-1.5 rounded-full">
            100% Offline • Isolated from Student Workspace
          </div>
        )}

        <div className="flex items-center gap-2">
          {isObePortal ? (
            <Link
              to="/"
              className="flex items-center gap-2 rounded-xl bg-indigo-600/20 hover:bg-indigo-600/40 border border-indigo-500/30 px-3.5 py-2 text-xs font-semibold text-indigo-300 transition-all"
            >
              <ArrowLeftRight className="h-3.5 w-3.5" /> Student Workspace
            </Link>
          ) : (
            <Link
              to="/governance"
              className="flex items-center gap-2 rounded-xl bg-emerald-600/15 hover:bg-emerald-600/30 border border-emerald-500/30 px-3.5 py-2 text-xs font-semibold text-emerald-300 transition-all"
            >
              <GraduationCap className="h-3.5 w-3.5" /> Faculty OBE Portal
            </Link>
          )}
        </div>
      </header>

      <main className="flex-1 overflow-hidden relative">
        <Suspense fallback={<PageLoader />}>
          <Routes>
            <Route path="/" element={<StudentHub />} />
            <Route path="/resources" element={<ResourceManagement />} />
            <Route path="/resources/:id" element={<ResourceDetails />} />
            <Route path="/learn" element={<LearningPage />} />
            <Route path="/curriculum" element={<CurriculumPage />} />
            <Route path="/intelligence" element={<IntelligencePage />} />
            <Route path="/graph" element={<GraphPage />} />
            <Route path="/insights" element={<InsightsPage />} />
            <Route path="/governance" element={<GovernanceStudio />} />
          </Routes>
        </Suspense>
      </main>
    </div>
  );
}

export default function App() {
  return (
    <Router>
      <AppShell />
    </Router>
  );
}
