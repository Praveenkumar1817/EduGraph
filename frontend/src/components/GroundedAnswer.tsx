import { useId, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { CircleHelp, FileSearch, ShieldCheck } from 'lucide-react';
import { Badge, EmptyState } from './kit';

const HIGHLIGHT_STOPWORDS = new Set([
  'the', 'and', 'for', 'are', 'with', 'from', 'that', 'this', 'what', 'how', 'why', 'who', 'whom',
  'does', 'did', 'can', 'could', 'would', 'should', 'was', 'were', 'has', 'have', 'had', 'not',
  'about', 'into', 'than', 'then', 'your', 'you', 'our', 'explain', 'define', 'describe',
]);

function escapeRegex(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

/** Marks whole query words in a passage without splitting inside unrelated words. */
function highlight(text: string, query: string): ReactNode {
  const tokens = Array.from(new Set(
    (query || '').toLowerCase().split(/[^a-z0-9]+/).filter((t) => t.length >= 3 && !HIGHLIGHT_STOPWORDS.has(t))
  ));
  if (!tokens.length) return text;
  const tokenSet = new Set(tokens);
  const pattern = new RegExp(`\\b(${tokens.map(escapeRegex).join('|')})\\b`, 'gi');
  return text.split(pattern).map((part, i) =>
    tokenSet.has(part.toLowerCase())
      ? <mark key={i} className="rounded-sm bg-accent-tint text-ink">{part}</mark>
      : part);
}

/**
 * The answer of `GET /api/learning/search`: grounded in the passages below it, with a pill for every citation.
 * The numbers in an answer count the passages from 1.
 */
export default function GroundedAnswer({ result, onAsk, onConcept }: {
  result: any;
  onAsk: (question: string) => void;
  onConcept?: (conceptId: string) => void;
}) {
  const prefix = useId();
  const [cited, setCited] = useState<{ index: number; times: number } | null>(null);
  const passages: any[] = result.results || [];
  const citations: any[] = result.citations || [];
  const cardId = (index: number) => `${prefix}-source-${index}`;

  const showSource = (index: number) => {
    document.getElementById(cardId(index))?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    setCited((last) => ({ index, times: (last?.times ?? 0) + 1 })); // a second click marks it again
  };

  /** The passage of a citation; the numbering is only trusted where the chunk agrees */
  const passageOf = (citation: any) => {
    const position = passages.findIndex((p) => p.chunkId === citation.chunkId);
    return position >= 0 ? position + 1 : null;
  };

  const pill = (citation: any, key: string, full = false) => {
    const label = `[${citation.index}]`;
    const source = `${citation.resourceTitle}, p. ${citation.pageNumber}`;
    const look = 'mono-metric inline-flex items-center rounded-full border border-accent-line bg-accent-tint px-1.5 text-[11px] font-medium leading-[18px] text-accent-text transition-colors duration-150 hover:border-accent';
    const content = full ? <>{label}<span className="ml-1.5 max-w-[24ch] truncate font-sans">{source}</span></> : label;
    const passage = passageOf(citation);
    return passage === null
      ? <Link key={key} to={`/resources/${citation.resourceId}`} title={source} className={look}>{content}</Link>
      : <button key={key} type="button" onClick={() => showSource(passage)} title={source} aria-label={`Source ${citation.index}: ${source}`} className={look}>{content}</button>;
  };

  // [1], [1, 2] and [Source 1] are citations if every number is one: a text may also contain a[0] or [0, 1]
  const withCitations = (text: string): ReactNode =>
    text.split(/(\[(?:Source\s+)?\d+(?:\s*,\s*\d+)*\])/i).map((part, i) => {
      if (i % 2 === 0) return part;
      const found = (part.match(/\d+/g) || []).map((n) => citations.find((c) => c.index === Number(n)));
      return found.every(Boolean)
        ? <span key={i} className="mx-0.5 inline-flex gap-0.5 align-[1px]">{found.map((c, j) => pill(c, `${i}-${j}`))}</span>
        : part;
    });

  return (
    <div className="space-y-5" aria-live="polite">
      {result.answer && (
        <article className="space-y-4">
          <div className="flex flex-wrap items-center gap-2">
            {result.grounded
              ? <Badge tone="ok">Grounded in your material</Badge>
              : <Badge tone="warn" icon={CircleHelp}>Not covered in your material</Badge>}
            {result.nliVerified && (
              <Badge tone="ok" icon={ShieldCheck} title="Every statement was checked against the passage it cites">
                Verified{result.nliScore > 0 && <span className="mono-metric">· {Number(result.nliScore).toFixed(2)}</span>}
              </Badge>
            )}
            {typeof result.confidence === 'number' && result.confidence > 0 && (
              <span className="mono-metric text-xs text-ink-3">{Math.round(result.confidence * 100)}% confidence</span>
            )}
          </div>
          <p className="prose-answer max-w-[72ch] whitespace-pre-line">{withCitations(result.answer)}</p>
          {result.keyPoints?.length > 1 && (
            <div>
              <h3 className="label-text">Key points</h3>
              <ul className="mt-1.5 max-w-[72ch] list-disc space-y-1.5 pl-5 text-sm leading-relaxed marker:text-ink-3">
                {result.keyPoints.slice(0, 3).map((point: string, i: number) => <li key={i}>{withCitations(point)}</li>)}
              </ul>
            </div>
          )}
          {citations.length > 0 && (
            <div className="flex flex-wrap items-center gap-1.5">
              <span className="label-text mr-1">Sources</span>
              {citations.map((c) => pill(c, `${c.index}-${c.chunkId}`, true))}
            </div>
          )}
          {result.followUpQuestions?.length > 0 && (
            <div className="flex flex-wrap items-center gap-1.5">
              <span className="label-text mr-1">Ask next</span>
              {result.followUpQuestions.map((question: string) => (
                <button key={question} type="button" onClick={() => onAsk(question)} className="btn-secondary btn-sm h-auto min-h-7 max-w-full whitespace-normal rounded-full py-1 text-left">
                  {question}
                </button>
              ))}
            </div>
          )}
        </article>
      )}

      {onConcept && result.relatedConcepts?.length > 0 && (
        <div className="flex flex-wrap items-center gap-1.5">
          <span className="label-text mr-1">Concepts in the graph</span>
          {result.relatedConcepts.map((c: any) => (
            <button key={c.id} type="button" onClick={() => onConcept(c.id)} className="badge-pill transition-colors duration-150 hover:border-accent hover:text-accent-text">{c.name}</button>
          ))}
        </div>
      )}

      {passages.length === 0 ? (
        <EmptyState icon={FileSearch} title="No matching passages">Try other words, or add material that covers this question.</EmptyState>
      ) : (
        <ol className="grid gap-3 md:grid-cols-2">
          {passages.map((r, i) => (
            <li
              key={cited?.index === i + 1 ? `${r.chunkId}-${cited.times}` : r.chunkId} id={cardId(i + 1)}
              className={`flex min-w-0 scroll-m-6 flex-col rounded-lg border p-4 ${cited?.index === i + 1 ? 'animate-cite border-accent' : ''}`}
            >
              <div className="flex items-start gap-2">
                <span className="mono-metric mt-px text-xs font-medium text-accent-text">[{i + 1}]</span>
                <Link to={`/resources/${r.resourceId}`} className="min-w-0 flex-1 truncate text-[13px] font-semibold hover:text-accent-text" title={r.resourceTitle}>{r.resourceTitle}</Link>
                <span className="mono-metric shrink-0 text-xs text-ink-3" title="How well the passage matches the question">{(r.score * 100).toFixed(0)}% match</span>
              </div>
              <details className="group mt-2 text-[13px] leading-relaxed text-ink-2">
                <summary>
                  <span className="line-clamp-4 break-words group-open:line-clamp-none">{highlight(r.content, result.query)}</span>
                  <span className="mt-1 block text-xs font-medium text-ink-3 group-open:hidden">Show the whole passage</span>
                </summary>
              </details>
              <div className="mt-auto flex flex-wrap items-center gap-x-2 gap-y-1 pt-3 text-xs text-ink-3">
                <span className="mono-metric">p. {r.pageNumber}</span>
                {r.topic && <span>{r.topic}</span>}
                {r.concepts?.slice(0, 3).map((name: string) => <Badge key={name}>{name}</Badge>)}
              </div>
            </li>
          ))}
        </ol>
      )}
    </div>
  );
}
