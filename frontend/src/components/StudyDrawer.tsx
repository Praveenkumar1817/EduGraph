import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import axios from 'axios';
import {
  ArrowLeft, ArrowRight, BookOpen, ChevronDown, CircleAlert, ExternalLink, FilePlus2, Globe, Search, Sparkles, SquareCheckBig,
} from 'lucide-react';
import { Badge, EmptyState, Labeled, Modal, Notice, reasonOf, Skeleton, Spinner, TelemetryPills } from './kit';

export interface StudyTarget {
  conceptId?: string;
  competencyId?: string;
  title?: string;
  domain?: string;
}

/**
 * Guided study sheet for any concept or skill: grouped passages with page numbers from uploaded library documents,
 * key takeaways, prerequisite foundations to check first, structured engineering core/deep points + self-check
 * questions, and 1-click fetching/adding study material when none is in the library yet.
 */
export default function StudyDrawer({
  target,
  onClose,
  onQuiz,
  onMaterialAdded,
}: {
  target: StudyTarget;
  onClose: () => void;
  onQuiz?: (conceptId: string, conceptName: string) => void;
  onMaterialAdded?: () => void;
}) {
  const navigate = useNavigate();
  const [stack, setStack] = useState<StudyTarget[]>([target]);
  const current = stack[stack.length - 1];

  const [guide, setGuide] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [fetching, setFetching] = useState(false);
  const [fetchMsg, setFetchMsg] = useState<{ tone: 'ok' | 'warn'; text: string } | null>(null);

  const [addMode, setAddMode] = useState<'none' | 'note' | 'url'>('none');
  const [noteTitle, setNoteTitle] = useState('');
  const [noteContent, setNoteContent] = useState('');
  const [importUrl, setImportUrl] = useState('');
  const [savingAdd, setSavingAdd] = useState(false);

  useEffect(() => {
    setStack([target]);
  }, [target.conceptId, target.competencyId, target.title]);

  const loadGuide = async (item: StudyTarget) => {
    setLoading(true);
    setError(null);
    setFetchMsg(null);
    setAddMode('none');
    try {
      const res = item.conceptId
        ? await axios.get(`/api/learning/concepts/${encodeURIComponent(item.conceptId)}/study-guide`)
        : await axios.get('/api/learning/study-guide', {
            params: { competencyId: item.competencyId, title: item.title, domain: item.domain },
          });
      setGuide(res.data);
      const cname = res.data?.concept?.name || item.title || 'Study Notes';
      setNoteTitle(`${cname} — Study Notes`);
    } catch (err) {
      setError(reasonOf(err, 'Could not load study guide for this topic.'));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadGuide(current);
  }, [current]);

  const handleFetchMaterial = async () => {
    if (!current.conceptId) return;
    setFetching(true);
    setFetchMsg(null);
    try {
      const res = await axios.post(`/api/learning/concepts/${encodeURIComponent(current.conceptId)}/fetch-material`);
      setGuide(res.data);
      const fr = res.data?.fetchResult;
      if (fr?.added) {
        setFetchMsg({ tone: 'ok', text: fr.message });
        onMaterialAdded?.();
      } else {
        setFetchMsg({ tone: 'warn', text: fr?.message || 'No open-source article matched. Add notes or a URL below.' });
      }
    } catch (err) {
      setFetchMsg({ tone: 'warn', text: reasonOf(err, 'Could not search for open-source material.') });
    } finally {
      setFetching(false);
    }
  };

  const handleSaveQuickNote = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!noteContent.trim()) return;
    setSavingAdd(true);
    setFetchMsg(null);
    try {
      const cname = guide?.concept?.name || current.title || 'Study Notes';
      const domain = guide?.concept?.domain || current.domain || 'General';
      await axios.post('/api/resources/quick-note', {
        title: noteTitle.trim() || `${cname} Notes`,
        topic: domain,
        content: noteContent.trim(),
      });
      setNoteContent('');
      setAddMode('none');
      setFetchMsg({ tone: 'ok', text: 'Saved your notes to the library and linked matching concepts.' });
      await loadGuide(current);
      onMaterialAdded?.();
    } catch (err) {
      setFetchMsg({ tone: 'warn', text: reasonOf(err, 'Could not save notes.') });
    } finally {
      setSavingAdd(false);
    }
  };

  const handleImportUrl = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!importUrl.trim()) return;
    setSavingAdd(true);
    setFetchMsg(null);
    try {
      const domain = guide?.concept?.domain || current.domain || 'AUTO';
      await axios.post('/api/resources/import-url', {
        url: importUrl.trim(),
        topic: domain,
      });
      setImportUrl('');
      setAddMode('none');
      setFetchMsg({ tone: 'ok', text: 'Imported web page into your library.' });
      await loadGuide(current);
      onMaterialAdded?.();
    } catch (err) {
      setFetchMsg({ tone: 'warn', text: reasonOf(err, 'Could not import URL.') });
    } finally {
      setSavingAdd(false);
    }
  };

  const concept = guide?.concept;
  const sources: any[] = guide?.sources || [];
  const takeaways: string[] = guide?.keyTakeaways || [];
  const prereqs: any[] = guide?.prerequisites || [];
  const nextUnlocks: any[] = guide?.nextUnlocks || [];
  const refTopics: any[] = guide?.referenceGuide?.topics || [];

  const displayTitle = concept?.name || current.title || 'Study Guide';

  return (
    <Modal wide title={`Study guide: ${displayTitle}`} onClose={onClose}>
      <div className="space-y-5">
        {stack.length > 1 && (
          <button
            type="button"
            onClick={() => setStack((prev) => prev.slice(0, -1))}
            className="btn-ghost btn-sm -ml-2"
          >
            <ArrowLeft className="h-3.5 w-3.5" /> Back to {stack[stack.length - 2].title || 'previous topic'}
          </button>
        )}

        {loading ? (
          <Skeleton rows={4} className="h-24" />
        ) : error ? (
          <Notice tone="risk" icon={CircleAlert} role="alert">{error}</Notice>
        ) : (
          <>
            {/* Overview & telemetry */}
            <div className="flex flex-wrap items-center justify-between gap-3 border-b pb-3">
              <div className="flex flex-wrap items-center gap-2">
                {concept?.domain && <Badge tone="accent">{concept.domain}</Badge>}
                {concept?.masteryPct != null && (
                  <TelemetryPills mastery={concept.masteryPct} recall={concept.retrievabilityPct ?? 100} />
                )}
                {concept?.estimatedMinutes != null && (
                  <Badge mono>~{concept.estimatedMinutes} min</Badge>
                )}
              </div>
              {current.conceptId && (
                <div className="flex flex-wrap gap-2">
                  {onQuiz && (
                    <button
                      type="button"
                      onClick={() => {
                        onClose();
                        onQuiz(current.conceptId!, displayTitle);
                      }}
                      className="btn-secondary btn-sm"
                    >
                      <SquareCheckBig className="h-3.5 w-3.5" /> Practice quiz
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={() => {
                      onClose();
                      navigate('/intelligence', { state: { startSession: { conceptId: current.conceptId } } });
                    }}
                    className="btn-primary btn-sm"
                  >
                    <Sparkles className="h-3.5 w-3.5" /> Guided session
                  </button>
                </div>
              )}
            </div>

            {concept?.description && (
              <p className="text-sm leading-relaxed text-ink-2">{concept.description}</p>
            )}

            {fetchMsg && (
              <Notice tone={fetchMsg.tone} role="status">{fetchMsg.text}</Notice>
            )}

            {/* Prerequisites to check first */}
            {prereqs.length > 0 && (
              <section aria-label="Prerequisites" className="space-y-2">
                <h3 className="text-xs font-semibold uppercase tracking-wide text-ink-3">
                  Foundations first ({prereqs.filter((p) => p.needsWork).length} need review)
                </h3>
                <div className="flex flex-wrap gap-2">
                  {prereqs.map((p) => (
                    <button
                      key={p.id}
                      type="button"
                      onClick={() => setStack((prev) => [...prev, { conceptId: p.id, title: p.name, domain: p.domain }])}
                      className={`badge-pill transition-colors hover:border-accent hover:text-accent-text ${p.needsWork ? 'border-warn-line bg-warn-tint text-warn' : ''}`}
                    >
                      {p.name} <span className="mono-metric">{p.masteryPct}%</span>
                      <ArrowRight className="h-3 w-3" />
                    </button>
                  ))}
                </div>
              </section>
            )}

            {/* Key takeaways from notes */}
            {takeaways.length > 0 && (
              <section aria-label="Key takeaways" className="rounded-xl border bg-subtle/40 p-4">
                <h3 className="text-[13px] font-semibold">Key points from your material</h3>
                <ul className="mt-2 list-disc space-y-1.5 pl-5 text-[13px] leading-relaxed text-ink-2">
                  {takeaways.map((point, idx) => (
                    <li key={idx}>{point}</li>
                  ))}
                </ul>
              </section>
            )}

            {/* Source passages grouped by document */}
            <section aria-label="Source documents" className="space-y-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <h3 className="text-[13px] font-semibold">
                  Documents &amp; exact pages {sources.length > 0 && <span className="mono-metric text-ink-3">({sources.length})</span>}
                </h3>
                <div className="flex flex-wrap gap-2">
                  {current.conceptId && (
                    <button
                      type="button"
                      onClick={handleFetchMaterial}
                      disabled={fetching}
                      className="btn-secondary btn-sm"
                    >
                      {fetching ? <Spinner /> : <Search className="h-3.5 w-3.5" />}
                      {fetching ? 'Searching open sources' : sources.length === 0 ? 'Find & import article' : 'Find extra reading'}
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={() => setAddMode(addMode === 'note' ? 'none' : 'note')}
                    className="btn-ghost btn-sm"
                  >
                    <FilePlus2 className="h-3.5 w-3.5" /> Paste notes
                  </button>
                  <button
                    type="button"
                    onClick={() => setAddMode(addMode === 'url' ? 'none' : 'url')}
                    className="btn-ghost btn-sm"
                  >
                    <Globe className="h-3.5 w-3.5" /> Import URL
                  </button>
                </div>
              </div>

              {addMode === 'note' && (
                <form onSubmit={handleSaveQuickNote} className="space-y-3 rounded-xl border bg-subtle/40 p-4">
                  <Labeled label="Note title">
                    <input type="text" value={noteTitle} onChange={(e) => setNoteTitle(e.target.value)} className="field" required />
                  </Labeled>
                  <Labeled label="Study notes (automatically chunked & linked)">
                    <textarea
                      rows={4}
                      value={noteContent}
                      onChange={(e) => setNoteContent(e.target.value)}
                      placeholder={`Paste lecture notes, definitions, formulas, or examples for ${displayTitle}...`}
                      className="field !h-auto py-2"
                      required
                    />
                  </Labeled>
                  <div className="flex justify-end gap-2">
                    <button type="button" onClick={() => setAddMode('none')} className="btn-ghost btn-sm">Cancel</button>
                    <button type="submit" disabled={savingAdd} className="btn-primary btn-sm">
                      {savingAdd && <Spinner />} Save &amp; link notes
                    </button>
                  </div>
                </form>
              )}

              {addMode === 'url' && (
                <form onSubmit={handleImportUrl} className="space-y-3 rounded-xl border bg-subtle/40 p-4">
                  <Labeled label="Article or documentation URL">
                    <input
                      type="url"
                      value={importUrl}
                      onChange={(e) => setImportUrl(e.target.value)}
                      placeholder="https://en.wikipedia.org/wiki/... or official docs URL"
                      className="field"
                      required
                    />
                  </Labeled>
                  <div className="flex justify-end gap-2">
                    <button type="button" onClick={() => setAddMode('none')} className="btn-ghost btn-sm">Cancel</button>
                    <button type="submit" disabled={savingAdd} className="btn-primary btn-sm">
                      {savingAdd && <Spinner />} Import page
                    </button>
                  </div>
                </form>
              )}

              {sources.length === 0 ? (
                <EmptyState
                  icon={BookOpen}
                  title="No document in your library covers this yet"
                >
                  Use <strong>Find &amp; import article</strong> above to pull open encyclopedia material, paste your own notes, or review the core concepts below.
                </EmptyState>
              ) : (
                <div className="space-y-3">
                  {sources.map((src: any, sIdx: number) => (
                    <details key={src.resourceId || sIdx} open={sIdx === 0} className="group rounded-xl border">
                      <summary className="flex cursor-pointer items-center justify-between gap-3 px-4 py-3 text-[13px] font-semibold">
                        <span className="flex min-w-0 items-center gap-2">
                          <BookOpen className="h-4 w-4 shrink-0 text-accent-text" />
                          <span className="truncate">{src.resourceTitle}</span>
                          <Badge mono>{src.passages?.length || 0} passages</Badge>
                        </span>
                        <span className="flex shrink-0 items-center gap-3">
                          {src.resourceId && (
                            <Link
                              to={`/resources/${encodeURIComponent(src.resourceId)}?page=${src.passages?.[0]?.pageNumber || 1}`}
                              onClick={(e) => e.stopPropagation()}
                              className="text-link text-xs font-medium"
                            >
                              Open p. {src.passages?.[0]?.pageNumber || 1} <ExternalLink className="ml-0.5 inline h-3 w-3" />
                            </Link>
                          )}
                          <ChevronDown className="h-4 w-4 text-ink-3 transition-transform group-open:rotate-180" />
                        </span>
                      </summary>
                      <div className="divide-y border-t px-4">
                        {(src.passages || []).map((p: any, pIdx: number) => (
                          <div key={p.chunkId || pIdx} className="py-3 text-[13px] leading-relaxed">
                            <div className="mb-1 flex flex-wrap items-center justify-between gap-2 text-xs text-ink-3">
                              <span>
                                Page <span className="mono-metric font-medium text-ink">{p.pageNumber}</span>
                                {p.sectionTitle ? ` · ${p.sectionTitle}` : ''}
                              </span>
                              {src.resourceId && (
                                <Link
                                  to={`/resources/${encodeURIComponent(src.resourceId)}?page=${p.pageNumber}`}
                                  onClick={onClose}
                                  className="text-link"
                                >
                                  Read in document →
                                </Link>
                              )}
                            </div>
                            <p className="whitespace-pre-line break-words text-ink-2">{p.content}</p>
                          </div>
                        ))}
                      </div>
                    </details>
                  ))}
                </div>
              )}
            </section>

            {/* Structured Engineering Reference Study Guide (from topics.py) */}
            {refTopics.length > 0 && (
              <section aria-label="Structured study checklist" className="space-y-3">
                <h3 className="text-[13px] font-semibold">What to master &amp; self-check questions</h3>
                {refTopics.map((topic: any) => (
                  <div key={topic.id} className="space-y-3 rounded-xl border p-4">
                    <div className="flex flex-wrap items-baseline justify-between gap-2">
                      <span className="text-sm font-semibold">{topic.name}</span>
                      {topic.concepts?.length > 0 && (
                        <span className="text-xs text-ink-3">{topic.concepts.slice(0, 4).join(' · ')}</span>
                      )}
                    </div>
                    {topic.overviewQuestion && (
                      <p className="rounded-lg bg-subtle px-3 py-2 text-[13px] font-medium text-ink">
                        Core question: {topic.overviewQuestion}
                      </p>
                    )}
                    <ul className="space-y-2.5 text-[13px]">
                      {(topic.corePoints || []).map((pt: any) => (
                        <li key={pt.id} className="rounded-lg border px-3 py-2.5">
                          <div className="leading-relaxed text-ink">{pt.fact}</div>
                          {pt.probe && (
                            <details className="mt-1.5 text-xs text-ink-2">
                              <summary className="cursor-pointer font-medium text-accent-text">Self-check question</summary>
                              <p className="mt-1">{pt.probe}</p>
                            </details>
                          )}
                        </li>
                      ))}
                    </ul>
                    {topic.deepPoints?.length > 0 && (
                      <details className="text-[13px]">
                        <summary className="cursor-pointer font-medium text-ink-2 hover:text-ink">
                          Deeper follow-up points ({topic.deepPoints.length})
                        </summary>
                        <ul className="mt-2 space-y-2 pl-1">
                          {topic.deepPoints.map((pt: any) => (
                            <li key={pt.id} className="rounded-lg bg-subtle/60 px-3 py-2">
                              <div className="text-ink">{pt.fact}</div>
                              {pt.probe && <div className="mt-1 text-xs text-ink-3">Ask yourself: {pt.probe}</div>}
                            </li>
                          ))}
                        </ul>
                      </details>
                    )}
                  </div>
                ))}
              </section>
            )}

            {/* Downstream concepts */}
            {nextUnlocks.length > 0 && (
              <section aria-label="Unlocks next" className="text-xs text-ink-3">
                Mastering this prepares you for:{' '}
                {nextUnlocks.map((u: any, idx: number) => (
                  <span key={u.id}>
                    {idx > 0 && ', '}
                    <button
                      type="button"
                      onClick={() => setStack((prev) => [...prev, { conceptId: u.id, title: u.name, domain: u.domain }])}
                      className="text-link font-medium"
                    >
                      {u.name}
                    </button>
                  </span>
                ))}
              </section>
            )}
          </>
        )}
      </div>
    </Modal>
  );
}
