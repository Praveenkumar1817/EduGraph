import { lazy, Suspense, useEffect, useMemo, useState } from 'react';
import { BrowserRouter as Router, Routes, Route, NavLink, Link, useLocation } from 'react-router-dom';
import {
  BookOpen, Brain, BriefcaseBusiness, ChevronRight, Compass, GraduationCap, Layers, Library, Menu, Moon, Network, PanelLeftClose, PanelLeftOpen,
  Search, ShieldCheck, Sun, UserRound, X, type LucideIcon,
} from 'lucide-react';
import QuickSearch from './components/QuickSearch';
import { ShellContext } from './components/shell';
import { Skeleton } from './components/kit';
import { hasToken } from './auth';
import { useTheme } from './theme';

const StudentHub = lazy(() => import('./pages/StudentHub'));
const GraphPage = lazy(() => import('./pages/GraphPage'));
const ResourceManagement = lazy(() => import('./pages/ResourceManagement'));
const ResourceDetails = lazy(() => import('./pages/ResourceDetails'));
const InsightsPage = lazy(() => import('./pages/InsightsPage'));
const LearningPage = lazy(() => import('./pages/LearningPage'));
const GovernanceStudio = lazy(() => import('./pages/GovernanceStudio'));
const CurriculumPage = lazy(() => import('./pages/CurriculumPage'));
const IntelligencePage = lazy(() => import('./pages/IntelligencePage'));
const InterviewPrepPage = lazy(() => import('./pages/InterviewPrepPage'));

const STUDENT_NAV_GROUPS: { title: string; links: { to: string; label: string; icon: LucideIcon }[] }[] = [
  {
    title: 'Learn & Practice',
    links: [
      { to: '/', label: 'Student Hub', icon: BookOpen },
      { to: '/intelligence', label: 'Intelligence & Goals', icon: Brain },
      { to: '/learn', label: 'Paths & GraphRAG', icon: Compass },
      { to: '/interview', label: 'Interview Prep', icon: BriefcaseBusiness },
    ],
  },
  {
    title: 'Explore & Library',
    links: [
      { to: '/graph', label: 'Knowledge Graph', icon: Network },
      { to: '/resources', label: 'Library & Curriculum', icon: Library },
      { to: '/insights', label: 'Insights & Conflicts', icon: ShieldCheck },
    ],
  },
];
const ALL_NAV_GROUPS: { title: string; links: { to: string; label: string; icon: LucideIcon }[] }[] = [
  ...STUDENT_NAV_GROUPS,
  {
    title: 'Faculty',
    links: [
      { to: '/governance', label: 'OBE Exam Governance', icon: GraduationCap },
    ],
  },
];
const PAGES = [
  ...ALL_NAV_GROUPS.flatMap((group) => group.links),
  { to: '/curriculum', label: 'Library & Curriculum', icon: Layers },
];

const COLLAPSED_KEY = 'edugraph.sidebar';
const LEARNER_KEY = 'edugraph.learner';

/** Three linked concepts: one leads to two */
function Mark() {
  return (
    <svg viewBox="0 0 28 28" aria-hidden="true" className="h-7 w-7 shrink-0">
      <rect width="28" height="28" rx="7" fill="var(--accent-primary)" />
      <path d="M9 14 19 8.5M9 14l10 5.5" stroke="#fff" strokeWidth="1.6" strokeOpacity="0.75" />
      <circle cx="9" cy="14" r="3" fill="#fff" /><circle cx="19" cy="8.5" r="2.4" fill="#fff" /><circle cx="19" cy="19.5" r="2.4" fill="#fff" />
    </svg>
  );
}

function PageLoader() {
  return (
    <div className="mx-auto max-w-[1200px] px-4 py-6 sm:px-6"><Skeleton rows={4} className="h-28" /></div>
  );
}

