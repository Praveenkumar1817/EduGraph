import { useEffect, useRef } from 'react';
import { useSearchParams } from 'react-router-dom';
import { Page } from '../components/kit';
import { useGlobalLearner } from '../components/shell';
import { segment, segmentGroup } from '../components/ui';
import RoleDrills from '../components/interview/RoleDrills';
import InterviewRoom from '../components/placement/InterviewRoom';
import OpportunityList from '../components/placement/OpportunityList';
import OpportunityWorkspace from '../components/placement/OpportunityWorkspace';
import ProjectsPanel from '../components/placement/ProjectsPanel';

/**
 * Interview preparation: jobs with adaptive interviews, and the drills for a general role. The address says what is
 * open, so that going back, reloading and older links to a role or a drill work.
 */
function Workspace({ userId }: { userId: string }) {
  const [params, setParams] = useSearchParams();
  const job = params.get('job');
  const interview = params.get('interview');
  const view = params.get('view');
  const drills = view === 'drills' || params.has('role') || params.has('session');
  const openInterview = (id: string) => setParams({ job: job ?? '', interview: id });
  const openProjects = () => setParams({ view: 'projects' });

  if (job && interview) {
    return <InterviewRoom key={interview} userId={userId} jobId={job} interviewId={interview} onInterview={openInterview} onClose={() => setParams({ job })} />;
  }
  if (job) {
    return (
      <OpportunityWorkspace
        key={job} userId={userId} jobId={job} tab={params.get('tab') ?? 'overview'} onTab={(tab) => setParams({ job, tab }, { replace: true })}
        onInterview={openInterview} onProjects={openProjects} onClose={() => setParams({})}
      />
    );
  }
  if (view === 'projects') return <ProjectsPanel userId={userId} onClose={() => setParams({})} />;
  return (
    <>
      {!params.has('session') && (
        <div role="group" aria-label="Kind of preparation" className={segmentGroup}>
          <button type="button" aria-pressed={!drills} onClick={() => setParams({})} className={segment(!drills)}>For a job</button>
          <button type="button" aria-pressed={drills} onClick={() => setParams({ view: 'drills' })} className={segment(drills)}>Role drills</button>
        </div>
      )}
      {drills ? <RoleDrills userId={userId} /> : <OpportunityList userId={userId} onOpen={(id) => setParams({ job: id })} onProjects={openProjects} />}
    </>
  );
}

export default function InterviewPrepPage() {
  const [userId] = useGlobalLearner();
  const [params, setParams] = useSearchParams();
  const previous = useRef(userId);
  // Whatever is open belongs to the learner who opened it
  useEffect(() => {
    if (previous.current === userId) return;
    previous.current = userId;
    const role = params.get('role');
    setParams(role ? { role } : {}, { replace: true });
  }, [userId]);
  return <Page><Workspace key={userId} userId={userId} /></Page>;
}
