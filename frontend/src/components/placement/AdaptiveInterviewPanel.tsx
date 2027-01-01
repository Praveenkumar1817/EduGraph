import { useEffect, useId, useRef, useState, type FormEvent, type KeyboardEvent } from 'react';
import axios from 'axios';
import { ArrowLeft, CircleAlert, Clock, Play } from 'lucide-react';
import { Card, ConfirmModal, Count, Meter, Notice, plural, reasonOf, Skeleton, Spinner } from '../kit';
import { clock, MAX_ANSWER_CHARS, MAX_CODE_CHARS, openTurn, secondsLeft, threadsOf, type Execution, type Interview, type Turn } from '../../learning/placement';
import ExecutionResult from './ExecutionResult';
import TurnCard, { Listing, TurnHeader } from './TurnCard';
import { API } from './usePlacement';

interface Draft { answer: string; code: string; language: string }
const LANGUAGES: Record<string, string> = { python: 'Python', java: 'Java', cpp: 'C++' };

/** What was typed survives a reload, but not the browser tab */
const draftKey = (turn: string) => `edugraph.placement.draft.${turn}`;
function loadDraft(turn: Turn): Draft {
  try {
    const stored = JSON.parse(sessionStorage.getItem(draftKey(turn.id)) ?? 'null') as Draft | null;
    if (stored) return stored;
  } catch { /* unreadable or blocked: start empty */ }
  const language = turn.coding?.languages[0] ?? '';
  return { answer: '', code: turn.coding?.starters[language] ?? '', language };
}
function saveDraft(turn: string, draft: Draft | null) {
  try {
    if (draft) sessionStorage.setItem(draftKey(turn), JSON.stringify(draft));
    else sessionStorage.removeItem(draftKey(turn));
  } catch { /* the page works without it */ }
}

function Timer({ deadline }: { deadline: string }) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, []);
  const left = secondsLeft(deadline, now);
  return (
    <span role="timer" aria-label={`${Math.max(0, Math.ceil(left / 60))} minutes left`} className={`mono-metric flex items-center gap-1.5 text-sm font-semibold ${left <= 0 ? 'text-risk' : left < 300 ? 'text-warn' : 'text-ink'}`}>
      <Clock className="h-4 w-4" />{left <= 0 ? 'Time is up' : clock(left)}
    </span>
  );
}

