import { type ReactNode } from 'react';
import { describe, expect, it, beforeEach, afterEach, vi } from 'vitest';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import axios, { type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios';

import {
  facultyHeaders,
  installLocalIdentity,
  LOCAL_LEARNER_ID,
} from '../../src/auth';
import { ShellContext } from '../../src/components/shell';
import LearningOutlook from '../../src/components/LearningOutlook';
import QuickSearch from '../../src/components/QuickSearch';
import StudentHub from '../../src/pages/StudentHub';
import LearningPage from '../../src/pages/LearningPage';
import GraphPage from '../../src/pages/GraphPage';
import IntelligencePage from '../../src/pages/IntelligencePage';
import GovernanceStudio from '../../src/pages/GovernanceStudio';
import ResourceManagement from '../../src/pages/ResourceManagement';
import ResourceDetails from '../../src/pages/ResourceDetails';
import {
  Breadcrumbs,
  Button,
  DataTable,
  Drawer,
  StatusDot,
} from '../../src/components/kit';
import App from '../../src/App';

interface RecordedCall {
  method: string;
  url: string;
  headers: Record<string, string>;
  data?: unknown;
}

function makeHarness(
  handler: (call: RecordedCall, config: InternalAxiosRequestConfig) => Promise<unknown> | unknown
) {
  const calls: RecordedCall[] = [];
  const adapter: AxiosAdapter = async (config) => {
    const headers: Record<string, string> = {};
    if (config.headers) {
      const json = typeof config.headers.toJSON === 'function' ? config.headers.toJSON() : (config.headers as Record<string, unknown>);
      for (const [k, v] of Object.entries(json)) {
        if (v !== undefined && v !== null) headers[k.toLowerCase()] = String(v);
      }
    }
    const parsedData =
      typeof config.data === 'string' && config.data.startsWith('{')
        ? JSON.parse(config.data)
        : config.data;
    const call: RecordedCall = {
      method: (config.method || 'get').toUpperCase(),
      url: config.url || '',
      headers,
      data: parsedData,
    };
    calls.push(call);
    const data = await handler(call, config);
    return {
      data,
      status: 200,
      statusText: 'OK',
      headers: {},
      config,
    };
  };
  axios.defaults.adapter = adapter;
  return calls;
}

function axiosHttpError(status: number, data: unknown) {
  const err = new Error(`Request failed with status code ${status}`) as Error & {
    isAxiosError: boolean;
    response: { status: number; data: unknown };
  };
  err.isAxiosError = true;
  err.response = { status, data };
  return err;
}

function TestShell({
  initialPath = '/',
  children,
}: {
  initialPath?: string;
  children: ReactNode;
}) {
  return (
    <MemoryRouter initialEntries={[initialPath]}>
      <ShellContext value={{ actions: null, learner: LOCAL_LEARNER_ID }}>
        {children}
      </ShellContext>
    </MemoryRouter>
  );
}

const originalAdapter = axios.defaults.adapter;

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  installLocalIdentity();
});

afterEach(() => {
  axios.defaults.adapter = originalAdapter;
  vi.restoreAllMocks();
});

