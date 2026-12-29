import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import axios from 'axios';
import { Link } from 'react-router-dom';
import { CircleCheck, CircleHelp, CircleX, Loader2, MessageSquareText, Pencil } from 'lucide-react';
import {
  countSentences, errorMessage, MAX_EXPLANATION_CHARS, MAX_SENTENCES, MIN_SENTENCES,
  type Classification, type Evidence, type FeynmanResult, type SentenceEvaluation,
} from '../learning/feynman';

const VERDICT: Record<Classification, { label: string; icon: typeof CircleCheck; color: string; frame: string }> = {
  ENTAILED: { label: 'Supported', icon: CircleCheck, color: 'text-emerald-400', frame: 'border-emerald-500/40 border-l-emerald-400' },
  CONTRADICTED: { label: 'Contradicted', icon: CircleX, color: 'text-rose-400', frame: 'border-rose-500/40 border-l-rose-500' },
  UNSUPPORTED: { label: 'Not verifiable', icon: CircleHelp, color: 'text-amber-400', frame: 'border-amber-500/40 border-l-amber-400' },
};

function Quote({ evidence }: { evidence: Evidence }) {
  const source = `${evidence.resourceTitle || 'Your material'}${evidence.pageNumber ? `, p. ${evidence.pageNumber}` : ''}`;
  return (
    <blockquote className="border-l-2 border-slate-700 pl-3 text-slate-300 break-words">
      “{evidence.quote}”
      <footer className="mt-0.5 text-[11px] text-slate-500">
        {evidence.resourceId
          ? <Link to={`/resources/${evidence.resourceId}`} className="text-indigo-300 hover:underline">{source}</Link>
          : source}
      </footer>
    </blockquote>
  );
}

function EvidenceList({ title, evidence }: { title: string; evidence?: Evidence[] | null }) {
  if (!evidence?.length) return null;
  return (
    <div className="space-y-1.5">
      <div className="font-semibold text-slate-400">{title}</div>
      {evidence.map((e) => <Quote key={`${e.chunkId}/${e.sentenceIndex}`} evidence={e} />)}
    </div>
  );
}

function Sentence({ sentence }: { sentence: SentenceEvaluation }) {
  const { label, icon: Icon, color, frame } = VERDICT[sentence.classification];
  return (
    <li className={`space-y-2.5 rounded-xl border border-l-4 bg-slate-950 p-4 ${frame}`}>
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="flex items-center gap-1.5 font-semibold text-slate-100"><Icon className={`w-4 h-4 ${color}`} /> {label}</span>
        {/* Without a verdict, the number would only say how undecided the model is */}
        {sentence.classification !== 'UNSUPPORTED' && sentence.confidence != null && (
          <span className="text-slate-500 tabular-nums">{Math.round(sentence.confidence * 100)}% confidence</span>
        )}
      </div>
      <p className="text-sm text-white break-words">{sentence.originalSentence}</p>
      {sentence.misconception
        ? <p className="text-slate-300"><strong className="text-slate-100">Misconception:</strong> {sentence.misconception}</p>
        : <p className="text-slate-400">{sentence.explanation}</p>}
      <EvidenceList title="Your material says" evidence={sentence.counterEvidence} />
      <EvidenceList title={sentence.classification === 'ENTAILED' ? 'Supported by' : 'Closest passage'} evidence={sentence.supportingEvidence} />
      {sentence.suggestedCorrection && (
        <p className="text-slate-300"><strong className="text-slate-100">To correct it:</strong> {sentence.suggestedCorrection}</p>
      )}
    </li>
  );
}

function KeyPoints({ title, points, empty }: { title: string; points: Evidence[]; empty: string }) {
  return (
    <div className="space-y-2 rounded-xl border border-slate-800 bg-slate-950 p-4">
      <h5 className="font-semibold text-slate-100">{title} ({points.length})</h5>
      {points.length === 0 ? <p className="text-slate-500">{empty}</p> : points.map((p) => <Quote key={`${p.chunkId}/${p.sentenceIndex}`} evidence={p} />)}
    </div>
  );
}

function Result({ result, onRevise }: { result: FeynmanResult; onRevise: () => void }) {
  const { evaluation, learningEvidence, updatedState } = result;
  return (
    <div className="space-y-4 text-xs" aria-live="polite">
      <div className="grid gap-3 rounded-xl border border-slate-800 bg-slate-950 p-4 sm:grid-cols-[auto_1fr] sm:items-center sm:gap-5">
        <div>
          <div className="text-3xl font-bold text-white tabular-nums">{evaluation.coverageScore}%</div>
          <div className="text-slate-400">key points covered</div>
        </div>
        <div className="space-y-2">
          <div
            role="meter" aria-label="Key points covered" aria-valuemin={0} aria-valuemax={100} aria-valuenow={evaluation.coverageScore}
            className="h-2 overflow-hidden rounded-full bg-slate-800"
          >
            <div className="h-full rounded-full bg-indigo-500 transition-all duration-500" style={{ width: `${evaluation.coverageScore}%` }} />
          </div>
          <p className="text-slate-300">{evaluation.overallFeedback}</p>
          <p className="text-slate-400">
            {learningEvidence.reason}
            {updatedState && ` Mastery is now ${updatedState.masteryPct}%, and the memory is stable for ${updatedState.stability.toFixed(1)} days.`}
          </p>
        </div>
      </div>

      {result.resolvedMisconceptions.length > 0 && (
        <p className="flex items-start gap-2 rounded-xl border border-emerald-500/40 bg-slate-950 p-4 text-slate-200">
          <CircleCheck className="w-4 h-4 shrink-0 text-emerald-400" />
          <span>Corrected since last time: {result.resolvedMisconceptions.map((m) => `“${m.claim}”`).join(', ')}</span>
        </p>
      )}
      {evaluation.misconceptionSummary && (
        <p className="flex items-start gap-2 rounded-xl border border-rose-500/40 bg-slate-950 p-4 text-slate-200">
          <CircleX className="w-4 h-4 shrink-0 text-rose-400" />
          <span><strong>To clear up:</strong> {evaluation.misconceptionSummary}</span>
        </p>
      )}

      <ol className="space-y-3">
        {evaluation.sentenceEvaluations.map((s) => <Sentence key={s.originalSentence} sentence={s} />)}
      </ol>
      <div className="grid gap-3 md:grid-cols-2">
        <KeyPoints title="Covered key points" points={evaluation.coveredKeyPoints} empty="None yet." />
        <KeyPoints title="Missing key points" points={evaluation.missingKeyPoints} empty="Nothing is missing." />
      </div>
      <button
        type="button"
        onClick={onRevise}
        className="inline-flex items-center gap-2 rounded-xl border border-slate-700 bg-slate-800 px-4 py-2 font-semibold text-slate-100 hover:bg-slate-700"
      >
        <Pencil className="w-3.5 h-3.5" /> Revise my explanation
      </button>
    </div>
  );
}