/** The editor for one question. It starts anew with each question. */
function Answer({ interview, turn, headers, onAnswered }: { interview: Interview; turn: Turn; headers: Record<string, string>; onAnswered: (interview: Interview) => void }) {
  const [draft, setDraft] = useState(() => loadDraft(turn));
  const [busy, setBusy] = useState<'sending' | 'running' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [run, setRun] = useState<Execution | null>(null);
  const inFlight = useRef(false);
  const id = useId();
  const coding = turn.coding;
  const starter = coding?.starters[draft.language] ?? '';
  /** An untouched starter is no answer */
  const program = coding && draft.code.trim() && draft.code !== starter ? draft.code : '';

  const change = (next: Partial<Draft>) => {
    const changed = { ...draft, ...next };
    setDraft(changed);
    saveDraft(turn.id, changed);
    setError(null);
  };
  const guarded = async (kind: 'sending' | 'running', action: () => Promise<void>, fallback: string) => {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(kind);
    setError(null);
    try {
      await action();
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, fallback));
    } finally {
      inFlight.current = false;
      setBusy(null);
    }
  };
  const send = (answer: string, code: string) => guarded('sending', async () => {
    const { data } = await axios.post<Interview>(`${API}/interviews/${interview.id}/answer`, { turnId: turn.id, answer, ...(code && { code, language: draft.language }) }, { headers });
    saveDraft(turn.id, null);
    onAnswered(data);
  }, 'Your answer could not be sent. It is still here; please try again.');
  const tryOut = () => guarded('running', async () => {
    const { data } = await axios.post<Execution>(`${API}/interviews/${interview.id}/run`, { turnId: turn.id, code: draft.code, language: draft.language }, { headers });
    setRun(data);
  }, 'Your program could not be run. Please try again.');
  const switchTo = (language: string) => change({ language, code: program ? draft.code : coding?.starters[language] ?? '' });
  /** Tab indents. After Escape it moves on, so that nobody is caught in the editor. */
  const leaving = useRef(false);
  const onKey = (e: KeyboardEvent<HTMLTextAreaElement>) => {
    if (e.key === 'Escape') leaving.current = true;
    else if (e.key === 'Tab' && !e.shiftKey && !leaving.current) {
      e.preventDefault();
      const el = e.currentTarget, at = el.selectionStart;
      change({ code: `${draft.code.slice(0, at)}    ${draft.code.slice(el.selectionEnd)}` });
      requestAnimationFrame(() => el.setSelectionRange(at + 4, at + 4));
    } else leaving.current = false;
  };

  return (
    <form onSubmit={(e: FormEvent) => { e.preventDefault(); send(draft.answer, program); }} className="space-y-4">
      {coding && (
        <div className="space-y-2">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <label htmlFor={`${id}-code`} className="label-text">Your program</label>
            <div className="flex items-center gap-2">
              {coding.languages.length > 1
                ? <select aria-label="Language" value={draft.language} onChange={(e) => switchTo(e.target.value)} className="field !h-7 !w-28 !py-0 !text-xs">{coding.languages.map((l) => <option key={l} value={l}>{LANGUAGES[l] ?? l}</option>)}</select>
                : <span className="text-xs text-ink-2">{LANGUAGES[draft.language] ?? draft.language}</span>}
              {coding.executable && <button type="button" onClick={tryOut} disabled={busy !== null || !draft.code.trim()} className="btn-secondary btn-sm">{busy === 'running' ? <Spinner /> : <Play className="h-3.5 w-3.5" />} Run the examples</button>}
            </div>
          </div>
          <textarea
            id={`${id}-code`} value={draft.code} onChange={(e) => change({ code: e.target.value })} onKeyDown={onKey} rows={16} maxLength={MAX_CODE_CHARS} disabled={busy === 'sending'}
            spellCheck={false} autoCapitalize="off" autoCorrect="off" wrap="off" aria-describedby={`${id}-keys`} className="field resize-y whitespace-pre !px-3.5 !py-3 !font-mono !text-[13px] !leading-relaxed"
          />
          <p id={`${id}-keys`} className="text-xs text-ink-3">{coding.executable ? 'It is run in an isolated container, with more tests than the visible ones when you send it.' : 'Programs cannot be run on this installation, so correctness will be marked as not checked.'} Tab indents; Escape, then Tab leaves the editor.</p>
          {run && <ExecutionResult execution={run} />}
        </div>
      )}
      <div>
        <label htmlFor={`${id}-answer`} className="label-text mb-1.5 block">{coding && turn.kind === 'CODING' && !turn.followUp ? 'Your approach, with time and space complexity' : 'Your answer, as you would say it'}</label>
        <textarea
          id={`${id}-answer`} value={draft.answer} onChange={(e) => change({ answer: e.target.value })} rows={coding ? 4 : 8} maxLength={MAX_ANSWER_CHARS} autoFocus={!coding} disabled={busy === 'sending'}
          className="field resize-y !px-4 !py-3 !text-[15px] !leading-[1.7]"
        />
      </div>
      {error && <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <span className="mono-metric text-xs text-ink-3">{draft.answer.length} / {MAX_ANSWER_CHARS}</span>
        <div className="flex gap-2">
          <button type="button" onClick={() => send("I don't know", '')} disabled={busy !== null} className="btn-ghost">I don't know</button>
          <button type="submit" disabled={busy !== null || (!draft.answer.trim() && !program)} className="btn-primary">{busy === 'sending' && <Spinner />}{busy === 'sending' ? (program ? 'Running and checking' : 'Checking') : 'Send'}</button>
        </div>
      </div>
    </form>
  );
}

