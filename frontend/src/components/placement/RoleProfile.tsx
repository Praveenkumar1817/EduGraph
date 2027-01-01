import { CircleAlert } from 'lucide-react';
import { Badge, Card, humanize, Notice } from '../kit';
import { roleRows, type Competency, type Requirements, type Research } from '../../learning/placement';
import { ImportanceBadge } from './badges';

/** What current postings for a role have in common, each skill with the postings that it is quoted from */
export default function RoleProfile({ requirements: r, research, competencies }: { requirements: Requirements; research: Research; competencies: Competency[] | null }) {
  const byId = new Map((competencies ?? []).map((c) => [c.id, c]));
  return (
    <Card
      title="What current postings ask for"
      hint={<>From {research.postings} postings for “{research.role}” on <a href={research.sourceUrl} target="_blank" rel="noreferrer noopener" className="text-link">{research.source}</a>, read on {new Date(r.analysedAt).toLocaleDateString()}. Aimed at {humanize(r.targetLevel).toLowerCase()} level. {r.targetLevelReason}</>}
    >
      {research.limitation && <Notice tone="warn" icon={CircleAlert} className="mb-5">{research.limitation}</Notice>}
      <ul className="-my-3 divide-y">
        {roleRows(r.requirements).map((row) => {
          const c = byId.get(row.competencyId);
          return (
            <li key={row.competencyId} className="py-3 text-[13px] leading-relaxed">
              <div className="flex flex-wrap items-center gap-x-2 gap-y-1"><span className="font-semibold">{c?.name ?? row.competencyId}</span>{c && <ImportanceBadge importance={c.importance} />}{c?.reasons[0] && <span className="text-xs text-ink-2">{c.reasons[0]}</span>}</div>
              <ul className="mt-1.5 space-y-1.5">
                {row.quotes.map((q) => (
                  <li key={q.text} className="break-words text-ink-2">“{q.text}” <a href={q.sourceUrl} target="_blank" rel="noreferrer noopener" className="text-link text-xs">{q.sourceName}</a></li>
                ))}
              </ul>
            </li>
          );
        })}
      </ul>
      <details className="mt-5">
        <summary className="text-link w-fit text-[13px]">Some of the postings</summary>
        <ul className="mt-2 space-y-1 text-[13px]">
          {research.examples.map((p) => <li key={p.url}><a href={p.url} target="_blank" rel="noreferrer noopener" className="text-link">{p.title}</a> <Badge>{p.company}</Badge></li>)}
        </ul>
      </details>
    </Card>
  );
}
