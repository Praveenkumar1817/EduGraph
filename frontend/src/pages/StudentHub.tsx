import React, { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import axios from 'axios';
import GroundedAnswer from '../components/GroundedAnswer';
import LearningOutlook from '../components/LearningOutlook';
import StudyDrawer, { type StudyTarget } from '../components/StudyDrawer';
import PlacementNextStep from '../components/placement/PlacementNextStep';
import { HeaderActions, useGlobalLearner } from '../components/shell';
import { learnerHeaders } from '../auth';
import { Badge, Card, Count, EmptyState, humanize, Labeled, LoadError, Meter, Notice, Page, RadialRing, reasonOf, Skeleton, Spinner, StatusBadge, TelemetryPills } from '../components/kit';
import { navItem, segment, segmentGroup } from '../components/ui';
import {
  ArrowRight, Award, BookOpen, ChevronLeft, ChevronRight, CircleCheck, CircleHelp, Download, GitCompare, Layers, Plus, RotateCw, Search,
  Sparkles, Stethoscope, TriangleAlert,
} from 'lucide-react';

const GRADES = [
  { grade: 1, label: 'Again', color: 'text-risk' },
  { grade: 2, label: 'Hard', color: 'text-warn' },
  { grade: 3, label: 'Good', color: 'text-accent-text' },
  { grade: 4, label: 'Easy', color: 'text-ok' },
];

/** A segment for what is mastered, one for what else has material, and the rest */
function TopicReadiness({ topics }: { topics: any[] }) {
  return (
    <ul className="space-y-4">
      {topics.map((t, idx) => {
        const covered = Math.max(0, Math.min(t.totalConcepts, t.coveredCount) - t.masteredCount);
        return (
          <li key={`${t.domain}-${idx}`}>
            <div className="mb-1.5 flex items-baseline justify-between gap-3 text-[13px]">
              <span className="truncate font-medium">{t.domain}</span>
              <span className="mono-metric font-semibold">{t.readinessPct}%</span>
            </div>
            <Meter
              thick label={`${t.domain} readiness`} total={t.totalConcepts}
              parts={[
                { value: t.masteredCount, tone: 'ok', label: 'Mastered' },
                { value: covered, tone: 'accent', label: 'Covered by material' },
                { value: Math.max(0, t.totalConcepts - t.masteredCount - covered), tone: 'none', label: 'Remaining' },
              ]}
            />
          </li>
        );
      })}
    </ul>
  );
}

export default function StudentHub() {
  const [userId] = useGlobalLearner();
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
  const [quizError, setQuizError] = useState<string | null>(null);
  const [quizMasteryPct, setQuizMasteryPct] = useState<number | null>(null);
  const [recallInput, setRecallInput] = useState('');
  const [recallChecking, setRecallChecking] = useState(false);
  const [recallResult, setRecallResult] = useState<any>(null);
  const [fsrsToast, setFsrsToast] = useState<string | null>(null);

  // Check My Notes state
  const [refId, setRefId] = useState('');
  const [notesId, setNotesId] = useState('');
  const [comparing, setComparing] = useState(false);
  const [compareResult, setCompareResult] = useState<any>(null);
  const [compareError, setCompareError] = useState<string | null>(null);

  // Ask Your Notes state
  const [question, setQuestion] = useState('');
  const [askTopic, setAskTopic] = useState('ALL');
  const [searching, setSearching] = useState(false);
  const [searchResult, setSearchResult] = useState<any>(null);
  const [topGaps, setTopGaps] = useState<any[]>([]);
  const [outlookVersion, setOutlookVersion] = useState(0);
  const [studyTarget, setStudyTarget] = useState<StudyTarget | null>(null);
  const [baseState, setBaseState] = useState<'loading' | 'ready' | 'failed'>('loading');
  const [deckState, setDeckState] = useState<'loading' | 'ready' | 'failed'>('loading');
  const [fsrsError, setFsrsError] = useState<string | null>(null);
  const [recallError, setRecallError] = useState<string | null>(null);
  const [askError, setAskError] = useState<string | null>(null);
  const currentUser = useRef(userId);
  const baseRequestSeq = useRef(0);
  const deckRequestSeq = useRef(0);

  const loadBase = async (targetUser = currentUser.current) => {
    const seq = ++baseRequestSeq.current;
    const headers = learnerHeaders(targetUser);
    try {
      const [resList, recData, diagData] = await Promise.all([
        axios.get('/api/resources'),
        axios.get('/api/learning/behavior-recommendations', { headers }),
        axios.get('/api/learning/diagnose', { headers })
      ]);
      if (currentUser.current !== targetUser || seq !== baseRequestSeq.current) return;
      const list = Array.isArray(resList.data) ? resList.data : [];
      setResources(list);
      setReadiness(Array.isArray(recData.data?.topicReadiness) ? recData.data.topicReadiness : []);
      setRecommendations(Array.isArray(recData.data?.recommendations) ? recData.data.recommendations : []);
      setTopGaps(Array.isArray(diagData.data) ? diagData.data : []);
      if (list.length >= 2 && !refId && !notesId) {
        setRefId(list[0].id);
        setNotesId(list[1].id);
      }
      setBaseState('ready');
    } catch (err) {
      if (currentUser.current !== targetUser || seq !== baseRequestSeq.current) return;
      console.error(err);
      setBaseState((state) => (state === 'ready' ? state : 'failed')); // what is shown already stays
    }
  };

  const loadDeck = async (topic: string, targetUser = currentUser.current) => {
    const seq = ++deckRequestSeq.current;
    setDeckState('loading');
    try {
      const res = await axios.get('/api/learning/flashcards', {
        params: topic === 'ALL' ? {} : { topic },
        headers: learnerHeaders(targetUser)
      });
      if (currentUser.current !== targetUser || seq !== deckRequestSeq.current) return;
      if (!res.data || typeof res.data !== 'object') {
        setDeckState('failed');
        return;
      }
      setFlashcards(Array.isArray(res.data?.flashcards) ? res.data.flashcards : []);
      setQuizQuestions(Array.isArray(res.data?.quiz) ? res.data.quiz : []);
      setCardIndex(0);
      setFlipped(false);
      setQuizIndex(0);
      setSelectedOption(null);
      setQuizScore(0);
      setQuizAnswered(0);
      setQuizFinished(false);
      setQuizError(null);
      setQuizMasteryPct(null);
      setFsrsError(null);
      setRecallError(null);
      setDeckState('ready');
    } catch (err) {
      if (currentUser.current !== targetUser || seq !== deckRequestSeq.current) return;
      console.error(err);
      setDeckState('failed');
    }
  };

  useEffect(() => {
    currentUser.current = userId;
    setReadiness([]);
    setRecommendations([]);
    setTopGaps([]);
    setFlashcards([]);
    setQuizQuestions([]);
    setRecallInput('');
    setRecallResult(null);
    setRecallError(null);
    setFsrsToast(null);
    setFsrsError(null);
    setQuizError(null);
    setQuizMasteryPct(null);
    setAskError(null);
    setSearchResult(null);
    setCompareResult(null);
    setCompareError(null);
    setBaseState('loading');
    loadBase(userId);
  }, [userId]);

  useEffect(() => {
    loadDeck(selectedTopic, userId);
  }, [userId, selectedTopic]);

  const handleFsrsReview = async (card: any, grade: number) => {
    const capturedUser = currentUser.current;
    setFsrsError(null);
    try {
      const res = await axios.post('/api/learning/flashcards/review', {
        conceptId: card.id,
        grade
      }, { headers: learnerHeaders(capturedUser) });
      if (currentUser.current !== capturedUser) return;
      const nextDays = res.data?.nextReviewInDays ?? 1;
      const mPct = res.data?.state?.masteryPct ?? card.masteryPct ?? 20;
      setFsrsToast(`Scheduled next review in ${nextDays}d • Mastery ${mPct}%`);
      loadBase(capturedUser);
      setOutlookVersion((v) => v + 1);
      setRecallInput('');
      setRecallResult(null);
      if (cardIndex < flashcards.length - 1) {
        setCardIndex(cardIndex + 1);
        setFlipped(false);
      }
    } catch (err) {
      if (currentUser.current !== capturedUser) return;
      console.error(err);
      setFsrsToast(null);
      setFsrsError(reasonOf(err, 'Could not save flashcard review. Please try again.'));
    }
  };

  const handleActiveRecallCheck = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!currentCard || recallInput.trim().length < 3) return;
    const capturedUser = currentUser.current;
    setRecallChecking(true);
    setRecallError(null);
    try {
      const res = await axios.post(`/api/learning/concepts/${currentCard.id}/verify-explanation`, {
        explanation: recallInput.trim()
      }, { headers: learnerHeaders(capturedUser) });
      if (currentUser.current !== capturedUser) return;
      if (!res.data?.verification) {
        setRecallError('Explanation check returned an empty response.');
        return;
      }
      setRecallResult(res.data);
      setOutlookVersion((v) => v + 1);
      loadBase(capturedUser);
    } catch (err) {
      if (currentUser.current !== capturedUser) return;
      console.error(err);
      setRecallError(reasonOf(err, 'Could not check your explanation. Please try again.'));
    } finally {
      if (currentUser.current === capturedUser) setRecallChecking(false);
    }
  };

  const handleSelectQuizOption = async (opt: string) => {
    if (selectedOption !== null) return;
    const currentQ = quizQuestions[quizIndex];
    const selectedIdx = currentQ.options.indexOf(opt);
    if (!currentQ?.attemptId || selectedIdx < 0) {
      setQuizError('This question is missing a valid attempt ID and cannot be graded.');
      return;
    }
    const capturedUser = currentUser.current;
    const isCorrect = opt === currentQ.answer;
    setSelectedOption(opt);
    setQuizAnswered(quizAnswered + 1);
    setQuizError(null);
    setQuizMasteryPct(null);
    if (isCorrect) {
      setQuizScore(quizScore + 1);
    }
    try {
      const res = await axios.post(
        `/api/learning/concepts/${currentQ.conceptId}/quiz-submit`,
        { attemptId: currentQ.attemptId, answers: [selectedIdx] },
        { headers: learnerHeaders(capturedUser) }
      );
      if (currentUser.current !== capturedUser) return;
      if (typeof res.data?.masteryPct === 'number') setQuizMasteryPct(res.data.masteryPct);
      setOutlookVersion((v) => v + 1);
      loadBase(capturedUser);
    } catch (err) {
      if (currentUser.current !== capturedUser) return;
      setQuizError(reasonOf(err, 'Could not save quiz progress.'));
    }
  };

  const handleExportCheatSheet = async () => {
    try {
      const res = await axios.get('/api/learning/cheat-sheet', { params: { topic: selectedTopic } });
      const d = res.data;
      const lines: string[] = [
        `# ${d.topic} — Revision Cheat-Sheet`,
        '',
        '## Included Resources',
        ...(d.resources || []).map((r: any) => `- **${r.title}** (${r.type})`),
        '',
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
        lines.push(`### ${c.name} (${displayDomain(c.domain)} • ${c.difficulty})`);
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
      a.download = `${String(d.topic || 'study').toLowerCase().replace(/[^a-z0-9]+/g, '-')}-cheat-sheet.md`;
      a.click();
      URL.revokeObjectURL(url);
    } catch (err) {
      setFsrsToast(reasonOf(err, 'Cheat-sheet export failed.'));
    }
  };

  const handleCompareNotes = async (e: React.FormEvent) => {
    e.preventDefault();
    setCompareError(null);
    if (!refId || !notesId || refId === notesId) {
      setCompareError('Choose two different materials to compare.');
      return;
    }
    setComparing(true);
    try {
      const res = await axios.post('/api/learning/compare-notes', { referenceId: refId, notesId });
      setCompareResult(res.data);
    } catch (err) {
      console.error(err);
      setCompareError('The two materials could not be compared. Please try again.');
    } finally {
      setComparing(false);
    }
  };

  const runAskQuery = async (qText: string) => {
    const trimmed = qText.trim();
    if (!trimmed) return;
    const capturedUser = currentUser.current;
    setQuestion(trimmed);
    setSearching(true);
    setAskError(null);
    try {
      const res = await axios.get('/api/learning/search', {
        params: { q: trimmed, topic: askTopic !== 'ALL' ? askTopic : undefined },
        headers: learnerHeaders(capturedUser)
      });
      if (currentUser.current !== capturedUser) return;
      if (!res.data || typeof res.data !== 'object') {
        setAskError('Search returned an unexpected empty response.');
        return;
      }
      setSearchResult(res.data);
    } catch (err) {
      if (currentUser.current !== capturedUser) return;
      console.error(err);
      setAskError(reasonOf(err, 'Could not search your notes right now. Please try again.'));
    } finally {
      if (currentUser.current === capturedUser) setSearching(false);
    }
  };

  const handleAsk = async (e: React.FormEvent) => {
    e.preventDefault();
    runAskQuery(question);
  };

  const topics = Array.from(new Set(resources.map((r: any) => r.topic || 'General'))).sort();
  const displayDomain = (domain?: string | null) => {
    if (domain && domain !== 'Suggested' && domain !== 'General') return domain;
    if (topics.length === 1 && topics[0] !== 'General') return topics[0];
    if (resources.length === 1 && resources[0]?.title) return resources[0].title;
    return 'Uploaded Notes';
  };
  const coveredReadiness = readiness.filter((r: any) => (r.coveredCount || 0) > 0 || (r.masteredCount || 0) > 0);
  const shownReadiness = (resources.length > 0 && coveredReadiness.length > 0 ? coveredReadiness : readiness)
    .map((r: any) => ({ ...r, domain: displayDomain(r.domain) }));
  const coveredRecs = recommendations.filter((r: any) => (r.resourceCount || 0) > 0 || (r.masteryPct ?? 20) > 20);
  const shownRecommendations = resources.length > 0 && coveredRecs.length > 0 ? coveredRecs : recommendations;

  const avgReadiness =
    shownReadiness.length > 0
      ? Math.round(shownReadiness.reduce((acc, r) => acc + (r.readinessPct || 0), 0) / shownReadiness.length)
      : 0;

  const currentCard = flashcards[cardIndex];
  const currentQuiz = quizQuestions[quizIndex];

  const showCard = (index: number) => {
    setCardIndex(index);
    setFlipped(false);
    setRecallInput('');
    setRecallResult(null);
  };

  useEffect(() => {
    if (activeTab !== 'flashcards' || studyMode !== 'cards' || !currentCard) return;
    const onKeyDown = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement | null)?.tagName;
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || document.querySelector('dialog[open]')) return;
      if (e.code === 'Space') {
        e.preventDefault();
        setFlipped((f) => !f);
      } else if (e.key === '1' || e.key === '2' || e.key === '3' || e.key === '4') {
        e.preventDefault();
        handleFsrsReview(currentCard, Number(e.key));
      } else if (e.key === 'ArrowLeft' && cardIndex > 0) {
        e.preventDefault();
        showCard(cardIndex - 1);
      } else if (e.key === 'ArrowRight' && cardIndex < flashcards.length - 1) {
        e.preventDefault();
        showCard(cardIndex + 1);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [activeTab, studyMode, currentCard, cardIndex, flashcards.length]);

  return (
    <Page>
      <HeaderActions>
        {resources.length > 0 && (
          <button type="button" onClick={handleExportCheatSheet} className="btn-secondary" aria-label="Export cheat-sheet"><Download className="h-4 w-4" /><span className="max-sm:hidden">Cheat-sheet</span></button>
        )}
        <Link to="/resources?upload=1" className="btn-primary" aria-label="Add material"><Plus className="h-4 w-4" /><span className="max-sm:hidden">Add material</span></Link>
      </HeaderActions>

      <LearningOutlook version={outlookVersion}>
        {baseState === 'failed' && <LoadError what="Your recommendations and library" onRetry={() => { setBaseState('loading'); loadBase(); }} />}

        {/* Primary workspace above the fold: Practice */}
        <section aria-label="Practice" className="card-featured">
          <div className="flex flex-wrap items-center justify-between gap-3 border-b px-3 py-2.5">
            <div role="tablist" aria-label="Practice" className="flex max-w-full gap-1 overflow-x-auto">
              {([['flashcards', 'Flashcards & quiz', Award], ['compare', 'Check my notes', GitCompare], ['ask', 'Ask my notes', Search]] as const).map(([tab, label, Icon]) => (
                <button key={tab} role="tab" aria-selected={activeTab === tab} onClick={() => setActiveTab(tab)} className={`h-[34px] px-3 text-[13px] ${navItem(activeTab === tab)}`}>
                  <Icon className="h-4 w-4" /> {label}
                </button>
              ))}
            </div>
            {activeTab === 'flashcards' && (
              <div className="flex flex-wrap items-center gap-2">
                <select aria-label="Subject" value={selectedTopic} onChange={(e) => setSelectedTopic(e.target.value)} className="field !h-[34px] !w-auto max-w-44">
                  <option value="ALL">All subjects</option>
                  {topics.map((t: string) => <option key={t} value={t}>{t}</option>)}
                </select>
                <div className={segmentGroup}>
                  <button aria-pressed={studyMode === 'cards'} onClick={() => setStudyMode('cards')} className={segment(studyMode === 'cards')}>Flashcards <Count>{flashcards.length}</Count></button>
                  <button aria-pressed={studyMode === 'quiz'} onClick={() => setStudyMode('quiz')} className={segment(studyMode === 'quiz')}>Quiz <Count>{quizQuestions.length}</Count></button>
                </div>
              </div>
            )}
          </div>

          <div className="p-4 sm:p-6">
            {activeTab === 'flashcards' && (
              deckState === 'loading' ? <div className="mx-auto max-w-2xl"><Skeleton rows={1} className="h-72" /></div>
              : deckState === 'failed' ? <LoadError what="Your cards" onRetry={() => loadDeck(selectedTopic)} />
              : flashcards.length === 0 ? (
                <EmptyState icon={BookOpen} title="No study cards for this subject yet" action={<Link to="/resources?upload=1" className="btn-primary">Add material</Link>}>
                  Cards and quiz questions are made from the notes and PDFs in your library.
                </EmptyState>
              ) : studyMode === 'cards' && currentCard ? (
                <div className="mx-auto max-w-2xl">
                  <div className="overflow-hidden rounded-xl border">
                    <Meter label="Cards seen" total={flashcards.length} parts={[{ value: cardIndex + 1, tone: 'accent', label: 'Seen' }]} />
                    <div className="flex flex-wrap items-center justify-between gap-2 px-5 pt-4 sm:px-6">
                      <div className="flex flex-wrap gap-1.5">
                        {currentCard.conceptName && <Badge tone="accent">{currentCard.conceptName}</Badge>}
                        <Badge>{displayDomain(currentCard.domain)}</Badge>
                        <TelemetryPills mastery={currentCard.masteryPct} recall={currentCard.retrievabilityPct} />
                      </div>
                      <div className="flex items-center gap-2">
                        {currentCard.id && (
                          <button
                            type="button"
                            onClick={() => setStudyTarget({ conceptId: currentCard.id, title: currentCard.conceptName || currentCard.front, domain: displayDomain(currentCard.domain) })}
                            className="btn-ghost btn-sm text-xs"
                          >
                            <BookOpen className="h-3.5 w-3.5" /> Study guide
                          </button>
                        )}
                        <span className="mono-metric text-xs text-ink-3">{cardIndex + 1} / {flashcards.length}</span>
                      </div>
                    </div>

                    <div onClick={() => setFlipped(!flipped)} className="flex min-h-52 cursor-pointer flex-col px-5 pb-4 sm:px-6">
                      {/* The key restarts the animation when the card turns or changes */}
                      <div key={`${cardIndex}-${flipped}`} className="flex flex-1 flex-col justify-center py-6 motion-safe:animate-card-flip">
                        {!flipped ? (
                          <div className="text-balance text-center text-xl font-semibold tracking-tight sm:text-2xl">{currentCard.front}</div>
                        ) : (
                          <div className="space-y-2">
                            <div className="text-base font-semibold tracking-tight">{currentCard.conceptName || currentCard.front}</div>
                            <p className="text-[15px] leading-relaxed">{currentCard.back}</p>
                            <p className="text-xs text-ink-3">
                              Source:{' '}
                              <Link to={`/resources/${currentCard.resourceId}?page=${currentCard.pageNumber || 1}`} onClick={(e) => e.stopPropagation()} className="text-link">
                                {currentCard.resourceTitle}, p. {currentCard.pageNumber}
                              </Link>
                            </p>
                          </div>
                        )}
                      </div>
                      <button type="button" className="btn-ghost btn-sm mx-auto"><RotateCw className="h-3.5 w-3.5" /> {flipped ? 'Show the term' : 'Show the explanation'} <kbd className="mono-metric ml-1 rounded border px-1 text-[10px] text-ink-3 max-sm:hidden">Space</kbd></button>
                    </div>

                    {/* Active recall: the sentence is checked against the material */}
                    <div className="space-y-3 border-t px-4 py-4 sm:px-6">
                      <form onSubmit={handleActiveRecallCheck} className="flex gap-2">
                        <input
                          type="text" value={recallInput} onChange={(e) => setRecallInput(e.target.value)}
                          aria-label={`Explain ${currentCard.front} in one sentence`} placeholder="From memory: explain it in one sentence" className="field"
                        />
                        <button type="submit" disabled={recallChecking || recallInput.trim().length < 3} className="btn-secondary !h-9">
                          {recallChecking && <Spinner />}{recallChecking ? 'Checking' : 'Check'}
                        </button>
                      </form>
                      {recallError && <Notice tone="risk" icon={TriangleAlert} role="alert">{recallError}</Notice>}
                      {recallResult?.verification && (
                        <Notice tone="none" role="status" title={humanize(recallResult.verification.verdict)}>
                          <div className="mono-metric text-xs text-ink-2">
                            Score {Math.round((recallResult.verification.comprehensionScore || 0) * 100)}%{recallResult.updatedState && `, mastery ${recallResult.updatedState.masteryPct}%`}
                          </div>
                          {recallResult.verification.missingPoints?.[0] && <p className="mt-1.5"><span className="font-medium text-warn">Missing:</span> {recallResult.verification.missingPoints[0]}</p>}
                          {recallResult.verification.misconceptions?.[0] && <p className="mt-1.5"><span className="font-medium text-risk">Misconception:</span> {recallResult.verification.misconceptions[0]}</p>}
                        </Notice>
                      )}
                    </div>

                    <div className="flex flex-wrap items-center justify-between gap-2 border-t bg-subtle/60 px-3 py-3 sm:px-4">
                      <div className="flex gap-1">
                        <button aria-label="Previous card" disabled={cardIndex === 0} onClick={() => showCard(cardIndex - 1)} className="btn-ghost btn-icon"><ChevronLeft className="h-4 w-4" /></button>
                        <button aria-label="Next card" disabled={cardIndex >= flashcards.length - 1} onClick={() => showCard(cardIndex + 1)} className="btn-ghost btn-icon"><ChevronRight className="h-4 w-4" /></button>
                      </div>
                      <div role="group" aria-label="How well did you know it?" className="grid grid-cols-4 gap-1.5 max-sm:w-full">
                        {GRADES.map(({ grade, label, color }) => (
                          <button key={grade} onClick={() => handleFsrsReview(currentCard, grade)} className="btn-secondary max-sm:px-1.5">
                            <span className={color}>{label}</span> <span className="mono-metric text-xs text-ink-3">{grade}</span>
                          </button>
                        ))}
                      </div>
                    </div>
                  </div>
                  {fsrsToast && <p role="status" className="mt-3 text-center text-[13px] text-ok">{fsrsToast}</p>}
                  {fsrsError && <Notice tone="risk" icon={TriangleAlert} role="alert" className="mt-3">{fsrsError}</Notice>}
                </div>
              ) : quizFinished ? (
                <div className="mx-auto max-w-md space-y-3 py-6 text-center">
                  <h2 className="text-base font-semibold">Quiz complete</h2>
                  <div className="text-5xl font-semibold tabular-nums tracking-tight">{quizQuestions.length > 0 ? Math.round((quizScore / quizQuestions.length) * 100) : 0}%</div>
                  <p className="text-sm text-ink-2">
                    You answered {quizScore} of {quizQuestions.length} correctly. Your mastery and recommendations are up to date.
                  </p>
                  <div className="flex flex-wrap justify-center gap-2 pt-1">
                    <button onClick={() => loadDeck(selectedTopic)} className="btn-primary">
                      <RotateCw className="h-4 w-4" /> Restart the quiz
                    </button>
                    <button onClick={() => setStudyMode('cards')} className="btn-secondary">
                      Back to flashcards
                    </button>
                  </div>
                </div>
              ) : currentQuiz ? (
                <div className="mx-auto max-w-2xl space-y-4">
                  <Meter label="Quiz progress" total={quizQuestions.length} parts={[{ value: quizIndex + (selectedOption ? 1 : 0), tone: 'accent', label: 'Answered' }]} />
                  <div className="flex flex-wrap items-center justify-between gap-2 text-[13px] text-ink-2">
                    <span className="flex items-center gap-2">
                      <span className="tabular-nums">Question {quizIndex + 1} of {quizQuestions.length}</span>
                      {currentQuiz.questionType && <Badge>{humanize(currentQuiz.questionType)}</Badge>}
                    </span>
                    <span>Score <span className="mono-metric font-semibold text-ink">{quizScore} / {quizAnswered}</span></span>
                  </div>
                  <p className="whitespace-pre-line text-base font-medium leading-relaxed">{currentQuiz.prompt}</p>
                  <div className="grid gap-2">
                    {currentQuiz.options.map((opt: string, optIdx: number) => {
                      const look = selectedOption === null ? ''
                        : opt === currentQuiz.answer ? 'choice-right'
                        : opt === selectedOption ? 'choice-wrong' : 'opacity-60';
                      return <button key={`${optIdx}-${opt}`} disabled={selectedOption !== null} onClick={() => handleSelectQuizOption(opt)} className={`choice ${look}`}>{opt}</button>;
                    })}
                  </div>
                  {quizError && <Notice tone="warn" icon={TriangleAlert} role="alert">{quizError}</Notice>}
                  {selectedOption !== null && (
                    <div className="space-y-4 border-t pt-4">
                      {currentQuiz.explanation && <p className="text-[13px] leading-relaxed text-ink-2">{currentQuiz.explanation}</p>}
                      {quizMasteryPct !== null && (
                        <p className="mono-metric text-xs text-ok">Updated mastery: {quizMasteryPct}%</p>
                      )}
                      <div className="flex flex-wrap items-center justify-between gap-3">
                        <Link to={`/resources/${currentQuiz.resourceId}`} className="text-link text-[13px]">{currentQuiz.resourceTitle}, p. {currentQuiz.pageNumber}</Link>
                        {quizIndex < quizQuestions.length - 1
                          ? <button onClick={() => { setQuizIndex(quizIndex + 1); setSelectedOption(null); setQuizError(null); setQuizMasteryPct(null); }} className="btn-primary">Next question</button>
                          : <button onClick={() => setQuizFinished(true)} className="btn-primary">Finish the quiz</button>}
                      </div>
                    </div>
                  )}
                </div>
              ) : <EmptyState icon={Layers} title="No quiz questions for this subject yet">Add more material on it to get questions.</EmptyState>
            )}

            {activeTab === 'compare' && (
              resources.length < 2 ? (
                <EmptyState icon={GitCompare} title="Comparing takes two materials" action={<Link to="/resources?upload=1" className="btn-primary">Add material</Link>}>
                  Add a textbook or website and your own notes, then see what your notes miss.
                </EmptyState>
              ) : (
                <div className="space-y-6">
                  <form onSubmit={handleCompareNotes} className="grid items-end gap-3 md:grid-cols-[1fr_1fr_auto]">
                    {([['Reference (textbook or website)', refId, setRefId], ['Your notes', notesId, setNotesId]] as const).map(([label, value, onChange]) => (
                      <Labeled key={label} label={label}>
                        <select value={value} onChange={(e) => onChange(e.target.value)} className="field">
                          {resources.map((r: any) => <option key={r.id} value={r.id}>{r.title} ({r.topic || 'General'})</option>)}
                        </select>
                      </Labeled>
                    ))}
                    <button type="submit" disabled={comparing} className="btn-primary !h-9">{comparing && <Spinner />}{comparing ? 'Comparing' : 'Compare'}</button>
                  </form>
                  {compareError && <Notice tone="warn" icon={TriangleAlert} role="alert">{compareError}</Notice>}

                  {compareResult && (
                    <>
                      <div>
                        <div className="mb-2 flex items-baseline justify-between gap-3">
                          <span className="text-[13px] text-ink-2">Your notes cover {compareResult.coveredCount} topics and miss {compareResult.missingCount}</span>
                          <span className="mono-metric text-lg font-semibold">{compareResult.coveragePct}%</span>
                        </div>
                        <Meter thick label="Notes coverage" parts={[{ value: compareResult.coveragePct, tone: 'ok', label: 'Covered' }]} />
                      </div>
                      <div className="grid gap-6 md:grid-cols-2">
                        <div>
                          <h3 className="flex items-center gap-2 text-[13px] font-semibold"><TriangleAlert className="h-4 w-4 text-warn" /> Missing from your notes <Count>{compareResult.missing?.length || 0}</Count></h3>
                          <div className="mt-2.5 flex flex-wrap gap-1.5">
                            {(compareResult.missing || []).map((m: any) => <Badge key={m.id} tone="warn">{m.name}</Badge>)}
                            {compareResult.missing?.length === 0 && <span className="text-[13px] text-ink-2">Nothing is missing.</span>}
                          </div>
                        </div>
                        <div>
                          <h3 className="flex items-center gap-2 text-[13px] font-semibold"><CircleCheck className="h-4 w-4 text-ok" /> Covered <Count>{compareResult.covered?.length || 0}</Count></h3>
                          <div className="mt-2.5 flex flex-wrap gap-1.5">
                            {(compareResult.covered || []).map((c: any) => <Badge key={c.id} tone="ok">{c.name}</Badge>)}
                            {compareResult.covered?.length === 0 && <span className="text-[13px] text-ink-2">The two have no topic in common.</span>}
                          </div>
                        </div>
                      </div>

                      {compareResult.contradictions?.length > 0 && (
                        <div>
                          <h3 className="flex items-center gap-2 text-[13px] font-semibold"><CircleHelp className="h-4 w-4 text-risk" /> Statements to double-check <Count>{compareResult.contradictions.length}</Count></h3>
                          <ul className="mt-2.5 space-y-3">
                            {compareResult.contradictions.map((cf: any, idx: number) => (
                              <li key={idx} className="rounded-lg border">
                                <div className="flex items-center justify-between gap-2 border-b px-4 py-2.5"><span className="text-[13px] font-semibold">{cf.conceptName}</span><StatusBadge status={cf.nliLabel} /></div>
                                <div className="grid text-[13px] leading-relaxed text-ink-2 max-md:divide-y md:grid-cols-2 md:divide-x">
                                  <div className="p-4"><div className="mb-1 text-xs text-ink-3">Reference, p. {cf.refPage}</div>{cf.refSnippet}…</div>
                                  <div className="p-4"><div className="mb-1 text-xs text-ink-3">Your notes, p. {cf.notesPage}</div>{cf.notesSnippet}…</div>
                                </div>
                              </li>
                            ))}
                          </ul>
                        </div>
                      )}
                    </>
                  )}
                </div>
              )
            )}

            {activeTab === 'ask' && (
              <div className="space-y-6">
                <form onSubmit={handleAsk} className="flex flex-col gap-2 sm:flex-row">
                  <select aria-label="Topic" value={askTopic} onChange={(e) => setAskTopic(e.target.value)} className="field sm:!w-44">
                    <option value="ALL">All topics</option>
                    {topics.map((t: string) => <option key={t} value={t}>{t}</option>)}
                  </select>
                  <input type="text" aria-label="Question" value={question} onChange={(e) => setQuestion(e.target.value)} placeholder="Ask anything your material covers" className="field sm:flex-1" />
                  <button type="submit" disabled={searching || !question.trim()} className="btn-primary !h-9">{searching && <Spinner />}{searching ? 'Searching' : 'Ask'}</button>
                </form>
                {askError && <Notice tone="risk" icon={TriangleAlert} role="alert">{askError}</Notice>}
                {searchResult && <GroundedAnswer result={searchResult} onAsk={runAskQuery} />}
              </div>
            )}
          </div>
        </section>

        <PlacementNextStep />

        {/* Secondary telemetry: Recommended next actions & topic readiness */}
        <div className="grid items-start gap-6 lg:grid-cols-12">
          <Card
            icon={Sparkles} title="Recommended next actions" className="lg:col-span-7"
            action={<Link to="/learn" className="text-link text-[13px]">All study paths</Link>}
          >
            {baseState === 'loading' ? <Skeleton rows={4} className="h-24" /> : shownRecommendations.length === 0 ? (
              <EmptyState icon={Sparkles} title="No recommendations yet">They appear once you have studied or searched a topic.</EmptyState>
            ) : (
              <ul className="-my-4 divide-y">
                {shownRecommendations.slice(0, 5).map((rec: any) => (
                  <li key={rec.id} className="flex flex-wrap items-center gap-x-4 gap-y-3 py-4">
                    <div className="min-w-0 flex-1 basis-64">
                      <div className="flex flex-wrap items-baseline gap-x-2">
                        <span className="text-sm font-semibold">{rec.name}</span>
                        <span className="text-xs text-ink-3">{displayDomain(rec.domain)}, about <span className="tabular-nums">{rec.estimatedMinutes || 10}</span> min</span>
                      </div>
                      {rec.reasons?.length > 0 && (
                        <p className="mt-1 text-[13px] leading-relaxed text-ink-2"><span className="font-medium text-ink">Why now:</span> {rec.reasons.slice(0, 2).join('. ')}</p>
                      )}
                      {rec.topResourceId ? (
                        <p className="mt-1 text-xs text-ink-3">
                          Source:{' '}
                          <Link to={`/resources/${rec.topResourceId}?page=${rec.topPageNumber || 1}`} className="text-link font-medium">
                            {rec.topResourceTitle}, p. {rec.topPageNumber || 1}
                          </Link>
                        </p>
                      ) : (
                        <p className="mt-1 text-xs text-ink-3">No uploaded notes cover this yet — open Study guide for what to focus on &amp; sources.</p>
                      )}
                      {rec.conflictAlert && <p className="mt-1 text-[13px] text-risk">{rec.conflictAlert}</p>}
                      <div className="mt-2 flex flex-wrap gap-1.5">
                        {rec.channel && <Badge tone="accent">{humanize(rec.channel)}</Badge>}
                        <TelemetryPills mastery={rec.masteryPct ?? 20} recall={rec.retrievabilityPct} />
                      </div>
                    </div>
                    <div className="flex flex-wrap items-center gap-2">
                      <button
                        type="button"
                        onClick={() => setStudyTarget({ conceptId: rec.id, title: rec.name, domain: displayDomain(rec.domain) })}
                        className="btn-secondary btn-sm"
                      >
                        <BookOpen className="h-3.5 w-3.5" /> Study guide
                      </button>
                      <Link to="/intelligence" state={{ startSession: { conceptId: rec.id } }} className="btn-primary btn-sm">
                        Start Session <ArrowRight className="h-3.5 w-3.5" />
                      </Link>
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </Card>

          <div className="space-y-6 lg:col-span-5">
            <Card
              title="Topic readiness"
              variant="subtle"
              action={shownReadiness.length > 0 && <RadialRing value={avgReadiness} size={56} tone={avgReadiness >= 70 ? 'ok' : avgReadiness >= 40 ? 'accent' : 'warn'} label="Average" />}
            >
              {baseState === 'loading' ? <Skeleton rows={4} className="h-9" /> : shownReadiness.length === 0 ? (
                <p className="text-[13px] text-ink-2">Readiness appears once your material covers a topic.</p>
              ) : (
                <>
                  <TopicReadiness topics={shownReadiness} />
                  <div className="mt-4 flex flex-wrap gap-x-4 gap-y-1 text-xs text-ink-2">
                    <span className="flex items-center gap-1.5"><span className="h-2 w-2 rounded-full bg-ok" /> Mastered</span>
                    <span className="flex items-center gap-1.5"><span className="h-2 w-2 rounded-full bg-accent" /> Covered by material</span>
                    <span className="flex items-center gap-1.5"><span className="h-2 w-2 rounded-full bg-none-bar" /> Remaining</span>
                  </div>
                </>
              )}
            </Card>

            {topGaps.length > 0 && (
              <Card icon={Stethoscope} title="Root causes of your gaps" variant="subtle">
                <ul className="-my-3 divide-y">
                  {topGaps.slice(0, 2).map((g: any) => (
                    <li key={g.conceptId} className="py-3 text-[13px] leading-relaxed text-ink-2">
                      <div className="mb-1 flex items-center justify-between gap-2"><span className="font-medium text-ink">{g.conceptName}</span><StatusBadge status={g.severity} /></div>
                      <p>{g.diagnosis}</p>
                      <button
                        type="button"
                        onClick={() => setStudyTarget({ conceptId: g.conceptId, title: g.conceptName })}
                        className="text-link mt-1.5 inline-flex items-center gap-1 text-xs font-medium"
                      >
                        <BookOpen className="h-3.5 w-3.5" /> Study {g.conceptName} &amp; prerequisites →
                      </button>
                    </li>
                  ))}
                </ul>
              </Card>
            )}
          </div>
        </div>
      </LearningOutlook>
      {studyTarget && (
        <StudyDrawer
          target={studyTarget}
          onClose={() => setStudyTarget(null)}
          onMaterialAdded={() => {
            loadBase();
            loadDeck(selectedTopic);
            setOutlookVersion((v) => v + 1);
          }}
        />
      )}
    </Page>
  );
}
