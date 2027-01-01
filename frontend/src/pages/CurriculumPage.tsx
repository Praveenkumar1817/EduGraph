import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import axios from 'axios';
import { CircleAlert, CircleCheck, Layers, Library, Trash2, UploadCloud } from 'lucide-react';
import { HeaderActions } from '../components/shell';
import { Badge, Card, ConfirmModal, Count, EmptyState, Labeled, LoadError, Notice, Page, plural, reasonOf, Skeleton, Spinner } from '../components/kit';
import { navItem } from '../components/ui';

const SAMPLE_SEMESTER = `Subject: CS3401 Operating Systems
Unit 1: Process Management & CPU Scheduling (CO1)
Unit 2: Deadlocks & Banker's Algorithm (CO2)
Unit 3: Virtual Memory & Page Replacement (CO3)
Assessment: 2 Internal Tests (40%) + End-Semester Exam (60%)

Subject: CS3492 Database Management Systems
Unit 1: Relational Model & SQL Joins (CO1)
Unit 2: Normalization & Functional Dependencies (CO2)
Unit 3: Transactions, ACID & Two-Phase Locking (CO3)
Unit 4: B-Trees & Query Optimization (CO4)
Assessment: Lab Viva + 2 Internals + End-Semester Exam`;

export default function CurriculumPage() {
  const [curricula, setCurricula] = useState<any[]>([]);
  const [selectedId, setSelectedId] = useState<string>('');
  const [details, setDetails] = useState<any>(null);
  const [semesterName, setSemesterName] = useState('Semester IV — CS Core');
  const [syllabusText, setSyllabusText] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const [importing, setImporting] = useState(false);
  const [state, setState] = useState<'loading' | 'ready' | 'failed'>('loading');
  const [error, setError] = useState<string | null>(null);
  const [pendingDeleteId, setPendingDeleteId] = useState<string | null>(null);
  const [resourceCount, setResourceCount] = useState<number | null>(null);

  const loadCurricula = async (preferredId?: string) => {
    try {
      const [res, resList] = await Promise.all([
        axios.get('/api/curriculum'),
        axios.get('/api/resources').catch(() => ({ data: null }))
      ]);
      if (Array.isArray(resList.data)) setResourceCount(resList.data.length);
      const list = res.data || [];
      setCurricula(list);
      const targetId = preferredId || selectedId || list[0]?.id || '';
      if (targetId) {
        setSelectedId(targetId);
        const det = await axios.get(`/api/curriculum/${targetId}`);
        setDetails(det.data);
      } else {
        setDetails(null);
      }
      setState('ready');
    } catch (err) {
      console.error(err);
      setState('failed');
    }
  };

  useEffect(() => {
    loadCurricula();
  }, []);

  const handleSelect = async (id: string) => {
    setSelectedId(id);
    try {
      const res = await axios.get(`/api/curriculum/${id}`);
      setDetails(res.data);
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'The curriculum could not be loaded. Please try again.'));
    }
  };

  const handleImport = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!syllabusText.trim() && !file) return;
    setImporting(true);
    setError(null);
    try {
      const fd = new FormData();
      fd.append('semesterName', semesterName);
      if (syllabusText.trim()) fd.append('syllabusText', syllabusText);
      if (file) fd.append('file', file);
      const res = await axios.post('/api/curriculum/import', fd);
      setSyllabusText('');
      setFile(null);
      await loadCurricula(res.data?.id);
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'The syllabus could not be imported. Please try again.'));
    } finally {
      setImporting(false);
    }
  };

  const confirmDelete = async () => {
    if (!pendingDeleteId) return;
    const id = pendingDeleteId;
    setPendingDeleteId(null);
    try {
      await axios.delete(`/api/curriculum/${id}`);
      setSelectedId('');
      setDetails(null);
      loadCurricula();
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'The curriculum could not be deleted. Please try again.'));
    }
  };

  const picker = (
    <>
      <select aria-label="Curriculum" value={selectedId} onChange={(e) => handleSelect(e.target.value)} className="field !h-[34px] md:!w-60">
        {curricula.map((c: any) => <option key={c.id} value={c.id}>{c.name} ({plural(c.subjectCount ?? 0, 'subject')})</option>)}
      </select>
      {selectedId && <button onClick={() => setPendingDeleteId(selectedId)} aria-label="Delete curriculum" title="Delete curriculum" className="btn-ghost btn-icon hover:!text-risk"><Trash2 className="h-4 w-4" /></button>}
    </>
  );

  return (
    <Page intro="Import the syllabus of a semester. Its subjects, topics, course outcomes, prerequisites and assessments are linked to your concepts and resources.">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b pb-3">
        <div role="tablist" aria-label="Library sections" className="flex gap-1.5">
          <Link to="/resources" role="tab" aria-selected="false" className={`h-8 px-3 text-[13px] ${navItem(false)}`}>
            <Library className="h-4 w-4" /> Resources {resourceCount !== null && <Count>{resourceCount}</Count>}
          </Link>
          <Link to="/curriculum" role="tab" aria-selected="true" className={`h-8 px-3 text-[13px] ${navItem(true)}`}>
            <Layers className="h-4 w-4" /> Semester Curriculum
          </Link>
        </div>
      </div>

      {curricula.length > 0 && (
        <>
          <HeaderActions><div className="flex gap-2 max-md:hidden">{picker}</div></HeaderActions>
          <div className="flex gap-2 md:hidden">{picker}</div>
        </>
      )}

      {error && <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>}
      {state === 'failed' && <LoadError what="Your curricula" onRetry={() => { setState('loading'); loadCurricula(); }} />}

      <div className="grid items-start gap-6 lg:grid-cols-12">
        <Card
          icon={UploadCloud} title="Import a semester" className="lg:col-span-4"
          action={<button type="button" onClick={() => setSyllabusText(SAMPLE_SEMESTER)} className="btn-ghost btn-sm">Use a sample</button>}
        >
          <form onSubmit={handleImport} className="space-y-4">
            <Labeled label="Semester"><input type="text" value={semesterName} onChange={(e) => setSemesterName(e.target.value)} className="field" /></Labeled>
            <Labeled label="Syllabus file (PDF, DOCX or TXT)"><input type="file" accept=".pdf,.docx,.txt" onChange={(e) => setFile(e.target.files?.[0] || null)} className="field" /></Labeled>
            <Labeled label="Or paste it, with several subjects if you like">
              <textarea rows={9} value={syllabusText} onChange={(e) => setSyllabusText(e.target.value)} placeholder="Subject: CS3401 Operating Systems&#10;Unit 1: Process Scheduling (CO1)" className="field" />
            </Labeled>
            <button type="submit" disabled={importing || (!syllabusText.trim() && !file)} className="btn-primary w-full">{importing && <Spinner />}{importing ? 'Organizing' : 'Import the syllabus'}</button>
          </form>
        </Card>

        <div className="min-w-0 space-y-6 lg:col-span-8">
          {state === 'loading' ? <Skeleton rows={2} className="h-64" /> : !details || !details.subjects?.length ? state === 'ready' && (
            <EmptyState icon={Layers} title="No curriculum yet">Import a syllabus, or try the sample, to see its subjects and topics here.</EmptyState>
          ) : (
            details.subjects.map((sub: any) => (
              <Card
                key={sub.id} title={<><span className="mono-metric text-[13px] font-medium text-ink-3">{sub.code}</span> {sub.title}</>}
                action={(sub.courseOutcomes || []).map((co: string) => <Badge key={co} mono>{co}</Badge>)}
              >
                <ol className="-my-3 divide-y">
                  {(sub.topics || []).map((top: any) => (
                    <li key={top.id} className="flex gap-3 py-3">
                      <span className="mono-metric w-5 shrink-0 pt-px text-xs leading-5 text-ink-3">{top.orderIndex}</span>
                      <div className="min-w-0 flex-1">
                        <div className="flex flex-wrap items-center gap-2 text-[13px] font-medium leading-5">{top.title}{top.coCode && <Badge mono>{top.coCode}</Badge>}</div>
                        {top.concepts?.length > 0 && (
                          <div className="mt-2 flex flex-wrap gap-1.5">
                            {top.concepts.map((c: any) => (
                              <Badge key={c.id} tone={c.masteryStatus === 'MASTERED' ? 'ok' : 'none'} icon={c.masteryStatus === 'MASTERED' ? CircleCheck : undefined}>
                                {c.name}
                                {(c.resources || []).map((r: any) => <Link key={r.id} to={`/resources/${r.id}`} className="text-link ml-1 max-w-40 truncate">{r.title}</Link>)}
                              </Badge>
                            ))}
                          </div>
                        )}
                      </div>
                    </li>
                  ))}
                </ol>
                {sub.assessments?.length > 0 && <p className="mt-6 border-t pt-3 text-[13px] text-ink-2"><span className="font-medium text-ink">Assessments:</span> {sub.assessments.join(', ')}</p>}
              </Card>
            ))
          )}
        </div>
      </div>
      {pendingDeleteId && (
        <ConfirmModal
          title="Delete curriculum"
          message="Delete this imported semester curriculum? Your concepts and library files will stay intact."
          confirmLabel="Delete curriculum"
          onConfirm={confirmDelete}
          onCancel={() => setPendingDeleteId(null)}
        />
      )}
    </Page>
  );
}
