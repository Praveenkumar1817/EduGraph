import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import axios from 'axios';
import { Link } from 'react-router-dom';
import { BookOpen, BookX, CircleCheck, CircleHelp, CircleX, MessageSquareText, Pencil } from 'lucide-react';
import { Badge, Count, Meter, Notice, Spinner, type Tone } from './kit';
import {
  countSentences, errorMessage, MAX_EXPLANATION_CHARS, MAX_SENTENCES, MIN_SENTENCES,
  type Classification, type Evidence, type FeynmanResult, type SentenceEvaluation,
} from '../learning/feynman';

const VERDICT: Record<Classification, { label: string; icon: typeof CircleCheck; tone: Tone }> = {
  ENTAILED: { label: 'Supported', icon: CircleCheck, tone: 'ok' },
  CONTRADICTED: { label: 'Contradicted', icon: CircleX, tone: 'risk' },
  UNSUPPORTED: { label: 'Not Verifiable', icon: CircleHelp, tone: 'none' },
};

export function Quote({ evidence }: { evidence: Evidence }) {
  const title = evidence.resourceTitle || 'Your material';
  return (
    <blockquote className="break-words text-[13px] leading-relaxed">
      “{evidence.quote}”
      <footer className="mt-1 flex flex-wrap items-center gap-1.5 text-xs text-ink-2">
        {evidence.pageNumber != null && evidence.pageNumber > 0 && <span className="mono-metric font-medium">[Page {evidence.pageNumber}]</span>}
        {evidence.resourceId ? <Link to={`/resources/${evidence.resourceId}`} className="text-link">{title}</Link> : title}
      </footer>
    </blockquote>
  );
}

export function EvidenceList({ title, evidence }: { title?: string; evidence?: Evidence[] | null }) {
  if (!evidence?.length) return null;
  return (
    <div className="space-y-2">
      {title && <div className="text-xs font-medium text-ink-2">{title}</div>}
      {evidence.map((e) => <Quote key={`${e.chunkId}/${e.sentenceIndex}`} evidence={e} />)}
    </div>
  );
}

/** One row of the audit. What contradicts the material is spelled out; the rest can be opened. */
function Sentence({ sentence, number }: { sentence: SentenceEvaluation; number: number }) {
  const { label, icon, tone } = VERDICT[sentence.classification];
  const contradicted = sentence.classification === 'CONTRADICTED';
  return (
    <li className="px-4 py-3.5">
      <div className="flex items-start gap-3">
        <span className="mono-metric mt-0.5 w-4 shrink-0 text-xs text-ink-3">{number}</span>
        <p className="min-w-0 flex-1 break-words text-sm leading-relaxed">{sentence.originalSentence}</p>
        <div className="flex shrink-0 flex-col items-end gap-1 sm:flex-row sm:items-center sm:gap-2.5">
          {/* Without a verdict, the number would only say how undecided the model is */}
          {sentence.classification !== 'UNSUPPORTED' && sentence.confidence != null && (
            <span className="mono-metric text-xs text-ink-2 max-sm:order-2" title="Confidence of the check">{sentence.confidence.toFixed(2)}</span>
          )}
          <Badge tone={tone} icon={icon}>{label}</Badge>
        </div>
      </div>
      <div className="ml-7 mt-2.5 space-y-3 text-[13px] leading-relaxed">
        {sentence.misconception
          ? <p><span className="font-medium">Misconception:</span> {sentence.misconception}</p>
          : <p className="text-ink-2">{sentence.explanation}</p>}
        {contradicted && (sentence.counterEvidence?.length || sentence.suggestedCorrection) ? (
          <div className="space-y-3 rounded-lg border border-risk-line bg-risk-tint px-4 py-3">
            <EvidenceList title="Your material says" evidence={sentence.counterEvidence} />
            {sentence.suggestedCorrection && <p><span className="font-medium">To correct it:</span> {sentence.suggestedCorrection}</p>}
          </div>
        ) : (
          <>
            <EvidenceList title="Your material says" evidence={sentence.counterEvidence} />
            {sentence.suggestedCorrection && <p><span className="font-medium">To correct it:</span> {sentence.suggestedCorrection}</p>}
          </>
        )}
        {(sentence.supportingEvidence?.length ?? 0) > 0 && (
          <details className="group">
            <summary className="text-link w-fit text-xs">{sentence.classification === 'ENTAILED' ? 'Supported by' : 'Closest passage'}</summary>
            <div className="mt-2 border-l pl-3"><EvidenceList evidence={sentence.supportingEvidence} /></div>
          </details>
        )}
      </div>
    </li>
  );
}

function KeyPoints({ title, points, empty }: { title: string; points: Evidence[]; empty: string }) {
  return (
    <div>
      <h5 className="text-[13px] font-semibold">{title} <Count>{points.length}</Count></h5>
      <div className="mt-2 space-y-3">
        {points.length === 0 ? <p className="text-[13px] text-ink-2">{empty}</p> : points.map((p) => <Quote key={`${p.chunkId}/${p.sentenceIndex}`} evidence={p} />)}
      </div>
    </div>
  );
}

