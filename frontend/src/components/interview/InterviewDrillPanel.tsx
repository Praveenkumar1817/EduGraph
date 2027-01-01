import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import axios from 'axios';
import { Link } from 'react-router-dom';
import { ArrowLeft, ArrowRight, BookOpen, CircleAlert, CircleCheck, Cpu, RotateCcw, Sparkles, Target } from 'lucide-react';
import { Badge, Card, humanize, Meter, Notice, plural, Skeleton, Spinner } from '../kit';
import { segment, segmentGroup } from '../ui';
import { countSentences, errorMessage } from '../../learning/feynman';
import {
  countWords, DIFFICULTIES, isAnswered, MAX_ANSWER_CHARS, mergeQuestions, missingPrerequisite, nextUnanswered, percent, questionRequest, signed,
  type AnswerResult, type Difficulty, type Gap, type InterviewSession, type Question,
} from '../../learning/interview';
import InterviewScorecard from './InterviewScorecard';

const MODES = {
  OLLAMA: { label: 'Ollama', icon: Sparkles, title: 'Worded by the local language model, from your material' },
  DETERMINISTIC_FALLBACK: { label: 'Local Grounded', icon: Cpu, title: 'Made from your material without a language model' },
};

/** The passages a question was made from. They are quoted only after the first answer, or they would give it away. */
function Sources({ question }: { question: Question }) {
  const answered = isAnswered(question);
  return (
    <details>
      <summary className="text-link w-fit text-[13px]">Based on {plural(question.sources.length, 'passage')} of your material</summary>
      <ul className="mt-2.5 grid gap-2.5 sm:grid-cols-2">
        {question.sources.map((s, i) => (
          <li key={`${s.chunkId}/${i}`} className="card-subtle min-w-0 px-4 py-3 text-[13px] leading-relaxed">
            <div className="flex flex-wrap items-center gap-1.5 text-xs">
              {s.pageNumber != null && s.pageNumber > 0 && <span className="mono-metric font-medium">[Page {s.pageNumber}]</span>}
              {s.resourceId && answered ? <Link to={`/resources/${s.resourceId}?page=${s.pageNumber || 1}`} className="text-link">{s.resourceTitle || 'Your material'}</Link> : <span>{s.resourceTitle || 'Your material'}</span>}
            </div>
            {s.quote && <p className="mt-1.5 break-words">“{s.quote}”</p>}
          </li>
        ))}
      </ul>
      {!answered && <p className="mt-2 text-xs text-ink-2">The passages are quoted after your first answer.</p>}
    </details>
  );
}