function Sidebar({ collapsed, learner, onLearnerChange, onToggle, onNavigate }: {
  collapsed: boolean; learner: string; onLearnerChange: (id: string) => void; onToggle?: () => void; onNavigate?: () => void;
}) {
  const [theme, toggleTheme] = useTheme();
  const { pathname } = useLocation();
  const faculty = pathname.startsWith('/governance');
  const who = faculty ? 'Faculty' : learner;
  const role = faculty ? 'Isolated OBE space' : 'Active learner';
  const themeLabel = theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme';
  const Who = faculty ? GraduationCap : UserRound;
  return (
    <div className="flex h-full flex-col bg-surface">
      <Link to={faculty ? '/governance' : '/'} onClick={onNavigate} title="EduGraph" className={`flex h-14 shrink-0 items-center gap-2.5 ${collapsed ? 'justify-center' : 'px-4'}`}>
        <Mark />
        {!collapsed && (
          <span className="min-w-0">
            <span className="block text-[15px] font-semibold leading-tight tracking-tight">EduGraph</span>
            <span className="block truncate text-[10px] leading-[14px] tracking-tight text-ink-3">Academic &amp; Personal Knowledge OS</span>
          </span>
        )}
      </Link>

      {!collapsed && (
        <div className="px-3 pb-2">
          <div role="group" aria-label="Workspace mode" className="grid grid-cols-2 gap-1 rounded-lg bg-subtle p-1">
            <Link
              to="/"
              onClick={onNavigate}
              className={`flex h-7 items-center justify-center gap-1.5 rounded-md text-xs font-medium transition-colors ${
                !faculty ? 'bg-surface text-ink shadow-card dark:bg-canvas' : 'text-ink-2 hover:text-ink'
              }`}
            >
              <BookOpen className="h-3.5 w-3.5" /> Student
            </Link>
            <Link
              to="/governance"
              onClick={onNavigate}
              className={`flex h-7 items-center justify-center gap-1.5 rounded-md text-xs font-medium transition-colors ${
                faculty ? 'bg-surface text-ink shadow-card dark:bg-canvas' : 'text-ink-2 hover:text-ink'
              }`}
            >
              <GraduationCap className="h-3.5 w-3.5" /> Faculty
            </Link>
          </div>
        </div>
      )}

      <nav aria-label="Main" className="flex-1 space-y-5 overflow-y-auto px-3 py-2">
        {faculty ? (
          <div role="group" aria-label="Faculty OBE Portal">
            {!collapsed && <div className="mb-1 px-2.5 text-xs font-medium text-ink-3">Faculty OBE Portal</div>}
            <ul className="space-y-0.5">
              <li>
                <NavLink
                  to="/governance"
                  onClick={onNavigate}
                  title={collapsed ? 'OBE Exam Governance' : undefined}
                  className={({ isActive }) =>
                    `relative flex h-[34px] items-center gap-2.5 rounded-lg text-[13px] font-medium transition-colors duration-150 ${collapsed ? 'justify-center' : 'px-2.5'} ${
                      isActive
                        ? 'bg-accent-tint text-accent-text before:absolute before:left-0 before:h-4 before:w-[3px] before:rounded-r-full before:bg-accent'
                        : 'text-ink-2 hover:bg-subtle hover:text-ink'
                    }`}
                >
                  <GraduationCap className="h-4 w-4 shrink-0" />
                  <span className={collapsed ? 'sr-only' : 'truncate'}>OBE Exam Governance</span>
                </NavLink>
              </li>
            </ul>
            {!collapsed && (
              <div className="mx-1 mt-4 rounded-lg border border-ok-line bg-ok-tint px-3 py-2.5 text-[11.5px] leading-relaxed text-ink-2">
                <span className="block font-semibold text-ok">Isolated Faculty Space</span>
                Courses, slides, and draft exam audits never mix with student study data.
              </div>
            )}
          </div>
        ) : (
          STUDENT_NAV_GROUPS.map((group) => (
            <div key={group.title} role="group" aria-label={group.title}>
              {collapsed ? <div className="mx-2 mb-2 border-t first:hidden" /> : <div className="mb-1 px-2.5 text-xs font-medium text-ink-3">{group.title}</div>}
              <ul className="space-y-0.5">
                {group.links.map(({ to, label, icon: Icon }) => {
                  const libActive = to === '/resources' && pathname.startsWith('/curriculum');
                  return (
                    <li key={to}>
                      <NavLink
                        to={to} end={to === '/'} onClick={onNavigate} title={collapsed ? label : undefined}
                        className={({ isActive }) => {
                          const active = isActive || libActive;
                          return `relative flex h-[34px] items-center gap-2.5 rounded-lg text-[13px] font-medium transition-colors duration-150 ${collapsed ? 'justify-center' : 'px-2.5'} ${
                            active
                              ? 'bg-accent-tint text-accent-text before:absolute before:left-0 before:h-4 before:w-[3px] before:rounded-r-full before:bg-accent'
                              : 'text-ink-2 hover:bg-subtle hover:text-ink'
                          }`;
                        }}
                      >
                        <Icon className="h-4 w-4 shrink-0" />
                        <span className={collapsed ? 'sr-only' : 'truncate'}>{label}</span>
                      </NavLink>
                    </li>
                  );
                })}
              </ul>
            </div>
          ))
        )}
      </nav>

      <div className={`flex shrink-0 gap-1 border-t p-3 ${collapsed ? 'flex-col items-center' : 'items-center'}`}>
        <div className={`flex min-w-0 items-center gap-2 ${collapsed ? '' : 'flex-1 px-1'}`} title={`${role}: ${who}`}>
          <span className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-subtle text-ink-2"><Who className="h-4 w-4" /></span>
          {!collapsed && (
            <span className="min-w-0 flex-1 leading-tight">
              {faculty ? (
                <>
                  <span className="block truncate text-[13px] font-medium">{who}</span>
                  <span className="block truncate text-[11px] text-ink-3">{role}</span>
                </>
              ) : (
                <>
                  <select
                    aria-label="Active learner"
                    value={learner}
                    onChange={(e) => onLearnerChange(e.target.value)}
                    className="w-full truncate bg-transparent text-[13px] font-medium text-ink outline-none"
                  >
                    <option value="default-user">default-user</option>
                    <option value="student-a">student-a</option>
                    <option value="student-b">student-b</option>
                  </select>
                  <span className="block truncate text-[11px] text-ink-3">{hasToken() ? 'Signed in' : role}</span>
                </>
              )}
            </span>
          )}
        </div>
        <button type="button" onClick={toggleTheme} aria-label={themeLabel} title={themeLabel} className="btn-ghost btn-icon btn-sm">
          {theme === 'dark' ? <Sun className="h-4 w-4" /> : <Moon className="h-4 w-4" />}
        </button>
        {onToggle && (
          <button
            type="button" onClick={onToggle} aria-expanded={!collapsed} className="btn-ghost btn-icon btn-sm"
            aria-label={collapsed ? 'Expand sidebar' : 'Collapse sidebar'} title={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}
          >
            {collapsed ? <PanelLeftOpen className="h-4 w-4" /> : <PanelLeftClose className="h-4 w-4" />}
          </button>
        )}
      </div>
    </div>
  );
}

