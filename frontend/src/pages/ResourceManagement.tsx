import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import axios from 'axios';
import { CircleAlert, CircleCheck, Download, FileUp, Folder, FolderInput, Globe, Library, RefreshCw, Search, Trash2, UploadCloud } from 'lucide-react';
import { FileTypeBadge } from '../components/FileTypeBadge';
import { HeaderActions } from '../components/shell';
import { ConfirmModal, Count, EmptyState, Labeled, LoadError, Meter, Modal, Notice, Page, reasonOf, Spinner } from '../components/kit';
import { navItem, segment, segmentGroup } from '../components/ui';

const ACCEPTED = '.pdf,.txt,.md,.docx,.pptx';
const TOPIC_SUGGESTIONS = ['Databases', 'Operating Systems', 'Computer Networks', 'Data Structures', 'Algorithms', 'Cybersecurity', 'General'];
const UPLOAD_JOB_KEY = 'edugraph.uploadJob';

const fileSize = (bytes: number) => (bytes < 1_048_576 ? `${Math.max(1, Math.round(bytes / 1024))} KB` : `${(bytes / 1_048_576).toFixed(1)} MB`);

export default function ResourceManagement() {
  const [resources, setResources] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);
  const [params, setParams] = useSearchParams();
  const showUploadModal = params.has('upload'); // other pages link to it
  const setShowUploadModal = (show: boolean) => setParams(show ? { upload: '1' } : {}, { replace: true });
  const [file, setFile] = useState<File | null>(null);
  const [dragging, setDragging] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [failed, setFailed] = useState(false);
  const [moving, setMoving] = useState<{ id: string; title: string; topic: string } | null>(null);
  const [pendingDelete, setPendingDelete] = useState<{ id: string; title: string } | null>(null);
  const [uploadMode, setUploadMode] = useState<'file' | 'url'>('file');
  const [uploading, setUploading] = useState(false);
  const [uploadProgress, setUploadProgress] = useState<{ stage: string; processed: number; total: number } | null>(null);
  const [searchQuery, setSearchQuery] = useState('');
  const [selectedTopic, setSelectedTopic] = useState('ALL');
  const [retaggingId, setRetaggingId] = useState<string | null>(null);
  const [retagNotice, setRetagNotice] = useState<string | null>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);
  const pollTimerRef = useRef<number | null>(null);
  const pollingJobRef = useRef<string | null>(null);

  const [uploadForm, setUploadForm] = useState({
    url: '',
    title: '',
    description: '',
    difficulty: 'Intermediate',
    topic: 'AUTO'
  });

  const stopPolling = useCallback(() => {
    if (pollTimerRef.current !== null) {
      window.clearInterval(pollTimerRef.current);
      pollTimerRef.current = null;
    }
    pollingJobRef.current = null;
  }, []);

  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    fetchResources();
    const pendingJob = sessionStorage.getItem(UPLOAD_JOB_KEY);
    if (pendingJob) {
      pollUploadJob(pendingJob, false).catch((err) => {
        if (!mounted.current) return;
        const reason = err instanceof Error && !axios.isAxiosError(err) ? err.message : null;
        setError(reason || reasonOf(err, 'The file could not be processed. Please try again.'));
      });
    }
    return () => {
      mounted.current = false;
      stopPolling();
    };
  }, [stopPolling]);

  
  const confirmDelete = async () => {
    if (!pendingDelete) return;
    const { id } = pendingDelete;
    setPendingDelete(null);
    setError(null);
    try {
      await axios.delete(`/api/resources/${id}`);
      setResources(resources.filter(r => r.id !== id));
    } catch (err) {
      setError(reasonOf(err, 'The resource could not be removed. Please try again.'));
    }
  };

  const handleMoveTopic = async (e: React.FormEvent) => {
    e.preventDefault();
    const nextTopic = moving?.topic.trim();
    if (!moving || !nextTopic) return;
    setError(null);
    try {
      const res = await axios.patch(`/api/resources/${moving.id}/topic`, { topic: nextTopic });
      setResources(resources.map(r => (r.id === moving.id ? res.data : r)));
      setMoving(null);
    } catch (err) {
      setError(reasonOf(err, 'The resource could not be moved. Please try again.'));
    }
  };

  const handleExportTopicCheatSheet = async (topic: string) => {
    try {
      const res = await axios.get('/api/learning/cheat-sheet', { params: { topic } });
      const d = res.data;
      const lines: string[] = [
        `# ${d.topic} — Revision Cheat-Sheet`,
        '',
        '## Included Resources',
        ...(d.resources || []).map((r: any) => `- **${r.title}** (${r.type})`),
        ''
      ];
      if (d.warnings?.length > 0) {
        lines.push('## Flagged Conflicts / Deviations');
        d.warnings.forEach((w: any) => {
          lines.push(`- **${w.conceptName}:** ${w.sourceA} vs. ${w.sourceB}`);
          if (w.sentenceA) lines.push(`  - ${w.sourceA}: "${w.sentenceA}"`, `  - ${w.sourceB}: "${w.sentenceB}"`);
        });
        lines.push('');
      }
      lines.push('## Covered Concepts');
      (d.concepts || []).forEach((c: any) => {
        lines.push(`### ${c.name} (${c.domain} • ${c.difficulty})`);
        if (c.description) lines.push('', c.description);
        if (c.excerpts?.length > 0) {
          lines.push('', '**Key Excerpts:**');
          c.excerpts.forEach((ex: any) => {
            lines.push(`- *${ex.resourceTitle} (p.${ex.pageNumber}):* ${ex.excerpt}...`);
          });
        }
        lines.push('');
      });
      const blob = new Blob([lines.join('\n')], { type: 'text/markdown;charset=utf-8' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `${topic.toLowerCase().replace(/[^a-z0-9]+/g, '-')}-revision-guide.md`;
      a.click();
      URL.revokeObjectURL(url);
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'The cheat-sheet could not be exported. Please try again.'));
    }
  };

  const fetchResources = async () => {
    try {
      const res = await axios.get('/api/resources');
      setResources(res.data);
      setFailed(false);
    } catch (err) {
      console.error(err);
      setFailed(true);
    } finally {
      setLoading(false);
    }
  };

  const pollUploadJob = useCallback((jobId: string, resetModal = true) => {
    if (pollingJobRef.current === jobId && pollTimerRef.current !== null) {
      return Promise.resolve();
    }
    stopPolling();
    pollingJobRef.current = jobId;
    sessionStorage.setItem(UPLOAD_JOB_KEY, jobId);
    setUploading(true);
    setUploadProgress((prev) => prev ?? { stage: 'Starting...', processed: 0, total: 1 });

    return new Promise<void>((resolve, reject) => {
      const checkStatus = async () => {
        try {
          const st = await axios.get(`/api/resources/upload-status/${jobId}`);
          if (!mounted.current) {
            stopPolling();
            return;
          }
          const d = st.data;
          setUploadProgress({
            stage: d.stage || 'Processing...',
            processed: d.processedChunks || 0,
            total: d.totalChunks || 0
          });
          if (d.status === 'COMPLETED') {
            stopPolling();
            sessionStorage.removeItem(UPLOAD_JOB_KEY);
            if (resetModal) setShowUploadModal(false);
            setFile(null);
            setUploadProgress(null);
            setUploading(false);
            setUploadForm({ url: '', title: '', description: '', difficulty: 'Intermediate', topic: 'AUTO' });
            fetchResources();
            resolve();
          } else if (d.status === 'FAILED') {
            stopPolling();
            sessionStorage.removeItem(UPLOAD_JOB_KEY);
            setUploadProgress(null);
            setUploading(false);
            reject(new Error(d.error || 'Upload failed'));
          }
        } catch (err: any) {
          stopPolling();
          sessionStorage.removeItem(UPLOAD_JOB_KEY);
          if (mounted.current) {
            setUploadProgress(null);
            setUploading(false);
          }
          reject(err);
        }
      };

      pollTimerRef.current = window.setInterval(checkStatus, 800);
      checkStatus();
    });
  }, [stopPolling]);

  const handleRetag = async (id: string, title: string) => {
    if (retaggingId) return;
    setRetaggingId(id);
    setError(null);
    setRetagNotice(null);
    try {
      const res = await axios.post(`/api/resources/${id}/retag`);
      const chunks = res.data?.chunks ?? 0;
      const before = res.data?.linksBefore ?? 0;
      const after = res.data?.linksAfter ?? 0;
      setRetagNotice(`Re-tagged “${title}”: ${chunks} passages scanned, ${before} -> ${after} concept links.`);
      await fetchResources();
    } catch (err) {
      setError(reasonOf(err, 'Could not re-tag resource concepts. Please try again.'));
    } finally {
      if (mounted.current) setRetaggingId(null);
    }
  };

  const handleUploadSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (uploading) return;
    setError(null);
    if (uploadMode === 'file' && !file) {
        setError('Choose a file first.');
        return;
    }

    setUploading(true);
    try {
        if (uploadMode === 'url') {
            await axios.post('/api/resources/import-url', {
                url: uploadForm.url,
                title: uploadForm.title,
                description: uploadForm.description,
                difficulty: uploadForm.difficulty,
                topic: uploadForm.topic
            });
            if (!mounted.current) return;
            setShowUploadModal(false);
            setFile(null);
            setUploadProgress(null);
            setUploading(false);
            setUploadForm({ url: '', title: '', description: '', difficulty: 'Intermediate', topic: 'AUTO' });
            fetchResources();
        } else {
            const formData = new FormData();
            formData.append('file', file!);
            formData.append('title', uploadForm.title);
            formData.append('description', uploadForm.description);
            formData.append('difficulty', uploadForm.difficulty);
            formData.append('topic', uploadForm.topic);
            const startRes = await axios.post('/api/resources/upload-async', formData, {
                headers: { 'Content-Type': 'multipart/form-data' }
            });
            const jobId = startRes.data?.jobId;
            if (!jobId) {
              throw new Error('Server did not return an upload job ID.');
            }
            await pollUploadJob(jobId, true);
        }
    } catch (err) {
        console.error(err);
        setUploadProgress(null);
        setUploading(false);
        const reason = err instanceof Error && !axios.isAxiosError(err) ? err.message : null; // from the job
        setError(reason || reasonOf(err, uploadMode === 'url' ? 'The website could not be imported. Please try again.' : 'The file could not be processed. Please try again.'));
    }
  };

  const topics = Array.from(new Set(resources.map(r => r.topic || 'General'))).sort();
  const query = searchQuery.trim().toLowerCase();
  const shown = resources
    .filter(r => selectedTopic === 'ALL' || (r.topic || 'General') === selectedTopic)
    .filter(r => [r.title, r.topic, r.description].some((text) => (text || '').toLowerCase().includes(query)));

  const openUpload = () => { setError(null); setShowUploadModal(true); };
  const pickFile = (picked?: File) => {
    if (!picked) return;
    const known = ACCEPTED.split(',').some((extension) => picked.name.toLowerCase().endsWith(extension));
    setFile(known ? picked : null);
    setError(known ? null : 'This type of file cannot be read. Choose a PDF, DOCX, PPTX, MD or TXT file.');
  };
  const dropZone = {
    onDragOver: (e: React.DragEvent) => { e.preventDefault(); setDragging(true); },
    onDragLeave: () => setDragging(false),
    onDrop: (e: React.DragEvent) => {
      e.preventDefault();
      setDragging(false);
      if (uploading) return;
      if (!showUploadModal) setShowUploadModal(true);
      setUploadMode('file');
      pickFile(e.dataTransfer.files[0]);
    },
  };
  const progressPct = uploadProgress && uploadProgress.total > 0 ? Math.min(100, Math.round((uploadProgress.processed / uploadProgress.total) * 100)) : null;

  return (
    <Page>
      <HeaderActions>
        <button onClick={openUpload} aria-label="Add material" className="btn-primary"><UploadCloud className="h-4 w-4" /><span className="max-sm:hidden">Add material</span></button>
      </HeaderActions>

      <div className="flex flex-wrap items-center justify-between gap-3 border-b pb-3">
        <div role="tablist" aria-label="Library sections" className="flex gap-1.5">
          <Link to="/resources" role="tab" aria-selected="true" className={`h-8 px-3 text-[13px] ${navItem(true)}`}>
            <Library className="h-4 w-4" /> Resources <Count>{resources.length}</Count>
          </Link>
          <Link to="/curriculum" role="tab" aria-selected="false" className={`h-8 px-3 text-[13px] ${navItem(false)}`}>
            <Folder className="h-4 w-4" /> Semester Curriculum
          </Link>
        </div>
      </div>

      {error && !showUploadModal && !moving && <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>}
      {retagNotice && <Notice tone="ok" icon={CircleCheck} role="status">{retagNotice}</Notice>}
      {uploading && !showUploadModal && (
        <Notice tone="accent" role="status">
          <span className="flex items-center gap-2"><Spinner /> {uploadProgress?.stage ?? 'Processing'} {progressPct !== null && <span className="mono-metric">{progressPct}%</span>}</span>
        </Notice>
      )}
      {failed && <LoadError what="Your library" onRetry={() => { setLoading(true); fetchResources(); }} />}

      <button
        type="button" onClick={openUpload} {...dropZone}
        className={`flex w-full flex-wrap items-center justify-center gap-x-3 gap-y-1 rounded-xl border border-dashed px-6 py-6 text-center text-[13px] transition-colors duration-150 ${dragging && !showUploadModal ? 'border-accent bg-accent-tint' : 'border-strong hover:border-accent hover:bg-surface'}`}
      >
        <UploadCloud className="h-5 w-5 text-ink-3" />
        <span><span className="font-medium">Drop a file here</span>, or choose one. <span className="text-ink-3">PDF, DOCX, PPTX, MD, TXT or a website.</span></span>
      </button>

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="relative w-full sm:w-72">
          <Search className="pointer-events-none absolute left-2.5 top-2.5 h-4 w-4 text-ink-3" />
          <input type="search" aria-label="Search the library" value={searchQuery} onChange={(e) => setSearchQuery(e.target.value)} placeholder="Title, topic or description" className="field !pl-8" />
        </div>
        {resources.length > 0 && (
          <button onClick={() => handleExportTopicCheatSheet(selectedTopic)} className="btn-secondary shrink-0"><Download className="h-4 w-4" /> Export Cheat-Sheet</button>
        )}
      </div>
      {topics.length > 0 && (
        <div role="group" aria-label="Topic folders" className="flex flex-wrap gap-1.5">
          <button aria-pressed={selectedTopic === 'ALL'} onClick={() => setSelectedTopic('ALL')} className={`h-8 px-3 text-[13px] ${navItem(selectedTopic === 'ALL')}`}>All <Count>{resources.length}</Count></button>
          {topics.map(t => (
            <button key={t} aria-pressed={selectedTopic === t} onClick={() => setSelectedTopic(t)} className={`h-8 px-3 text-[13px] ${navItem(selectedTopic === t)}`}>
              <Folder className="h-3.5 w-3.5" /> {t} <Count>{resources.filter(r => (r.topic || 'General') === t).length}</Count>
            </button>
          ))}
        </div>
      )}

      {loading ? (
        <div role="status" aria-label="Loading" className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">{[0, 1, 2].map((i) => <div key={i} className="skeleton-pulse h-44" />)}</div>
      ) : shown.length === 0 ? !failed && (
        resources.length === 0
          ? <EmptyState icon={Library} title="Your library is empty" action={<button onClick={openUpload} className="btn-primary">Add material</button>}>Everything in EduGraph, from flashcards to answers, is made from what you add here.</EmptyState>
          : <EmptyState icon={Search} title="Nothing matches" action={<button onClick={() => { setSearchQuery(''); setSelectedTopic('ALL'); }} className="btn-secondary">Show everything</button>} />
      ) : (
        <ul className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {shown.map((r) => (
            <li key={r.id} className="card-surface group relative flex flex-col p-5 transition-colors duration-150 hover:border-strong">
              <div className="flex items-center justify-between gap-2">
                <FileTypeBadge type={r.resourceType} source={r.source} />
                <div className="relative z-[1] flex">
                  <button
                    type="button"
                    onClick={() => handleRetag(r.id, r.title)}
                    disabled={retaggingId === r.id}
                    aria-label={`Re-tag concepts in ${r.title}`}
                    title="Re-tag concepts"
                    className="btn-ghost btn-icon btn-sm"
                  >
                    <RefreshCw className={`h-4 w-4 ${retaggingId === r.id ? 'animate-spin' : ''}`} />
                  </button>
                  <button onClick={() => { setError(null); setMoving({ id: r.id, title: r.title, topic: r.topic || 'General' }); }} aria-label={`Move ${r.title} to another topic`} title="Move to another topic folder" className="btn-ghost btn-icon btn-sm"><FolderInput className="h-4 w-4" /></button>
                  <button onClick={() => setPendingDelete({ id: r.id, title: r.title })} aria-label={`Remove ${r.title}`} title="Remove resource" className="btn-ghost btn-icon btn-sm hover:!text-risk"><Trash2 className="h-4 w-4" /></button>
                </div>
              </div>
              {/* The link covers the card; the buttons above lie on top of it */}
              <Link to={`/resources/${r.id}`} className="mt-3 line-clamp-2 text-[15px] font-semibold leading-snug tracking-tight before:absolute before:inset-0 before:rounded-xl group-hover:text-accent-text">{r.title}</Link>
              {r.description && <p className="mt-1.5 line-clamp-3 text-[13px] leading-relaxed text-ink-2">{r.description}</p>}
              <div className="mt-auto flex items-center justify-between gap-3 pt-4 text-xs text-ink-3">
                <span className="flex min-w-0 items-center gap-1.5"><Folder className="h-3.5 w-3.5 shrink-0" /><span className="truncate">{r.topic || 'General'}</span></span>
                <span className="shrink-0">{r.difficulty}{r.concepts?.length > 0 && `, ${r.concepts.length} concepts`}</span>
              </div>
            </li>
          ))}
        </ul>
      )}

      <datalist id="topic-suggestions">
        <option value="AUTO" />
        {[...new Set([...topics, ...TOPIC_SUGGESTIONS])].map((t) => <option key={t} value={t} />)}
      </datalist>

      {moving && (
        <Modal title="Move to another topic" onClose={() => { setMoving(null); setError(null); }}>
          <form onSubmit={handleMoveTopic} className="space-y-4">
            <Labeled label={`Topic folder of “${moving.title}”`}>
              <input type="text" required autoFocus value={moving.topic} onChange={(e) => setMoving({ ...moving, topic: e.target.value })} className="field" />
            </Labeled>
            <div className="flex flex-wrap gap-1.5">
              {topics.map((t) => <button key={t} type="button" onClick={() => setMoving({ ...moving, topic: t })} className="btn-secondary btn-sm"><Folder className="h-3.5 w-3.5" /> {t}</button>)}
            </div>
            {error && <Notice tone="risk" role="alert">{error}</Notice>}
            <div className="flex justify-end gap-2"><button type="button" onClick={() => { setMoving(null); setError(null); }} className="btn-ghost">Cancel</button><button type="submit" className="btn-primary">Move</button></div>
          </form>
        </Modal>
      )}

      {showUploadModal && (
        <Modal title="Add material" onClose={() => { setShowUploadModal(false); setError(null); }}>
          <form onSubmit={handleUploadSubmit} className="space-y-4">
            <div className={`${segmentGroup} w-full`}>
              <button type="button" aria-pressed={uploadMode === 'file'} disabled={uploading} onClick={() => setUploadMode('file')} className={`flex-1 ${segment(uploadMode === 'file')}`}><FileUp className="h-4 w-4" /> File</button>
              <button type="button" aria-pressed={uploadMode === 'url'} disabled={uploading} onClick={() => setUploadMode('url')} className={`flex-1 ${segment(uploadMode === 'url')}`}><Globe className="h-4 w-4" /> Website</button>
            </div>
            {uploadMode === 'file' ? (
              <label
                {...dropZone}
                className={`flex cursor-pointer flex-col items-center rounded-xl border border-dashed px-6 py-8 text-center transition-colors duration-150 focus-within:border-accent ${dragging ? 'border-accent bg-accent-tint' : 'border-strong hover:border-accent'}`}
              >
                <UploadCloud className="h-5 w-5 text-ink-3" />
                <span className="mt-2.5 max-w-full truncate text-sm font-medium">{file ? file.name : 'Drop a file here, or choose one'}</span>
                <span className="mt-0.5 text-xs tabular-nums text-ink-3">{file ? `${fileSize(file.size)}, choose another to replace it` : 'PDF, DOCX, PPTX, MD or TXT'}</span>
                <input type="file" ref={fileInputRef} accept={ACCEPTED} disabled={uploading} onChange={(e) => pickFile(e.target.files?.[0])} className="sr-only" />
              </label>
            ) : (
              <Labeled label="Address of the page">
                <input type="url" required value={uploadForm.url} onChange={(e) => setUploadForm({...uploadForm, url: e.target.value})} placeholder="https://example.com/article" className="field" />
              </Labeled>
            )}
            <Labeled label="Title (optional)">
              <input type="text" value={uploadForm.title} onChange={(e) => setUploadForm({...uploadForm, title: e.target.value})} placeholder={uploadMode === 'file' ? 'The name of the file' : 'The title of the page'} className="field" />
            </Labeled>
            <div className="grid grid-cols-2 gap-4">
              <Labeled label="Topic folder">
                <input type="text" list="topic-suggestions" value={uploadForm.topic} onChange={(e) => setUploadForm({...uploadForm, topic: e.target.value})} placeholder="AUTO finds one" className="field" />
              </Labeled>
              <Labeled label="Difficulty">
                <select value={uploadForm.difficulty} onChange={(e) => setUploadForm({...uploadForm, difficulty: e.target.value})} className="field">
                  {['Beginner', 'Intermediate', 'Advanced', 'Expert'].map((level) => <option key={level} value={level}>{level}</option>)}
                </select>
              </Labeled>
            </div>
            <Labeled label="Description (optional)">
              <textarea rows={2} value={uploadForm.description} onChange={(e) => setUploadForm({...uploadForm, description: e.target.value})} className="field" />
            </Labeled>
            {uploading && uploadProgress && (
              <div role="status" className="rounded-lg bg-subtle px-4 py-3">
                <div className="mb-2 flex justify-between gap-3 text-[13px]">
                  <span>{uploadProgress.stage}</span>
                  {uploadProgress.total > 0 && <span className="mono-metric text-ink-2">{uploadProgress.processed} / {uploadProgress.total}</span>}
                </div>
                <div className="rounded-full bg-surface">
                  <Meter label="Processing" parts={[{ value: progressPct ?? 8, tone: 'accent', label: 'Done' }]} />
                </div>
              </div>
            )}
            {error && <Notice tone="risk" role="alert">{error}</Notice>}
            <div className="flex justify-end gap-2 pt-1">
              <button type="button" onClick={() => { setShowUploadModal(false); setError(null); }} className="btn-ghost">{uploading ? 'Hide' : 'Cancel'}</button>
              <button type="submit" disabled={uploading} className="btn-primary">{uploading && <Spinner />}{uploading ? 'Processing' : 'Add to the library'}</button>
            </div>
          </form>
        </Modal>
      )}
      {pendingDelete && (
        <ConfirmModal
          title="Remove material"
          message={<>Remove <span className="font-medium text-ink">“{pendingDelete.title}”</span> and all of its sections and passages?</>}
          confirmLabel="Remove"
          onConfirm={confirmDelete}
          onCancel={() => setPendingDelete(null)}
        />
      )}
    </Page>
  );
}