function Result({ result, onRevise }: { result: FeynmanResult; onRevise: () => void }) {
  const { evaluation, learningEvidence, updatedState } = result;
  return (
    <div className="space-y-6" aria-live="polite">
      <div className="grid gap-x-6 gap-y-3 sm:grid-cols-[auto_1fr] sm:items-center">
        <div>
          <div className="text-4xl font-semibold tabular-nums tracking-tight">{evaluation.coverageScore}%</div>
          <div className="text-xs text-ink-2">key points covered</div>
        </div>
        <div className="space-y-2 text-[13px] leading-relaxed">
          <div role="meter" aria-label="Key points covered" aria-valuemin={0} aria-valuemax={100} aria-valuenow={evaluation.coverageScore}>
            <Meter thick label="Key points covered" parts={[{ value: evaluation.coverageScore, tone: 'accent', label: 'Covered' }]} />
          </div>
          <p>{evaluation.overallFeedback}</p>
          <p className="text-ink-2">
            {learningEvidence.reason}
            {updatedState && ` Mastery is now ${updatedState.masteryPct}%, and the memory is stable for ${updatedState.stability.toFixed(1)} days.`}
          </p>
        </div>
      </div>

      {result.resolvedMisconceptions.length > 0 && (
        <Notice tone="ok" icon={CircleCheck}>Corrected since last time: {result.resolvedMisconceptions.map((m) => `“${m.claim}”`).join(', ')}</Notice>
      )}
      {evaluation.misconceptionSummary && (
        <Notice tone="risk" icon={CircleX}><strong className="font-semibold">To clear up:</strong> {evaluation.misconceptionSummary}</Notice>
      )}

      <div>
        <h5 className="mb-2 text-[13px] font-semibold">Sentence by sentence</h5>
        <ol className="divide-y rounded-lg border">
          {evaluation.sentenceEvaluations.map((s, i) => <Sentence key={s.originalSentence} sentence={s} number={i + 1} />)}
        </ol>
      </div>
      <div className="grid gap-6 md:grid-cols-2">
        <KeyPoints title="Covered key points" points={evaluation.coveredKeyPoints} empty="None yet." />
        <KeyPoints title="Missing key points" points={evaluation.missingKeyPoints} empty="Nothing is missing." />
      </div>
      <button type="button" onClick={onRevise} className="btn-secondary"><Pencil className="h-3.5 w-3.5" /> Revise my explanation</button>
    </div>
  );
}

/** Feynman teach-back within a learning session: write an explanation, get every sentence checked against the material. */
export default function FeynmanPanel({ sessionId, conceptId, conceptName, headers, referenceShown, onWritingChange, onEvaluated }: {
  sessionId: string;
  conceptId: string;
  conceptName: string;
  headers: Record<string, string>;
  /** Whether the page shows the explanation of the material while the student writes */
  referenceShown: boolean;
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
      <button type="button" onClick={() => show('writing')} className="btn-secondary"><MessageSquareText className="h-4 w-4" /> Explain in Your Own Words</button>
    );
  }

  const enough = sentences >= MIN_SENTENCES && sentences <= MAX_SENTENCES;
  return (
    <section aria-label={`Explain ${conceptName}`} className="space-y-4 border-t pt-5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h4 className="text-[15px] font-semibold tracking-tight">Explain “{conceptName}” in your own words</h4>
        {view === 'writing' && (
          <button type="button" aria-pressed={referenceShown} onClick={() => onWritingChange(referenceShown)} className="btn-ghost btn-sm">
            {referenceShown ? <BookX className="h-4 w-4" /> : <BookOpen className="h-4 w-4" />} {referenceShown ? 'Hide reference' : 'Show reference'}
          </button>
        )}
      </div>
      {view === 'result' && result ? (
        <Result result={result} onRevise={() => show('writing')} />
      ) : (
        <form onSubmit={handleSubmit} className="space-y-3">
          <label htmlFor={editorId} className="block max-w-[72ch] text-[13px] leading-relaxed text-ink-2">
            Write as if you were teaching a friend, and name what each sentence is about. Every sentence is compared with your
            uploaded material; what the material does not mention is not held against you.
          </label>
          <textarea
            id={editorId}
            value={text}
            onChange={(e) => {
              setText(e.target.value);
              setError(null);
            }}
            maxLength={MAX_EXPLANATION_CHARS}
            rows={7}
            required
            autoFocus
            disabled={submitting}
            aria-describedby={`${editorId}-count`}
            className="field resize-y !px-4 !py-3 !text-[15px] !leading-[1.7] disabled:opacity-60"
          />
          <div className="flex flex-wrap items-center justify-between gap-3">
            <span id={`${editorId}-count`} className="text-xs text-ink-2">
              <span className={`mono-metric font-semibold ${enough ? 'text-ok' : 'text-ink'}`}>{sentences}</span> {sentences === 1 ? 'sentence' : 'sentences'}, {MIN_SENTENCES}–{MAX_SENTENCES} sentences recommended
              <span className="mono-metric ml-3 text-ink-3">{text.length} / {MAX_EXPLANATION_CHARS}</span>
            </span>
            <div className="flex gap-2">
              <button type="button" onClick={() => show(result ? 'result' : 'closed')} disabled={submitting} className="btn-ghost">Cancel</button>
              <button type="submit" disabled={submitting || !text.trim()} className="btn-primary">
                {submitting && <Spinner />}
                {submitting ? 'Checking against your material…' : 'Check my explanation'}
              </button>
            </div>
          </div>
          {error && <Notice tone="risk" role="alert">{error}</Notice>}
        </form>
      )}
    </section>
  );
}
