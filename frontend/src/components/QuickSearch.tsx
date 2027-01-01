import { useEffect, useMemo, useRef, useState, type KeyboardEvent } from 'react';
import axios from 'axios';
import { useNavigate } from 'react-router-dom';
import { CircleAlert, FileText, Network, Search, Sparkles, type LucideIcon } from 'lucide-react';
import { learnerHeaders } from '../auth';
import { reasonOf } from './kit';
import { useGlobalLearner } from './shell';

interface Entry { key: string; group: string; label: string; detail?: string; to: string; icon: LucideIcon }

/** Ctrl+K: jumps to a page, a concept or a resource, or asks the study material. */
export default function QuickSearch({ pages, onClose }: { pages: { to: string; label: string; icon: LucideIcon }[]; onClose: () => void }) {
  const [userId] = useGlobalLearner();
  const navigate = useNavigate();
  const dialog = useRef<HTMLDialogElement>(null);
  const list = useRef<HTMLUListElement>(null);
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(0);
  const [concepts, setConcepts] = useState<{ id: string; name: string; domain?: string }[]>([]);
  const [resources, setResources] = useState<{ id: string; title: string; topic?: string }[]>([]);
  const [loadError, setLoadError] = useState<string | null>(null);
  const currentUser = useRef(userId);

  useEffect(() => {
    const element = dialog.current;
    element?.showModal?.();
    return () => {
      element?.close?.();
    };
  }, []);

  useEffect(() => {
    let current = true;
    currentUser.current = userId;
    setConcepts([]);
    setResources([]);
    setLoadError(null);
    const headers = learnerHeaders(userId);
    Promise.all([
      axios.get('/api/concepts', { headers }),
      axios.get('/api/resources'),
    ]).then(([cRes, rRes]) => {
      if (!current || currentUser.current !== userId) return;
      if (!Array.isArray(cRes.data) || !Array.isArray(rRes.data)) {
        setLoadError('Unexpected response while loading search index.');
        return;
      }
      setConcepts(cRes.data);
      setResources(rRes.data);
    }).catch((err) => {
      if (!current || currentUser.current !== userId) return;
      setLoadError(reasonOf(err, 'Could not load concepts or library items.'));
    });
    return () => {
      current = false;
    };
  }, [userId]);

  const entries = useMemo(() => {
    const q = query.trim().toLowerCase();
    const matches = (text?: string) => (text || '').toLowerCase().includes(q);
    const found: Entry[] = pages.filter((p) => matches(p.label)).map((p) => ({ key: p.to, group: 'Go to', ...p }));
    if (!q) return found;
    concepts.filter((c) => matches(c.name)).slice(0, 6).forEach((c) => found.push(
      { key: c.id, group: 'Concepts', label: c.name, detail: c.domain, to: `/learn?concept=${encodeURIComponent(c.id)}`, icon: Network }));
    resources.filter((r) => matches(r.title) || matches(r.topic)).slice(0, 5).forEach((r) => found.push(
      { key: r.id, group: 'Library', label: r.title, detail: r.topic, to: `/resources/${r.id}`, icon: FileText }));
    found.push({ key: 'ask', group: 'Ask your material', label: query.trim(), to: `/learn?q=${encodeURIComponent(query.trim())}`, icon: Sparkles });
    return found;
  }, [query, pages, concepts, resources]);

  const open = (entry?: Entry) => {
    if (!entry) return;
    onClose();
    navigate(entry.to);
  };

  const onKeyDown = (e: KeyboardEvent) => {
    if (e.key === 'Enter') {
      e.preventDefault();
      open(entries[active]);
    } else if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault();
      const next = (active + (e.key === 'ArrowDown' ? 1 : -1) + entries.length) % entries.length;
      setActive(next);
      list.current?.querySelector(`#quick-${next}`)?.scrollIntoView({ block: 'nearest' });
    }
  };

  return (
    <dialog
      ref={dialog}
      aria-label="Quick search"
      onCancel={(e) => { e.preventDefault(); onClose(); }}
      onMouseDown={(e) => { if (e.target === dialog.current) onClose(); }}
      className="mx-auto mt-[12vh] w-[calc(100vw-2rem)] max-w-xl overflow-hidden rounded-xl border bg-surface p-0 text-ink shadow-float"
    >
      <div className="flex items-center gap-3 border-b px-4">
        <Search className="h-4 w-4 shrink-0 text-ink-3" />
        <input
          type="text" role="combobox" aria-expanded="true" aria-controls="quick-list" aria-activedescendant={`quick-${active}`}
          aria-label="Search pages, concepts and resources, or ask a question"
          autoFocus value={query} onKeyDown={onKeyDown}
          onChange={(e) => { setQuery(e.target.value); setActive(0); }}
          placeholder="Search, or ask your material a question"
          className="h-12 w-full bg-transparent text-sm outline-none"
        />
        <kbd className="mono-metric rounded border px-1.5 py-0.5 text-[11px] text-ink-3">esc</kbd>
      </div>
      {loadError && (
        <div role="alert" className="flex items-center gap-2 border-b border-risk-line bg-risk-tint px-4 py-2 text-xs text-risk">
          <CircleAlert className="h-3.5 w-3.5 shrink-0" />
          <span>{loadError}</span>
        </div>
      )}
      <ul ref={list} id="quick-list" role="listbox" aria-label="Results" className="max-h-[50vh] overflow-y-auto p-2">
        {entries.map((entry, i) => (
          <li key={entry.key} role="presentation">
            {entries[i - 1]?.group !== entry.group && <div className="px-2.5 pb-1 pt-2 text-xs text-ink-3">{entry.group}</div>}
            <div
              id={`quick-${i}`} role="option" aria-selected={i === active}
              onMouseMove={() => setActive(i)} onClick={() => open(entry)}
              className={`flex cursor-pointer items-center gap-2.5 rounded-lg px-2.5 py-2 text-[13px] ${i === active ? 'bg-accent-tint text-accent-text' : ''}`}
            >
              <entry.icon className="h-4 w-4 shrink-0 opacity-70" />
              <span className="min-w-0 flex-1 truncate font-medium">{entry.label}</span>
              {entry.detail && <span className="shrink-0 text-xs text-ink-3">{entry.detail}</span>}
            </div>
          </li>
        ))}
      </ul>
    </dialog>
  );
}
