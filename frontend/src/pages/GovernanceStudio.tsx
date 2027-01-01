import React, { useEffect, useRef, useState } from 'react';
import axios from 'axios';
import {
  CircleAlert, CircleCheck, Download, FileCheck2, GraduationCap, Layers, Lock, Plus, Printer, Quote, Scale, Trash2, TriangleAlert, UploadCloud,
} from 'lucide-react';
import { HeaderActions } from '../components/shell';
import { facultyHeaders } from '../auth';
import {
  Badge, Card, ConfirmModal, Count, EmptyState, Kpi, Labeled, LoadError, Meter, Modal, Notice, Page, RadialRing, reasonOf, Skeleton, Spinner, StatusBadge, toneOf, type Tone,
} from '../components/kit';

/** Marks or questions per unit, outcome or level, as bars on one scale */
function Distribution({ title, values, unit, tone, empty }: { title: string; values?: Record<string, number>; unit: string; tone: Tone; empty: string }) {
  const entries = Object.entries(values || {});
  const highest = Math.max(1, ...entries.map(([, value]) => value));
  return (
    <div>
      <h3 className="text-[13px] font-semibold">{title}</h3>
      {entries.length === 0 ? <p className="mt-2 text-[13px] text-ink-2">{empty}</p> : (
        <ul className="mt-3 space-y-2.5">
          {entries.map(([name, value]) => (
            <li key={name}>
              <div className="mb-1 flex justify-between gap-3 text-[13px]"><span className="min-w-0 truncate text-ink-2" title={name}>{name}</span><span className="mono-metric shrink-0 font-medium">{value}{unit}</span></div>
              <Meter label={name} total={highest} parts={[{ value, tone, label: title }]} />
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

export default function GovernanceStudio() {
  const [courses, setCourses] = useState<any[]>([]);
  const [selectedCourseId, setSelectedCourseId] = useState<string>('');
  const [courseDetails, setCourseDetails] = useState<any>(null);
  const [loading, setLoading] = useState(false);

  // Create syllabus course state
  const [showNewCourse, setShowNewCourse] = useState(false);
  const [courseName, setCourseName] = useState('');
  const [courseCode, setCourseCode] = useState('');
  const [syllabusText, setSyllabusText] = useState('');
  const syllabusFileRef = useRef<HTMLInputElement>(null);
  const [creatingCourse, setCreatingCourse] = useState(false);

  // Upload lecture material state
  const [sectionLabel, setSectionLabel] = useState('Section A');
  const materialFileRef = useRef<HTMLInputElement>(null);
  const [uploadingMaterial, setUploadingMaterial] = useState(false);

  // Confidential exam auditor state
  const [examText, setExamText] = useState('');
  const [minHotPct, setMinHotPct] = useState(40);
  const examFileRef = useRef<HTMLInputElement>(null);
  const [auditing, setAuditing] = useState(false);
  const [auditResult, setAuditResult] = useState<any>(null);
  const [coursesState, setCoursesState] = useState<'loading' | 'ready' | 'failed'>('loading');
  const [error, setError] = useState<string | null>(null);
  const [pendingConfirm, setPendingConfirm] = useState<
    | { kind: 'course'; courseId: string }
    | { kind: 'material'; fileName: string; section: string }
    | null
  >(null);

  const loadCourses = async (selectId?: string) => {
    try {
      const res = await axios.get('/api/governance/courses', { headers: facultyHeaders() });
      const list = res.data || [];
      setCourses(list);
      if (selectId) {
        setSelectedCourseId(selectId);
      } else if (list.length > 0 && !selectedCourseId) {
        setSelectedCourseId(list[0].id);
      }
      setCoursesState('ready');
    } catch (err) {
      console.error(err);
      setCoursesState('failed');
    }
  };

  const loadDetails = async (cid: string) => {
    if (!cid) {
      setCourseDetails(null);
      return;
    }
    setLoading(true);
    try {
      const res = await axios.get(`/api/governance/courses/${cid}`, { headers: facultyHeaders() });
      setCourseDetails(res.data);
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'The course could not be loaded. Please try again.'));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadCourses();
  }, []);

  useEffect(() => {
    if (selectedCourseId) {
      setAuditResult(null);
      loadDetails(selectedCourseId);
    }
  }, [selectedCourseId]);

  const handleCreateCourse = async (e: React.FormEvent) => {
    e.preventDefault();
    setCreatingCourse(true);
    setError(null);
    try {
      const fd = new FormData();
      fd.append('courseName', courseName);
      fd.append('courseCode', courseCode);
      if (syllabusText.trim()) fd.append('syllabusText', syllabusText);
      if (syllabusFileRef.current?.files?.[0]) {
        fd.append('file', syllabusFileRef.current.files[0]);
      }
      const res = await axios.post('/api/governance/syllabus', fd, {
        headers: { ...facultyHeaders(), 'Content-Type': 'multipart/form-data' }
      });
      setShowNewCourse(false);
      setCourseName('');
      setCourseCode('');
      setSyllabusText('');
      await loadCourses(res.data?.course?.id);
      if (res.data?.course?.id) loadDetails(res.data.course.id);
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'The course could not be created. Please try again.'));
    } finally {
      setCreatingCourse(false);
    }
  };

  const handleUploadMaterial = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedCourseId || !materialFileRef.current?.files?.[0]) return;
    setUploadingMaterial(true);
    setError(null);
    try {
      const fd = new FormData();
      fd.append('section', sectionLabel);
      fd.append('file', materialFileRef.current.files[0]);
      const res = await axios.post(`/api/governance/courses/${selectedCourseId}/materials`, fd, {
        headers: { ...facultyHeaders(), 'Content-Type': 'multipart/form-data' }
      });
      setCourseDetails(res.data);
      if (materialFileRef.current) materialFileRef.current.value = '';
      loadCourses(selectedCourseId);
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'The slides could not be processed. Please try again.'));
    } finally {
      setUploadingMaterial(false);
    }
  };

  const handleAuditExam = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedCourseId) return;
    setAuditing(true);
    setError(null);
    try {
      const fd = new FormData();
      fd.append('minHotPct', String(minHotPct));
      if (examText.trim()) fd.append('examText', examText);
      if (examFileRef.current?.files?.[0]) {
        fd.append('file', examFileRef.current.files[0]);
      }
      const res = await axios.post(`/api/governance/courses/${selectedCourseId}/audit-exam`, fd, {
        headers: { ...facultyHeaders(), 'Content-Type': 'multipart/form-data' }
      });
      setAuditResult(res.data);
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'The paper could not be audited. Paste the questions, or choose a PDF, DOCX or TXT file.'));
    } finally {
      setAuditing(false);
    }
  };

  const confirmDeleteAction = async () => {
    if (!pendingConfirm) return;
    const action = pendingConfirm;
    setPendingConfirm(null);
    if (action.kind === 'course') {
      try {
        await axios.delete(`/api/governance/courses/${action.courseId}`, { headers: facultyHeaders() });
        setSelectedCourseId('');
        setCourseDetails(null);
        loadCourses();
      } catch (err) {
        console.error(err);
        setError(reasonOf(err, 'The course could not be deleted. Please try again.'));
      }
      return;
    }
    if (!selectedCourseId) return;
    setLoading(true);
    try {
      const res = await axios.delete(`/api/governance/courses/${selectedCourseId}/materials`, {
        params: { fileName: action.fileName, section: action.section },
        headers: facultyHeaders(),
      });
      setCourseDetails(res.data);
      loadCourses();
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'The material could not be removed. Please try again.'));
    } finally {
      setLoading(false);
    }
  };

  const handleLoadSampleDemo = async () => {
    setCreatingCourse(true);
    setError(null);
    try {
      const fd = new FormData();
      fd.append('courseName', 'Operating Systems');
      fd.append('courseCode', 'CS301');
      fd.append(
        'syllabusText',
        'Unit 1: Process Management, Threads, CPU Scheduling\nUnit 2: Process Synchronization, Mutex, Semaphores\nUnit 3: Deadlocks, Prevention, Bankers Algorithm'
      );
      const res = await axios.post('/api/governance/syllabus', fd, {
        headers: { ...facultyHeaders(), 'Content-Type': 'multipart/form-data' }
      });
      const cid = res.data?.course?.id;
      await loadCourses(cid);
      if (cid) {
        await loadDetails(cid);
        const sampleExam =
          'Q1. Explain process state transitions and CPU scheduling. [5 Marks]\n' +
          'Q2. Apply Bankers Algorithm to check deadlock safety. [10 Marks]\n' +
          'Q3. Design a neural network backpropagation loop in PyTorch. [10 Marks]';
        setExamText(sampleExam);
        const examFd = new FormData();
        examFd.append('examText', sampleExam);
        const auditRes = await axios.post(`/api/governance/courses/${cid}/audit-exam`, examFd, {
          headers: { ...facultyHeaders(), 'Content-Type': 'multipart/form-data' }
        });
        setAuditResult(auditRes.data);
      }
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'The sample course could not be loaded. Please try again.'));
    } finally {
      setCreatingCourse(false);
    }
  };

  const exportAuditMarkdown = () => {
    if (!auditResult) return;
    const s = auditResult.summary;
    const lines = [
      `# Confidential OBE Exam Audit & Cited Answer Key`,
      `- **Course:** ${courseDetails?.course?.name || ''} (${courseDetails?.course?.code || ''})`,
      `- **Draft Paper:** ${s.examFileName}`,
      `- **Syllabus Alignment:** ${s.syllabusAlignmentPct}% (${s.inSyllabusCount}/${s.totalQuestions} in-syllabus, ${s.outOfSyllabusCount} out-of-syllabus)`,
      `- **Total Marks:** ${s.totalMarks}`,
      '',
      '## Bloom\'s Taxonomy Distribution',
      ...Object.entries(s.bloomDistribution || {}).map(([k, v]) => `- **${k}:** ${v} questions`),
      '',
      '## Question-by-Question Audit & Cited Answer Key'
    ];
    (auditResult.questions || []).forEach((q: any) => {
      lines.push(`### Q${q.questionNumber} [${q.marks}M • ${q.bloomLevel} • ${q.status}]`);
      lines.push(q.question);
      if (q.matchedUnit) lines.push(`- **Mapped Syllabus Unit:** Unit ${q.unitNumber}: ${q.matchedUnit} (sim ${q.unitSimilarity})`);
      (q.citations || []).forEach((c: any) => {
        lines.push(`- **Source Citation:** ${c.fileName} (${c.section}, Slide/Page ${c.pageNumber}): ${c.answerExcerpt}...`);
      });
      lines.push('');
    });
    const blob = new Blob([lines.join('\n')], { type: 'text/markdown;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `obe-exam-audit.md`;
    a.click();
    URL.revokeObjectURL(url);
  };

  const summary = auditResult?.summary;
  const questions: any[] = auditResult?.questions || [];
  const outside = questions.filter((q) => q.status === 'OUT_OF_SYLLABUS');
  const units: any[] = courseDetails?.units || [];
  const consistency: any[] = courseDetails?.sectionConsistency || [];

  const coursePicker = courses.length > 0 && (
    <>
      <select aria-label="Course" value={selectedCourseId} onChange={(e) => setSelectedCourseId(e.target.value)} className="field !h-[34px] md:!w-52">
        {courses.map((c: any) => <option key={c.id} value={c.id}>{c.code ? `${c.code}: ` : ''}{c.name}</option>)}
      </select>
      {selectedCourseId && (
        <button onClick={() => setPendingConfirm({ kind: 'course', courseId: selectedCourseId })} aria-label="Delete selected course" title="Delete selected course" className="btn-ghost btn-icon hover:!text-risk"><Trash2 className="h-4 w-4" /></button>
      )}
    </>
  );

  return (
    <Page intro={<><Lock className="mr-1.5 inline h-3.5 w-3.5 text-ok" />Draft papers are read in memory on your own server. They are not sent to a cloud model or saved to the student library.</>}>
      <HeaderActions>
        <div className="flex gap-2 max-md:hidden">{coursePicker}</div>
        <button onClick={() => { setError(null); setShowNewCourse(true); }} aria-label="New course" className="btn-primary"><Plus className="h-4 w-4" /><span className="max-sm:hidden">New course</span></button>
      </HeaderActions>
      {courses.length > 0 && <div className="flex gap-2 md:hidden">{coursePicker}</div>}

      {error && !showNewCourse && <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>}
      {coursesState === 'failed' && <LoadError what="Your courses" onRetry={() => { setCoursesState('loading'); loadCourses(); }} />}

      {(coursesState === 'loading' || (loading && !courseDetails)) && <Skeleton rows={3} className="h-40" />}

      {coursesState === 'ready' && !selectedCourseId && (
        <EmptyState
          icon={GraduationCap} title="No course yet"
          action={
            <>
              <button onClick={() => { setError(null); setShowNewCourse(true); }} className="btn-primary"><Plus className="h-4 w-4" /> New course</button>
              <button onClick={handleLoadSampleDemo} disabled={creatingCourse} className="btn-secondary">{creatingCourse && <Spinner />}{creatingCourse ? 'Loading' : 'Load the CS301 sample'}</button>
            </>
          }
        >
          Start with a syllabus. You can then see which units your lectures cover, compare the slides of different sections, and audit exam papers.
        </EmptyState>
      )}

      {courseDetails && (
        <>
          <nav aria-label="OBE workflow steps" className="no-print grid gap-2 rounded-xl border bg-surface p-2 sm:grid-cols-3">
            <a href="#obe-step-1" className="flex items-center justify-between gap-2 rounded-lg px-3 py-2 text-[13px] transition-colors hover:bg-subtle">
              <span className="flex items-center gap-2 font-medium"><Badge mono tone={units.length > 0 ? 'ok' : 'none'}>1</Badge> Syllabus &amp; COs</span>
              <span className="mono-metric text-xs text-ink-3">{units.length} units</span>
            </a>
            <a href="#obe-step-2" className="flex items-center justify-between gap-2 rounded-lg px-3 py-2 text-[13px] transition-colors hover:bg-subtle">
              <span className="flex items-center gap-2 font-medium"><Badge mono tone={(courseDetails.materials?.length ?? 0) > 0 ? 'ok' : 'warn'}>2</Badge> Course Materials</span>
              <span className="mono-metric text-xs text-ink-3">{courseDetails.coveragePct ?? 0}%</span>
            </a>
            <a href="#obe-step-3" className="flex items-center justify-between gap-2 rounded-lg px-3 py-2 text-[13px] transition-colors hover:bg-subtle">
              <span className="flex items-center gap-2 font-medium"><Badge mono tone={summary ? (summary.blueprintStatus === 'PASS' ? 'ok' : 'risk') : 'accent'}>3</Badge> Exam Paper Audit</span>
              <span className="text-xs text-ink-3">{summary ? `${summary.syllabusAlignmentPct}% aligned` : 'Ready'}</span>
            </a>
          </nav>

          <div className="no-print grid items-start gap-6 lg:grid-cols-12">
            <Card
              id="obe-step-1"
              icon={Layers} title="Syllabus coverage" className="lg:col-span-7"
              action={
                <div className="flex items-center gap-3">
                  <span className="text-[13px] text-ink-2">{courseDetails.coveredUnits} of {courseDetails.totalUnits} units</span>
                  <RadialRing value={courseDetails.coveragePct ?? 0} size={48} tone={(courseDetails.coveragePct ?? 0) >= 80 ? 'ok' : 'accent'} />
                </div>
              }
            >
              <Meter thick label="Syllabus coverage" parts={[{ value: courseDetails.coveragePct, tone: 'ok', label: 'Covered' }]} />
              <ul className="-mb-3 mt-4 divide-y">
                {units.map((u: any) => {
                  const covered = u.coveredBy && u.coveredBy.length > 0;
                  return (
                    <li key={u.id} className="flex items-start gap-3 py-3">
                      <Badge mono>{u.coCode || `CO${u.unitNumber}`}</Badge>
                      <div className="min-w-0 flex-1">
                        <div className="text-[13px] font-medium leading-snug">Unit {u.unitNumber}: {u.title}</div>
                        {covered && <p className="mt-1 text-xs leading-relaxed text-ink-3">{u.coveredBy.map((cb: any) => `${cb.section}: ${cb.fileName}, p. ${cb.pageNumber}`).join(' · ')}</p>}
                      </div>
                      {covered ? <Badge tone="ok" icon={CircleCheck}>Covered</Badge> : <Badge tone="warn" icon={TriangleAlert}>Not covered</Badge>}
                    </li>
                  );
                })}
              </ul>
            </Card>

            <Card id="obe-step-2" icon={UploadCloud} title="Lecture slides and notes" variant="subtle" className="lg:col-span-5" hint="Add the material of each section. It is mapped to the units, and sections are compared with each other.">
              <form onSubmit={handleUploadMaterial} className="space-y-4">
                <Labeled label="Teaching section">
                  <select value={sectionLabel} onChange={(e) => setSectionLabel(e.target.value)} className="field">
                    <option value="Section A">Section A</option>
                    <option value="Section B">Section B</option>
                    <option value="Section C">Section C</option>
                  </select>
                </Labeled>
                <Labeled label="File (PPTX, PDF, DOCX or TXT)">
                  <input type="file" ref={materialFileRef} accept=".pptx,.pdf,.docx,.txt" required className="field" />
                </Labeled>
                <button type="submit" disabled={uploadingMaterial} className="btn-secondary w-full">{uploadingMaterial && <Spinner />}{uploadingMaterial ? 'Mapping to the syllabus' : 'Upload and map to the syllabus'}</button>
              </form>
              {courseDetails.materials?.length > 0 && (
                <ul className="-mb-2 mt-4 divide-y border-t">
                  {courseDetails.materials.map((m: any) => (
                    <li key={`${m.section}/${m.fileName}`} className="flex items-center gap-3 py-2 text-[13px]">
                      <div className="min-w-0 flex-1"><div className="truncate font-medium">{m.fileName}</div><div className="text-xs tabular-nums text-ink-3">{m.section}, {m.slideCount} pages</div></div>
                      <button onClick={() => setPendingConfirm({ kind: 'material', fileName: m.fileName, section: m.section })} disabled={loading} aria-label={`Remove ${m.fileName}`} title="Remove material" className="btn-ghost btn-icon btn-sm hover:!text-risk"><Trash2 className="h-4 w-4" /></button>
                    </li>
                  ))}
                </ul>
              )}
            </Card>
          </div>

          <Card
            id="obe-step-3"
            variant="featured"
            icon={FileCheck2} title="Exam paper audit" hint="Checks every question against the syllabus and Bloom's levels, and cites the slides that answer it."
            action={auditResult && (
              <span className="no-print flex gap-2">
                <button onClick={exportAuditMarkdown} className="btn-secondary btn-sm"><Download className="h-3.5 w-3.5" /> Export audit</button>
                <button onClick={() => window.print()} className="btn-ghost btn-sm"><Printer className="h-3.5 w-3.5" /> Print</button>
              </span>
            )}
          >
            <form onSubmit={handleAuditExam} className="no-print grid gap-4 md:grid-cols-12">
              <Labeled label="Draft questions" className="md:col-span-8">
                <textarea
                  rows={7} value={examText} onChange={(e) => setExamText(e.target.value)} className="field"
                  placeholder={"Q1. Explain process state transitions with a neat diagram. [5 Marks]\nQ2. Apply Banker's Algorithm to determine whether the system is in a safe state. [10 Marks]"}
                />
              </Labeled>
              <div className="flex flex-col gap-4 md:col-span-4">
                <Labeled label="Or a file (PDF, DOCX or TXT)"><input type="file" ref={examFileRef} accept=".pdf,.docx,.txt" className="field" /></Labeled>
                <Labeled label="Higher-order questions (Apply and above), at least">
                  <span className="flex items-center gap-2"><input type="number" min={0} max={100} value={minHotPct} onChange={(e) => setMinHotPct(Number(e.target.value))} className="field tabular-nums" /><span className="text-[13px] text-ink-2">%</span></span>
                </Labeled>
                <button type="submit" disabled={auditing} className="btn-primary mt-auto w-full">{auditing && <Spinner />}{auditing ? 'Auditing the paper' : 'Audit the paper'}</button>
              </div>
            </form>

            {summary && (
              <div className="mt-6 space-y-8 border-t pt-6">
                <Notice
                  tone={summary.blueprintStatus === 'PASS' ? 'ok' : 'risk'} icon={summary.blueprintStatus === 'PASS' ? CircleCheck : TriangleAlert}
                  title={summary.blueprintStatus === 'PASS' ? 'This paper meets the blueprint' : 'This paper needs a revision'}
                >
                  {summary.blueprintWarnings?.length > 0
                    ? <ul className="mt-1 list-disc space-y-0.5 pl-4">{summary.blueprintWarnings.map((w: string, idx: number) => <li key={idx}>{w}</li>)}</ul>
                    : <p>Every course outcome is covered, enough questions are of a higher order, and none is outside the syllabus.</p>}
                </Notice>

                <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
                  <div className="card-surface flex items-center justify-between gap-3 p-4">
                    <div>
                      <div className="text-[13px] font-medium text-ink-2">Syllabus alignment</div>
                      <p className="mt-1 text-xs text-ink-3">{summary.inSyllabusCount} of {summary.totalQuestions ?? questions.length} questions</p>
                    </div>
                    <RadialRing value={summary.syllabusAlignmentPct ?? 0} size={60} tone={(summary.syllabusAlignmentPct ?? 0) >= 85 ? 'ok' : 'warn'} />
                  </div>
                  <Kpi label="Outside the syllabus" tone={summary.outOfSyllabusCount > 0 ? 'risk' : 'ok'} value={summary.outOfSyllabusCount} insight={summary.outOfSyllabusCount > 0 ? 'Listed below' : 'No question to replace'} />
                  <div className="card-surface flex items-center justify-between gap-3 p-4">
                    <div>
                      <div className="text-[13px] font-medium text-ink-2">Higher-order thinking</div>
                      <p className="mt-1 text-xs text-ink-3">Target {summary.targetHotPct}% (Apply–Create)</p>
                    </div>
                    <RadialRing value={summary.hotPct ?? 0} size={60} tone={summary.hotPct >= summary.targetHotPct ? 'ok' : 'warn'} />
                  </div>
                  <Kpi label="Total marks" value={summary.totalMarks} insight="Added up over all questions" />
                </div>

                <div className="grid gap-x-8 gap-y-6 md:grid-cols-3">
                  <Distribution title="Marks per unit" values={summary.unitMarks} unit=" M" tone="accent" empty="No question matches a unit." />
                  <Distribution title="Marks per course outcome" values={summary.coMarks} unit=" M" tone="accent" empty="No question matches an outcome." />
                  <Distribution title="Questions per Bloom's level" values={summary.bloomDistribution} unit="" tone="none" empty="No levels were found." />
                </div>

                {outside.length > 0 && (
                  <div>
                    <h3 className="flex items-center gap-2 text-[13px] font-semibold"><TriangleAlert className="h-4 w-4 text-risk" /> Outside the syllabus <Count>{outside.length}</Count></h3>
                    <div className="mt-3 overflow-x-auto rounded-lg border">
                      <table className="data-table">
                        <thead><tr><th>No.</th><th>Question</th><th>Marks</th><th>Closest unit, similarity</th><th>Status</th></tr></thead>
                        <tbody>
                          {outside.map((q) => (
                            <tr key={q.questionNumber}>
                              <td className="mono-metric">Q{q.questionNumber}</td><td className="min-w-64 font-medium">{q.question}</td><td className="mono-metric">{q.marks}</td>
                              <td className="mono-metric">{q.unitSimilarity}</td><td><StatusBadge status="ORPHAN" label="Out of syllabus" /></td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  </div>
                )}

                <div>
                  <h3 className="text-[13px] font-semibold">Questions and cited answer key <Count>{questions.length}</Count></h3>
                  <ol className="mt-3 space-y-3">
                    {questions.map((q) => (
                      <li key={q.questionNumber} className="break-inside-avoid rounded-lg border p-4">
                        <div className="flex flex-wrap items-center gap-2">
                          <span className="mono-metric text-[13px] font-semibold">Q{q.questionNumber}</span>
                          <Badge mono>{q.marks} marks</Badge><Badge tone="accent">{q.bloomLevel}</Badge>
                          {q.status === 'IN_SYLLABUS'
                            ? <Badge tone="ok" title={`Similarity ${q.unitSimilarity}`}>{q.coCode || `CO${q.unitNumber}`}, unit {q.unitNumber}</Badge>
                            : <Badge tone="none" icon={TriangleAlert}>Out of syllabus</Badge>}
                        </div>
                        <p className="mt-2.5 text-sm font-medium leading-relaxed">{q.question}</p>
                        {q.citations?.length > 0 && (
                          <ul className="mt-3 space-y-3 border-t pt-3">
                            {q.citations.map((c: any, idx: number) => (
                              <li key={idx} className="flex gap-2.5 text-[13px] leading-relaxed">
                                <Quote className="mt-1 h-3.5 w-3.5 shrink-0 text-ink-3" />
                                <div className="min-w-0"><p className="break-words text-ink-2">{c.answerExcerpt}…</p><p className="mt-0.5 text-xs text-ink-3">{c.fileName}, {c.section}, <span className="mono-metric">p. {c.pageNumber}</span></p></div>
                              </li>
                            ))}
                          </ul>
                        )}
                      </li>
                    ))}
                  </ol>
                </div>
              </div>
            )}
          </Card>

          <Card icon={Scale} title={<>Do the sections teach the same? <Count>{consistency.length}</Count></>} className="no-print">
            {consistency.length === 0 ? (
              <p className="max-w-[68ch] text-[13px] leading-relaxed text-ink-2">No differences found. Slides are compared once two sections have material on the same unit.</p>
            ) : (
              <ul className="space-y-4">
                {consistency.map((sc: any, idx: number) => (
                  <li key={idx} className="rounded-xl border">
                    <div className="flex flex-wrap items-center gap-2 px-4 py-3">
                      <h3 className="text-sm font-semibold">{sc.unitTitle}</h3>
                      <Badge tone={toneOf(sc.nliLabel)}>{(sc.nliLabel || '').charAt(0) + (sc.nliLabel || '').slice(1).toLowerCase()} <span className="mono-metric">{(sc.nliConfidence || 0).toFixed(2)}</span></Badge>
                      <span className="ml-auto text-xs text-ink-3">Similarity <span className="mono-metric">{sc.similarity}</span></span>
                    </div>
                    <div className="grid border-t text-[13px] leading-relaxed max-md:divide-y md:grid-cols-2 md:divide-x">
                      {[[sc.sectionA, sc.fileA, sc.pageA, sc.snippetA], [sc.sectionB, sc.fileB, sc.pageB, sc.snippetB]].map(([section, file, page, snippet]) => (
                        <div key={section} className="min-w-0 p-4">
                          <div className="text-xs text-ink-3"><span className="mr-2 font-semibold text-ink">{section}</span>{file}, <span className="mono-metric">p. {page}</span></div>
                          <p className="mt-2 break-words">{snippet}…</p>
                        </div>
                      ))}
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </>
      )}

      {showNewCourse && (
        <Modal wide title="New course" onClose={() => setShowNewCourse(false)}>
          <form onSubmit={handleCreateCourse} className="space-y-4">
            <div className="grid gap-4 sm:grid-cols-[1fr_140px]">
              <Labeled label="Name"><input type="text" required value={courseName} onChange={(e) => setCourseName(e.target.value)} placeholder="Operating Systems" className="field" /></Labeled>
              <Labeled label="Code"><input type="text" value={courseCode} onChange={(e) => setCourseCode(e.target.value)} placeholder="CS301" className="field" /></Labeled>
            </div>
            <Labeled label="Syllabus, one unit per line">
              <textarea
                rows={5} value={syllabusText} onChange={(e) => setSyllabusText(e.target.value)} className="field"
                placeholder={"Unit 1: Process Management, Threads, CPU Scheduling\nUnit 2: Process Synchronization, Mutex, Semaphores\nUnit 3: Deadlocks, Prevention, Banker's Algorithm"}
              />
            </Labeled>
            <Labeled label="Or a file (PDF, DOCX or TXT)"><input type="file" ref={syllabusFileRef} accept=".pdf,.docx,.txt" className="field" /></Labeled>
            {error && <Notice tone="risk" role="alert">{error}</Notice>}
            <div className="flex justify-end gap-2">
              <button type="button" onClick={() => setShowNewCourse(false)} className="btn-ghost">Cancel</button>
              <button type="submit" disabled={creatingCourse} className="btn-primary">{creatingCourse && <Spinner />}{creatingCourse ? 'Creating' : 'Create the course'}</button>
            </div>
          </form>
        </Modal>
      )}
      {pendingConfirm && (
        <ConfirmModal
          title={pendingConfirm.kind === 'course' ? 'Delete OBE course' : 'Remove course material'}
          message={
            pendingConfirm.kind === 'course'
              ? 'Delete this OBE course, its syllabus units, and all uploaded faculty slides?'
              : <>Remove <span className="font-medium text-ink">“{pendingConfirm.fileName}”</span> ({pendingConfirm.section}) from this course?</>
          }
          confirmLabel={pendingConfirm.kind === 'course' ? 'Delete course' : 'Remove'}
          onConfirm={confirmDeleteAction}
          onCancel={() => setPendingConfirm(null)}
        />
      )}
    </Page>
  );
}