/** Feynman teach-back within a learning session: write an explanation, get every sentence checked against the material. */
export default function FeynmanPanel({ sessionId, conceptId, conceptName, headers, onWritingChange, onEvaluated }: {
  sessionId: string;
  conceptId: string;
  conceptName: string;
  headers: Record<string, string>;
  onWritingChange: (writing: boolean) => void;
  onEvaluated: () => void;
}) {
  const [view, setView] = useState<'closed' | 'writing' | 'result'>('closed');
  const [text, setText] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<FeynmanResult | null>(null);
  const editorId = useId();
  const sentences = countSentences(text);

  // The page may have moved on to another session by the time the answer arrives
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);

  const show = (next: 'closed' | 'writing' | 'result') => {
    setView(next);
    onWritingChange(next === 'writing');
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (submitting) return;
    setSubmitting(true);
    setError(null);
    try {
      const response = await axios.post<FeynmanResult>(
        `/api/learning/sessions/${sessionId}/feynman`, { explanation: text, conceptId }, { headers });
      if (mounted.current) {
        setResult(response.data);
        show('result');
      }
      onEvaluated();
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setSubmitting(false);
    }
  };

  if (view === 'closed') {
    return (
      <button
        type="button"
        onClick={() => show('writing')}
        className="inline-flex items-center gap-2 rounded-xl border border-indigo-500/50 bg-indigo-500/15 px-5 py-2.5 text-sm font-semibold text-indigo-100 hover:bg-indigo-500/30"
      >
        <MessageSquareText className="w-4 h-4" /> Explain in Your Own Words
      </button>
    );
  }

  return (
    <section aria-label={`Explain ${conceptName}`} className="space-y-4 rounded-2xl border border-indigo-500/35 bg-slate-900 p-4 sm:p-5">
      <h4 className="flex items-center gap-2 text-sm font-bold text-white">
        <MessageSquareText className="w-4 h-4 text-indigo-400" /> Explain “{conceptName}” in your own words
      </h4>
      {view === 'result' && result ? (
        <Result result={result} onRevise={() => show('writing')} />
      ) : (
        <form onSubmit={handleSubmit} className="space-y-3">
          <label htmlFor={editorId} className="block text-xs leading-relaxed text-slate-300">
            Write {MIN_SENTENCES} to {MAX_SENTENCES} complete sentences, as if you were teaching a friend. Name what each sentence is
            about. Every sentence is compared with your uploaded material; what the material does not mention is not held against you.
          </label>
          <textarea
            id={editorId}
            value={text}
            onChange={(e) => {
              setText(e.target.value);
              setError(null);
            }}
            maxLength={MAX_EXPLANATION_CHARS}
            rows={6}
            required
            autoFocus
            disabled={submitting}
            aria-describedby={`${editorId}-count`}
            className="w-full resize-y rounded-xl border border-slate-700 bg-slate-950 px-3 py-2.5 text-sm leading-relaxed text-white focus:border-indigo-500 focus:outline-none disabled:opacity-60"
          />
          <div className="flex flex-wrap items-center justify-between gap-3">
            <span id={`${editorId}-count`} className="text-xs text-slate-500 tabular-nums">
              {sentences} {sentences === 1 ? 'sentence' : 'sentences'} · {text.length} / {MAX_EXPLANATION_CHARS} characters
            </span>
            <div className="flex gap-2">
              <button
                type="button"
                onClick={() => show(result ? 'result' : 'closed')}
                disabled={submitting}
                className="rounded-xl px-4 py-2 text-xs font-semibold text-slate-400 hover:text-white disabled:opacity-50"
              >
                Cancel
              </button>
              <button
                type="submit"
                disabled={submitting || !text.trim()}
                className="inline-flex items-center gap-2 rounded-xl bg-indigo-600 px-5 py-2 text-xs font-semibold text-white hover:bg-indigo-500 disabled:opacity-50"
              >
                {submitting && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
                {submitting ? 'Checking against your material…' : 'Check my explanation'}
              </button>
            </div>
          </div>
          {error && <p role="alert" className="rounded-xl border border-rose-500/40 bg-slate-950 p-3 text-xs text-slate-200">{error}</p>}
        </form>
      )}
    </section>
  );
}
