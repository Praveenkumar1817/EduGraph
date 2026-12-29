import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import axios from 'axios';
import LearningOutlook from '../components/LearningOutlook';
import {
  BookOpen,
  Sparkles,
  CheckCircle2,
  AlertTriangle,
  HelpCircle,
  Search,
  RotateCw,
  ChevronLeft,
  ChevronRight,
  GitCompare,
  Compass,
  Award,
  FileText
} from 'lucide-react';

export default function StudentHub() {
  const [activeTab, setActiveTab] = useState<'flashcards' | 'compare' | 'ask'>('flashcards');

  // Shared library & readiness data
  const [resources, setResources] = useState<any[]>([]);
  const [readiness, setReadiness] = useState<any[]>([]);
  const [recommendations, setRecommendations] = useState<any[]>([]);

  // Flashcards & Quiz state
  const [selectedTopic, setSelectedTopic] = useState<string>('ALL');
  const [flashcards, setFlashcards] = useState<any[]>([]);
  const [quizQuestions, setQuizQuestions] = useState<any[]>([]);
  const [studyMode, setStudyMode] = useState<'cards' | 'quiz'>('cards');
  const [cardIndex, setCardIndex] = useState(0);
  const [flipped, setFlipped] = useState(false);

  const [quizIndex, setQuizIndex] = useState(0);
  const [selectedOption, setSelectedOption] = useState<string | null>(null);
  const [quizScore, setQuizScore] = useState(0);
  const [quizAnswered, setQuizAnswered] = useState(0);
  const [quizFinished, setQuizFinished] = useState(false);

  // Check My Notes state
  const [refId, setRefId] = useState('');
  const [notesId, setNotesId] = useState('');
  const [comparing, setComparing] = useState(false);
  const [compareResult, setCompareResult] = useState<any>(null);

  // Ask Your Notes state
  const [question, setQuestion] = useState('');
  const [askTopic, setAskTopic] = useState('ALL');
  const [searching, setSearching] = useState(false);
  const [searchResult, setSearchResult] = useState<any>(null);
  const [topGaps, setTopGaps] = useState<any[]>([]);
  const [outlookVersion, setOutlookVersion] = useState(0);

  const loadBase = async () => {
    try {
      const [resList, recData, diagData] = await Promise.all([
        axios.get('/api/resources'),
        axios.get('/api/learning/behavior-recommendations'),
        axios.get('/api/learning/diagnose')
      ]);
      const list = resList.data || [];
      setResources(list);
      setReadiness(recData.data?.topicReadiness || []);
      setRecommendations(recData.data?.recommendations || []);
      setTopGaps(diagData.data || []);
      if (list.length >= 2 && !refId && !notesId) {
        setRefId(list[0].id);
        setNotesId(list[1].id);
      }
    } catch (err) {
      console.error(err);
    }
  };

  const loadDeck = async (topic: string) => {
    try {
      const res = await axios.get('/api/learning/flashcards', {
        params: topic === 'ALL' ? {} : { topic }
      });
      setFlashcards(res.data?.flashcards || []);
      setQuizQuestions(res.data?.quiz || []);
      setCardIndex(0);
      setFlipped(false);
      setQuizIndex(0);
      setSelectedOption(null);
      setQuizScore(0);
      setQuizAnswered(0);
      setQuizFinished(false);
    } catch (err) {
      console.error(err);
    }
  };

  useEffect(() => {
    loadBase();
  }, []);

  useEffect(() => {
    loadDeck(selectedTopic);
  }, [selectedTopic]);

  const handleMarkCard = async (card: any, actionType: 'MARK_MASTERED' | 'MARK_NEEDS_REVIEW') => {
    try {
      await axios.post('/api/learning/behavior', {
        actionType,
        targetId: card.id,
        targetName: card.front
      });
      loadBase();
      setOutlookVersion((v) => v + 1);
      if (cardIndex < flashcards.length - 1) {
        setCardIndex(cardIndex + 1);
        setFlipped(false);
      }
    } catch (err) {
      console.error(err);
    }
  };

  const handleSelectQuizOption = (opt: string) => {
    if (selectedOption !== null) return;
    const currentQ = quizQuestions[quizIndex];
    setSelectedOption(opt);
    setQuizAnswered(quizAnswered + 1);
    if (opt === currentQ.answer) {
      setQuizScore(quizScore + 1);
      axios.post('/api/learning/behavior', {
        actionType: 'MARK_MASTERED',
        targetId: currentQ.conceptId,
        targetName: currentQ.answer
      }).then(() => setOutlookVersion((v) => v + 1)).catch(() => {});
    } else {
      axios.post('/api/learning/behavior', {
        actionType: 'MARK_NEEDS_REVIEW',
        targetId: currentQ.conceptId,
        targetName: currentQ.answer
      }).then(() => setOutlookVersion((v) => v + 1)).catch(() => {});
    }
  };

  const handleCompareNotes = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!refId || !notesId || refId === notesId) {
      alert('Please select two different materials to compare.');
      return;
    }
    setComparing(true);
    try {
      const res = await axios.post('/api/learning/compare-notes', { referenceId: refId, notesId });
      setCompareResult(res.data);
    } catch (err) {
      console.error(err);
      alert('Failed to compare notes.');
    } finally {
      setComparing(false);
    }
  };

  const runAskQuery = async (qText: string) => {
    const trimmed = qText.trim();
    if (!trimmed) return;
    setQuestion(trimmed);
    setSearching(true);
    try {
      const res = await axios.get('/api/learning/search', {
        params: { q: trimmed, topic: askTopic !== 'ALL' ? askTopic : undefined }
      });
      setSearchResult(res.data);
    } catch (err) {
      console.error(err);
    } finally {
      setSearching(false);
    }
  };

  const handleAsk = async (e: React.FormEvent) => {
    e.preventDefault();
    runAskQuery(question);
  };

  const highlightText = (text: string, q: string) => {
    const tokens = (q || '')
      .toLowerCase()
      .split(/[^a-z0-9]+/)
      .filter((t) => t.length >= 3);
    if (!tokens.length) return text;
    const regex = new RegExp(`(${tokens.map((t) => t.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|')})`, 'gi');
    return text.split(regex).map((part, i) =>
      tokens.includes(part.toLowerCase()) ? (
        <mark key={i} className="bg-indigo-500/30 text-indigo-100 rounded px-0.5">{part}</mark>
      ) : (
        part
      )
    );
  };

  const topics = Array.from(new Set(resources.map((r: any) => r.topic || 'General'))).sort();
  const avgReadiness =
    readiness.length > 0
      ? Math.round(readiness.reduce((acc, r) => acc + (r.readinessPct || 0), 0) / readiness.length)
      : 0;

  const currentCard = flashcards[cardIndex];
  const currentQuiz = quizQuestions[quizIndex];

  return (
    <div className="p-6 md:p-8 h-full overflow-y-auto bg-slate-950 text-slate-200">
      <div className="max-w-6xl mx-auto space-y-7">
        {/* Clean Welcome Banner */}
        <div className="flex flex-col md:flex-row justify-between items-start md:items-center gap-4 bg-gradient-to-br from-indigo-950/50 via-slate-900 to-slate-900 border border-slate-800 rounded-2xl p-6">
          <div>
            <h1 className="text-2xl md:text-3xl font-bold text-white tracking-tight">
              Your Study Workspace
            </h1>
            <p className="text-sm text-slate-400 mt-1">
              Practice flashcards & quizzes from your notes, check what your notes missed, and find answers with exact page citations.
            </p>
          </div>
          <div className="flex gap-3">
            <div className="bg-slate-950/80 border border-slate-800 rounded-xl px-4 py-2.5 text-center">
              <div className="text-lg font-bold text-white">{resources.length}</div>
              <div className="text-[11px] text-slate-400">Materials</div>
            </div>
            <div className="bg-slate-950/80 border border-slate-800 rounded-xl px-4 py-2.5 text-center">
              <div className="text-lg font-bold text-indigo-400">{topics.length}</div>
              <div className="text-[11px] text-slate-400">Subjects</div>
            </div>
            <div className="bg-slate-950/80 border border-slate-800 rounded-xl px-4 py-2.5 text-center">
              <div className="text-lg font-bold text-emerald-400">{avgReadiness}%</div>
              <div className="text-[11px] text-slate-400">Readiness</div>
            </div>
            <Link
              to="/resources"
              className="flex items-center gap-1.5 bg-indigo-600 hover:bg-indigo-500 text-white px-4 py-2.5 rounded-xl text-xs font-semibold transition-all shadow-lg shadow-indigo-500/20"
            >
              + Add Material
            </Link>
          </div>
        </div>

        <LearningOutlook version={outlookVersion} recommendations={recommendations} />

        {/* Clean 3-Tab Switcher */}
        <div className="flex flex-wrap gap-2 bg-slate-900/60 p-1.5 rounded-xl border border-slate-800 w-fit">
          <button
            onClick={() => setActiveTab('flashcards')}
            className={`flex items-center gap-2 px-4 py-2 rounded-lg text-sm font-semibold transition-all ${
              activeTab === 'flashcards' ? 'bg-indigo-600 text-white shadow' : 'text-slate-400 hover:text-white'
            }`}
          >
            <Award className="w-4 h-4" /> Flashcards & Quiz
          </button>
          <button
            onClick={() => setActiveTab('compare')}
            className={`flex items-center gap-2 px-4 py-2 rounded-lg text-sm font-semibold transition-all ${
              activeTab === 'compare' ? 'bg-indigo-600 text-white shadow' : 'text-slate-400 hover:text-white'
            }`}
          >
            <GitCompare className="w-4 h-4" /> Check My Notes
          </button>
          <button
            onClick={() => setActiveTab('ask')}
            className={`flex items-center gap-2 px-4 py-2 rounded-lg text-sm font-semibold transition-all ${
              activeTab === 'ask' ? 'bg-indigo-600 text-white shadow' : 'text-slate-400 hover:text-white'
            }`}
          >
            <Search className="w-4 h-4" /> Ask Notes & Study Next
          </button>
        </div>

        {/* TAB 1: FLASHCARDS & QUIZ */}
        {activeTab === 'flashcards' && (
          <div className="space-y-5">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-2">
                <span className="text-xs font-semibold text-slate-400">Subject:</span>
                <select
                  value={selectedTopic}
                  onChange={(e) => setSelectedTopic(e.target.value)}
                  className="bg-slate-900 border border-slate-800 rounded-xl px-3 py-2 text-sm text-white focus:outline-none focus:border-indigo-500"
                >
                  <option value="ALL">All Subjects</option>
                  {topics.map((t: string) => (
                    <option key={t} value={t}>{t}</option>
                  ))}
                </select>
              </div>
              <div className="flex gap-1.5 bg-slate-900 p-1 rounded-xl border border-slate-800">
                <button
                  onClick={() => setStudyMode('cards')}
                  className={`px-3.5 py-1.5 rounded-lg text-xs font-semibold ${studyMode === 'cards' ? 'bg-indigo-600 text-white' : 'text-slate-400 hover:text-white'}`}
                >
                  Flashcards ({flashcards.length})
                </button>
                <button
                  onClick={() => setStudyMode('quiz')}
                  className={`px-3.5 py-1.5 rounded-lg text-xs font-semibold ${studyMode === 'quiz' ? 'bg-indigo-600 text-white' : 'text-slate-400 hover:text-white'}`}
                >
                  Practice Quiz ({quizQuestions.length})
                </button>
              </div>
            </div>

            {flashcards.length === 0 ? (
              <div className="bg-slate-900/40 border border-slate-800 rounded-2xl p-10 text-center">
                <BookOpen className="w-10 h-10 text-indigo-400 mx-auto mb-3" />
                <p className="text-slate-300 font-medium">No study cards yet for this subject.</p>
                <Link to="/resources" className="inline-block mt-4 px-5 py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 text-white text-sm font-semibold">
                  Upload Notes or PDFs
                </Link>
              </div>
            ) : studyMode === 'cards' && currentCard ? (
              <div className="max-w-2xl mx-auto space-y-4">
                <div className="w-full h-1.5 bg-slate-800 rounded-full overflow-hidden">
                  <div
                    className="h-full bg-indigo-500 transition-all duration-300"
                    style={{ width: `${Math.round(((cardIndex + 1) / flashcards.length) * 100)}%` }}
                  />
                </div>
                <div
                  onClick={() => setFlipped(!flipped)}
                  className="cursor-pointer min-h-[260px] bg-slate-900/80 border border-slate-700/80 hover:border-indigo-500/60 rounded-2xl p-8 flex flex-col justify-between transition-all shadow-xl"
                >
                  <div className="flex items-center justify-between text-xs text-slate-400">
                    <span className="px-2.5 py-0.5 rounded-full bg-indigo-500/15 text-indigo-300 border border-indigo-500/30 font-semibold">
                      {currentCard.domain}
                    </span>
                    <span>Card {cardIndex + 1} of {flashcards.length}</span>
                  </div>

                  <div className="my-6 text-center">
                    {!flipped ? (
                      <>
                        <div className="text-xs uppercase tracking-wider text-slate-500 mb-2">Tap card to reveal explanation</div>
                        <div className="text-2xl md:text-3xl font-bold text-white">{currentCard.front}</div>
                      </>
                    ) : (
                      <div className="text-left space-y-3">
                        <div className="text-sm font-bold text-indigo-400">{currentCard.front}</div>
                        <p className="text-sm text-slate-200 leading-relaxed">{currentCard.back}</p>
                        <div className="text-xs text-slate-400 pt-2 border-t border-slate-800">
                          Source:{' '}
                          <Link
                            to={`/resources/${currentCard.resourceId}`}
                            onClick={(e) => e.stopPropagation()}
                            className="text-indigo-300 hover:underline font-semibold"
                          >
                            {currentCard.resourceTitle} (Page {currentCard.pageNumber})
                          </Link>
                        </div>
                      </div>
                    )}
                  </div>

                  <div className="flex items-center justify-center gap-1.5 text-xs text-slate-500">
                    <RotateCw className="w-3.5 h-3.5" /> {flipped ? 'Click to see term' : 'Click to flip'}
                  </div>
                </div>

                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div className="flex gap-2">
                    <button
                      disabled={cardIndex === 0}
                      onClick={() => { setCardIndex(cardIndex - 1); setFlipped(false); }}
                      className="p-2.5 rounded-xl bg-slate-900 border border-slate-800 disabled:opacity-40 hover:bg-slate-800"
                    >
                      <ChevronLeft className="w-4 h-4" />
                    </button>
                    <button
                      disabled={cardIndex >= flashcards.length - 1}
                      onClick={() => { setCardIndex(cardIndex + 1); setFlipped(false); }}
                      className="p-2.5 rounded-xl bg-slate-900 border border-slate-800 disabled:opacity-40 hover:bg-slate-800"
                    >
                      <ChevronRight className="w-4 h-4" />
                    </button>
                  </div>
                  <div className="flex gap-2">
                    <button
                      onClick={() => handleMarkCard(currentCard, 'MARK_NEEDS_REVIEW')}
                      className="px-4 py-2 rounded-xl text-xs font-semibold bg-amber-500/15 hover:bg-amber-500/30 text-amber-300 border border-amber-500/30"
                    >
                      Review Again
                    </button>
                    <button
                      onClick={() => handleMarkCard(currentCard, 'MARK_MASTERED')}
                      className="px-4 py-2 rounded-xl text-xs font-semibold bg-emerald-500/15 hover:bg-emerald-500/30 text-emerald-300 border border-emerald-500/30"
                    >
                      Got It (Mastered)
                    </button>
                  </div>
                </div>
              </div>
            ) : quizFinished ? (
              <div className="max-w-xl mx-auto bg-slate-900/70 border border-slate-800 rounded-2xl p-8 text-center space-y-4">
                <Award className="w-12 h-12 text-emerald-400 mx-auto" />
                <h3 className="text-2xl font-bold text-white">Quiz Complete!</h3>
                <div className="text-4xl font-bold text-indigo-400">
                  {quizQuestions.length > 0 ? Math.round((quizScore / quizQuestions.length) * 100) : 0}%
                </div>
                <p className="text-sm text-slate-400">
                  You answered <strong className="text-white">{quizScore}</strong> out of <strong className="text-white">{quizQuestions.length}</strong> correctly. Your Mastery &amp; Recommendations have been updated!
                </p>
                <button
                  onClick={() => {
                    setQuizIndex(0);
                    setSelectedOption(null);
                    setQuizScore(0);
                    setQuizAnswered(0);
                    setQuizFinished(false);
                  }}
                  className="px-5 py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 text-white text-sm font-semibold"
                >
                  Restart Quiz
                </button>
              </div>
            ) : currentQuiz ? (
              <div className="max-w-2xl mx-auto bg-slate-900/70 border border-slate-800 rounded-2xl p-6 space-y-5">
                <div className="flex items-center justify-between text-xs text-slate-400">
                  <span>Question {quizIndex + 1} of {quizQuestions.length}</span>
                  <span className="font-semibold text-emerald-400">Score: {quizScore} / {quizAnswered}</span>
                </div>
                <p className="text-sm text-slate-200 whitespace-pre-line leading-relaxed bg-slate-950 border border-slate-800 rounded-xl p-4">
                  {currentQuiz.prompt}
                </p>
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                  {currentQuiz.options.map((opt: string) => {
                    const isPicked = selectedOption === opt;
                    const isCorrect = opt === currentQuiz.answer;
                    let cls = 'bg-slate-950 border-slate-800 text-slate-200 hover:border-indigo-500';
                    if (selectedOption !== null) {
                      if (isCorrect) cls = 'bg-emerald-500/20 border-emerald-500 text-emerald-300';
                      else if (isPicked) cls = 'bg-rose-500/20 border-rose-500 text-rose-300';
                      else cls = 'bg-slate-950 border-slate-800 text-slate-500';
                    }
                    return (
                      <button
                        key={opt}
                        onClick={() => handleSelectQuizOption(opt)}
                        className={`text-left px-4 py-3 rounded-xl border text-sm font-semibold transition-all ${cls}`}
                      >
                        {opt}
                      </button>
                    );
                  })}
                </div>
                {selectedOption !== null && (
                  <div className="flex items-center justify-between pt-3 border-t border-slate-800 text-xs">
                    <Link to={`/resources/${currentQuiz.resourceId}`} className="text-indigo-400 hover:underline font-semibold">
                      View Source: {currentQuiz.resourceTitle} (Page {currentQuiz.pageNumber})
                    </Link>
                    {quizIndex < quizQuestions.length - 1 ? (
                      <button
                        onClick={() => { setQuizIndex(quizIndex + 1); setSelectedOption(null); }}
                        className="px-4 py-2 rounded-lg bg-indigo-600 hover:bg-indigo-500 text-white font-semibold"
                      >
                        Next Question
                      </button>
                    ) : (
                      <button
                        onClick={() => setQuizFinished(true)}
                        className="px-4 py-2 rounded-lg bg-emerald-600 hover:bg-emerald-500 text-white font-semibold"
                      >
                        Finish Quiz
                      </button>
                    )}
                  </div>
                )}
              </div>
            ) : null}
          </div>
        )}

        {/* TAB 2: CHECK MY NOTES */}
        {activeTab === 'compare' && (
          <div className="space-y-6">
            <form onSubmit={handleCompareNotes} className="bg-slate-900/60 border border-slate-800 rounded-2xl p-6 grid grid-cols-1 md:grid-cols-12 gap-4 items-end">
              <div className="md:col-span-5">
                <label className="block text-xs font-semibold text-slate-400 mb-1.5">Reference Material (Textbook / Website)</label>
                <select
                  value={refId}
                  onChange={(e) => setRefId(e.target.value)}
                  className="w-full bg-slate-950 border border-slate-800 rounded-xl px-3 py-2.5 text-sm text-white"
                >
                  {resources.map((r: any) => (
                    <option key={r.id} value={r.id}>{r.title} ({r.topic || 'General'})</option>
                  ))}
                </select>
              </div>
              <div className="md:col-span-5">
                <label className="block text-xs font-semibold text-slate-400 mb-1.5">Your Notes / Second Resource</label>
                <select
                  value={notesId}
                  onChange={(e) => setNotesId(e.target.value)}
                  className="w-full bg-slate-950 border border-slate-800 rounded-xl px-3 py-2.5 text-sm text-white"
                >
                  {resources.map((r: any) => (
                    <option key={r.id} value={r.id}>{r.title} ({r.topic || 'General'})</option>
                  ))}
                </select>
              </div>
              <button
                type="submit"
                disabled={comparing || resources.length < 2}
                className="md:col-span-2 py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 disabled:bg-indigo-600/50 text-white text-sm font-semibold"
              >
                {comparing ? 'Checking...' : 'Compare'}
              </button>
            </form>

            {compareResult && (
              <div className="space-y-6">
                <div className="bg-slate-900/50 border border-slate-800 rounded-2xl p-6">
                  <div className="flex items-center justify-between mb-2">
                    <span className="text-sm font-bold text-white">Notes Coverage</span>
                    <span className="text-xl font-bold text-indigo-400">{compareResult.coveragePct}%</span>
                  </div>
                  <div className="w-full h-2.5 bg-slate-800 rounded-full overflow-hidden mb-2">
                    <div className="h-full bg-emerald-500" style={{ width: `${compareResult.coveragePct}%` }} />
                  </div>
                  <div className="text-xs text-slate-400">
                    {compareResult.coveredCount} topics covered • {compareResult.missingCount} topics missing from your notes
                  </div>
                </div>

                <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
                  <div className="bg-slate-900/40 border border-amber-500/20 rounded-2xl p-5">
                    <h3 className="font-bold text-white flex items-center gap-2 mb-3">
                      <AlertTriangle className="w-4 h-4 text-amber-400" />
                      Topics You Missed ({compareResult.missing?.length || 0})
                    </h3>
                    <div className="flex flex-wrap gap-2">
                      {(compareResult.missing || []).map((m: any) => (
                        <span key={m.id} className="text-xs px-3 py-1 rounded-lg bg-amber-500/10 text-amber-300 border border-amber-500/20">
                          {m.name}
                        </span>
                      ))}
                      {compareResult.missing?.length === 0 && <span className="text-xs text-slate-400">Nothing missed!</span>}
                    </div>
                  </div>

                  <div className="bg-slate-900/40 border border-emerald-500/20 rounded-2xl p-5">
                    <h3 className="font-bold text-white flex items-center gap-2 mb-3">
                      <CheckCircle2 className="w-4 h-4 text-emerald-400" />
                      Topics Covered ({compareResult.covered?.length || 0})
                    </h3>
                    <div className="flex flex-wrap gap-2">
                      {(compareResult.covered || []).map((c: any) => (
                        <span key={c.id} className="text-xs px-3 py-1 rounded-lg bg-emerald-500/10 text-emerald-300 border border-emerald-500/20">
                          {c.name}
                        </span>
                      ))}
                      {compareResult.covered?.length === 0 && <span className="text-xs text-slate-400">No overlapping topics found.</span>}
                    </div>
                  </div>
                </div>

                {compareResult.contradictions?.length > 0 && (
                  <div className="bg-slate-900/40 border border-rose-500/30 rounded-2xl p-5 space-y-3">
                    <h3 className="font-bold text-white flex items-center gap-2">
                      <HelpCircle className="w-4 h-4 text-rose-400" />
                      Statements to Double-Check ({compareResult.contradictions.length})
                    </h3>
                    {compareResult.contradictions.map((cf: any, idx: number) => (
                      <div key={idx} className="bg-slate-950 border border-slate-800 rounded-xl p-4 space-y-2">
                        <div className="flex justify-between items-center text-xs">
                          <span className="font-bold text-white">{cf.conceptName}</span>
                          <span className="px-2 py-0.5 rounded bg-rose-500/20 text-rose-300 border border-rose-500/30">
                            {cf.nliLabel}
                          </span>
                        </div>
                        <div className="grid grid-cols-1 md:grid-cols-2 gap-3 text-xs">
                          <div className="bg-slate-900/60 rounded-lg p-3 text-slate-300">
                            <div className="text-indigo-300 font-semibold mb-1">Reference (p.{cf.refPage})</div>
                            {cf.refSnippet}...
                          </div>
                          <div className="bg-slate-900/60 rounded-lg p-3 text-slate-300">
                            <div className="text-amber-300 font-semibold mb-1">Your Notes (p.{cf.notesPage})</div>
                            {cf.notesSnippet}...
                          </div>
                        </div>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            )}
          </div>
        )}

        {/* TAB 3: ASK NOTES & STUDY NEXT */}
        {activeTab === 'ask' && (
          <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
            <div className="lg:col-span-7 bg-slate-900/50 border border-slate-800 rounded-2xl p-6 space-y-4">
              <h2 className="text-lg font-bold text-white flex items-center gap-2">
                <Search className="w-5 h-5 text-sky-400" /> Ask Your Notes
              </h2>
              <form onSubmit={handleAsk} className="flex flex-col sm:flex-row gap-2">
                <select
                  value={askTopic}
                  onChange={(e) => setAskTopic(e.target.value)}
                  className="bg-slate-950 border border-slate-800 rounded-xl px-3 py-2.5 text-xs text-slate-200 focus:outline-none focus:border-indigo-500"
                >
                  <option value="ALL">All Topics</option>
                  {topics.map((t: string) => (
                    <option key={t} value={t}>{t}</option>
                  ))}
                </select>
                <input
                  type="text"
                  value={question}
                  onChange={(e) => setQuestion(e.target.value)}
                  placeholder="Ask anything from your uploaded materials..."
                  className="flex-1 bg-slate-950 border border-slate-800 rounded-xl px-4 py-2.5 text-sm text-white focus:outline-none focus:border-indigo-500"
                />
                <button
                  type="submit"
                  disabled={searching}
                  className="px-5 py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 text-white text-sm font-semibold"
                >
                  {searching ? 'Searching...' : 'Ask'}
                </button>
              </form>
              {searchResult && (
                <div className="space-y-3 pt-2">
                  {searchResult.answer && (
                    <div className={`rounded-xl p-4 border ${searchResult.grounded ? 'bg-indigo-950/35 border-indigo-500/35' : 'bg-amber-950/25 border-amber-500/30'}`}>
                      <div className="flex flex-wrap items-center justify-between gap-2 mb-2">
                        <div className="flex flex-wrap items-center gap-2">
                          <span className={`text-xs font-bold uppercase tracking-wider px-2.5 py-0.5 rounded-full ${searchResult.grounded ? 'bg-emerald-500/15 text-emerald-300 border border-emerald-500/30' : 'bg-amber-500/15 text-amber-300 border border-amber-500/30'}`}>
                            {searchResult.grounded ? 'Grounded Answer' : 'Not Covered in Notes'}
                          </span>
                          {searchResult.nliVerified && (
                            <span className="text-[11px] font-semibold px-2 py-0.5 rounded-full bg-sky-500/15 text-sky-300 border border-sky-500/30">
                              NLI Verified {searchResult.nliScore > 0 ? `• ${Math.round(searchResult.nliScore * 100)}%` : ''}
                            </span>
                          )}
                        </div>
                        {typeof searchResult.confidence === 'number' && searchResult.confidence > 0 && (
                          <span className="text-xs text-slate-400">
                            Confidence: <strong className="text-slate-200">{Math.round(searchResult.confidence * 100)}%</strong>
                          </span>
                        )}
                      </div>
                      <p className="text-sm text-slate-100 leading-relaxed">{searchResult.answer}</p>
                      {searchResult.keyPoints?.length > 1 && (
                        <ul className="mt-2.5 space-y-1.5 pl-4 list-disc text-xs text-slate-300">
                          {searchResult.keyPoints.slice(0, 3).map((kp: string, kIdx: number) => (
                            <li key={kIdx}>{kp}</li>
                          ))}
                        </ul>
                      )}
                      {searchResult.citations?.length > 0 && (
                        <div className="flex flex-wrap gap-1.5 mt-3 pt-2.5 border-t border-slate-800/70">
                          {searchResult.citations.map((cit: any) => (
                            <Link
                              key={`${cit.index}-${cit.chunkId}`}
                              to={`/resources/${cit.resourceId}`}
                              className="text-xs px-2 py-0.5 rounded-md bg-slate-900 border border-slate-700 text-indigo-300 hover:border-indigo-400"
                            >
                              [{cit.index}] {cit.resourceTitle} • p.{cit.pageNumber}
                            </Link>
                          ))}
                        </div>
                      )}
                      {searchResult.followUpQuestions?.length > 0 && (
                        <div className="flex flex-wrap items-center gap-1.5 mt-3 pt-2.5 border-t border-slate-800/70">
                          <span className="text-[11px] text-slate-400 mr-1">Follow-up:</span>
                          {searchResult.followUpQuestions.map((fq: string, fIdx: number) => (
                            <button
                              key={fIdx}
                              type="button"
                              onClick={() => runAskQuery(fq)}
                              className="text-xs px-2.5 py-1 rounded-full bg-slate-900/90 border border-slate-700 text-slate-300 hover:border-indigo-400 hover:text-white transition-colors"
                            >
                              {fq}
                            </button>
                          ))}
                        </div>
                      )}
                    </div>
                  )}

                  {(searchResult.results || []).map((r: any, idx: number) => (
                    <div key={r.chunkId} className="bg-slate-950 border border-slate-800 rounded-xl p-4">
                      <div className="flex items-center justify-between gap-2 mb-1.5">
                        <Link to={`/resources/${r.resourceId}`} className="text-xs font-bold text-indigo-400 hover:underline flex items-center gap-1.5">
                          <span className="px-1.5 py-0.5 rounded bg-indigo-500/20 text-indigo-300">[{idx + 1}]</span>
                          <FileText className="w-3.5 h-3.5" /> {r.resourceTitle} (Page {r.pageNumber})
                        </Link>
                        <span className="text-[11px] text-emerald-400 font-semibold">Match {(r.score * 100).toFixed(0)}%</span>
                      </div>
                      <p className="text-xs text-slate-300 leading-relaxed">{highlightText(r.content, searchResult.query)}</p>
                    </div>
                  ))}
                </div>
              )}
            </div>

            <div className="lg:col-span-5 bg-slate-900/50 border border-slate-800 rounded-2xl p-6 space-y-3">
              <div className="flex items-center justify-between">
                <h2 className="text-lg font-bold text-white flex items-center gap-2">
                  <Sparkles className="w-5 h-5 text-amber-400" /> Recommended Next
                </h2>
                <Link to="/learn" className="text-xs text-indigo-400 hover:underline flex items-center gap-1">
                  <Compass className="w-3.5 h-3.5" /> Full Study Paths
                </Link>
              </div>
              {recommendations.slice(0, 6).map((rec: any) => (
                <div key={rec.id} className="bg-slate-950 border border-slate-800 rounded-xl p-3.5">
                  <div className="flex justify-between items-center gap-2 mb-1">
                    <div className="flex items-center gap-1.5 min-w-0">
                      <span className="font-semibold text-white text-sm truncate">{rec.name}</span>
                      {rec.channel && (
                        <span className="text-[10px] px-1.5 py-0.5 rounded bg-sky-500/15 text-sky-300 border border-sky-500/25 shrink-0">
                          {rec.channel.replaceAll('_', ' ')}
                        </span>
                      )}
                    </div>
                    <span className="text-xs text-indigo-300 font-semibold shrink-0">{rec.matchPercent}% match</span>
                  </div>
                  <div className="text-xs text-slate-500">
                    {rec.domain} • ~{rec.estimatedMinutes || 10}m • Mastery {rec.masteryPct ?? 20}% • {(rec.reasons || []).slice(0, 2).join(' • ')}
                  </div>
                </div>
              ))}

              {topGaps.length > 0 && (
                <div className="pt-3 border-t border-slate-800 space-y-2">
                  <div className="text-xs font-semibold uppercase tracking-wider text-amber-300">
                    Root-Cause Gap Diagnosis
                  </div>
                  {topGaps.slice(0, 2).map((g: any) => (
                    <div key={g.conceptId} className="bg-amber-950/20 border border-amber-500/25 rounded-xl p-3 text-xs text-slate-200">
                      {g.diagnosis}
                    </div>
                  ))}
                </div>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