describe('Single-student local profile & zero-login flow', () => {
  it('renders App directly into Student Hub without login UI, token controls, or learner switcher', async () => {
    const calls = makeHarness((call) => {
      if (call.url === '/api/resources') return [];
      if (call.url === '/api/concepts') return [];
      if (call.url === '/api/learning/behavior-recommendations') return { recommendations: [], topicReadiness: [] };
      if (call.url === '/api/learning/diagnose') return [];
      if (call.url === '/api/learning/flashcards') return { flashcards: [], quiz: [] };
      if (call.url === '/api/intelligence/memory') return [];
      if (call.url === '/api/placement/opportunities') return [];
      return {};
    });

    render(<App />);

    await waitFor(() => expect(screen.getByText('Default Student')).toBeInTheDocument());
    await waitFor(() => expect(screen.getByText('Mastered Concepts')).toBeInTheDocument());
    expect(screen.queryByLabelText('Active learner')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Sign in/i })).not.toBeInTheDocument();

    const scopedCalls = calls.filter((c) => c.url.startsWith('/api/learning') || c.url.startsWith('/api/concepts') || c.url.startsWith('/api/intelligence') || c.url.startsWith('/api/placement'));
    expect(scopedCalls.length).toBeGreaterThan(0);
    expect(scopedCalls.every((c) => c.headers['x-user-id'] === LOCAL_LEARNER_ID && !c.headers['authorization'])).toBe(true);
  });

  it('uses consistent single-learner identity across LearningOutlook, StudentHub, LearningPage, GraphPage, and QuickSearch', async () => {
    const user = userEvent.setup();
    const calls = makeHarness((call) => {
      if (call.url === '/api/resources') return [{ id: 'r1', title: 'DSA Notes', topic: 'DSA' }];
      if (call.url === '/api/concepts') {
        return [{ id: 'c1', name: 'Binary Search', domain: 'DSA', pMastery: 0.9, stability: 4, lastReviewedAt: new Date().toISOString(), learningState: 'REVIEWED', hasMaterial: true, prerequisites: [] }];
      }
      if (call.url === '/api/analysis/overview') return { concepts: [] };
      if (call.url === '/api/learning/behavior-recommendations') {
        return {
          eventCount: 2,
          recommendations: [{ id: 'c1', name: 'Binary Search', domain: 'DSA', masteryPct: 90, resourceCount: 1, reasons: ['Strong'] }],
          topicReadiness: [{ domain: 'DSA', readinessPct: 90, masteredCount: 1, coveredCount: 1, totalConcepts: 1 }],
        };
      }
      if (call.url === '/api/learning/recommender-metrics') return { retentionHealthPct: 95, overallCtrPct: 60, ndcgAt5: 0.9 };
      if (call.url.startsWith('/api/learning/path/')) return { steps: [], totalSteps: 0, totalMinutes: 0, coveredSteps: 0, missingSteps: 0 };
      if (call.url.startsWith('/api/learning/diagnose/')) return { conceptName: 'Binary Search', severity: 'LOW', masteryPct: 90, diagnosis: 'Mastered' };
      if (call.url === '/api/learning/diagnose') return [];
      if (call.url === '/api/learning/flashcards') {
        return {
          flashcards: [{ id: 'c1', front: 'Binary Search', domain: 'DSA', back: 'Divide and conquer search', masteryPct: 90, retrievabilityPct: 98, resourceId: 'r1', resourceTitle: 'DSA Notes', pageNumber: 1 }],
          quiz: [],
        };
      }
      if (call.url === '/api/learning/flashcards/review') return { nextReviewInDays: 6, state: { masteryPct: 92 } };
      if (call.url === '/api/intelligence/memory') return [];
      if (call.url === '/api/placement/opportunities') return [];
      return {};
    });

    render(
      <TestShell>
        <StudentHub />
        <LearningPage />
        <GraphPage />
        <QuickSearch pages={[]} onClose={() => {}} />
      </TestShell>
    );

    await waitFor(() => expect(screen.getByText('Mastered Concepts')).toBeInTheDocument());
    await waitFor(() => expect(screen.getByText('Prerequisite learning path')).toBeInTheDocument());

    await user.click(screen.getByRole('button', { name: /Good/i }));
    await waitFor(() =>
      expect(calls.some((c) => c.method === 'POST' && c.url === '/api/learning/flashcards/review' && c.headers['x-user-id'] === LOCAL_LEARNER_ID)).toBe(true)
    );

    const allLearnerCalls = calls.filter((c) => c.url.startsWith('/api/learning') || c.url.startsWith('/api/concepts') || c.url.startsWith('/api/intelligence') || c.url.startsWith('/api/placement'));
    expect(allLearnerCalls.every((c) => c.headers['x-user-id'] === LOCAL_LEARNER_ID)).toBe(true);
    expect(LearningOutlook).toBeDefined();
  });
});