function AppShell() {
  const { pathname } = useLocation();
  const [collapsed, setCollapsed] = useState(() => localStorage.getItem(COLLAPSED_KEY) === 'collapsed');
  const [drawer, setDrawer] = useState(false);
  const [searching, setSearching] = useState(false);
  const [actions, setActions] = useState<HTMLElement | null>(null);
  const [learner, setLearnerState] = useState<string>(() => localStorage.getItem(LEARNER_KEY) || 'default-user');
  const setLearner = (next: string | null) => {
    const resolved = next && next.trim() ? next.trim() : 'default-user';
    localStorage.setItem(LEARNER_KEY, resolved);
    setLearnerState(resolved);
  };
  const shell = useMemo(() => ({ actions, learner, setLearner }), [actions, learner]);

  const group = ALL_NAV_GROUPS.find((g) => g.links.some((l) => (l.to === '/' ? pathname === '/' : pathname.startsWith(l.to))));
  const page = pathname.startsWith('/curriculum')
    ? { to: '/curriculum', label: 'Library & Curriculum', icon: Layers }
    : group?.links.find((l) => (l.to === '/' ? pathname === '/' : pathname.startsWith(l.to)));
  const nested = page && page.to !== '/' && page.to !== '/curriculum' && pathname !== page.to;

  useEffect(() => {
    document.title = page ? `${page.label} · EduGraph` : 'EduGraph';
  }, [page]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        if (!document.querySelector('dialog[open]')) setSearching(true);
      } else if (e.key === 'Escape') {
        setDrawer(false);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);

  const toggleCollapsed = () => {
    localStorage.setItem(COLLAPSED_KEY, collapsed ? 'expanded' : 'collapsed');
    setCollapsed(!collapsed);
  };

  return (
    <ShellContext value={shell}>
      <div className="print-flow flex h-dvh overflow-hidden bg-canvas text-ink">
        <aside className={`no-print hidden shrink-0 border-r transition-[width] duration-150 md:block ${collapsed ? 'w-16' : 'w-60'}`}>
          <Sidebar collapsed={collapsed} learner={learner} onLearnerChange={setLearner} onToggle={toggleCollapsed} />
        </aside>

        {drawer && (
          <div className="fixed inset-0 z-50 md:hidden" role="dialog" aria-modal="true" aria-label="Navigation">
            <button type="button" aria-label="Close navigation" onClick={() => setDrawer(false)} className="absolute inset-0 h-full w-full bg-slate-950/45" />
            <div className="absolute inset-y-0 left-0 w-64 border-r shadow-float">
              <Sidebar collapsed={false} learner={learner} onLearnerChange={setLearner} onNavigate={() => setDrawer(false)} />
              <button type="button" onClick={() => setDrawer(false)} aria-label="Close menu" className="btn-ghost btn-icon btn-sm absolute right-2 top-3.5 bg-surface"><X className="h-4 w-4" /></button>
            </div>
          </div>
        )}

        <div className="flex min-w-0 flex-1 flex-col">
          <header className="no-print z-30 flex h-14 shrink-0 items-center gap-3 border-b bg-surface px-3 sm:px-6">
            <button type="button" onClick={() => setDrawer(true)} aria-label="Open navigation" className="btn-ghost btn-icon md:hidden"><Menu className="h-[18px] w-[18px]" /></button>
            <div className="flex min-w-0 flex-1 items-center gap-1.5 text-[13px]">
              {group && (
                <span className="hidden shrink-0 items-center gap-1.5 text-ink-3 2xl:flex">{group.title} <ChevronRight className="h-3.5 w-3.5" /></span>
              )}
              {nested
                ? <Link to={page.to} className="truncate font-medium text-ink-2 hover:text-ink">{page.label}</Link>
                : <h1 className="truncate text-sm font-semibold tracking-tight">{page?.label ?? 'Page not found'}</h1>}
              {nested && <span className="flex shrink-0 items-center gap-1.5 text-ink-3"><ChevronRight className="h-3.5 w-3.5" /> Details</span>}
            </div>
            <button
              type="button" onClick={() => setSearching(true)} aria-label="Quick search" title="Quick search (Ctrl K)"
              className="flex h-[34px] shrink-0 items-center gap-2 rounded-lg border bg-canvas px-2.5 text-[13px] text-ink-3 transition-colors duration-150 hover:border-strong hover:text-ink 2xl:w-52"
            >
              <Search className="h-4 w-4" />
              <span className="hidden flex-1 text-left 2xl:inline">Search or ask</span>
              <kbd className="mono-metric hidden rounded border bg-surface px-1.5 text-[11px] leading-[18px] 2xl:inline">Ctrl K</kbd>
            </button>
            <div ref={setActions} className="flex shrink-0 items-center gap-2 empty:hidden" />
          </header>

          <main className="print-flow relative min-h-0 flex-1 overflow-hidden">
            <Suspense fallback={<PageLoader />}>
              <Routes>
                <Route path="/" element={<StudentHub />} />
                <Route path="/resources" element={<ResourceManagement />} />
                <Route path="/resources/:id" element={<ResourceDetails />} />
                <Route path="/learn" element={<LearningPage />} />
                <Route path="/curriculum" element={<CurriculumPage />} />
                <Route path="/intelligence" element={<IntelligencePage />} />
                <Route path="/interview" element={<InterviewPrepPage />} />
                <Route path="/graph" element={<GraphPage />} />
                <Route path="/insights" element={<InsightsPage />} />
                <Route path="/governance" element={<GovernanceStudio />} />
              </Routes>
            </Suspense>
          </main>
        </div>
      </div>
      {searching && <QuickSearch pages={PAGES} onClose={() => setSearching(false)} />}
    </ShellContext>
  );
}

export default function App() {
  return (
    <Router>
      <AppShell />
    </Router>
  );
}
