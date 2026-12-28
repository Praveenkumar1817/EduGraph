import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import axios from 'axios';
import { Layers, UploadCloud, BookOpen, Trash, Sparkles, CheckCircle2 } from 'lucide-react';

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

  const loadCurricula = async (preferredId?: string) => {
    try {
      const res = await axios.get('/api/curriculum');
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
    } catch (err) {
      console.error(err);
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
    }
  };

  const handleImport = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!syllabusText.trim() && !file) return;
    setImporting(true);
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
      alert('Failed to import semester syllabus.');
    } finally {
      setImporting(false);
    }
  };

  const handleDelete = async (id: string) => {
    if (!window.confirm('Delete this imported semester curriculum?')) return;
    try {
      await axios.delete(`/api/curriculum/${id}`);
      setSelectedId('');
      setDetails(null);
      loadCurricula();
    } catch (err) {
      console.error(err);
    }
  };

  return (
    <div className="p-6 md:p-8 h-full overflow-y-auto bg-slate-950 text-slate-200">
      <div className="max-w-7xl mx-auto space-y-6">
        <div className="flex flex-col md:flex-row justify-between items-start md:items-center gap-4 border-b border-slate-800 pb-5">
          <div>
            <h1 className="text-2xl md:text-3xl font-bold text-white flex items-center gap-2.5">
              <Layers className="w-7 h-7 text-indigo-400" />
              Curriculum Intelligence Engine
            </h1>
            <p className="text-sm text-slate-400 mt-1">
              Import an entire semester syllabus to auto-organize Subjects, Topics, Course Outcomes (CO1–CO5), Prerequisites, Resources, and Assessments.
            </p>
          </div>
          {curricula.length > 0 && (
            <div className="flex items-center gap-2">
              <select
                value={selectedId}
                onChange={(e) => handleSelect(e.target.value)}
                className="bg-slate-900 border border-slate-700 rounded-xl px-3 py-2 text-sm text-white focus:outline-none focus:border-indigo-500"
              >
                {curricula.map((c: any) => (
                  <option key={c.id} value={c.id}>
                    {c.name} ({c.subjectCount} subjects)
                  </option>
                ))}
              </select>
              {selectedId && (
                <button
                  onClick={() => handleDelete(selectedId)}
                  className="p-2 rounded-xl bg-slate-900 border border-slate-700 text-slate-400 hover:text-rose-400"
                  title="Delete curriculum"
                >
                  <Trash className="w-4 h-4" />
                </button>
              )}
            </div>
          )}
        </div>

        <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
          {/* Import Panel */}
          <form onSubmit={handleImport} className="lg:col-span-4 bg-slate-900/50 border border-slate-800 rounded-2xl p-6 space-y-4 h-fit">
            <div className="flex items-center justify-between">
              <h2 className="text-lg font-bold text-white flex items-center gap-2">
                <UploadCloud className="w-5 h-5 text-indigo-400" /> Import Semester
              </h2>
              <button
                type="button"
                onClick={() => setSyllabusText(SAMPLE_SEMESTER)}
                className="text-xs px-2.5 py-1 rounded-lg bg-indigo-500/15 text-indigo-300 border border-indigo-500/30 hover:bg-indigo-500/25"
              >
                Load Sample
              </button>
            </div>
            <div>
              <label className="block text-xs text-slate-400 mb-1">Semester Name</label>
              <input
                type="text"
                value={semesterName}
                onChange={(e) => setSemesterName(e.target.value)}
                className="w-full bg-slate-950 border border-slate-800 rounded-xl px-3 py-2 text-sm text-white focus:outline-none focus:border-indigo-500"
              />
            </div>
            <div>
              <label className="block text-xs text-slate-400 mb-1">Upload Syllabus (.pdf / .docx / .txt)</label>
              <input
                type="file"
                accept=".pdf,.docx,.txt"
                onChange={(e) => setFile(e.target.files?.[0] || null)}
                className="w-full text-xs text-slate-400 file:mr-3 file:py-1.5 file:px-3 file:rounded-lg file:border-0 file:bg-slate-800 file:text-slate-200 hover:file:bg-slate-700"
              />
            </div>
            <div>
              <label className="block text-xs text-slate-400 mb-1">Or Paste Multi-Subject Syllabus</label>
              <textarea
                rows={9}
                value={syllabusText}
                onChange={(e) => setSyllabusText(e.target.value)}
                placeholder="Subject: CS3401 Operating Systems&#10;Unit 1: Process Scheduling (CO1)..."
                className="w-full bg-slate-950 border border-slate-800 rounded-xl px-3 py-2 text-xs text-slate-200 focus:outline-none focus:border-indigo-500"
              />
            </div>
            <button
              type="submit"
              disabled={importing}
              className="w-full py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 disabled:bg-indigo-600/50 text-white text-sm font-semibold flex items-center justify-center gap-2"
            >
              <Sparkles className="w-4 h-4" />
              {importing ? 'Organizing Graph...' : 'Import & Organize Curriculum'}
            </button>
          </form>

          {/* Organized Curriculum View */}
          <div className="lg:col-span-8 space-y-4">
            {!details || !details.subjects?.length ? (
              <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-10 text-center text-slate-400 text-sm">
                Import a semester syllabus on the left (or click <strong className="text-indigo-300">Load Sample</strong>) to automatically organize subjects, topics, COs, prerequisites, and linked resources.
              </div>
            ) : (
              details.subjects.map((sub: any) => (
                <div key={sub.id} className="bg-slate-900/50 border border-slate-800 rounded-2xl p-6 space-y-4">
                  <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-800 pb-3">
                    <div>
                      <span className="text-xs font-mono px-2 py-0.5 rounded bg-indigo-500/20 text-indigo-300 border border-indigo-500/30 mr-2">
                        {sub.code}
                      </span>
                      <span className="text-lg font-bold text-white">{sub.title}</span>
                    </div>
                    <div className="flex flex-wrap gap-1">
                      {(sub.courseOutcomes || []).map((co: string) => (
                        <span key={co} className="text-[11px] px-2 py-0.5 rounded-full bg-emerald-500/15 text-emerald-300 border border-emerald-500/30">
                          {co}
                        </span>
                      ))}
                    </div>
                  </div>

                  <div className="space-y-2.5">
                    {(sub.topics || []).map((top: any) => (
                      <div key={top.id} className="bg-slate-950 border border-slate-800 rounded-xl p-3.5 flex flex-col sm:flex-row sm:items-center justify-between gap-2">
                        <div>
                          <div className="text-sm font-semibold text-white flex items-center gap-2">
                            <span className="text-xs text-slate-500">#{top.orderIndex}</span>
                            {top.title}
                            <span className="text-[10px] px-1.5 py-0.5 rounded bg-slate-800 text-indigo-300">{top.coCode}</span>
                          </div>
                          <div className="flex flex-wrap gap-1.5 mt-1.5">
                            {(top.concepts || []).map((c: any) => (
                              <span key={c.id} className="inline-flex items-center gap-1 text-xs px-2 py-0.5 rounded bg-indigo-500/10 text-indigo-300 border border-indigo-500/20">
                                {c.masteryStatus === 'MASTERED' && <CheckCircle2 className="w-3 h-3 text-emerald-400" />}
                                {c.name}
                                {(c.resources || []).map((r: any) => (
                                  <Link key={r.id} to={`/resources/${r.id}`} className="underline text-emerald-300 ml-1">
                                    [{r.title}]
                                  </Link>
                                ))}
                              </span>
                            ))}
                          </div>
                        </div>
                      </div>
                    ))}
                  </div>

                  {sub.assessments?.length > 0 && (
                    <div className="pt-2 border-t border-slate-800/70 flex flex-wrap items-center gap-2 text-xs text-slate-400">
                      <BookOpen className="w-3.5 h-3.5 text-amber-400" />
                      <span className="font-semibold text-slate-300">Assessments:</span>
                      {sub.assessments.map((a: string, i: number) => (
                        <span key={i} className="px-2 py-0.5 rounded bg-slate-950 border border-slate-800">{a}</span>
                      ))}
                    </div>
                  )}
                </div>
              ))
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