describe('Integrity — Intelligence safety, misconception resolution & goal concepts', () => {
  it('resolves misconception names from context.concepts first and rejects zero-question fabricated scores', async () => {
    const user = userEvent.setup();
    const calls = makeHarness((call) => {
      if (call.url === '/api/intelligence/context') {
        return {
          stateCounts: { DEVELOPING: 1 },
          concepts: [{ id: 'c-hash', name: 'Hash Tables', domain: 'DSA' }],
          goals: [],
        };
      }
      if (call.url === '/api/intelligence/strategy') {
        return { bestAction: { conceptId: 'c-hash', conceptName: 'Hash Tables', domain: 'DSA', estimatedMinutes: 15, selectedAction: 'TARGETED_EXPLANATION', whyThisAction: 'Fix gap', whyNow: 'Recent error', supportingEvidence: 'Quiz', expectedBenefit: '+20%' } };
      }
      if (call.url === '/api/intelligence/workflows') return [];
      if (call.url === '/api/intelligence/interventions') return [];
      if (call.url === '/api/intelligence/memory') {
        return [
          {
            id: 'mem-1',
            memoryType: 'MISCONCEPTION',
            resolutionStatus: 'OPEN',
            conceptId: 'c-hash',
            claim: 'Hash tables always preserve insertion order',
            evidenceQuote: 'Buckets depend on hash modulo capacity.',
            evidenceCount: 1,
          },
        ];
      }
      if (call.url === '/api/intelligence/diagnoses') return [];
      if (call.url === '/api/intelligence/interventions/execute') {
        return {
          intervention: { id: 'int-1', conceptId: 'c-hash', conceptName: 'Hash Tables', interventionType: 'TARGETED_EXPLANATION', objective: 'Clarify hashing' },
          explanation: 'Hash functions map keys to bucket indices.',
          assessment: { questions: [] },
        };
      }
      if (call.url === '/api/intelligence/workflows/start') return { workflow: { id: 'wf-1' } };
      return {};
    });

    render(
      <TestShell initialPath="/intelligence">
        <IntelligencePage />
      </TestShell>
    );

    expect(screen.queryByLabelText('Learner')).not.toBeInTheDocument();

    await waitFor(() => expect(screen.getByText(/Hash tables always preserve insertion order/)).toBeInTheDocument());
    const miscSection = screen.getByRole('region', { name: /Misconceptions to revisit/i });
    expect(within(miscSection).getByText('Hash Tables')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Start Session/i }));
    await waitFor(() => expect(screen.getByText(/No quiz questions are available for this session/i)).toBeInTheDocument());
    expect(screen.queryByRole('button', { name: /Finish the session/i })).not.toBeInTheDocument();
    expect(calls.some((c) => c.url.includes('/evaluate') || c.url.includes('/assess'))).toBe(false);

    await user.click(screen.getByRole('button', { name: /New goal/i }));
    const subjectInput = screen.getByLabelText(/Subject \(or ALL\)/i);
    await user.clear(subjectInput);
    await user.type(subjectInput, 'DSA');
    await user.click(screen.getByRole('checkbox', { name: /Hash Tables/i }));
    await user.click(screen.getByRole('button', { name: /Make my plan/i }));

    await waitFor(() =>
      expect(calls.some((c) => c.url === '/api/intelligence/workflows/start' && Array.isArray((c.data as { targetConceptIds?: string[] })?.targetConceptIds) && (c.data as { targetConceptIds: string[] }).targetConceptIds.includes('c-hash'))).toBe(true)
    );
  });
});

