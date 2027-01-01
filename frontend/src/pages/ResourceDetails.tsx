import { useState, useEffect, useCallback, useRef } from 'react';
import { useParams, useSearchParams, Link } from 'react-router-dom';
import axios from 'axios';
import { ArrowRight, ChevronDown, CircleCheck, ExternalLink, FileText, Network, RefreshCw, X } from 'lucide-react';
import { HeaderActions } from '../components/shell';
import { Badge, Card, ConfirmModal, Count, EmptyState, LoadError, Notice, Page, reasonOf, Skeleton, Spinner } from '../components/kit';
import { FileTypeBadge } from '../components/FileTypeBadge';

/** A prerequisite that was added to the graph because this resource tells of it */
interface LearnedPrerequisite { prerequisiteId: string; prerequisite: string; dependentId: string; dependent: string; evidence: string }

export default function ResourceDetails() {
  const { id } = useParams();
  const [searchParams] = useSearchParams();
  const requestedPage = Number(searchParams.get('page') || 0);
  const pageRef = useRef<HTMLLIElement | null>(null);
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [unreachable, setUnreachable] = useState(false);
  const [learned, setLearned] = useState<LearnedPrerequisite[]>([]);
  const [removing, setRemoving] = useState<LearnedPrerequisite | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [retagging, setRetagging] = useState(false);
  const [retagNotice, setRetagNotice] = useState<string | null>(null);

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

  useEffect(() => {
    let current = true;
    setLearned([]);
    axios.get(`/api/resources/${id}/prerequisites`)
      .then((res) => { if (current && Array.isArray(res.data)) setLearned(res.data); })
      .catch((err) => console.error(err)); // the passages are shown without them
    return () => { current = false; };
  }, [id]);

  const confirmRemove = async () => {
    if (!removing) return;
    const link = removing;
    setRemoving(null);
    setError(null);
    try {
      await axios.delete(`/api/resources/${id}/prerequisites`, { params: { prerequisiteId: link.prerequisiteId, dependentId: link.dependentId } });
      setLearned((all) => all.filter((l) => l !== link));
    } catch (err) {
      console.error(err);
      setError(reasonOf(err, 'The prerequisite could not be removed. Please try again.'));
    }
  };

  useEffect(() => {
    if (!loading && requestedPage > 0 && pageRef.current) {
      pageRef.current.scrollIntoView({ behavior: 'smooth', block: 'center' });
    }
  }, [loading, requestedPage, data]);

  const handleRetag = async () => {
    if (!id || retagging) return;
    setRetagging(true);
    setError(null);
    setRetagNotice(null);
    try {
      const res = await axios.post(`/api/resources/${id}/retag`);
      const chunks = res.data?.chunks ?? 0;
      const before = res.data?.linksBefore ?? 0;
      const after = res.data?.linksAfter ?? 0;
      setRetagNotice(`Re-tagged ${chunks} passages (${before} -> ${after} concept links).`);
      await fetchStructure();
    } catch (err) {
      setError(reasonOf(err, 'Could not re-tag resource concepts. Please try again.'));
    } finally {
      setRetagging(false);
    }
  };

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
          {sections.map((entry: any, index: number) => {
            const matchesPage = requestedPage > 0 && entry.section.pageStart <= requestedPage && requestedPage <= entry.section.pageEnd;
            const firstMatchId = requestedPage > 0 ? entry.chunks?.find((c: any) => c.pageNumber === requestedPage)?.id : null;
            return (
            <details key={entry.section.id} open={matchesPage || (requestedPage <= 0 && index === 0)} className="card-surface group">
              <summary className="flex items-center gap-3 px-5 py-3.5">
                <span className="mono-metric shrink-0 text-xs text-ink-3">{entry.section.sectionNumber}</span>
                <h3 className="min-w-0 flex-1 truncate text-[15px] font-semibold tracking-tight">{entry.section.title}</h3>
                <span className="mono-metric shrink-0 text-xs text-ink-3">p. {entry.section.pageStart}–{entry.section.pageEnd}</span>
                <ChevronDown className="h-4 w-4 shrink-0 text-ink-3 transition-transform duration-150 group-open:rotate-180" />
              </summary>
              {entry.chunks?.length > 0 ? (
                <ol className="divide-y border-t px-5">
                  {entry.chunks.map((chunk: any) => {
                    const isHighlighted = requestedPage > 0 && chunk.pageNumber === requestedPage;
                    const attachRef = isHighlighted && chunk.id === firstMatchId;
                    return (
                    <li
                      key={chunk.id}
                      ref={attachRef ? pageRef : undefined}
                      className={`py-4 ${isHighlighted ? '-mx-3 rounded-lg border-l-2 border-l-accent bg-accent-tint/25 px-3' : ''}`}
                    >
                      {chunk.pageNumber != null && (
                        <div className="mb-1 text-[11px] font-medium text-ink-3">Page <span className="mono-metric">{chunk.pageNumber}</span></div>
                      )}
                      <p className="max-w-[72ch] whitespace-pre-line break-words text-sm leading-[1.65]">{chunk.content}</p>
                      {chunk.concepts?.length > 0 && (
                        <div className="mt-2.5 flex flex-wrap gap-1.5">
                          {chunk.concepts.map((c: any) => (
                            <Link key={c.id} to={`/learn?concept=${encodeURIComponent(c.id)}`} className="badge-pill transition-colors duration-150 hover:border-accent hover:text-accent-text"><Network className="h-3 w-3" /> {c.name}</Link>
                          ))}
                        </div>
                      )}
                    </li>
                    );
                  })}
                </ol>
              ) : <p className="border-t px-5 py-4 text-[13px] text-ink-2">No passages were extracted from this section.</p>}
            </details>
            );
          })}
        </div>

        <div className="min-w-0 space-y-6 lg:sticky lg:top-6 lg:col-span-4">
        {error && <Notice tone="risk" role="alert">{error}</Notice>}
        {retagNotice && <Notice tone="ok" icon={CircleCheck} role="status">{retagNotice}</Notice>}
        {learned.length > 0 && (
          <Card title={<>Prerequisites found here <Count>{learned.length}</Count></>} hint="Added to your graph because this material says so.">
            <ul className="-mb-2 divide-y">
              {learned.map((l) => (
                <li key={`${l.prerequisiteId}>${l.dependentId}`} className="py-2.5 text-[13px]">
                  <div className="flex items-center gap-2">
                    <span className="flex min-w-0 flex-1 flex-wrap items-center gap-x-1.5 font-medium">{l.prerequisite} <ArrowRight aria-label="comes before" className="h-3.5 w-3.5 shrink-0 text-ink-3" /> {l.dependent}</span>
                    <button type="button" onClick={() => setRemoving(l)} aria-label={`Remove ${l.prerequisite} as a prerequisite of ${l.dependent}`} title="Remove from the graph" className="btn-ghost btn-icon btn-sm hover:!text-risk"><X className="h-4 w-4" /></button>
                  </div>
                  <p className="mt-1 text-xs leading-relaxed text-ink-2">“{l.evidence}”</p>
                </li>
              ))}
            </ul>
          </Card>
        )}
        <Card
          title={<>Covered concepts <Count>{r.concepts?.length ?? 0}</Count></>}
          action={
            <button type="button" onClick={handleRetag} disabled={retagging} className="btn-secondary btn-sm">
              {retagging ? <Spinner /> : <RefreshCw className="h-3.5 w-3.5" />} Re-tag concepts
            </button>
          }
        >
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
      </div>
      {removing && (
        <ConfirmModal
          title="Remove prerequisite" confirmLabel="Remove"
          message={<>{removing.prerequisite} will no longer be a prerequisite of {removing.dependent} in your graph.</>}
          onConfirm={confirmRemove} onCancel={() => setRemoving(null)}
        />
      )}
    </Page>
  );
}
