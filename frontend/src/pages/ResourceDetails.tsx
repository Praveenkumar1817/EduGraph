import { useState, useEffect, useCallback } from 'react';
import { useParams, Link } from 'react-router-dom';
import axios from 'axios';
import { ChevronDown, ExternalLink, FileText, Network } from 'lucide-react';
import { HeaderActions } from '../components/shell';
import { Badge, Card, Count, EmptyState, LoadError, Page, Skeleton } from '../components/kit';
import { FileTypeBadge } from '../components/FileTypeBadge';

export default function ResourceDetails() {
  const { id } = useParams();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [unreachable, setUnreachable] = useState(false);

  const fetchStructure = useCallback(async () => {
    setLoading(true);
    setUnreachable(false);
    try {
      const res = await axios.get('/api/resources/' + id + '/structure');
      setData(res.data);
    } catch (err) {
      console.error(err);
      setUnreachable(!(axios.isAxiosError(err) && err.response && err.response.status < 500));
    } finally {
      setLoading(false);
    }
  }, [id]);

  useEffect(() => { fetchStructure(); }, [fetchStructure]);

  if (loading) return <Page><Skeleton rows={4} className="h-32" /></Page>;

  if (unreachable) return <Page><LoadError what="This resource" onRetry={fetchStructure} /></Page>;

  if (!data) {
    return (
      <Page>
        <EmptyState icon={FileText} title="This resource could not be found" action={<Link to="/resources" className="btn-secondary">Back to the library</Link>}>
          It may have been removed from the library.
        </EmptyState>
      </Page>
    );
  }

  const r = data.resource;
  const sections: any[] = data.sections || [];
  const facts = [['Source', r.source], ['Author', r.author], ['Published', r.publicationDate], ['Topic', r.topic]].filter(([, value]) => value);

  return (
    <Page>
      {r.url && (
        <HeaderActions>
          <a href={r.url} target="_blank" rel="noreferrer" aria-label="Open the original" className="btn-primary"><ExternalLink className="h-4 w-4" /><span className="max-sm:hidden">Open the original</span></a>
        </HeaderActions>
      )}

      <div>
        <div className="flex flex-wrap items-center gap-2"><FileTypeBadge type={r.resourceType} source={r.source} /><Badge>{r.difficulty}</Badge></div>
        <h2 className="mt-3 max-w-[30ch] text-balance text-2xl font-semibold tracking-tight sm:text-3xl">{r.title}</h2>
        {r.description && <p className="mt-2 max-w-[68ch] text-[15px] leading-relaxed text-ink-2">{r.description}</p>}
        <dl className="mt-4 flex flex-wrap gap-x-6 gap-y-2 text-[13px]">
          {facts.map(([label, value]) => <div key={label} className="flex gap-1.5"><dt className="text-ink-3">{label}</dt><dd className="font-medium">{value}</dd></div>)}
        </dl>
      </div>

      <div className="grid items-start gap-6 lg:grid-cols-12">
        <div className="min-w-0 space-y-4 lg:col-span-8">
          {sections.length === 0 && <EmptyState icon={FileText} title="No sections yet">This resource has not been split into passages.</EmptyState>}
          {sections.map((entry: any, index: number) => (
            <details key={entry.section.id} open={index === 0} className="card-surface group">
              <summary className="flex items-center gap-3 px-5 py-3.5">
                <span className="mono-metric shrink-0 text-xs text-ink-3">{entry.section.sectionNumber}</span>
                <h3 className="min-w-0 flex-1 truncate text-[15px] font-semibold tracking-tight">{entry.section.title}</h3>
                <span className="mono-metric shrink-0 text-xs text-ink-3">p. {entry.section.pageStart}–{entry.section.pageEnd}</span>
                <ChevronDown className="h-4 w-4 shrink-0 text-ink-3 transition-transform duration-150 group-open:rotate-180" />
              </summary>
              {entry.chunks?.length > 0 ? (
                <ol className="divide-y border-t px-5">
                  {entry.chunks.map((chunk: any) => (
                    <li key={chunk.id} className="py-4">
                      <p className="max-w-[72ch] break-words text-sm leading-[1.65]">{chunk.content}</p>
                      {chunk.concepts?.length > 0 && (
                        <div className="mt-2.5 flex flex-wrap gap-1.5">
                          {chunk.concepts.map((c: any) => (
                            <Link key={c.id} to={`/learn?concept=${encodeURIComponent(c.id)}`} className="badge-pill transition-colors duration-150 hover:border-accent hover:text-accent-text"><Network className="h-3 w-3" /> {c.name}</Link>
                          ))}
                        </div>
                      )}
                    </li>
                  ))}
                </ol>
              ) : <p className="border-t px-5 py-4 text-[13px] text-ink-2">No passages were extracted from this section.</p>}
            </details>
          ))}
        </div>

        <Card title={<>Covered concepts <Count>{r.concepts?.length ?? 0}</Count></>} className="lg:sticky lg:top-6 lg:col-span-4">
          {r.concepts?.length > 0 ? (
            <ul className="-mx-2 -mb-2 max-h-[60vh] overflow-y-auto">
              {r.concepts.map((c: any) => (
                <li key={c.id}>
                  <Link to={`/learn?concept=${encodeURIComponent(c.id)}`} className="flex items-center justify-between gap-3 rounded-lg px-2 py-2 text-[13px] transition-colors duration-150 hover:bg-subtle">
                    <span className="min-w-0 truncate font-medium">{c.name}</span><span className="shrink-0 text-xs text-ink-3">{c.domain}</span>
                  </Link>
                </li>
              ))}
            </ul>
          ) : <p className="text-[13px] text-ink-2">No concepts are mapped yet.</p>}
        </Card>
      </div>
    </Page>
  );
}