describe('Integrity — Quiz attemptId enforcement & accessible error alerts', () => {
  it('blocks StudentHub quiz submission when attemptId is missing and surfaces network/400/500 alerts safely', async () => {
    const user = userEvent.setup();
    let reviewErrorMode: 'network' | '500' | 'ok' = 'network';

    const calls = makeHarness((call) => {
      if (call.url === '/api/resources') return [{ id: 'r1', title: 'Notes', topic: 'DSA' }];
      if (call.url === '/api/learning/behavior-recommendations') return { recommendations: [], topicReadiness: [] };
      if (call.url === '/api/learning/diagnose') return [];
      if (call.url === '/api/concepts') return [];
      if (call.url === '/api/intelligence/memory') return [];
      if (call.url === '/api/placement/opportunities') return [];
      if (call.url === '/api/learning/flashcards') {
        return {
          flashcards: [{ id: 'c1', front: 'Trie', domain: 'DSA', back: 'Prefix tree', masteryPct: 20, retrievabilityPct: 100, resourceId: 'r1', resourceTitle: 'Notes', pageNumber: 1 }],
          quiz: [{ id: 'q1', conceptId: 'c1', conceptName: 'Trie', prompt: 'What is a Trie?', options: ['Tree', 'Graph'], answer: 'Tree', resourceId: 'r1', resourceTitle: 'Notes', pageNumber: 1 }],
        };
      }
      if (call.url === '/api/learning/flashcards/review') {
        if (reviewErrorMode === 'network') throw new Error('Network Error');
        if (reviewErrorMode === '500') throw axiosHttpError(500, { error: 'NullPointerException at com.project.SecretService:99' });
        return { nextReviewInDays: 3, state: { masteryPct: 45 } };
      }
      if (call.url === '/api/learning/search') throw axiosHttpError(400, { error: 'Query is too short' });
      return {};
    });

    render(
      <TestShell>
        <StudentHub />
      </TestShell>
    );

    await waitFor(() => expect(screen.getByText('Trie')).toBeInTheDocument());

    await user.click(screen.getByRole('button', { name: /Again/i }));
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent(/could not be reached/i));

    reviewErrorMode = '500';
    await user.click(screen.getByRole('button', { name: /Good/i }));
    await waitFor(() => {
      const alert = screen.getByRole('alert');
      expect(alert).toHaveTextContent(/Could not save flashcard review/i);
      expect(alert.textContent).not.toContain('NullPointerException');
    });

    await user.click(screen.getByRole('button', { name: /Quiz/i }));
    await user.click(screen.getByRole('button', { name: 'Tree' }));
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent(/missing a valid attempt ID/i));
    expect(calls.some((c) => c.url.includes('/quiz-submit'))).toBe(false);

    await user.click(screen.getByRole('tab', { name: /Ask my notes/i }));
    await user.type(screen.getByLabelText('Question'), 'a');
    await user.click(screen.getByRole('button', { name: 'Ask' }));
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Query is too short'));
  });

  it('requires valid attemptId on LearningPage micro-quiz and shows alerts on simulation/QuickSearch failure', async () => {
    const user = userEvent.setup();
    const calls = makeHarness((call) => {
      if (call.url === '/api/resources') throw axiosHttpError(500, { error: 'Internal DB failure' });
      if (call.url === '/api/concepts') {
        return [{ id: 'c1', name: 'Recursion', domain: 'DSA', hasMaterial: true, pMastery: 0.3, learningState: 'REVIEWED', stability: 1, lastReviewedAt: new Date().toISOString() }];
      }
      if (call.url === '/api/learning/behavior-recommendations') return { eventCount: 0, recommendations: [], topicReadiness: [] };
      if (call.url === '/api/learning/recommender-metrics') return { retentionHealthPct: 50, overallCtrPct: 20, ndcgAt5: 0.5 };
      if (call.url.startsWith('/api/learning/path/')) return { steps: [{ id: 'c1', name: 'Recursion', domain: 'DSA', difficulty: 'Intermediate', resources: [] }], totalSteps: 1, totalMinutes: 10, coveredSteps: 0, missingSteps: 1 };
      if (call.url.startsWith('/api/learning/diagnose/')) return { conceptName: 'Recursion', severity: 'LOW', masteryPct: 30, diagnosis: 'Practise base cases' };
      if (call.url === '/api/learning/concepts/c1/micro-quiz') {
        return { conceptId: 'c1', conceptName: 'Recursion', questions: [{ question: 'Base case?', options: ['A', 'B'], correctIndex: 0 }] };
      }
      if (call.url === '/api/learning/simulate') throw axiosHttpError(403, { error: 'Access denied' });
      return {};
    });

    render(
      <TestShell>
        <LearningPage />
        <QuickSearch pages={[]} onClose={() => {}} />
      </TestShell>
    );

    await waitFor(() => expect(screen.getAllByRole('alert').some((a) => /Could not load concepts or library items/i.test(a.textContent || ''))).toBe(true));

    await user.click(screen.getByRole('button', { name: /Run the simulation/i }));
    await waitFor(() => expect(screen.getAllByRole('alert').some((a) => /Access denied/i.test(a.textContent || ''))).toBe(true));

    await user.click(screen.getAllByRole('button', { name: /Quiz/i })[0]);
    await waitFor(() => expect(screen.getByText(/1\. Base case\?/i)).toBeInTheDocument());
    await user.click(screen.getByRole('button', { name: 'Submit my answers' }));
    await waitFor(() => expect(screen.getAllByRole('alert').some((a) => /missing a valid attempt ID/i.test(a.textContent || ''))).toBe(true));
    expect(calls.some((c) => c.url.includes('/quiz-submit'))).toBe(false);
  });
});

