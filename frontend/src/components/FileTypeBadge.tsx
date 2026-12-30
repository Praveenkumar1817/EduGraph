import { Book, FileCode, FileText, Globe, Presentation, ScrollText, Video, type LucideIcon } from 'lucide-react';

const TYPES: Record<string, { label: string; icon: LucideIcon; color: string }> = {
  PDF: { label: 'PDF', icon: FileText, color: 'text-risk' },
  DOCX: { label: 'DOCX', icon: FileText, color: 'text-accent-text' },
  PPTX: { label: 'PPTX', icon: Presentation, color: 'text-warn' },
  MARKDOWN: { label: 'MD', icon: ScrollText, color: 'text-ink-2' },
  TEXT: { label: 'TXT', icon: ScrollText, color: 'text-ink-2' },
  WEB: { label: 'WEB', icon: Globe, color: 'text-ok' },
  BLOG: { label: 'WEB', icon: Globe, color: 'text-ok' },
  VIDEO: { label: 'VIDEO', icon: Video, color: 'text-risk' },
  NPTEL_LECTURE: { label: 'LECTURE', icon: Video, color: 'text-risk' },
  BOOK: { label: 'BOOK', icon: Book, color: 'text-warn' },
  RESEARCH_PAPER: { label: 'PAPER', icon: FileText, color: 'text-accent-text' },
  GITHUB: { label: 'CODE', icon: FileCode, color: 'text-ink-2' },
  CODING_PROBLEM: { label: 'CODE', icon: FileCode, color: 'text-ink-2' },
  DOCUMENTATION: { label: 'DOCS', icon: FileText, color: 'text-ink-2' },
};

/** An imported website is stored as DOCUMENTATION, with its host name as the source. */
export function FileTypeBadge({ type, source }: { type: string; source?: string | null }) {
  const web = type === 'DOCUMENTATION' && /^[\w-]+(\.[\w-]+)+$/.test(source || '');
  const { label, icon: Icon, color } = TYPES[web ? 'WEB' : type] ?? { label: type, icon: FileText, color: 'text-ink-2' };
  return (
    <span className="mono-metric inline-flex h-7 items-center gap-1.5 rounded-md bg-subtle px-2 text-[11px] font-medium text-ink-2">
      <Icon className={`h-3.5 w-3.5 ${color}`} /> {label}
    </span>
  );
}