/** An open interview: one question at a time, and what was said before */
export default function AdaptiveInterviewPanel({ interview, userId, onChanged, onClose }: { interview: Interview; userId: string; onChanged: (interview: Interview) => void; onClose: () => void }) {
  const [ending, setEnding] = useState(false);
  const [busy, setBusy] = useState<'continue' | 'end' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const headers = { 'X-User-Id': userId };
  const question = useRef<HTMLHeadingElement>(null);
  const turn = openTurn(interview);
  const answered = interview.turns.filter((t) => t.answeredAt);
  const latest = answered.at(-1);
  const thread = turn ? answered.filter((t) => t.threadId === turn.threadId) : [];
  const earlier = threadsOf(answered).filter((t) => t[0].threadId !== turn?.threadId).reverse();

  // A new question is announced and brought into view, except the first
  const shown = useRef(turn?.id);
  useEffect(() => {
    if (!turn || shown.current === turn.id) return;
    shown.current = turn.id;
    question.current?.scrollIntoView({ block: 'center' });
  }, [turn?.id]);

  const act = async (kind: 'continue' | 'end') => {
    if (busy) return;
    setBusy(kind);
    setError(null);
    try {
      const { data } = await axios.post<Interview>(`${API}/interviews/${interview.id}/${kind === 'end' ? 'complete' : 'continue'}`, null, { headers });
      onChanged(data);
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, kind === 'end' ? 'The interview could not be ended. Please try again.' : 'The next question is still not available. Please try again.'));
    } finally {
      setBusy(null);
      setEnding(false);
    }
  };

  return (
    <div className={`mx-auto space-y-5 ${turn?.coding ? 'max-w-5xl' : 'max-w-3xl'}`}>
      <div className="flex flex-wrap items-center gap-x-4 gap-y-3">
        <button type="button" onClick={onClose} title="The interview stays open, and its time goes on" className="btn-ghost btn-sm !px-2"><ArrowLeft className="h-4 w-4" /> Back</button>
        <h2 className="min-w-0 flex-1 truncate text-[15px] font-semibold tracking-tight">{interview.modeLabel}</h2>
        <Timer deadline={interview.deadline} />
        <button type="button" onClick={() => setEnding(true)} className="btn-secondary btn-sm">End interview</button>
      </div>
      <div>
        <div className="mb-2 flex justify-between gap-2 text-xs text-ink-2"><span>Questions answered</span><span className="mono-metric">{answered.length} of at most {interview.maxQuestions}</span></div>
        <Meter label="Questions answered" total={interview.maxQuestions} parts={[{ value: answered.length, tone: 'accent', label: 'Answered' }]} />
      </div>
      {error && <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>}
      {latest?.feedback && <Notice tone="none" role="status" title="Your last answer">{latest.feedback}</Notice>}

      {turn ? (
        <section aria-label="Current question" className="card-surface space-y-5 p-5 sm:p-7">
          <TurnHeader turn={turn} />
          {thread.length > 0 && (
            <details className="card-subtle px-4 py-3"><summary className="text-link text-[13px]">What this follows up on</summary><div className="mt-3 space-y-4">{thread.map((t) => <TurnCard key={t.id} turn={t} />)}</div></details>
          )}
          <h3 ref={question} className="whitespace-pre-line text-lg font-medium leading-relaxed tracking-tight">{turn.prompt}</h3>
          {turn.sources.length > 0 && <p className="text-xs text-ink-3">From {[...new Set(turn.sources.map((s) => `${s.resourceTitle ?? 'your material'}${s.pageNumber ? `, p. ${s.pageNumber}` : ''}`))].join('; ')}</p>}
          {turn.code && !turn.followUp && <Listing label="Code">{turn.code}</Listing>}
          {turn.log && !turn.followUp && <Listing label="Log">{turn.log}</Listing>}
          {turn.coding && turn.coding.examples.length > 0 && (
            <div className="grid gap-3 sm:grid-cols-2">{turn.coding.examples.map((x, i) => <div key={i} className="grid grid-cols-2 gap-2"><Listing label={`Input ${i + 1}`}>{x.stdin}</Listing><Listing label="Output">{x.expected}</Listing></div>)}</div>
          )}
          <Answer key={turn.id} interview={interview} turn={turn} headers={headers} onAnswered={onChanged} />
        </section>
      ) : interview.pending ? (
        <Card title="Your answer is saved">
          <p className="text-[13px] leading-relaxed text-ink-2">{interview.notice ?? 'The next question could not be asked yet.'}</p>
          <button type="button" onClick={() => act('continue')} disabled={busy !== null} className="btn-primary mt-4">{busy === 'continue' && <Spinner />}Go on</button>
        </Card>
      ) : <Skeleton rows={2} className="h-24" />}

      {earlier.length > 0 && (
        <details className="card-subtle px-5 py-4">
          <summary className="text-[13px] font-semibold">Earlier in this interview <Count>{plural(earlier.length, 'subject')}</Count></summary>
          <div className="mt-4 space-y-6 divide-y [&>*+*]:pt-6">{earlier.map((t) => <div key={t[0].threadId} className="space-y-4">{t.map((x) => <TurnCard key={x.id} turn={x} />)}</div>)}</div>
        </details>
      )}
      {ending && (
        <ConfirmModal
          title="End the interview?" confirmLabel="End interview" danger={false} busy={busy === 'end'} onConfirm={() => act('end')} onCancel={() => setEnding(false)}
          message={answered.length === 0 ? 'Nothing was answered yet, so there will be no evaluation.' : `Your ${plural(answered.length, 'answer')} will be evaluated. The open question does not count.`}
        />
      )}
    </div>
  );
}
