import React, { useEffect, useRef, useState } from 'react';
import axios from 'axios';
import {
  ShieldAlert,
  GraduationCap,
  FileCheck2,
  UploadCloud,
  CheckCircle2,
  AlertTriangle,
  Plus,
  Trash,
  Download,
  Lock,
  Layers,
  Printer
} from 'lucide-react';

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

  const loadCourses = async (selectId?: string) => {
    try {
      const res = await axios.get('/api/governance/courses');
      const list = res.data || [];
      setCourses(list);
      if (selectId) {
        setSelectedCourseId(selectId);
      } else if (list.length > 0 && !selectedCourseId) {
        setSelectedCourseId(list[0].id);
      }
    } catch (err) {
      console.error(err);
    }
  };

  const loadDetails = async (cid: string) => {
    if (!cid) {
      setCourseDetails(null);
      return;
    }
    setLoading(true);
    try {
      const res = await axios.get(`/api/governance/courses/${cid}`);
      setCourseDetails(res.data);
    } catch (err) {
      console.error(err);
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
    try {
      const fd = new FormData();
      fd.append('courseName', courseName);
      fd.append('courseCode', courseCode);
      if (syllabusText.trim()) fd.append('syllabusText', syllabusText);
      if (syllabusFileRef.current?.files?.[0]) {
        fd.append('file', syllabusFileRef.current.files[0]);
      }
      const res = await axios.post('/api/governance/syllabus', fd, {
        headers: { 'Content-Type': 'multipart/form-data' }
      });
      setShowNewCourse(false);
      setCourseName('');
      setCourseCode('');
      setSyllabusText('');
      await loadCourses(res.data?.course?.id);
      if (res.data?.course?.id) loadDetails(res.data.course.id);
    } catch (err) {
      console.error(err);
      alert('Failed to create syllabus blueprint.');
    } finally {
      setCreatingCourse(false);
    }
  };

  const handleUploadMaterial = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedCourseId || !materialFileRef.current?.files?.[0]) return;
    setUploadingMaterial(true);
    try {
      const fd = new FormData();
      fd.append('section', sectionLabel);
      fd.append('file', materialFileRef.current.files[0]);
      const res = await axios.post(`/api/governance/courses/${selectedCourseId}/materials`, fd, {
        headers: { 'Content-Type': 'multipart/form-data' }
      });
      setCourseDetails(res.data);
      if (materialFileRef.current) materialFileRef.current.value = '';
      loadCourses(selectedCourseId);
    } catch (err) {
      console.error(err);
      alert('Failed to upload lecture material.');
    } finally {
      setUploadingMaterial(false);
    }
  };

  const handleAuditExam = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedCourseId) return;
    setAuditing(true);
    try {
      const fd = new FormData();
      fd.append('minHotPct', String(minHotPct));
      if (examText.trim()) fd.append('examText', examText);
      if (examFileRef.current?.files?.[0]) {
        fd.append('file', examFileRef.current.files[0]);
      }
      const res = await axios.post(`/api/governance/courses/${selectedCourseId}/audit-exam`, fd, {
        headers: { 'Content-Type': 'multipart/form-data' }
      });
      setAuditResult(res.data);
    } catch (err) {
      console.error(err);
      alert('Failed to audit question paper. Provide questions or upload a PDF/DOCX/TXT.');
    } finally {
      setAuditing(false);
    }
  };

  const handleDeleteCourse = async (cid: string) => {
    if (!window.confirm('Delete this OBE course, syllabus units, and faculty slides?')) return;
    try {
      await axios.delete(`/api/governance/courses/${cid}`);
      setSelectedCourseId('');
      setCourseDetails(null);
      loadCourses();
    } catch (err) {
      console.error(err);
    }
  };

  const handleDeleteMaterial = async (fileName: string, section: string) => {
    if (!selectedCourseId) return;
    if (!window.confirm(`Remove "${fileName}" (${section}) from this course?`)) return;
    setLoading(true);
    try {
      const res = await axios.delete(`/api/governance/courses/${selectedCourseId}/materials`, {
        params: { fileName, section }
      });
      setCourseDetails(res.data);
      loadCourses();
    } catch (err) {
      console.error(err);
      alert('Failed to remove faculty material.');
    } finally {
      setLoading(false);
    }
  };

  const handleLoadSampleDemo = async () => {
    setCreatingCourse(true);
    try {
      const fd = new FormData();
      fd.append('courseName', 'Operating Systems');
      fd.append('courseCode', 'CS301');
      fd.append(
        'syllabusText',
        'Unit 1: Process Management, Threads, CPU Scheduling\nUnit 2: Process Synchronization, Mutex, Semaphores\nUnit 3: Deadlocks, Prevention, Bankers Algorithm'
      );
      const res = await axios.post('/api/governance/syllabus', fd, {
        headers: { 'Content-Type': 'multipart/form-data' }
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
          headers: { 'Content-Type': 'multipart/form-data' }
        });
        setAuditResult(auditRes.data);
      }
    } catch (err) {
      console.error(err);
      alert('Failed to load sample OBE demo.');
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

  return (
    <div className="p-8 h-full overflow-y-auto bg-slate-950 text-slate-200">
      <div className="max-w-7xl mx-auto space-y-8">
        {/* Header */}
        <div className="flex flex-col md:flex-row justify-between items-start md:items-center gap-4">
          <div>
            <h1 className="text-3xl font-bold tracking-tight text-white flex items-center gap-3">
              <GraduationCap className="w-8 h-8 text-indigo-400" />
              OBE & Confidential Exam Governance Studio
            </h1>
            <p className="text-slate-400 text-sm mt-1 flex items-center gap-2">
              <Lock className="w-3.5 h-3.5 text-emerald-400" />
              100% offline on-premise auditing — draft question papers are analyzed in memory and never sent to cloud LLMs or saved to the student library.
            </p>
          </div>
          <div className="flex items-center gap-3">
            {courses.length > 0 && (
              <select
                value={selectedCourseId}
                onChange={(e) => setSelectedCourseId(e.target.value)}
                className="bg-slate-900 border border-slate-800 rounded-xl px-4 py-2.5 text-sm text-white focus:outline-none focus:border-indigo-500"
              >
                {courses.map((c: any) => (
                  <option key={c.id} value={c.id}>
                    {c.code ? `${c.code} — ` : ''}{c.name}
                  </option>
                ))}
              </select>
            )}
            <button
              onClick={() => setShowNewCourse(!showNewCourse)}
              className="flex items-center gap-2 bg-indigo-600 hover:bg-indigo-500 text-white px-4 py-2.5 rounded-xl text-sm font-semibold transition-all"
            >
              <Plus className="w-4 h-4" /> New Course Syllabus
            </button>
            {selectedCourseId && (
              <button
                onClick={() => handleDeleteCourse(selectedCourseId)}
                title="Delete selected course"
                className="p-2.5 rounded-xl bg-slate-900 border border-slate-800 text-slate-400 hover:text-rose-400"
              >
                <Trash className="w-4 h-4" />
              </button>
            )}
          </div>
        </div>

        {/* New Course Syllabus Form */}
        {showNewCourse && (
          <form onSubmit={handleCreateCourse} className="bg-slate-900/60 border border-indigo-500/30 rounded-2xl p-6 space-y-4">
            <h2 className="text-lg font-bold text-white">Create Course Syllabus Blueprint</h2>
            <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
              <input
                type="text"
                required
                value={courseName}
                onChange={(e) => setCourseName(e.target.value)}
                placeholder="Course Name (e.g. Operating Systems)"
                className="bg-slate-950 border border-slate-800 rounded-xl px-4 py-2.5 text-sm text-white focus:outline-none focus:border-indigo-500"
              />
              <input
                type="text"
                value={courseCode}
                onChange={(e) => setCourseCode(e.target.value)}
                placeholder="Course Code (e.g. CS301)"
                className="bg-slate-950 border border-slate-800 rounded-xl px-4 py-2.5 text-sm text-white focus:outline-none focus:border-indigo-500"
              />
            </div>
            <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
              <textarea
                value={syllabusText}
                onChange={(e) => setSyllabusText(e.target.value)}
                placeholder={"Paste syllabus units (one per line):\nUnit 1: Process Management, Threads, CPU Scheduling\nUnit 2: Process Synchronization, Mutex, Semaphores\nUnit 3: Deadlocks, Prevention, Banker's Algorithm"}
                className="bg-slate-950 border border-slate-800 rounded-xl px-4 py-2.5 text-sm text-slate-200 h-28 focus:outline-none focus:border-indigo-500"
              />
              <div className="flex flex-col justify-center bg-slate-950 border border-slate-800 rounded-xl p-4">
                <label className="text-xs font-semibold text-slate-400 mb-2">Or Upload Syllabus PDF / DOCX / TXT</label>
                <input
                  type="file"
                  ref={syllabusFileRef}
                  accept=".pdf,.docx,.txt"
                  className="text-sm text-slate-300 file:mr-3 file:py-1.5 file:px-3 file:rounded-lg file:border-0 file:bg-indigo-500/20 file:text-indigo-300"
                />
              </div>
            </div>
            <div className="flex justify-end gap-2">
              <button type="button" onClick={() => setShowNewCourse(false)} className="px-4 py-2 text-sm text-slate-400 hover:text-white">
                Cancel
              </button>
              <button type="submit" disabled={creatingCourse} className="px-5 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-500 text-white text-sm font-semibold">
                {creatingCourse ? 'Building Blueprint...' : 'Save Syllabus Blueprint'}
              </button>
            </div>
          </form>
        )}

        {!selectedCourseId && !showNewCourse && (
          <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-10 text-center">
            <GraduationCap className="w-12 h-12 text-indigo-400 mx-auto mb-3" />
            <h2 className="text-xl font-bold text-white mb-2">No OBE Course Selected</h2>
            <p className="text-sm text-slate-400 mb-5">
              Create a course syllabus blueprint first to track lecture coverage, check Section A vs. Section B slide consistency, and audit confidential exam papers.
            </p>
            <button
              onClick={() => setShowNewCourse(true)}
              className="px-5 py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 text-white text-sm font-semibold"
            >
              + Create Course Syllabus
            </button>
            <button
              onClick={handleLoadSampleDemo}
              disabled={creatingCourse}
              className="ml-3 px-5 py-2.5 rounded-xl bg-emerald-600/20 hover:bg-emerald-600/40 text-emerald-300 border border-emerald-500/30 text-sm font-semibold"
            >
              {creatingCourse ? 'Loading...' : 'Load Sample CS301 Demo'}
            </button>
          </div>
        )}

        {courseDetails && (
          <>
            {/* Top Grid: Syllabus Coverage & Upload Faculty Slides */}
            <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
              <div className="lg:col-span-7 bg-slate-900/40 border border-slate-800 rounded-2xl p-6">
                <div className="flex items-center justify-between gap-4 mb-4">
                  <h2 className="text-xl font-bold text-white flex items-center gap-2">
                    <Layers className="w-5 h-5 text-sky-400" />
                    Syllabus-to-Lecture Coverage
                  </h2>
                  <span className="text-sm font-bold px-3 py-1 rounded-full bg-indigo-500/20 text-indigo-300 border border-indigo-500/30">
                    {courseDetails.coveragePct}% Covered ({courseDetails.coveredUnits}/{courseDetails.totalUnits} Units)
                  </span>
                </div>
                <div className="w-full h-2 bg-slate-800 rounded-full overflow-hidden mb-5">
                  <div className="h-full bg-emerald-500 transition-all" style={{ width: `${courseDetails.coveragePct}%` }} />
                </div>
                <div className="space-y-2.5 max-h-72 overflow-y-auto pr-1">
                  {(courseDetails.units || []).map((u: any) => {
                    const covered = u.coveredBy && u.coveredBy.length > 0;
                    return (
                      <div key={u.id} className="bg-slate-950 border border-slate-800 rounded-xl p-3.5">
                        <div className="flex items-start justify-between gap-3">
                          <div>
                            <div className="text-sm font-semibold text-white flex items-center gap-2">
                              <span className="text-[11px] px-2 py-0.5 rounded bg-emerald-500/15 text-emerald-300 border border-emerald-500/25 font-bold">
                                {u.coCode || `CO${u.unitNumber}`}
                              </span>
                              <span>Unit {u.unitNumber}: {u.title}</span>
                            </div>
                            {covered && (
                              <div className="flex flex-wrap gap-1.5 mt-2">
                                {u.coveredBy.map((cb: any, idx: number) => (
                                  <span key={idx} className="text-[11px] px-2 py-0.5 rounded bg-slate-900 text-indigo-300 border border-slate-800">
                                    {cb.section}: {cb.fileName} (p.{cb.pageNumber})
                                  </span>
                                ))}
                              </div>
                            )}
                          </div>
                          {covered ? (
                            <span className="shrink-0 inline-flex items-center gap-1 text-xs font-semibold text-emerald-400">
                              <CheckCircle2 className="w-3.5 h-3.5" /> Covered
                            </span>
                          ) : (
                            <span className="shrink-0 inline-flex items-center gap-1 text-xs font-semibold text-amber-400">
                              <AlertTriangle className="w-3.5 h-3.5" /> Uncovered
                            </span>
                          )}
                        </div>
                      </div>
                    );
                  })}
                </div>
              </div>

              <div className="lg:col-span-5 bg-slate-900/40 border border-slate-800 rounded-2xl p-6 flex flex-col justify-between">
                <div>
                  <h2 className="text-xl font-bold text-white flex items-center gap-2 mb-2">
                    <UploadCloud className="w-5 h-5 text-indigo-400" />
                    Upload Faculty Slides / Notes
                  </h2>
                  <p className="text-xs text-slate-400 mb-4">
                    Upload Section A and Section B PPTX/PDF lecture materials to map syllabus coverage and run cross-section NLI consistency checks.
                  </p>
                  <form onSubmit={handleUploadMaterial} className="space-y-4">
                    <div>
                      <label className="block text-xs font-semibold text-slate-400 mb-1">Teaching Section</label>
                      <select
                        value={sectionLabel}
                        onChange={(e) => setSectionLabel(e.target.value)}
                        className="w-full bg-slate-950 border border-slate-800 rounded-xl px-3 py-2.5 text-sm text-white"
                      >
                        <option value="Section A">Section A</option>
                        <option value="Section B">Section B</option>
                        <option value="Section C">Section C</option>
                      </select>
                    </div>
                    <div>
                      <label className="block text-xs font-semibold text-slate-400 mb-1">Slides / Notes (PPTX, PDF, DOCX, TXT)</label>
                      <input
                        type="file"
                        ref={materialFileRef}
                        accept=".pptx,.pdf,.docx,.txt"
                        required
                        className="w-full bg-slate-950 border border-slate-800 rounded-xl px-3 py-2.5 text-sm text-slate-300 file:mr-3 file:py-1.5 file:px-3 file:rounded-lg file:border-0 file:bg-indigo-500/20 file:text-indigo-300"
                      />
                    </div>
                    <button
                      type="submit"
                      disabled={uploadingMaterial}
                      className="w-full py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 disabled:bg-indigo-600/50 text-white text-sm font-semibold transition-colors"
                    >
                      {uploadingMaterial ? 'Indexing Slides...' : 'Upload & Map to Syllabus'}
                    </button>
                  </form>
                  {courseDetails.materials?.length > 0 && (
                    <div className="mt-4 pt-4 border-t border-slate-800 space-y-1.5">
                      <div className="text-xs font-semibold text-slate-400">Uploaded Faculty Materials</div>
                      {courseDetails.materials.map((m: any, idx: number) => (
                        <div key={idx} className="flex items-center justify-between text-xs text-slate-300 bg-slate-950 px-3 py-1.5 rounded-lg border border-slate-800">
                          <span className="truncate">{m.section} • {m.fileName}</span>
                          <div className="flex items-center gap-2 shrink-0 ml-2">
                            <span className="text-slate-500">{m.slideCount} slides/pages</span>
                            <button
                              onClick={() => handleDeleteMaterial(m.fileName, m.section)}
                              disabled={loading}
                              title="Remove material"
                              className="p-1 rounded text-slate-400 hover:text-rose-400 hover:bg-slate-800 transition-colors disabled:opacity-50"
                            >
                              <Trash className="w-3.5 h-3.5" />
                            </button>
                          </div>
                        </div>
                      ))}
                    </div>
                  )}
                </div>
              </div>
            </div>

            {/* Confidential Question Paper & Rubric Auditor */}
            <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-6 space-y-5">
              <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                <div>
                  <h2 className="text-xl font-bold text-white flex items-center gap-2">
                    <FileCheck2 className="w-5 h-5 text-emerald-400" />
                    Confidential Question Paper & Rubric Auditor
                  </h2>
                  <p className="text-xs text-slate-400 mt-1">
                    Checks every question for Out-of-Syllabus leaks, Bloom's Taxonomy balance, unit-wise marks, and generates a Cited Answer Key.
                  </p>
                </div>
                {auditResult && (
                  <div className="flex gap-2">
                    <button
                      onClick={exportAuditMarkdown}
                      className="inline-flex items-center gap-1.5 px-4 py-2 rounded-xl bg-emerald-600/20 hover:bg-emerald-600/40 text-emerald-300 border border-emerald-500/30 text-xs font-semibold"
                    >
                      <Download className="w-4 h-4" /> Export Audit (.md)
                    </button>
                    <button
                      onClick={() => window.print()}
                      className="inline-flex items-center gap-1.5 px-4 py-2 rounded-xl bg-slate-800 hover:bg-slate-700 text-slate-200 border border-slate-700 text-xs font-semibold"
                    >
                      <Printer className="w-4 h-4" /> Print Report
                    </button>
                  </div>
                )}
              </div>

              <form onSubmit={handleAuditExam} className="grid grid-cols-1 md:grid-cols-12 gap-4">
                <textarea
                  value={examText}
                  onChange={(e) => setExamText(e.target.value)}
                  placeholder={"Paste draft questions (or upload PDF/DOCX):\nQ1. Explain process state transitions with a neat diagram. [5 Marks]\nQ2. Apply Banker's Algorithm to determine whether the system is in a safe state. [10 Marks]\nQ3. Design a neural network backpropagation loop in PyTorch. [10 Marks]"}
                  className="md:col-span-8 bg-slate-950 border border-slate-800 rounded-xl px-4 py-3 text-sm text-slate-200 h-28 focus:outline-none focus:border-indigo-500"
                />
                <div className="md:col-span-4 flex flex-col justify-between bg-slate-950 border border-slate-800 rounded-xl p-4 gap-3">
                  <div>
                    <label className="block text-xs font-semibold text-slate-400 mb-1.5">Or Upload Draft Paper (PDF/DOCX/TXT)</label>
                    <input
                      type="file"
                      ref={examFileRef}
                      accept=".pdf,.docx,.txt"
                      className="w-full text-xs text-slate-300 file:mr-2 file:py-1.5 file:px-3 file:rounded-lg file:border-0 file:bg-indigo-500/20 file:text-indigo-300"
                    />
                  </div>
                  <div className="flex items-center justify-between gap-2 text-xs">
                    <label className="text-slate-400 font-semibold">Min Higher-Order % (Apply+):</label>
                    <input
                      type="number"
                      min={0}
                      max={100}
                      value={minHotPct}
                      onChange={(e) => setMinHotPct(Number(e.target.value))}
                      className="w-16 bg-slate-900 border border-slate-700 rounded-lg px-2 py-1 text-center text-white"
                    />
                  </div>
                  <button
                    type="submit"
                    disabled={auditing}
                    className="w-full py-2.5 rounded-xl bg-emerald-600 hover:bg-emerald-500 disabled:bg-emerald-600/50 text-white text-sm font-semibold transition-colors"
                  >
                    {auditing ? 'Auditing Paper Offline...' : 'Run Confidential Audit'}
                  </button>
                </div>
              </form>

              {auditResult && (
                <div className="space-y-5 pt-2">
                  {/* Blueprint Governance Verdict */}
                  <div className={`rounded-xl p-4 border ${
                    auditResult.summary.blueprintStatus === 'PASS'
                      ? 'bg-emerald-500/10 border-emerald-500/30'
                      : 'bg-rose-500/10 border-rose-500/30'
                  }`}>
                    <div className="flex flex-wrap items-center justify-between gap-2 mb-2">
                      <span className="font-bold text-white text-sm flex items-center gap-2">
                        {auditResult.summary.blueprintStatus === 'PASS' ? (
                          <CheckCircle2 className="w-4 h-4 text-emerald-400" />
                        ) : (
                          <AlertTriangle className="w-4 h-4 text-rose-400" />
                        )}
                        OBE Blueprint Verdict: {auditResult.summary.blueprintStatus === 'PASS' ? 'APPROVED' : 'NEEDS REVISION'}
                      </span>
                      <span className="text-xs font-semibold text-slate-300">
                        Higher-Order Thinking (Apply+): <strong>{auditResult.summary.hotPct}%</strong> (Target: {auditResult.summary.targetHotPct}%)
                      </span>
                    </div>
                    {auditResult.summary.blueprintWarnings?.length > 0 ? (
                      <ul className="list-disc list-inside text-xs text-rose-200 space-y-1">
                        {auditResult.summary.blueprintWarnings.map((w: string, idx: number) => (
                          <li key={idx}>{w}</li>
                        ))}
                      </ul>
                    ) : (
                      <p className="text-xs text-emerald-200">
                        All Course Outcomes covered, Higher-Order Thinking meets target, and 0 out-of-syllabus questions found.
                      </p>
                    )}
                  </div>

                  {/* Audit KPIs */}
                  <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
                    <div className="bg-slate-950 border border-slate-800 rounded-xl p-4">
                      <div className="text-xs text-slate-400">Syllabus Alignment</div>
                      <div className="text-2xl font-bold text-indigo-400">{auditResult.summary.syllabusAlignmentPct}%</div>
                    </div>
                    <div className="bg-slate-950 border border-emerald-500/20 rounded-xl p-4">
                      <div className="text-xs text-emerald-400">In-Syllabus Questions</div>
                      <div className="text-2xl font-bold text-white">{auditResult.summary.inSyllabusCount}</div>
                    </div>
                    <div className="bg-slate-950 border border-rose-500/20 rounded-xl p-4">
                      <div className="text-xs text-rose-400">Out-of-Syllabus Alerts</div>
                      <div className="text-2xl font-bold text-white">{auditResult.summary.outOfSyllabusCount}</div>
                    </div>
                    <div className="bg-slate-950 border border-slate-800 rounded-xl p-4">
                      <div className="text-xs text-slate-400">Total Marks Audited</div>
                      <div className="text-2xl font-bold text-white">{auditResult.summary.totalMarks}M</div>
                    </div>
                  </div>

                  {/* Bloom's, CO & Unit Distribution */}
                  <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
                    <div className="bg-slate-950 border border-slate-800 rounded-xl p-4">
                      <div className="text-xs font-semibold uppercase text-slate-400 mb-2">Course Outcomes (CO1–CO5)</div>
                      <div className="flex flex-wrap gap-2">
                        {Object.entries(auditResult.summary.coMarks || {}).map(([co, marks]: any) => (
                          <span key={co} className="text-xs px-2.5 py-1 rounded-lg bg-emerald-500/15 border border-emerald-500/30 text-emerald-300">
                            {co}: <strong>{marks}M</strong>
                          </span>
                        ))}
                        {Object.keys(auditResult.summary.coMarks || {}).length === 0 && (
                          <span className="text-xs text-slate-500">No COs mapped</span>
                        )}
                      </div>
                    </div>
                    <div className="bg-slate-950 border border-slate-800 rounded-xl p-4">
                      <div className="text-xs font-semibold uppercase text-slate-400 mb-2">Bloom's Taxonomy Balance</div>
                      <div className="flex flex-wrap gap-2">
                        {Object.entries(auditResult.summary.bloomDistribution || {}).map(([lvl, cnt]: any) => (
                          <span key={lvl} className="text-xs px-2.5 py-1 rounded-lg bg-slate-900 border border-slate-800 text-slate-300">
                            {lvl}: <strong className="text-white">{cnt}</strong>
                          </span>
                        ))}
                      </div>
                    </div>
                    <div className="bg-slate-950 border border-slate-800 rounded-xl p-4">
                      <div className="text-xs font-semibold uppercase text-slate-400 mb-2">Unit-Wise Mark Distribution</div>
                      <div className="flex flex-wrap gap-2">
                        {Object.entries(auditResult.summary.unitMarks || {}).map(([unit, marks]: any) => (
                          <span key={unit} className="text-xs px-2.5 py-1 rounded-lg bg-slate-900 border border-slate-800 text-slate-300">
                            {unit}: <strong className="text-indigo-300">{marks}M</strong>
                          </span>
                        ))}
                      </div>
                    </div>
                  </div>

                  {/* Audited Questions + Cited Answer Key */}
                  <div className="space-y-3">
                    {(auditResult.questions || []).map((q: any) => (
                      <div
                        key={q.questionNumber}
                        className={`bg-slate-950 border rounded-xl p-4 ${
                          q.status === 'OUT_OF_SYLLABUS' ? 'border-rose-500/40' : 'border-slate-800'
                        }`}
                      >
                        <div className="flex flex-wrap items-center justify-between gap-2 mb-2">
                          <span className="font-bold text-white text-sm">Question {q.questionNumber}</span>
                          <div className="flex flex-wrap gap-1.5 text-xs">
                            <span className="px-2 py-0.5 rounded bg-slate-900 text-slate-300 border border-slate-700">{q.marks} Marks</span>
                            <span className="px-2 py-0.5 rounded bg-indigo-500/15 text-indigo-300 border border-indigo-500/30">Bloom: {q.bloomLevel}</span>
                            {q.status === 'IN_SYLLABUS' ? (
                              <span className="px-2 py-0.5 rounded bg-emerald-500/15 text-emerald-300 border border-emerald-500/30">
                                {q.coCode || `CO${q.unitNumber}`} • Unit {q.unitNumber} (sim {q.unitSimilarity})
                              </span>
                            ) : (
                              <span className="px-2 py-0.5 rounded bg-rose-500/20 text-rose-300 border border-rose-500/40 font-semibold">
                                OUT OF SYLLABUS (sim {q.unitSimilarity})
                              </span>
                            )}
                          </div>
                        </div>
                        <p className="text-sm text-slate-200 mb-3">{q.question}</p>
                        {q.citations?.length > 0 && (
                          <div className="space-y-1.5 pt-2 border-t border-slate-800/70">
                            <div className="text-[11px] font-semibold uppercase text-emerald-400">Cited Answer Key Source:</div>
                            {q.citations.map((c: any, idx: number) => (
                              <div key={idx} className="text-xs text-slate-400 bg-slate-900/60 rounded-lg p-2.5">
                                <span className="text-indigo-300 font-semibold">{c.fileName} ({c.section} • Slide/Page {c.pageNumber}):</span>{' '}
                                {c.answerExcerpt}...
                              </div>
                            ))}
                          </div>
                        )}
                      </div>
                    ))}
                  </div>
                </div>
              )}
            </div>

            {/* Multi-Section Faculty Slide Consistency Check */}
            <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-6">
              <h2 className="text-xl font-bold text-white flex items-center gap-2 mb-4">
                <ShieldAlert className="w-5 h-5 text-amber-400" />
                Multi-Section Faculty Slide Consistency ({(courseDetails.sectionConsistency || []).length})
              </h2>
              {(courseDetails.sectionConsistency || []).length === 0 ? (
                <p className="text-sm text-slate-400 bg-slate-950 border border-slate-800 rounded-xl p-4">
                  No cross-section inconsistencies detected. Upload slides from both Section A and Section B covering the same syllabus units to audit them with DeBERTa-v3 NLI.
                </p>
              ) : (
                <div className="space-y-3">
                  {courseDetails.sectionConsistency.map((sc: any, idx: number) => (
                    <div key={idx} className="bg-slate-950 border border-amber-500/25 rounded-xl p-4">
                      <div className="flex flex-wrap items-center justify-between gap-2 mb-3">
                        <span className="font-bold text-white text-sm">Unit: {sc.unitTitle}</span>
                        <div className="flex gap-2 text-xs">
                          <span className="px-2.5 py-0.5 rounded bg-slate-900 text-slate-300 border border-slate-700">
                            Cosine Sim: {sc.similarity}
                          </span>
                          <span className={`px-2.5 py-0.5 rounded font-semibold border ${
                            sc.nliLabel === 'CONTRADICTION'
                              ? 'bg-rose-500/20 text-rose-300 border-rose-500/30'
                              : 'bg-sky-500/20 text-sky-300 border-sky-500/30'
                          }`}>
                            DeBERTa NLI: {sc.nliLabel} ({Math.round((sc.nliConfidence || 0) * 100)}%)
                          </span>
                        </div>
                      </div>
                      <div className="grid grid-cols-1 md:grid-cols-2 gap-3 text-xs">
                        <div className="bg-slate-900/60 border border-slate-800 rounded-lg p-3">
                          <div className="font-semibold text-indigo-300 mb-1">{sc.sectionA} • {sc.fileA} (p.{sc.pageA})</div>
                          <p className="text-slate-300">{sc.snippetA}...</p>
                        </div>
                        <div className="bg-slate-900/60 border border-slate-800 rounded-lg p-3">
                          <div className="font-semibold text-indigo-300 mb-1">{sc.sectionB} • {sc.fileB} (p.{sc.pageB})</div>
                          <p className="text-slate-300">{sc.snippetB}...</p>
                        </div>
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>
          </>
        )}
      </div>
    </div>
  );
}
