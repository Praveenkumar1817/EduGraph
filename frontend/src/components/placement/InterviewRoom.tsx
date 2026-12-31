import { useState } from 'react';
import axios from 'axios';
import { CircleAlert, FileSearch } from 'lucide-react';
import { EmptyState, LoadError, Notice, reasonOf, Skeleton } from '../kit';
import type { Interview, StartOptions } from '../../learning/placement';
import AdaptiveInterviewPanel from './AdaptiveInterviewPanel';
import InterviewReport from './InterviewReport';
import { API, usePlacement } from './usePlacement';

/** An interview while it is open, and its evaluation afterwards */
export default function InterviewRoom({ userId, jobId, interviewId, onInterview, onClose }: { userId: string; jobId: string; interviewId: string; onInterview: (id: string) => void; onClose: () => void }) {
  const { data, failed, status, reload, setData } = usePlacement<Interview>(`/interviews/${interviewId}`, userId);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const start = async (options: StartOptions) => {
    if (busy) return;
    setBusy(true);
    setError(null);
    try {
      const { data: next } = await axios.post<Interview>(`${API}/opportunities/${jobId}/interviews`, options, { headers: { 'X-User-Id': userId } });
      onInterview(next.id);
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'The interview could not be started. Please try again.'));
    } finally {
      setBusy(false);
    }
  };
  if (failed && !data) {
    return status === 404 || status === 403 || status === 400
      ? <EmptyState icon={FileSearch} title="This interview does not exist" action={<button type="button" onClick={onClose} className="btn-secondary">Back to the job</button>} />
      : <LoadError what="The interview" onRetry={reload} />;
  }
  if (!data) return <div className="mx-auto max-w-3xl"><Skeleton rows={3} className="h-28" /></div>;
  return (
    <>
      {error && <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>}
      {data.status === 'ACTIVE'
        ? <AdaptiveInterviewPanel interview={data} userId={userId} onChanged={setData} onClose={onClose} />
        : <InterviewReport interviewId={data.id} userId={userId} busy={busy} onStart={start} onClose={onClose} />}
    </>
  );
}
