import { Link } from 'react-router-dom';
import { ExternalLink, Search } from 'lucide-react';
import { Badge, Card, EmptyState, LoadError, Skeleton, Spinner, type Tone } from '../kit';
import { studyText, type StudyItem, type StudyMaterial } from '../../learning/placement';

const STATUS: Record<Exclude<StudyItem['state'], 'ADDED'>, { label: string; tone: Tone }> = {
  WAITING: { label: 'Waiting', tone: 'none' },
  SEARCHING: { label: 'Searching', tone: 'accent' },
  NOT_FOUND: { label: 'Nothing suitable found', tone: 'none' },
  FAILED: { label: 'Did not work', tone: 'warn' },
};

/** The texts that were looked up for skills the library had nothing about, each with its source and licence */
export default function StudyTexts({ material, failed, busy, onFind, onRetry }: {
  material: StudyMaterial | null; failed: boolean; busy: boolean; onFind: () => void; onRetry: () => void;
}) {
  if (!material) return failed ? <LoadError what="The study texts" onRetry={onRetry} /> : <Skeleton rows={3} />;
  const find = <button type="button" onClick={onFind} disabled={busy || material.running} className="btn-secondary btn-sm">{busy || material.running ? <Spinner /> : <Search className="h-3.5 w-3.5" />} {material.running ? 'Searching' : 'Find what is missing'}</button>;
  if (material.items.length === 0) {
    return <EmptyState icon={Search} title="No text was looked up" action={find}>Texts are looked up on Wikipedia for skills that the library has nothing about. They are added to the library, and questions are made from them.</EmptyState>;
  }
  return (
    <Card title="Study texts" hint={<span role="status">{studyText(material)}</span>} action={find}>
      <ul className="-my-3 divide-y">
        {material.items.map((i) => (
          <li key={i.competencyId} className="flex flex-wrap items-start justify-between gap-x-4 gap-y-1 py-3 text-[13px] leading-relaxed">
            <span className="min-w-0 flex-1 basis-52">
              <span className="block font-medium">{i.competencyName}</span>
              {i.state === 'ADDED' && i.resourceId && <Link to={`/resources/${encodeURIComponent(i.resourceId)}`} className="text-link">{i.title ?? 'Open the text'}</Link>}
            </span>
            {i.state === 'ADDED'
              ? i.url && <a href={i.url} target="_blank" rel="noreferrer noopener" className="inline-flex items-center gap-1 text-xs text-ink-2 hover:text-ink">{i.source}, {i.licence} <ExternalLink className="h-3 w-3 shrink-0" /></a>
              : <Badge tone={STATUS[i.state].tone}>{STATUS[i.state].label}</Badge>}
          </li>
        ))}
      </ul>
      <p className="mt-5 text-xs leading-relaxed text-ink-3">The texts are in the shared library. For skills without a text, add your own notes under <Link to="/resources?upload=1" className="text-link">Resources</Link>.</p>
    </Card>
  );
}
