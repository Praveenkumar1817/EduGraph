import { useRef, useState, type FormEvent } from 'react';
import axios from 'axios';
import { ArrowLeft, CircleAlert, FileUp, FolderGit2, Pencil, Plus, Trash2 } from 'lucide-react';
import { Badge, Card, ConfirmModal, EmptyState, Labeled, LoadError, Modal, Notice, reasonOf, Skeleton, Spinner } from '../kit';
import type { Project } from '../../learning/placement';
import { API, usePlacement } from './usePlacement';

function ProjectModal({ project, userId, onSaved, onClose }: { project?: Project; userId: string; onSaved: () => void; onClose: () => void }) {
  const [name, setName] = useState(project?.name ?? '');
  const [summary, setSummary] = useState(project?.summary ?? '');
  const [contribution, setContribution] = useState(project?.contribution ?? '');
  const [technologies, setTechnologies] = useState(project?.technologies.join(', ') ?? '');
  const [documentation, setDocumentation] = useState(project?.documentation ?? '');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    setBusy(true);
    setError(null);
    const body = { name, summary, contribution, technologies: technologies.split(',').map((t) => t.trim()).filter(Boolean), documentation };
    try {
      if (project) await axios.put(`${API}/projects/${project.id}`, body, { headers: { 'X-User-Id': userId } });
      else await axios.post(`${API}/projects`, body, { headers: { 'X-User-Id': userId } });
      onSaved();
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'The project could not be saved. Please try again.'));
      setBusy(false);
    }
  };
  return (
    <Modal wide title={project ? 'Change this project' : 'Describe a project'} onClose={onClose}>
      <form onSubmit={submit} className="space-y-4">
        <p className="text-[13px] leading-relaxed text-ink-2">Interview questions use only what you write here. Nothing is added or guessed.</p>
        <Labeled label="Name"><input className="field" required maxLength={200} value={name} onChange={(e) => setName(e.target.value)} autoFocus /></Labeled>
        <Labeled label="What it does and how it is built"><textarea className="field resize-y !py-2.5" rows={5} required maxLength={8000} value={summary} onChange={(e) => setSummary(e.target.value)} /></Labeled>
        <Labeled label="Your own part in it (optional)"><textarea className="field resize-y !py-2.5" rows={3} maxLength={8000} value={contribution} onChange={(e) => setContribution(e.target.value)} /></Labeled>
        <Labeled label="Technologies, separated by commas"><input className="field" value={technologies} onChange={(e) => setTechnologies(e.target.value)} placeholder="Java, PostgreSQL" /></Labeled>
        <Labeled label="Documentation, such as the README (optional)"><textarea className="field resize-y !py-2.5" rows={5} maxLength={60_000} value={documentation} onChange={(e) => setDocumentation(e.target.value)} /></Labeled>
        {error && <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>}
        <div className="flex justify-end gap-2"><button type="button" className="btn-ghost" onClick={onClose}>Cancel</button><button type="submit" className="btn-primary" disabled={busy}>{busy && <Spinner />}Save</button></div>
      </form>
    </Modal>
  );
}

export default function ProjectsPanel({ userId, onClose }: { userId: string; onClose: () => void }) {
  const { data: projects, failed, reload } = usePlacement<Project[]>('/projects', userId);
  const [editing, setEditing] = useState<Project | 'new' | null>(null);
  const [deleting, setDeleting] = useState<Project | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const file = useRef<HTMLInputElement>(null);
  const target = useRef<string | null>(null);
  const headers = { 'X-User-Id': userId };

  const act = async (id: string, action: () => Promise<unknown>, fallback: string) => {
    setBusy(id);
    setError(null);
    try {
      await action();
      await reload();
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, fallback));
    } finally {
      setBusy(null);
      setDeleting(null);
    }
  };
  const upload = (chosen: File | undefined) => {
    const id = target.current;
    if (!chosen || !id) return;
    const body = new FormData();
    body.append('file', chosen);
    act(id, () => axios.post(`${API}/projects/${id}/document`, body, { headers }), 'The document could not be read. Please try again.');
  };

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center gap-3">
        <button type="button" onClick={onClose} className="btn-ghost btn-sm !px-2"><ArrowLeft className="h-4 w-4" /> Jobs</button>
        <h2 className="flex-1 text-[15px] font-semibold tracking-tight">Your projects</h2>
        {projects && projects.length > 0 && <button type="button" onClick={() => setEditing('new')} className="btn-primary btn-sm"><Plus className="h-3.5 w-3.5" /> Add a project</button>}
      </div>
      {error && <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>}
      {failed && !projects ? <LoadError what="Your projects" onRetry={reload} /> : !projects ? <Skeleton rows={2} className="h-28" /> : projects.length === 0 ? (
        <EmptyState icon={FolderGit2} title="No project yet" action={<button type="button" onClick={() => setEditing('new')} className="btn-primary">Describe a project</button>}>Most interviews ask about something you built. Describe it once, and practise defending its decisions.</EmptyState>
      ) : projects.map((p) => (
        <Card key={p.id} icon={FolderGit2} title={p.name} action={
          <>
            <button type="button" onClick={() => { target.current = p.id; file.current?.click(); }} disabled={busy !== null} className="btn-secondary btn-sm">{busy === p.id ? <Spinner /> : <FileUp className="h-3.5 w-3.5" />} Add a document</button>
            <button type="button" onClick={() => setEditing(p)} aria-label={`Change ${p.name}`} className="btn-ghost btn-icon btn-sm"><Pencil className="h-3.5 w-3.5" /></button>
            <button type="button" onClick={() => setDeleting(p)} aria-label={`Delete ${p.name}`} className="btn-ghost btn-icon btn-sm"><Trash2 className="h-3.5 w-3.5" /></button>
          </>
        }>
          <p className="whitespace-pre-line text-[13px] leading-relaxed text-ink-2">{p.summary}</p>
          {p.contribution ? <p className="mt-2 text-[13px] leading-relaxed"><span className="font-medium">Your part:</span> {p.contribution}</p> : <p className="mt-2 text-[13px] text-warn">You have not said what your own part was. Interviewers will ask.</p>}
          <div className="mt-3 flex flex-wrap gap-1.5">{p.technologies.map((t) => <Badge key={t}>{t}</Badge>)}{p.documentName && <Badge tone="accent">{p.documentName}</Badge>}</div>
        </Card>
      ))}
      <input ref={file} type="file" hidden accept=".pdf,.docx,.pptx,.txt,.md" onChange={(e) => { upload(e.target.files?.[0]); e.target.value = ''; }} />
      {editing && <ProjectModal userId={userId} project={editing === 'new' ? undefined : editing} onSaved={() => { setEditing(null); reload(); }} onClose={() => setEditing(null)} />}
      {deleting && <ConfirmModal title={`Delete ${deleting.name}?`} message="Its description and document are deleted. Interviews about it stay." confirmLabel="Delete" busy={busy !== null} onCancel={() => setDeleting(null)}
        onConfirm={() => act(deleting.id, () => axios.delete(`${API}/projects/${deleting.id}`, { headers }), 'The project could not be deleted. Please try again.')} />}
    </div>
  );
}
