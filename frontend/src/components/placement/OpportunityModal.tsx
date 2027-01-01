import { useState, type FormEvent } from 'react';
import axios from 'axios';
import { CircleAlert } from 'lucide-react';
import { Labeled, Modal, Notice, reasonOf, Spinner } from '../kit';
import { navItem, segment, segmentGroup } from '../ui';
import { isoDay, MODES, type InterviewMode, type OpportunityDetail } from '../../learning/placement';
import { API } from './usePlacement';

/** Names a role, or describes one job. What is new or changed is analysed right away. */
export default function OpportunityModal({ userId, job, onSaved, onClose }: {
  userId: string; job?: OpportunityDetail; onSaved: (job: OpportunityDetail) => void; onClose: () => void;
}) {
  const [created, setCreated] = useState<OpportunityDetail | null>(null);
  const [forRole, setForRole] = useState(job?.opportunity.forRole ?? true);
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
    const known = created ?? job;
    try {
      const body = {
        title, company, forRole, jobDescription: forRole ? null : description.trim() || null, jobUrl: forRole ? null : url,
        interviewDate: date || null, dailyMinutes: minutes, preferredModes: modes, extraContext: context,
      };
      ({ data: saved } = known
        ? await axios.put<OpportunityDetail>(`${API}/opportunities/${known.opportunity.id}`, body, { headers })
        : await axios.post<OpportunityDetail>(`${API}/opportunities`, body, { headers }));
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'This could not be saved. Please try again.'));
      setBusy(null);
      return;
    }
    if (!saved.requirements || saved.stale) {
      setBusy('analysing');
      try {
        ({ data: saved } = await axios.post<OpportunityDetail>(`${API}/opportunities/${saved.opportunity.id}/analyse`, null, { headers }));
      } catch (err) {
        console.error(err);
        const status = (err as { response?: { status?: number } }).response?.status;
        if (forRole && status != null && status >= 400 && status < 500) { // for example no postings: another name for the role may help
          if (!job) setCreated(saved);
          setError(reasonOf(err, 'This role could not be researched. Try another name for it.'));
          setBusy(null);
          return;
        }
        // it is saved, and its page offers the analysis again
      }
    }
    onSaved(saved);
  };

  const close = () => (created ? onSaved(created) : onClose());

  return (
    <Modal wide title={job ? (forRole ? 'Change this role' : 'Change this job') : 'What are you preparing for?'} onClose={close}>
      <form onSubmit={submit} className="space-y-4">
        <div className={segmentGroup} role="group" aria-label="What you prepare for">
          <button type="button" aria-pressed={forRole} onClick={() => setForRole(true)} className={segment(forRole)}>A role</button>
          <button type="button" aria-pressed={!forRole} onClick={() => setForRole(false)} className={segment(!forRole)}>One job, with its description</button>
        </div>
        <div className="grid gap-4 sm:grid-cols-2">
          <Labeled label={forRole ? 'Role' : 'Job title'}><input className="field" value={title} onChange={(e) => setTitle(e.target.value)} required minLength={2} maxLength={200} autoFocus placeholder={forRole ? 'Any role, for example Cybersecurity Analyst' : 'Backend Engineer'} /></Labeled>
          <Labeled label="Company (optional)"><input className="field" value={company} onChange={(e) => setCompany(e.target.value)} maxLength={120} /></Labeled>
        </div>
        {forRole && <p className="text-[13px] leading-relaxed text-ink-2">Current job postings for this role are read to find out what it needs, and texts are looked up for what your library does not cover. Only the names of the role and its skills are sent out, nothing about you.</p>}
        {!forRole && <Labeled label="Job description">
          <textarea
            className="field resize-y !py-2.5 !leading-relaxed" rows={9} maxLength={30_000} value={description} onChange={(e) => setDescription(e.target.value)} required={!url.trim()}
            placeholder="Paste the whole text. What is required and what is only nice to have is read from it."
          />
        </Labeled>}
        {!forRole && <Labeled label="Link to the posting (optional)">
          <input className="field" type="url" value={url} onChange={(e) => setUrl(e.target.value)} maxLength={2000} placeholder="https://" />
          <span className="mt-1.5 block text-xs text-ink-3">Without a pasted text, the page is read once from this address.</span>
        </Labeled>}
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
        <Labeled label="Your notes (optional)">
          <textarea className="field resize-y !py-2.5" rows={2} maxLength={5000} value={context} onChange={(e) => setContext(e.target.value)} placeholder="For example what the recruiter said" />
        </Labeled>
        {error && <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>}
        <div className="flex justify-end gap-2">
          <button type="button" className="btn-ghost" onClick={close} disabled={busy !== null}>{created ? 'Keep it for later' : 'Cancel'}</button>
          <button type="submit" className="btn-primary" disabled={busy !== null}>
            {busy && <Spinner />}{busy === 'analysing' ? (forRole ? 'Reading current postings' : 'Reading the description') : busy ? 'Saving' : job ? 'Save' : forRole ? 'Find out what it needs' : 'Save and analyse'}
          </button>
        </div>
      </form>
    </Modal>
  );
}
