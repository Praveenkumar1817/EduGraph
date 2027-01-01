import { useState, type FormEvent } from 'react';
import { CircleAlert } from 'lucide-react';
import { Labeled, Modal, Notice, plural, Spinner } from '../kit';
import { navItem } from '../ui';
import { possibleModes, type Competency, type Project, type StartOptions } from '../../learning/placement';
import { usePlacement } from './usePlacement';

const MAX_SUBJECTS = 6;

/** Chooses the kind of round and, if wanted, what it is about. */
export default function StartInterviewModal({ userId, competencies, busy, error, onStart, onProjects, onClose }: {
  userId: string; competencies: Competency[]; busy: boolean; error: string | null; onStart: (options: StartOptions) => void; onProjects: () => void; onClose: () => void;
}) {
  const modes = possibleModes(competencies);
  const [mode, setMode] = useState(modes[0]);
  const [chosen, setChosen] = useState<string[]>([]);
  const [minutes, setMinutes] = useState<number | null>(null);
  const [projectId, setProjectId] = useState('');
  const { data: projects } = usePlacement<Project[]>('/projects', userId);
  const subjects = mode ? competencies.filter((c) => c.modes.includes(mode.mode)) : [];
  const needsProject = mode?.mode === 'PROJECT' && projects?.length === 0;

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!mode) return;
    onStart({
      mode: mode.mode, competencyIds: chosen.length > 0 ? chosen : undefined, minutes: minutes ?? undefined,
      projectId: mode.mode === 'PROJECT' ? projectId || projects?.[0]?.id : undefined,
    });
  };

  return (
    <Modal wide title="Start an interview" onClose={onClose}>
      <form onSubmit={submit} className="space-y-4">
        <fieldset>
          <legend className="label-text mb-1.5">Kind of round</legend>
          <div className="grid gap-2 sm:grid-cols-2">
            {modes.map((m) => (
              <button key={m.mode} type="button" aria-pressed={m === mode} onClick={() => { setMode(m); setChosen([]); setMinutes(null); }} className={`choice !block !py-2.5 ${m === mode ? 'choice-picked' : ''}`}>
                <span className="block text-sm font-semibold">{m.label}</span>
                <span className="mt-0.5 block text-xs leading-snug text-ink-2">{m.about}</span>
              </button>
            ))}
          </div>
        </fieldset>
        {mode?.mode === 'PROJECT' && projects && projects.length > 0 && (
          <Labeled label="Project">
            <select className="field" value={projectId || projects[0].id} onChange={(e) => setProjectId(e.target.value)}>{projects.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</select>
          </Labeled>
        )}
        {needsProject && (
          <Notice tone="warn" icon={CircleAlert}>
            This round asks about a project as you describe it, so it needs one first. <button type="button" className="text-link" onClick={onProjects}>Describe a project</button>
          </Notice>
        )}
        {subjects.length > 1 && (
          <fieldset>
            <legend className="label-text mb-1.5">About</legend>
            <div className="flex max-h-24 flex-wrap gap-1.5 overflow-y-auto pr-1">
              <button type="button" aria-pressed={chosen.length === 0} onClick={() => setChosen([])} className={`h-8 px-2.5 text-xs ${navItem(chosen.length === 0)}`}>What matters most and is known least</button>
              {subjects.map((c) => {
                const on = chosen.includes(c.id);
                return (
                  <button key={c.id} type="button" aria-pressed={on} disabled={!on && chosen.length >= MAX_SUBJECTS} onClick={() => setChosen(on ? chosen.filter((x) => x !== c.id) : [...chosen, c.id])}
                    className={`h-8 px-2.5 text-xs disabled:opacity-50 ${navItem(on)} ${on ? '' : '!border-hairline'}`}>{c.name}</button>
                );
              })}
            </div>
          </fieldset>
        )}
        {mode && (
          <Labeled label="Time limit" value={`${minutes ?? mode.minutes} min, up to ${plural(mode.questions, 'question')}`}>
            <input type="range" className="mt-2 w-full accent-[var(--accent-primary)]" min={10} max={120} step={5} value={minutes ?? mode.minutes} onChange={(e) => setMinutes(Number(e.target.value))} />
          </Labeled>
        )}
        {error && <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>}
        <div className="sticky bottom-0 -mx-5 -mb-5 flex justify-end gap-2 border-t bg-surface px-5 py-3">
          <button type="button" className="btn-ghost" onClick={onClose}>Cancel</button>
          <button type="submit" className="btn-primary" disabled={busy || !mode || needsProject}>{busy && <Spinner />}{busy ? 'Finding the first question' : 'Start'}</button>
        </div>
      </form>
    </Modal>
  );
}
