import React from 'react';
import { BrowserRouter as Router, Routes, Route, NavLink } from 'react-router-dom';
import StudentHub from './pages/StudentHub';
import GraphPage from './pages/GraphPage';
import ResourceManagement from './pages/ResourceManagement';
import ResourceDetails from './pages/ResourceDetails';
import InsightsPage from './pages/InsightsPage';
import LearningPage from './pages/LearningPage';
import GovernanceStudio from './pages/GovernanceStudio';
import { Network, FileText, Sparkles, ShieldCheck, Compass, GraduationCap, BookOpen } from 'lucide-react';

export default function App() {
  const navClass = ({ isActive }: { isActive: boolean }) =>
    "flex items-center gap-2 rounded-lg px-3.5 py-2 text-sm font-medium transition-all duration-200 " +
    (isActive ? 'bg-indigo-500/15 text-indigo-400' : 'text-slate-400 hover:bg-slate-800 hover:text-slate-200');

  return (
    <Router>
      <div className="flex h-screen flex-col bg-slate-950 text-slate-200 font-sans selection:bg-indigo-500/30">
        <header className="sticky top-0 z-50 flex h-16 items-center justify-between border-b border-slate-800/60 bg-slate-950/80 px-6 backdrop-blur-md">
          <div className="flex items-center gap-3">
            <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-gradient-to-br from-indigo-500 to-purple-600 shadow-lg shadow-indigo-500/20">
              <Network className="h-6 w-6 text-white" />
            </div>
            <div>
              <h1 className="text-lg font-bold tracking-tight text-white flex items-center gap-2">
                EduGraph <Sparkles className="w-4 h-4 text-amber-400" />
              </h1>
              <p className="text-xs text-slate-400 font-medium tracking-wide">AI STUDY &amp; OBE STUDIO</p>
            </div>
          </div>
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
            <NavLink to="/graph" className={navClass}>
              <Network className="h-4 w-4" /> Graph
            </NavLink>
            <NavLink to="/insights" className={navClass}>
              <ShieldCheck className="h-4 w-4" /> Insights
            </NavLink>
            <NavLink to="/governance" className={navClass}>
              <GraduationCap className="h-4 w-4" /> Exam &amp; OBE Studio
            </NavLink>
          </nav>
          <div className="hidden lg:flex items-center">
            <a href="https://github.com/Praveenkumar1817/EduGraph" target="_blank" rel="noreferrer" className="flex items-center gap-2 rounded-lg bg-slate-800 px-4 py-2 text-sm font-medium text-slate-300 transition-all hover:bg-slate-700 hover:text-white">
              GitHub
            </a>
          </div>
        </header>

        <main className="flex-1 overflow-hidden relative">
          <Routes>
            <Route path="/" element={<StudentHub />} />
            <Route path="/resources" element={<ResourceManagement />} />
            <Route path="/resources/:id" element={<ResourceDetails />} />
            <Route path="/learn" element={<LearningPage />} />
            <Route path="/graph" element={<GraphPage />} />
            <Route path="/insights" element={<InsightsPage />} />
            <Route path="/governance" element={<GovernanceStudio />} />
          </Routes>
        </main>
      </div>
    </Router>
  );
}
