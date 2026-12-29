import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import axios from 'axios';
import LearningOutlook from '../components/LearningOutlook';
import { field, navItem, primaryButton, segment, segmentGroup, surface } from '../components/ui';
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
  const [recallInput, setRecallInput] = useState('');
  const [recallChecking, setRecallChecking] = useState(false);
  const [recallResult, setRecallResult] = useState<any>(null);
  const [fsrsToast, setFsrsToast] = useState<string | null>(null);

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

  const handleFsrsReview = async (card: any, grade: number) => {
    try {
      const res = await axios.post('/api/learning/flashcards/review', {
        conceptId: card.id,
        grade
      });
      const nextDays = res.data?.nextReviewInDays ?? 1;
      const mPct = res.data?.state?.masteryPct ?? card.masteryPct ?? 20;
      setFsrsToast(`Scheduled next review in ${nextDays}d • Mastery ${mPct}%`);
      loadBase();
      setOutlookVersion((v) => v + 1);
      setRecallInput('');
      setRecallResult(null);
      if (cardIndex < flashcards.length - 1) {
        setCardIndex(cardIndex + 1);
        setFlipped(false);
      }
    } catch (err) {
      console.error(err);
    }
  };

  const handleActiveRecallCheck = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!currentCard || recallInput.trim().length < 3) return;
    setRecallChecking(true);
    try {
      const res = await axios.post(`/api/learning/concepts/${currentCard.id}/verify-explanation`, {
        explanation: recallInput.trim()
      });
      setRecallResult(res.data);
      setOutlookVersion((v) => v + 1);
      loadBase();
    } catch (err) {
      console.error(err);
    } finally {
      setRecallChecking(false);
    }
  };

  const handleSelectQuizOption = (opt: string) => {
    if (selectedOption !== null) return;
    const currentQ = quizQuestions[quizIndex];
    const isCorrect = opt === currentQ.answer;
    setSelectedOption(opt);
    setQuizAnswered(quizAnswered + 1);
    if (isCorrect) {
      setQuizScore(quizScore + 1);
    }
    axios.post(`/api/learning/concepts/${currentQ.conceptId}/quiz-submit`, {
      score: isCorrect ? 1.0 : 0.0
    }).then(() => setOutlookVersion((v) => v + 1)).catch(() => {});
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
    <div className="h-full overflow-y-auto bg-slate-950 px-4 py-4 text-slate-200 sm:px-6">
      <div className="mx-auto max-w-7xl space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-3 lg:flex-nowrap">
          <div className="min-w-0">
            <h1 className="text-xl font-semibold tracking-tight text-white">Your Study Workspace</h1>
            <p className="text-[13px] text-slate-400">
              Practice flashcards & quizzes from your notes, check what your notes missed, and find answers with exact page citations.
            </p>
          </div>
          <div className="flex shrink-0 items-center gap-3 max-sm:w-full max-sm:justify-between sm:gap-4">
            <dl className="flex items-center divide-x divide-white/[0.08] text-xs max-sm:text-[11px] text-slate-400">
              <div className="flex items-baseline gap-1 pr-2 sm:gap-1.5 sm:pr-3"><dd className="text-sm font-semibold tabular-nums text-white">{resources.length}</dd><dt>Materials</dt></div>
              <div className="flex items-baseline gap-1 px-2 sm:gap-1.5 sm:px-3"><dd className="text-sm font-semibold tabular-nums text-white">{topics.length}</dd><dt>Subjects</dt></div>
              <div className="flex items-baseline gap-1 pl-2 sm:gap-1.5 sm:pl-3"><dd className="text-sm font-semibold tabular-nums text-emerald-400">{avgReadiness}%</dd><dt>Readiness</dt></div>
            </dl>
            <Link to="/resources" className={`h-8 px-3 text-xs ${primaryButton}`}>+ Add Material</Link>
          </div>
        </div>

        <LearningOutlook version={outlookVersion} recommendations={recommendations} />

        {/* Mode tabs, and on the right what belongs to the flashcards tab */}
        <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 border-b border-white/[0.08] pb-3">
          <div className="flex flex-wrap items-center gap-1">
            <button onClick={() => setActiveTab('flashcards')} className={`h-8 px-3 text-[13px] ${navItem(activeTab === 'flashcards')}`}>
              <Award className="h-4 w-4" /> Flashcards & Quiz
            </button>
            <button onClick={() => setActiveTab('compare')} className={`h-8 px-3 text-[13px] ${navItem(activeTab === 'compare')}`}>
              <GitCompare className="h-4 w-4" /> Check My Notes
            </button>
            <button onClick={() => setActiveTab('ask')} className={`h-8 px-3 text-[13px] ${navItem(activeTab === 'ask')}`}>
              <Search className="h-4 w-4" /> Ask Notes & Study Next
            </button>
          </div>
          {activeTab === 'flashcards' && (
            <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
              <label className="flex items-center gap-2 text-xs font-medium text-slate-400">
                Subject:
                <select value={selectedTopic} onChange={(e) => setSelectedTopic(e.target.value)} className={`h-7 px-2 text-xs ${field}`}>
                  <option value="ALL">All Subjects</option>
                  {topics.map((t: string) => (
                    <option key={t} value={t}>{t}</option>
                  ))}
                </select>
              </label>
              <div className={segmentGroup}>
                <button onClick={() => setStudyMode('cards')} className={segment(studyMode === 'cards')}>
                  Flashcards ({flashcards.length})
                </button>
                <button onClick={() => setStudyMode('quiz')} className={segment(studyMode === 'quiz')}>
                  Practice Quiz ({quizQuestions.length})
                </button>
              </div>
            </div>
          )}
        </div>

        {/* TAB 1: FLASHCARDS & QUIZ */}
        {activeTab === 'flashcards' && (
          <div>
            {flashcards.length === 0 ? (
              <div className={`p-10 text-center ${surface}`}>
                <BookOpen className="w-8 h-8 text-slate-500 mx-auto mb-3" />
                <p className="text-slate-300 font-medium">No study cards yet for this subject.</p>
                <Link to="/resources" className={`mt-4 h-9 px-4 text-sm ${primaryButton}`}>
                  Upload Notes or PDFs
                </Link>
              </div>
            ) : studyMode === 'cards' && currentCard ? (
              <div className={`mx-auto flex max-w-2xl flex-col overflow-hidden ${surface}`}>
                <div className="h-0.5 w-full bg-white/[0.06]">
                  <div
                    className="h-full bg-slate-300 transition-all duration-300"
                    style={{ width: `${Math.round(((cardIndex + 1) / flashcards.length) * 100)}%` }}
                  />
                </div>
                <div
                  onClick={() => setFlipped(!flipped)}
                  className="group flex min-h-[200px] cursor-pointer select-none flex-col px-5 py-4 transition-colors hover:bg-white/[0.02] sm:px-6"
                >
                  <div className="flex items-center justify-between text-xs text-slate-400">
                    <div className="flex items-center gap-1.5">
                      <span className="rounded-md border border-white/[0.08] bg-white/[0.05] px-2 py-0.5 text-[11px] font-medium text-slate-300">
                        {currentCard.domain}
                      </span>
                      <span className="rounded-md border border-indigo-400/20 bg-indigo-400/10 px-2 py-0.5 text-[11px] font-medium text-indigo-300">
                        M: {currentCard.masteryPct ?? 20}% • R: {currentCard.retrievabilityPct ?? 100}%
                      </span>
                    </div>
                    <span className="tabular-nums">Card <span className="font-medium text-slate-200">{cardIndex + 1}</span> of {flashcards.length}</span>
                  </div>

                  {/* The key restarts the animation when the card turns or changes */}
                  <div key={`${cardIndex}-${flipped}`} className="flex flex-1 flex-col justify-center py-4 motion-safe:animate-card-flip">
                    {!flipped ? (
                      <div className="text-balance text-center text-2xl font-semibold tracking-tight text-white md:text-3xl">{currentCard.front}</div>
                    ) : (
                      <div className="space-y-2">
                        <div className="text-base font-semibold tracking-tight text-white">{currentCard.front}</div>
                        <p className="text-sm leading-relaxed text-slate-300">{currentCard.back}</p>
                        <div className="text-xs text-slate-500">
                          Source:{' '}
                          <Link
                            to={`/resources/${currentCard.resourceId}`}
                            onClick={(e) => e.stopPropagation()}
                            className="font-medium text-slate-300 underline decoration-white/20 underline-offset-2 hover:text-white"
                          >
                            {currentCard.resourceTitle} (Page {currentCard.pageNumber})
                          </Link>
                        </div>
                      </div>
                    )}
                  </div>

                  <div className="flex items-center justify-center gap-1.5 text-xs text-slate-500 transition-colors group-hover:text-slate-300">
                    <RotateCw className="h-3 w-3" /> {flipped ? 'Click to see term' : 'Click to reveal explanation'}
                  </div>
                </div>

                {/* Active Recall ("Explain-It-Back") NLI Check */}
                <div className="border-t border-white/[0.08] bg-black/20 px-4 py-3 space-y-2.5">
                  <form onSubmit={handleActiveRecallCheck} className="flex gap-2">
                    <input
                      type="text"
                      value={recallInput}
                      onChange={(e) => setRecallInput(e.target.value)}
                      placeholder={`Active recall: explain ${currentCard.front} in 1 sentence...`}
                      className="flex-1 bg-slate-950/90 border border-white/[0.08] rounded-lg px-3 py-1.5 text-xs text-white focus:outline-none focus:border-indigo-400"
                    />
                    <button
                      type="submit"
                      disabled={recallChecking || recallInput.trim().length < 3}
                      className="h-8 px-3 rounded-lg bg-sky-500/20 border border-sky-400/30 text-sky-200 text-xs font-medium hover:bg-sky-500/30 disabled:opacity-40"
                    >
                      {recallChecking ? 'Checking...' : 'Check NLI'}
                    </button>
                  </form>
                  {recallResult?.verification && (
                    <div className="text-xs rounded-lg bg-slate-950/90 border border-white/[0.08] p-2.5 space-y-1">
                      <div className="flex justify-between font-medium">
                        <span className="text-sky-300">{recallResult.verification.verdict}</span>
                        <span className="text-emerald-400">
                          Score: {Math.round((recallResult.verification.comprehensionScore || 0) * 100)}% • Mastery: {recallResult.updatedState?.masteryPct}%
                        </span>
                      </div>
                      {recallResult.verification.missingPoints?.[0] && (
                        <div className="text-amber-300/90">Hint: {recallResult.verification.missingPoints[0]}</div>
                      )}
                      {recallResult.verification.misconceptions?.[0] && (
                        <div className="text-rose-300">Misconception: {recallResult.verification.misconceptions[0]}</div>
                      )}
                    </div>
                  )}
                  {fsrsToast && <div className="text-[11px] text-emerald-300">{fsrsToast}</div>}
                </div>

                <div className="flex flex-wrap items-center justify-between gap-2 border-t border-white/[0.08] bg-white/[0.02] px-3 py-2.5">
                  <div className="flex gap-1">
                    <button
                      aria-label="Previous card"
                      disabled={cardIndex === 0}
                      onClick={() => { setCardIndex(cardIndex - 1); setFlipped(false); setRecallInput(''); setRecallResult(null); }}
                      className={`h-8 w-8 disabled:pointer-events-none disabled:opacity-30 ${navItem(false)}`}
                    >
                      <ChevronLeft className="h-4 w-4" />
                    </button>
                    <button
                      aria-label="Next card"
                      disabled={cardIndex >= flashcards.length - 1}
                      onClick={() => { setCardIndex(cardIndex + 1); setFlipped(false); setRecallInput(''); setRecallResult(null); }}
                      className={`h-8 w-8 disabled:pointer-events-none disabled:opacity-30 ${navItem(false)}`}
                    >
                      <ChevronRight className="h-4 w-4" />
                    </button>
                  </div>
                  <div className="flex flex-wrap gap-1.5">
                    <button
                      onClick={() => handleFsrsReview(currentCard, 1)}
                      className="h-8 rounded-lg border border-rose-400/25 bg-rose-400/10 px-2.5 text-xs font-medium text-rose-300 hover:bg-rose-400/20"
                    >
                      Again (1)
                    </button>
                    <button
                      onClick={() => handleFsrsReview(currentCard, 2)}
                      className="h-8 rounded-lg border border-amber-400/25 bg-amber-400/10 px-2.5 text-xs font-medium text-amber-300 hover:bg-amber-400/20"
                    >
                      Hard (2)
                    </button>
                    <button
                      onClick={() => handleFsrsReview(currentCard, 3)}
                      className="h-8 rounded-lg border border-sky-400/25 bg-sky-400/10 px-2.5 text-xs font-medium text-sky-300 hover:bg-sky-400/20"
                    >
                      Good (3)
                    </button>
                    <button
                      onClick={() => handleFsrsReview(currentCard, 4)}
                      className="h-8 rounded-lg border border-emerald-400/25 bg-emerald-400/10 px-2.5 text-xs font-medium text-emerald-300 hover:bg-emerald-400/20"
                    >
                      Easy (4)
                    </button>
                  </div>
                </div>
              </div>
            ) : quizFinished ? (
              <div className={`mx-auto max-w-2xl space-y-3 p-6 text-center ${surface}`}>
                <Award className="w-8 h-8 text-emerald-400 mx-auto" />
                <h3 className="text-lg font-semibold text-white">Quiz Complete!</h3>
                <div className="text-4xl font-semibold tabular-nums tracking-tight text-white">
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
                  className={`h-9 px-4 text-sm ${primaryButton}`}
                >
                  Restart Quiz
                </button>
              </div>
            ) : currentQuiz ? (
              <div className={`mx-auto max-w-2xl space-y-4 p-5 ${surface}`}>
                <div className="flex items-center justify-between text-xs text-slate-400">
                  <div className="flex items-center gap-2">
                    <span className="tabular-nums">Question {quizIndex + 1} of {quizQuestions.length}</span>
                    {currentQuiz.questionType && (
                      <span className="px-2 py-0.5 rounded bg-indigo-500/15 text-indigo-300 border border-indigo-500/25 text-[10px] font-semibold">
                        {currentQuiz.questionType.replaceAll('_', ' ')}
                      </span>
                    )}
                  </div>
                  <span className="font-medium tabular-nums text-emerald-400">Score: {quizScore} / {quizAnswered}</span>
                </div>
                <p className="text-sm text-slate-200 whitespace-pre-line leading-relaxed bg-black/20 border border-white/[0.06] rounded-lg p-4">
                  {currentQuiz.prompt}
                </p>
                <div className="grid grid-cols-1 gap-2">
                  {currentQuiz.options.map((opt: string) => {
                    const isPicked = selectedOption === opt;
                    const isCorrect = opt === currentQuiz.answer;
                    let cls = 'bg-white/[0.02] border-white/[0.08] text-slate-200 hover:bg-white/[0.06] hover:border-white/[0.16]';
                    if (selectedOption !== null) {
                      if (isCorrect) cls = 'bg-emerald-400/10 border-emerald-400/40 text-emerald-300';
                      else if (isPicked) cls = 'bg-rose-400/10 border-rose-400/40 text-rose-300';
                      else cls = 'bg-transparent border-white/[0.06] text-slate-500';
                    }
                    return (
                      <button
                        key={opt}
                        onClick={() => handleSelectQuizOption(opt)}
                        className={`text-left px-3.5 py-2.5 rounded-lg border text-sm font-medium transition-colors ${cls}`}
                      >
                        {opt}
                      </button>
                    );
                  })}
                </div>
                {selectedOption !== null && (
                  <div className="space-y-2.5 pt-3 border-t border-white/[0.08] text-xs">
                    {currentQuiz.explanation && (
                      <div className="rounded-lg bg-slate-950/80 border border-white/[0.06] p-3 text-slate-300">
                        {currentQuiz.explanation}
                      </div>
                    )}
                    <div className="flex items-center justify-between gap-3">
                      <Link to={`/resources/${currentQuiz.resourceId}`} className="text-indigo-400 hover:underline font-semibold">
                        View Source: {currentQuiz.resourceTitle} (Page {currentQuiz.pageNumber})
                      </Link>
                      {quizIndex < quizQuestions.length - 1 ? (
                      <button
                        onClick={() => { setQuizIndex(quizIndex + 1); setSelectedOption(null); }}
                        className={`h-8 shrink-0 px-3 ${primaryButton}`}
                      >
                        Next Question
                      </button>
                    ) : (
                      <button
                        onClick={() => setQuizFinished(true)}
                        className={`h-8 shrink-0 px-3 ${primaryButton}`}
                      >
                        Finish Quiz
                      </button>
                    )}
                    </div>
                  </div>
                )}
              </div>
            ) : null}
          </div>
        )}

        {/* TAB 2: CHECK MY NOTES */}
        {activeTab === 'compare' && (
          <div className="space-y-3">
            <form onSubmit={handleCompareNotes} className={`grid grid-cols-1 items-end gap-3 p-4 md:grid-cols-12 ${surface}`}>
              <div className="md:col-span-5">
                <label className="block text-xs font-medium text-slate-400 mb-1.5">Reference Material (Textbook / Website)</label>
                <select
                  value={refId}
                  onChange={(e) => setRefId(e.target.value)}
                  className={`h-9 w-full px-2.5 text-sm ${field}`}
                >
                  {resources.map((r: any) => (
                    <option key={r.id} value={r.id}>{r.title} ({r.topic || 'General'})</option>
                  ))}
                </select>
              </div>
              <div className="md:col-span-5">
                <label className="block text-xs font-medium text-slate-400 mb-1.5">Your Notes / Second Resource</label>
                <select
                  value={notesId}
                  onChange={(e) => setNotesId(e.target.value)}
                  className={`h-9 w-full px-2.5 text-sm ${field}`}
                >
                  {resources.map((r: any) => (
                    <option key={r.id} value={r.id}>{r.title} ({r.topic || 'General'})</option>
                  ))}
                </select>
              </div>
              <button
                type="submit"
                disabled={comparing || resources.length < 2}
                className={`h-9 text-sm md:col-span-2 ${primaryButton}`}
              >
                {comparing ? 'Checking...' : 'Compare'}
              </button>
            </form>

            {compareResult && (
              <div className="space-y-3">
                <div className={`p-4 ${surface}`}>
                  <div className="flex items-center justify-between mb-2">
                    <span className="text-sm font-semibold text-white">Notes Coverage</span>
                    <span className="text-lg font-semibold tabular-nums text-white">{compareResult.coveragePct}%</span>
                  </div>
                  <div className="w-full h-1.5 bg-white/[0.08] rounded-full overflow-hidden mb-2">
                    <div className="h-full bg-emerald-500" style={{ width: `${compareResult.coveragePct}%` }} />
                  </div>
                  <div className="text-xs text-slate-400">
                    {compareResult.coveredCount} topics covered • {compareResult.missingCount} topics missing from your notes
                  </div>
                </div>

                <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                  <div className={`p-4 ${surface}`}>
                    <h3 className="text-sm font-semibold text-white flex items-center gap-2 mb-3">
                      <AlertTriangle className="w-4 h-4 text-amber-400" />
                      Topics You Missed ({compareResult.missing?.length || 0})
                    </h3>
                    <div className="flex flex-wrap gap-2">
                      {(compareResult.missing || []).map((m: any) => (
                        <span key={m.id} className="text-xs px-2 py-0.5 rounded-md bg-amber-500/10 text-amber-300 border border-amber-500/20">
                          {m.name}
                        </span>
                      ))}
                      {compareResult.missing?.length === 0 && <span className="text-xs text-slate-400">Nothing missed!</span>}
                    </div>
                  </div>

                  <div className={`p-4 ${surface}`}>
                    <h3 className="text-sm font-semibold text-white flex items-center gap-2 mb-3">
                      <CheckCircle2 className="w-4 h-4 text-emerald-400" />
                      Topics Covered ({compareResult.covered?.length || 0})
                    </h3>
                    <div className="flex flex-wrap gap-2">
                      {(compareResult.covered || []).map((c: any) => (
                        <span key={c.id} className="text-xs px-2 py-0.5 rounded-md bg-emerald-500/10 text-emerald-300 border border-emerald-500/20">
                          {c.name}
                        </span>
                      ))}
                      {compareResult.covered?.length === 0 && <span className="text-xs text-slate-400">No overlapping topics found.</span>}
                    </div>
                  </div>
                </div>

                {compareResult.contradictions?.length > 0 && (
                  <div className={`space-y-3 p-4 ${surface}`}>
                    <h3 className="text-sm font-semibold text-white flex items-center gap-2">
                      <HelpCircle className="w-4 h-4 text-rose-400" />
                      Statements to Double-Check ({compareResult.contradictions.length})
                    </h3>
                    {compareResult.contradictions.map((cf: any, idx: number) => (
                      <div key={idx} className="bg-black/20 border border-white/[0.06] rounded-lg p-3 space-y-2">
                        <div className="flex justify-between items-center text-xs">
                          <span className="font-bold text-white">{cf.conceptName}</span>
                          <span className="px-2 py-0.5 rounded bg-rose-500/20 text-rose-300 border border-rose-500/30">
                            {cf.nliLabel}
                          </span>
                        </div>
                        <div className="grid grid-cols-1 md:grid-cols-2 gap-3 text-xs">
                          <div className="bg-white/[0.03] rounded-md p-3 text-slate-300">
                            <div className="text-slate-400 font-medium mb-1">Reference (p.{cf.refPage})</div>
                            {cf.refSnippet}...
                          </div>
                          <div className="bg-white/[0.03] rounded-md p-3 text-slate-300">
                            <div className="text-amber-300 font-medium mb-1">Your Notes (p.{cf.notesPage})</div>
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
          <div className="grid grid-cols-1 lg:grid-cols-12 items-start gap-3">
            <div className={`space-y-3 p-4 lg:col-span-7 ${surface}`}>
              <h2 className="text-sm font-semibold text-white flex items-center gap-2">
                <Search className="w-4 h-4 text-slate-400" /> Ask Your Notes
              </h2>
              <form onSubmit={handleAsk} className="flex flex-col sm:flex-row gap-2">
                <select
                  value={askTopic}
                  onChange={(e) => setAskTopic(e.target.value)}
                  className={`h-9 px-2.5 text-xs ${field}`}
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
                  className={`h-9 min-w-0 flex-1 px-3 text-sm max-sm:flex-none ${field}`}
                />
                <button
                  type="submit"
                  disabled={searching}
                  className={`h-9 px-4 text-sm ${primaryButton}`}
                >
                  {searching ? 'Searching...' : 'Ask'}
                </button>
              </form>
              {searchResult && (
                <div className="space-y-3 pt-2">
                  {searchResult.answer && (
                    <div className={`rounded-lg p-4 border ${searchResult.grounded ? 'bg-white/[0.04] border-white/[0.12]' : 'bg-amber-400/5 border-amber-400/25'}`}>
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
                        <div className="flex flex-wrap gap-1.5 mt-3 pt-2.5 border-t border-white/[0.08]">
                          {searchResult.citations.map((cit: any) => (
                            <Link
                              key={`${cit.index}-${cit.chunkId}`}
                              to={`/resources/${cit.resourceId}`}
                              className="text-xs px-2 py-0.5 rounded-md bg-white/[0.05] border border-white/[0.08] text-indigo-300 hover:border-white/[0.2]"
                            >
                              [{cit.index}] {cit.resourceTitle} • p.{cit.pageNumber}
                            </Link>
                          ))}
                        </div>
                      )}
                      {searchResult.followUpQuestions?.length > 0 && (
                        <div className="flex flex-wrap items-center gap-1.5 mt-3 pt-2.5 border-t border-white/[0.08]">
                          <span className="text-[11px] text-slate-400 mr-1">Follow-up:</span>
                          {searchResult.followUpQuestions.map((fq: string, fIdx: number) => (
                            <button
                              key={fIdx}
                              type="button"
                              onClick={() => runAskQuery(fq)}
                              className="text-xs px-2.5 py-1 rounded-full bg-white/[0.05] border border-white/[0.08] text-slate-300 hover:border-white/[0.2] hover:text-white transition-colors"
                            >
                              {fq}
                            </button>
                          ))}
                        </div>
                      )}
                    </div>
                  )}

                  {(searchResult.results || []).map((r: any, idx: number) => (
                    <div key={r.chunkId} className="bg-black/20 border border-white/[0.06] rounded-lg p-3">
                      <div className="flex items-center justify-between gap-2 mb-1.5">
                        <Link to={`/resources/${r.resourceId}`} className="text-xs font-medium text-slate-200 hover:text-white hover:underline flex items-center gap-1.5">
                          <span className="px-1.5 py-0.5 rounded bg-white/[0.08] text-slate-300">[{idx + 1}]</span>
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

            <div className={`space-y-2 p-4 lg:col-span-5 ${surface}`}>
              <div className="flex items-center justify-between">
                <h2 className="text-sm font-semibold text-white flex items-center gap-2">
                  <Sparkles className="w-4 h-4 text-slate-400" /> Recommended Next
                </h2>
                <Link to="/learn" className="text-xs text-indigo-400 hover:underline flex items-center gap-1">
                  <Compass className="w-3.5 h-3.5" /> Full Study Paths
                </Link>
              </div>
              {recommendations.slice(0, 6).map((rec: any) => (
                <div key={rec.id} className="bg-black/20 border border-white/[0.06] rounded-lg px-3 py-2">
                  <div className="flex justify-between items-center gap-2 mb-1">
                    <div className="flex items-center gap-1.5 min-w-0">
                      <span className="font-medium text-white text-[13px] truncate">{rec.name}</span>
                      {rec.channel && (
                        <span className="text-[10px] px-1.5 py-0.5 rounded bg-white/[0.06] text-slate-400 border border-white/[0.08] shrink-0">
                          {rec.channel.replaceAll('_', ' ')}
                        </span>
                      )}
                    </div>
                    <span className="text-xs text-slate-300 font-medium tabular-nums shrink-0">{rec.matchPercent}% match</span>
                  </div>
                  <div className="text-xs text-slate-500">
                    {rec.domain} • ~{rec.estimatedMinutes || 10}m • Mastery {rec.masteryPct ?? 20}% • {(rec.reasons || []).slice(0, 2).join(' • ')}
                  </div>
                </div>
              ))}

              {topGaps.length > 0 && (
                <div className="pt-3 border-t border-white/[0.08] space-y-2">
                  <div className="text-xs font-semibold uppercase tracking-wider text-amber-300">
                    Root-Cause Gap Diagnosis
                  </div>
                  {topGaps.slice(0, 2).map((g: any) => (
                    <div key={g.conceptId} className="bg-amber-400/5 border border-amber-400/20 rounded-lg p-3 text-xs text-slate-200">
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