/** One mock interview: question by question, each answer checked against the student's own material */
export default function InterviewDrillPanel({ session: initial, gaps, headers, onChanged, onConvert, onClose }: {
  /** With its questions. Mount the panel anew for another session. */
  session: InterviewSession;
  gaps: Gap[];
  headers: Record<string, string>;
  /** An answer was graded, so readiness and history are out of date */
  onChanged: () => void;
  onConvert: () => void;
  onClose: () => void;
}) {
  const [session, setSession] = useState(initial);
  const [questions, setQuestions] = useState<Question[]>(initial.questions ?? []);
  const [currentId, setCurrentId] = useState<string | null>(() => nextUnanswered(initial.questions ?? [], null, null)?.id ?? null);
  const [difficulty, setDifficulty] = useState<Difficulty | null>(null);
  const [drafts, setDrafts] = useState<Record<string, string>>({});
  const [retrying, setRetrying] = useState(false);
  const [showHint, setShowHint] = useState(false);
  const [elapsedSec, setElapsedSec] = useState(0);
  const [busy, setBusy] = useState<'asking' | 'grading' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const editorId = useId();
  const top = useRef<HTMLDivElement>(null);
  /** Set before the first render after a click, so a double click cannot send twice */
  const inFlight = useRef(false);
  const mounted = useRef(true);
  const url = `/api/interview/sessions/${session.id}`;

  const question = questions.find((q) => q.id === currentId) ?? null;
  const attempt = question?.attempts.at(-1);
  const answered = questions.filter(isAnswered).length;
  const planned = Math.max(session.questionCount, questions.length);
  const text = (question && drafts[question.id]) ?? '';

  useEffect(() => {
    const timer = window.setInterval(() => setElapsedSec((s) => s + 1), 1000);
    return () => window.clearInterval(timer);
  }, []);

  const show = (id: string | null) => {
    setCurrentId(id);
    setRetrying(false);
    setShowHint(false);
    setError(null);
    top.current?.scrollIntoView({ block: 'start' });
  };

  const ask = async (wanted: Difficulty | null) => {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy('asking');
    setError(null);
    try {
      const { data } = await axios.post<{ questions: Question[] }>(`${url}/generate-questions`, questionRequest(session, questions.length, wanted), { headers });
      if (!mounted.current) return;
      setQuestions((known) => mergeQuestions(known, data.questions));
      show(data.questions[0]?.id ?? null);
    } catch (err) {
      if (mounted.current) setError(errorMessage(err));
    } finally {
      inFlight.current = false;
      if (mounted.current) setBusy(null);
    }
  };

  // A new session starts with its first questions
  useEffect(() => {
    mounted.current = true;
    if (questions.length === 0) ask(null);
    return () => { mounted.current = false; };
  }, []);

  const next = (wanted = difficulty) => {
    const waiting = nextUnanswered(questions, currentId, wanted);
    if (waiting) show(waiting.id);
    else if (answered >= session.questionCount) show(null);
    else ask(wanted);
  };

  const choose = (wanted: Difficulty | null) => {
    setDifficulty(wanted);
    if (wanted && question?.difficulty !== wanted) {
      const waiting = nextUnanswered(questions, currentId, wanted);
      if (waiting) show(waiting.id);
      else ask(wanted);
    }
  };

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!question || !text.trim() || inFlight.current) return;
    inFlight.current = true;
    setBusy('grading');
    setError(null);
    try {
      const { data } = await axios.post<AnswerResult>(`${url}/questions/${question.id}/evaluate`, { answer: text }, { headers });
      onChanged();
      if (!mounted.current) return;
      setQuestions((known) => mergeQuestions(known, [data.question]));
      setSession((s) => ({ ...s, currentReadinessPct: data.readinessPct, status: data.sessionStatus }));
      show(question.id);
    } catch (err) {
      if (mounted.current) setError(errorMessage(err));
    } finally {
      inFlight.current = false;
      if (mounted.current) setBusy(null);
    }
  };

  const readiness = session.currentReadinessPct;
  const gained = readiness != null && session.initialReadinessPct != null ? signed(readiness - session.initialReadinessPct) : null;
  const prerequisite = question && missingPrerequisite(gaps, question.conceptId);
  const study = prerequisite ?? (question && attempt && attempt.evaluation.rubricBand !== 'STRONG' ? question : null);
  /** Everything asked so far is answered */
  const caughtUp = !question && questions.length > 0 && busy !== 'asking';
  const finished = answered >= session.questionCount;

  return (
    <div ref={top} className="mx-auto max-w-3xl scroll-mt-6 space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
        <div className="flex min-w-0 items-center gap-2">
          <button type="button" onClick={onClose} className="btn-ghost btn-sm shrink-0 !px-2"><ArrowLeft className="h-4 w-4" /> Readiness</button>
          <h2 className="text-[15px] font-semibold tracking-tight">{session.roleTitle}{session.targetCompany && ` at ${session.targetCompany}`}</h2>
        </div>
        <div role="group" aria-label="Difficulty" className={segmentGroup}>
          <button type="button" aria-pressed={difficulty === null} disabled={busy !== null} onClick={() => choose(null)} className={segment(difficulty === null)}>All</button>
          {DIFFICULTIES.map((d) => (
            <button key={d} type="button" aria-pressed={difficulty === d} disabled={busy !== null} onClick={() => choose(d)} className={segment(difficulty === d)}>{humanize(d)}</button>
          ))}
        </div>
      </div>

      <div className="card-subtle grid gap-x-8 gap-y-3 px-4 py-3.5 sm:grid-cols-2">
        <div>
          <div className="flex justify-between gap-2 text-xs text-ink-2"><span>Answered</span><span className="mono-metric font-medium text-ink">{answered} of {planned}</span></div>
          <div className="mt-2"><Meter label="Questions answered" total={planned} parts={[{ value: answered, tone: 'accent', label: 'Answered' }]} /></div>
        </div>
        <div>
          <div className="flex items-center justify-between gap-2 text-xs text-ink-2">
            <span>Readiness for the role</span>
            <span className="mono-metric font-medium text-ink">{percent(readiness)}{gained && <span key={gained} className={`ml-1.5 rounded px-1 ${gained.startsWith('+') ? 'text-ok' : 'text-risk'} animate-cite`}>{gained}</span>}</span>
          </div>
          <div className="mt-2"><Meter label="Readiness" parts={[{ value: readiness ?? 0, tone: 'ok', label: 'Readiness' }]} /></div>
        </div>
      </div>

      {questions.length > 1 && (
        <nav aria-label="Questions of this drill" className="flex flex-wrap gap-1.5">
          {questions.map((q, i) => (
            <button
              key={q.id} type="button" onClick={() => show(q.id)} disabled={busy !== null} aria-current={q.id === currentId ? 'step' : undefined}
              aria-label={`Question ${i + 1}, ${q.conceptName}, ${isAnswered(q) ? 'answered' : 'open'}`} title={`${q.conceptName}, ${humanize(q.difficulty)}`}
              className={`mono-metric flex h-7 min-w-7 items-center justify-center gap-1 rounded-md border px-1.5 text-xs transition-colors duration-150 ${
                q.id === currentId ? 'border-accent bg-accent-tint font-semibold text-accent-text' : 'text-ink-2 hover:bg-subtle hover:text-ink'}`}
            >
              {i + 1}{isAnswered(q) && <CircleCheck className="h-3 w-3 text-ok" />}
            </button>
          ))}
        </nav>
      )}

      {error && (
        <Notice tone="risk" icon={CircleAlert} role="alert">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <span>{error}</span>
            {!question && !caughtUp && <button type="button" onClick={() => ask(difficulty)} disabled={busy !== null} className="btn-secondary btn-sm">Try again</button>}
          </div>
        </Notice>
      )}

      {busy === 'asking' ? (
        <Card><p role="status" className="mb-4 flex items-center gap-2 text-[13px] text-ink-2"><Spinner /> Looking for the next question in your material</p><Skeleton rows={2} className="h-16" /></Card>
      ) : question ? (
        <section aria-label={`Question about ${question.conceptName}`} className="card-surface space-y-5 p-5 sm:p-8">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-sm font-semibold">{question.conceptName}</span>
              <Badge>{humanize(question.difficulty)}</Badge>
              <Badge mono title="BKT: how likely you have mastered it">Mastery {question.masteryPct == null ? 'not tested' : `${question.masteryPct}%`}</Badge>
              <Badge icon={MODES[question.generationMode].icon} title={MODES[question.generationMode].title}>{MODES[question.generationMode].label}</Badge>
            </div>
            <div className="flex items-center gap-2">
              <span className="mono-metric text-xs text-ink-2" title="Elapsed mock interview time">
                {String(Math.floor(elapsedSec / 60)).padStart(2, '0')}:{String(elapsedSec % 60).padStart(2, '0')}
              </span>
              {!attempt && (
                <button type="button" onClick={() => setShowHint((h) => !h)} className="btn-secondary btn-sm">
                  {showHint ? 'Hide Hint' : 'Answer Framework'}
                </button>
              )}
            </div>
          </div>
          {showHint && !attempt && (
            <div className="card-subtle px-4 py-3 text-xs leading-relaxed text-ink-2">
              <strong className="text-ink">Interview Structure:</strong> 1) Crisp definition of {question.conceptName} → 2) Internal mechanism / how it works → 3) Trade-off, failure mode, or complexity (aim for {question.expectedPointCount} key points grounded in your notes).
            </div>
          )}
          <p className="text-lg font-medium leading-relaxed tracking-tight">{question.prompt}</p>

          {attempt && !retrying ? (
            <>
              <InterviewScorecard key={attempt.id} attempt={attempt} />
              <Sources question={question} />
              <div className="flex flex-wrap gap-2 border-t pt-5">
                <button type="button" onClick={() => next()} className="btn-primary">Next Question <ArrowRight className="h-4 w-4" /></button>
                <button type="button" onClick={() => { setRetrying(true); setError(null); }} className="btn-secondary"><RotateCcw className="h-3.5 w-3.5" /> Retry for Practice</button>
                {study && (
                  <Link to={`/learn?concept=${encodeURIComponent(study.conceptId)}`} title={prerequisite ? `${question.conceptName} builds on it` : undefined} className="btn-secondary min-w-0 !shrink">
                    <BookOpen className="h-3.5 w-3.5 shrink-0" /><span className="truncate">{prerequisite ? 'Study Missing Prerequisite' : 'Study'}: {study.conceptName}</span> <ArrowRight className="h-3.5 w-3.5 shrink-0" />
                  </Link>
                )}
              </div>
            </>
          ) : (
            <>
              <form onSubmit={submit} className="space-y-3">
                <label htmlFor={editorId} className="block text-[13px] leading-relaxed text-ink-2">
                  Answer as you would in the interview, in full sentences and your own words. A good answer makes {plural(question.expectedPointCount, 'point')}.
                </label>
                <textarea
                  id={editorId} key={question.id} value={text} rows={9} required autoFocus maxLength={MAX_ANSWER_CHARS} disabled={busy !== null}
                  onChange={(e) => { setDrafts({ ...drafts, [question.id]: e.target.value }); setError(null); }}
                  aria-describedby={`${editorId}-count`}
                  className="field resize-y !px-4 !py-3 !text-[15px] !leading-[1.7] disabled:opacity-60"
                />
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <span id={`${editorId}-count`} className="text-xs text-ink-2">
                    <span className="mono-metric font-semibold text-ink">{countWords(text)}</span> words, <span className="mono-metric font-semibold text-ink">{countSentences(text)}</span> sentences
                    <span className="mono-metric ml-3 text-ink-3">{text.length} / {MAX_ANSWER_CHARS}</span>
                  </span>
                  <div className="flex gap-2">
                    {retrying
                      ? <button type="button" onClick={() => setRetrying(false)} disabled={busy !== null} className="btn-ghost">Cancel</button>
                      : <button type="button" onClick={() => next()} disabled={busy !== null || !nextUnanswered(questions, currentId, difficulty)} className="btn-ghost">Skip for now</button>}
                    <button type="submit" disabled={busy !== null || !text.trim()} className="btn-primary">
                      {busy === 'grading' && <Spinner />}{busy === 'grading' ? 'Checking against your material' : 'Submit Answer'}
                    </button>
                  </div>
                </div>
              </form>
              <Sources question={question} />
            </>
          )}
        </section>
      ) : caughtUp && (
        <Card icon={CircleCheck} title={finished ? 'Drill finished' : 'Ready for the next question'}>
          <p className="text-[13px] leading-relaxed text-ink-2">
            You answered {answered} of {plural(planned, 'question')}. Your readiness went from {percent(session.initialReadinessPct)} to {percent(readiness)}.
            Select a number above to look at an answer again.
          </p>
          <div className="mt-4 flex flex-wrap gap-2">
            <button type="button" onClick={() => ask(difficulty)} className="btn-primary">{finished ? 'Ask me more' : 'Next Question'}</button>
            <button type="button" onClick={onConvert} className="btn-secondary"><Target className="h-4 w-4" /> Convert Top Gaps to Study Goal</button>
            <button type="button" onClick={onClose} className="btn-ghost">Back to readiness</button>
          </div>
        </Card>
      )}
    </div>
  );
}
