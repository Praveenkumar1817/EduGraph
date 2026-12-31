import { useState, type FormEvent } from 'react';
import axios from 'axios';
import { CircleAlert } from 'lucide-react';
import { Labeled, Modal, Notice, reasonOf, Spinner } from '../kit';
import { navItem } from '../ui';
import { isoDay, MODES, type InterviewMode, type OpportunityDetail } from '../../learning/placement';
import { API } from './usePlacement';

/** Describes a job, or changes one. A new or changed description is analysed right away. */
export default function OpportunityModal({ userId, job, onSaved, onClose }: {
  userId: string; job?: OpportunityDetail; onSaved: (job: OpportunityDetail) => void; onClose: () => void;
}) {
  const [title, setTitle] = useState(job?.opportunity.title ?? '');
  const [company, setCompany] = useState(job?.opportunity.company ?? '');
  const [description, setDescription] = useState(job?.jobDescription ?? '');
  const [url, setUrl] = useState(job?.jobUrl ?? '');
  const [date, setDate] = useState(job?.opportunity.interviewDate ?? '');
  const [minutes, setMinutes] = useState(job?.opportunity.dailyMinutes ?? 60);
  const [modes, setModes] = useState<InterviewMode[]>(job?.opportunity.preferredModes ?? []);
  const [context, setContext] = useState(job?.extraContext ?? '');
  const [busy, setBusy] = useState<'saving' | 'analysing' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const headers = { 'X-User-Id': userId };

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    setBusy('saving');
    setError(null);
    let saved: OpportunityDetail;
    try {
      const body = { title, company, jobDescription: description.trim() || null, jobUrl: url, interviewDate: date || null, dailyMinutes: minutes, preferredModes: modes, extraContext: context };
      ({ data: saved } = job
        ? await axios.put<OpportunityDetail>(`${API}/opportunities/${job.opportunity.id}`, body, { headers })
        : await axios.post<OpportunityDetail>(`${API}/opportunities`, body, { headers }));
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'The job could not be saved. Please try again.'));
      setBusy(null);
      return;
    }
    if (!saved.requirements || saved.stale) {
      setBusy('analysing');
      try {
        ({ data: saved } = await axios.post<OpportunityDetail>(`${API}/opportunities/${saved.opportunity.id}/analyse`, null, { headers }));
      } catch (err) {
        console.error(err); // the job is saved, and its page offers the analysis again
      }
    }
    onSaved(saved);
  };

  return (
    <Modal wide title={job ? 'Change this job' : 'Add a job'} onClose={onClose}>
      <form onSubmit={submit} className="space-y-4">
        <div className="grid gap-4 sm:grid-cols-2">
          <Labeled label="Job title"><input className="field" value={title} onChange={(e) => setTitle(e.target.value)} required minLength={2} maxLength={200} autoFocus placeholder="Backend Engineer" /></Labeled>
          <Labeled label="Company (optional)"><input className="field" value={company} onChange={(e) => setCompany(e.target.value)} maxLength={120} /></Labeled>
        </div>
        <Labeled label="Job description">
          <textarea
            className="field resize-y !py-2.5 !leading-relaxed" rows={9} maxLength={30_000} value={description} onChange={(e) => setDescription(e.target.value)} required={!url.trim()}
            placeholder="Paste the whole text. What is required and what is only nice to have is read from it."
          />
        </Labeled>
        <Labeled label="Link to the posting (optional)">
          <input className="field" type="url" value={url} onChange={(e) => setUrl(e.target.value)} maxLength={2000} placeholder="https://" />
          <span className="mt-1.5 block text-xs text-ink-3">Without a pasted text, the page is read once from this address.</span>
        </Labeled>
        <div className="grid gap-4 sm:grid-cols-2">
          <Labeled label="Interview date (optional)"><input className="field" type="date" min={job ? undefined : isoDay(new Date())} value={date} onChange={(e) => setDate(e.target.value)} /></Labeled>
          <Labeled label="Time to prepare per day" value={`${minutes} min`}>
            <input type="range" className="mt-2 w-full accent-[var(--accent-primary)]" min={15} max={240} step={15} value={minutes} onChange={(e) => setMinutes(Number(e.target.value))} />
          </Labeled>
        </div>
        <fieldset>
          <legend className="label-text mb-1.5">Rounds you expect (optional)</legend>
          <div className="flex flex-wrap gap-1.5">
            {MODES.map((m) => {
              const on = modes.includes(m.mode);
              return (
                <button key={m.mode} type="button" aria-pressed={on} onClick={() => setModes(on ? modes.filter((x) => x !== m.mode) : [...modes, m.mode])}
                  className={`h-8 px-2.5 text-xs ${navItem(on)} ${on ? '' : '!border-hairline'}`}>{m.label}</button>
              );
            })}
          </div>
        </fieldset>
        <Labeled label="Your notes about this job (optional)">
          <textarea className="field resize-y !py-2.5" rows={2} maxLength={5000} value={context} onChange={(e) => setContext(e.target.value)} placeholder="For example what the recruiter said" />
        </Labeled>
        {error && <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>}
        <div className="flex justify-end gap-2">
          <button type="button" className="btn-ghost" onClick={onClose} disabled={busy !== null}>Cancel</button>
          <button type="submit" className="btn-primary" disabled={busy !== null}>
            {busy && <Spinner />}{busy === 'analysing' ? 'Reading the description' : busy ? 'Saving' : job ? 'Save' : 'Save and analyse'}
          </button>
        </div>
      </form>
    </Modal>
  );
}