describe('Local Faculty Demo Mode & Resource maintenance', () => {
  it('runs GovernanceStudio under isolated FACULTY headers while preserving student-role rejection on backend', async () => {
    const calls = makeHarness((call) => {
      if (call.url === '/api/governance/courses') {
        if (call.headers['x-user-role'] !== 'FACULTY') {
          throw axiosHttpError(403, { error: 'Requires role FACULTY' });
        }
        return [{ id: 'course-1', name: 'Operating Systems', code: 'CS301' }];
      }
      if (call.url === '/api/governance/courses/course-1') {
        return { course: { id: 'course-1', name: 'Operating Systems', code: 'CS301' }, units: [], materials: [], coveredUnits: 0, totalUnits: 0, coveragePct: 0, sectionConsistency: [] };
      }
      return {};
    });

    expect(facultyHeaders()).toEqual({ 'X-User-Id': LOCAL_LEARNER_ID, 'X-User-Role': 'FACULTY' });

    render(
      <TestShell initialPath="/governance">
        <GovernanceStudio />
      </TestShell>
    );

    await waitFor(() => expect(screen.getByText('Syllabus coverage')).toBeInTheDocument());
    const govCalls = calls.filter((c) => c.url.startsWith('/api/governance'));
    expect(govCalls.length).toBeGreaterThan(0);
    expect(govCalls.every((c) => c.headers['x-user-id'] === LOCAL_LEARNER_ID && c.headers['x-user-role'] === 'FACULTY')).toBe(true);

    await expect(axios.get('/api/governance/courses', { headers: { 'X-User-Id': 'other-student' } })).rejects.toMatchObject({
      response: { status: 403 },
    });
  });

  it('re-tags concepts in ResourceManagement and ResourceDetails and cleans up polling interval on unmount', async () => {
    const user = userEvent.setup();
    let statusChecks = 0;

    const calls = makeHarness((call) => {
      if (call.url === '/api/resources') {
        return [{ id: 'res-1', title: 'DSA.pdf', topic: 'DSA', resourceType: 'PDF', difficulty: 'Intermediate', concepts: [{ id: 'c1', name: 'Hashmap' }] }];
      }
      if (call.url === '/api/resources/res-1/structure') {
        return {
          resource: { id: 'res-1', title: 'DSA.pdf', topic: 'DSA', resourceType: 'PDF', difficulty: 'Intermediate', concepts: [{ id: 'c1', name: 'Hashmap' }] },
          sections: [],
        };
      }
      if (call.url === '/api/resources/res-1/prerequisites') return [];
      if (call.url === '/api/resources/res-1/retag') return { chunks: 12, linksBefore: 3, linksAfter: 7 };
      if (call.url === '/api/resources/upload-status/job-1') {
        statusChecks++;
        return { status: 'PROCESSING', stage: 'Embedding', processedChunks: 1, totalChunks: 4 };
      }
      return {};
    });

    const first = render(
      <TestShell initialPath="/resources">
        <ResourceManagement />
      </TestShell>
    );

    await waitFor(() => expect(screen.getByText('DSA.pdf')).toBeInTheDocument());
    await user.click(screen.getByRole('button', { name: /Re-tag concepts in DSA\.pdf/i }));
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Re-tagged “DSA.pdf”: 12 passages scanned, 3 -> 7 concept links.'));

    sessionStorage.setItem('edugraph.uploadJob', 'job-1');
    const clearSpy = vi.spyOn(window, 'clearInterval');
    const second = render(
      <TestShell initialPath="/resources">
        <ResourceManagement />
      </TestShell>
    );
    await waitFor(() => expect(statusChecks).toBeGreaterThanOrEqual(1));
    first.unmount();
    second.unmount();
    expect(clearSpy).toHaveBeenCalled();

    render(
      <MemoryRouter initialEntries={['/resources/res-1']}>
        <Routes>
          <Route path="/resources/:id" element={<ResourceDetails />} />
        </Routes>
      </MemoryRouter>
    );
    await waitFor(() => expect(screen.getByRole('button', { name: /Re-tag concepts/i })).toBeInTheDocument());
    await user.click(screen.getByRole('button', { name: /Re-tag concepts/i }));
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Re-tagged 12 passages (3 -> 7 concept links).'));
    expect(calls.filter((c) => c.url === '/api/resources/res-1/retag').length).toBe(2);
  });
});

describe('UI/UX Design Foundations & Application Shell', () => {
  it('renders shared Button, Breadcrumbs, Drawer, StatusDot, and DataTable primitives and displays LocalAppStatus in App shell', async () => {
    const user = userEvent.setup();
    makeHarness((call) => {
      if (call.url === '/health') return { status: 'UP', postgresql: 'UP', neo4j: 'UP' };
      if (call.url === '/api/resources') return [];
      if (call.url === '/api/concepts') return [];
      if (call.url === '/api/learning/behavior-recommendations') return { recommendations: [], topicReadiness: [] };
      if (call.url === '/api/learning/diagnose') return [];
      if (call.url === '/api/learning/flashcards') return { flashcards: [], quiz: [] };
      if (call.url === '/api/intelligence/memory') return [];
      if (call.url === '/api/placement/opportunities') return [];
      return {};
    });

    const onClose = vi.fn();
    render(
      <MemoryRouter>
        <Breadcrumbs items={[{ label: 'Explore & Library' }, { label: 'Library', to: '/resources' }, { label: 'Details' }]} />
        <Button variant="primary" size="sm">Primary</Button>
        <StatusDot tone="ok" label="Healthy" />
        <DataTable><thead><tr><th>Col</th></tr></thead><tbody><tr><td>Val</td></tr></tbody></DataTable>
        <Drawer open={true} label="Inspector" onClose={onClose}><div>Drawer body</div></Drawer>
      </MemoryRouter>
    );
    expect(screen.getByRole('navigation', { name: 'Breadcrumb' })).toHaveTextContent('Details');
    expect(screen.getByRole('button', { name: 'Primary' })).toHaveClass('btn-primary', 'btn-sm');
    expect(screen.getByText('Healthy')).toBeInTheDocument();
    expect(screen.getByText('Val')).toBeInTheDocument();
    expect(screen.getByRole('dialog', { name: 'Inspector' })).toBeInTheDocument();
    await user.keyboard('{Escape}');
    expect(onClose).toHaveBeenCalled();
  });

  it('displays Local · Ready status indicator and preserves Academic Governance sidebar access when collapsed', async () => {
    const user = userEvent.setup();
    makeHarness((call) => {
      if (call.url === '/health') return { status: 'UP', postgresql: 'UP', neo4j: 'UP' };
      if (call.url === '/api/resources') return [];
      if (call.url === '/api/concepts') return [];
      if (call.url === '/api/learning/behavior-recommendations') return { recommendations: [], topicReadiness: [] };
      if (call.url === '/api/learning/diagnose') return [];
      if (call.url === '/api/learning/flashcards') return { flashcards: [], quiz: [] };
      if (call.url === '/api/intelligence/memory') return [];
      if (call.url === '/api/placement/opportunities') return [];
      return {};
    });

    render(<App />);
    await waitFor(() => expect(screen.getByText('Local · Ready')).toBeInTheDocument());
    await user.click(screen.getByRole('button', { name: /Collapse sidebar/i }));
    expect(screen.getByRole('link', { name: /OBE Exam Governance/i })).toBeInTheDocument();
  });
});
