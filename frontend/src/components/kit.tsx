import { useEffect, useId, useRef, type ButtonHTMLAttributes, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { ChevronRight, CircleAlert, Loader2, X, type LucideIcon } from 'lucide-react';
import { buttonClasses, type ButtonSize, type ButtonVariant } from './ui';

/* The components that every page is made of. */

export type Tone = 'ok' | 'warn' | 'risk' | 'none' | 'accent';

const TONES: Record<Tone, { badge: string; text: string; bar: string; panel: string }> = {
  ok: { badge: 'border-ok-line bg-ok-tint text-ok', text: 'text-ok', bar: 'bg-ok', panel: 'border-ok-line bg-ok-tint' },
  warn: { badge: 'border-warn-line bg-warn-tint text-warn', text: 'text-warn', bar: 'bg-warn', panel: 'border-warn-line bg-warn-tint' },
  risk: { badge: 'border-risk-line bg-risk-tint text-risk', text: 'text-risk', bar: 'bg-risk', panel: 'border-risk-line bg-risk-tint' },
  none: { badge: 'border-none-line bg-none-tint text-none', text: 'text-ink-2', bar: 'bg-none-bar', panel: 'border-hairline bg-subtle' },
  accent: { badge: 'border-accent-line bg-accent-tint text-accent-text', text: 'text-accent-text', bar: 'bg-accent', panel: 'border-accent-line bg-accent-tint' },
};

/** One meaning per colour, wherever a status of the backend shows up. */
const STATUS_TONE: Record<string, Tone> = {
  MASTERED: 'ok', HIGH: 'ok', SUPPORTED: 'ok', ENTAILED: 'ok', ENTAILMENT: 'ok', COMPLETED: 'ok', RESOLVED: 'ok',
  IN_SYLLABUS: 'ok', PASS: 'ok', SUCCESSFUL: 'ok', EVALUATED: 'ok', ALTERNATIVE_EXPLANATION: 'ok',
  FADING: 'warn', DEVELOPING: 'warn', SINGLE_SOURCE: 'warn', NEEDS_ATTENTION: 'warn', MODERATE: 'warn', PAUSED: 'warn',
  AWAITING_APPROVAL: 'warn', AWAITING_ASSESSMENT: 'warn', UNSCHEDULED: 'warn', PARTIALLY_SUCCESSFUL: 'warn', MEDIUM: 'warn',
  AT_RISK: 'risk', CONTESTED: 'risk', CONTRADICTED: 'risk', CONTRADICTION: 'risk', CRITICAL: 'risk', FAILED: 'risk',
  UNSUCCESSFUL: 'risk', FAIL: 'risk', OPEN: 'risk', OUT_OF_SYLLABUS: 'risk', CONFIRMED_CONFLICT: 'risk',
  ACTIVE: 'accent',
};

export const toneOf = (status?: string | null): Tone => STATUS_TONE[status ?? ''] ?? 'none';

const ACRONYMS = /\b(zpd|bkt|fsrs|nli|ocr|pdf)\b/g;

export const plural = (n: number, noun: string) => `${n} ${noun}${n === 1 ? '' : 's'}`;

/** ROOT_CAUSE_FIRST -> Root cause first */
export const humanize = (value?: string | null) => {
  const text = (value ?? '').replaceAll('_', ' ').toLowerCase().replace(ACRONYMS, (word) => word.toUpperCase());
  return text.charAt(0).toUpperCase() + text.slice(1);
};

export function Badge({ tone = 'none', icon: Icon, mono, title, className = '', children }: {
  tone?: Tone; icon?: LucideIcon; mono?: boolean; title?: string; className?: string; children: ReactNode;
}) {
  return (
    <span title={title} className={`badge-pill ${TONES[tone].badge} ${mono ? 'mono-metric' : ''} ${className}`}>
      {Icon && <Icon className="h-3 w-3" />}{children}
    </span>
  );
}

export const StatusBadge = ({ status, label }: { status: string; label?: string }) =>
  <Badge tone={toneOf(status)}>{label ?? humanize(status)}</Badge>;

/** Mastery and recall of a concept. They are different things, so they are never merged into one number. */
export function TelemetryPills({ mastery, recall }: { mastery?: number | null; recall?: number | null }) {
  return (
    <>
      {mastery != null && <Badge mono title="BKT: how likely you have mastered it">Mastery {mastery}%</Badge>}
      {recall != null && <Badge mono title="FSRS: how likely you can recall it today">Recall {recall}%</Badge>}
    </>
  );
}

export function Card({ title, icon: Icon, hint, action, id, label, variant = 'default', className = '', children }: {
  title?: ReactNode; icon?: LucideIcon; hint?: ReactNode; action?: ReactNode; id?: string; label?: string; variant?: 'default' | 'featured' | 'subtle'; className?: string; children?: ReactNode;
}) {
  const surfaceClass = variant === 'featured' ? 'card-featured' : variant === 'subtle' ? 'card-subtle' : 'card-surface';
  return (
    <section id={id} aria-label={label} className={`${surfaceClass} min-w-0 p-5 ${className}`}>
      {(title || action) && (
        <div className="mb-4 flex flex-wrap items-start justify-between gap-x-4 gap-y-2">
          <div className="min-w-0">
            <h2 className="flex items-center gap-2 text-[15px] font-semibold tracking-tight text-ink">
              {Icon && <Icon className="h-4 w-4 shrink-0 text-ink-3" />}{title}
            </h2>
            {hint && <p className="mt-1 max-w-[68ch] text-[13px] leading-relaxed text-ink-2">{hint}</p>}
          </div>
          {action && <div className="flex flex-wrap items-center gap-2">{action}</div>}
        </div>
      )}
      {children}
    </section>
  );
}

/** Number of items next to a heading */
export const Count = ({ children }: { children: ReactNode }) =>
  <span className="mono-metric text-xs font-normal text-ink-3">{children}</span>;

export function Kpi({ label, value, unit, insight, tone, children }: {
  label: string; value: ReactNode; unit?: ReactNode; insight?: ReactNode; tone?: Tone; children?: ReactNode;
}) {
  return (
    <div className="card-surface flex min-w-0 flex-col p-5">
      <div className="flex items-center gap-2 text-[13px] font-medium text-ink-2">
        {tone && <span className={`h-2 w-2 shrink-0 rounded-full ${TONES[tone].bar}`} />}{label}
      </div>
      <div className="mt-2 flex min-w-0 items-baseline gap-2">
        <span className="truncate text-[28px] font-semibold leading-9 tracking-tight tabular-nums text-ink">{value}</span>
        {unit && <span className="shrink-0 text-[13px] tabular-nums text-ink-3">{unit}</span>}
      </div>
      {insight && <p className="mt-1 text-[13px] leading-snug text-ink-2">{insight}</p>}
      {children}
    </div>
  );
}

/** A small number with its name, inside a card */
export function Stat({ label, value, tone }: { label: string; value: ReactNode; tone?: Tone }) {
  return (
    <div className="min-w-0 rounded-lg bg-subtle px-3.5 py-3">
      <div className="truncate text-xs text-ink-2">{label}</div>
      <div className={`mono-metric mt-1 text-lg font-semibold ${tone ? TONES[tone].text : 'text-ink'}`}>{value}</div>
    </div>
  );
}

export interface Part { value: number; tone: Tone; label: string }

/** A bar of one or more parts, as shares of `total`. */
export function Meter({ parts, total = 100, label, thick }: { parts: Part[]; total?: number; label: string; thick?: boolean }) {
  const shown = parts.filter((p) => p.value > 0);
  return (
    <div
      role="img" aria-label={`${label}: ${parts.map((p) => `${p.label} ${p.value}`).join(', ')} of ${total}`}
      className={`flex w-full gap-0.5 overflow-hidden rounded-full bg-subtle ${thick ? 'h-2.5' : 'h-1.5'}`}
    >
      {shown.map((p) => (
        <div
          key={p.label} title={`${p.label}: ${p.value}`}
          className={`h-full transition-[width] duration-300 ${TONES[p.tone].bar}`}
          style={{ width: `${total > 0 ? Math.min(100, (p.value / total) * 100) : 0}%` }}
        />
      ))}
    </div>
  );
}

/** A message that belongs to what is around it: a result, a warning, an error. */
export function Notice({ tone, icon: Icon, title, role, children, className = '' }: {
  tone: Tone; icon?: LucideIcon; title?: ReactNode; role?: 'alert' | 'status'; children?: ReactNode; className?: string;
}) {
  return (
    <div role={role} className={`flex items-start gap-2.5 rounded-lg border px-4 py-3 text-[13px] leading-relaxed ${TONES[tone].panel} ${className}`}>
      {Icon && <Icon className={`mt-0.5 h-4 w-4 shrink-0 ${TONES[tone].text}`} />}
      <div className="min-w-0 flex-1 text-ink">
        {title && <div className="font-semibold">{title}</div>}
        {children}
      </div>
    </div>
  );
}

export function LoadError({ what, onRetry }: { what: string; onRetry: () => void }) {
  return (
    <Notice tone="risk" icon={CircleAlert} role="alert">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <span>{what} could not be loaded. Check that the backend is running, then try again.</span>
        <button type="button" onClick={onRetry} className="btn-secondary btn-sm">Try again</button>
      </div>
    </Notice>
  );
}

export function EmptyState({ icon: Icon, title, children, action }: {
  icon: LucideIcon; title: string; children?: ReactNode; action?: ReactNode;
}) {
  return (
    <div className="flex flex-col items-center rounded-xl border border-dashed border-strong px-6 py-10 text-center">
      <Icon className="h-5 w-5 text-ink-3" />
      <p className="mt-3 font-medium text-ink">{title}</p>
      {children && <p className="mt-1 max-w-[52ch] text-[13px] leading-relaxed text-ink-2">{children}</p>}
      {action && <div className="mt-4 flex flex-wrap justify-center gap-2">{action}</div>}
    </div>
  );
}

export function Skeleton({ rows = 3, className = 'h-14' }: { rows?: number; className?: string }) {
  return (
    <div role="status" aria-label="Loading" className="space-y-2.5">
      {Array.from({ length: rows }, (_, i) => <div key={i} className={`skeleton-pulse ${className}`} />)}
    </div>
  );
}

export const Spinner = () => <Loader2 className="h-4 w-4 animate-spin" />;

/** A label around its control */
export function Labeled({ label, value, children, className = '' }: { label: string; value?: ReactNode; children: ReactNode; className?: string }) {
  return (
    <label className={`block min-w-0 ${className}`}>
      <span className="label-text mb-1.5 flex justify-between gap-2">
        {label}{value && <span className="mono-metric font-medium text-ink">{value}</span>}
      </span>
      {children}
    </label>
  );
}

/** A page: its scroll container and measure. The title stands in the header of the shell. */
export function Page({ intro, children }: { intro?: ReactNode; children: ReactNode }) {
  return (
    <div className="print-flow h-full overflow-y-auto">
      <div className="mx-auto max-w-[1200px] space-y-6 px-4 py-6 sm:px-6">
        {intro && <p className="max-w-[72ch] text-sm leading-relaxed text-ink-2">{intro}</p>}
        {children}
      </div>
    </div>
  );
}

/** The native dialog keeps the focus inside, closes with Escape, and gives the focus back. */
export function Modal({ title, onClose, children, wide }: { title: ReactNode; onClose: () => void; children: ReactNode; wide?: boolean }) {
  const ref = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  useEffect(() => {
    const dialog = ref.current;
    dialog?.showModal();
    return () => dialog?.close();
  }, []);
  return (
    <dialog
      ref={ref}
      aria-labelledby={titleId}
      onCancel={(e) => {
        e.preventDefault(); // React removes it
        onClose();
      }}
      onMouseDown={(e) => { if (e.target === ref.current) onClose(); }}
      className={`m-auto max-h-[88dvh] w-[calc(100vw-2rem)] overflow-hidden rounded-xl border bg-surface p-0 text-ink shadow-float ${wide ? 'max-w-2xl' : 'max-w-xl'}`}
    >
      <div className="flex max-h-[88dvh] flex-col">
        <div className="flex items-center justify-between gap-4 border-b px-5 py-3.5">
          <h2 id={titleId} className="min-w-0 text-[15px] font-semibold tracking-tight">{title}</h2>
          <button type="button" onClick={onClose} aria-label="Close" className="btn-ghost btn-icon btn-sm"><X className="h-4 w-4" /></button>
        </div>
        <div className="space-y-4 overflow-y-auto p-5">{children}</div>
      </div>
    </dialog>
  );
}

function cleanClientReason(raw: unknown): string | null {
  if (typeof raw !== 'string') return null;
  const trimmed = raw.trim();
  if (!trimmed || trimmed.length > 240) return null;
  if (/<!doctype|<html|Exception:|NullPointer|RuntimeException|^\s*at\s+/im.test(trimmed)) return null;
  return trimmed;
}

/** What to tell the user when an action failed: network errors, HTTP 400/401/403/500 safely without stack traces. */
export function reasonOf(error: unknown, fallback: string): string {
  const errObj = error as {
    response?: { status?: number; data?: unknown };
    request?: unknown;
    message?: string;
    isAxiosError?: boolean;
  } | null;
  const response = errObj?.response;
  if (!response) {
    if (errObj?.isAxiosError || errObj?.request || errObj instanceof Error) {
      return 'The server could not be reached. Check that EduGraph is running and try again.';
    }
    return fallback;
  }
  const status = response.status ?? 500;
  if (status >= 500) return fallback;

  const data = response.data as { error?: unknown; message?: unknown } | string | null | undefined;
  const rawMessage = typeof data === 'string' ? data : (data?.error ?? data?.message);
  const clean = cleanClientReason(rawMessage);
  if (clean) return clean;
  if (status === 401) return 'Unauthorized request.';
  if (status === 403) return 'You do not have permission for this action.';
  return fallback;
}

/** Compact SVG donut progress indicator for coverage, alignment and readiness metrics. */
export function RadialRing({ value, total = 100, size = 64, tone = 'ok', label }: {
  value: number; total?: number; size?: number; tone?: Tone; label?: string;
}) {
  const pct = total > 0 ? Math.max(0, Math.min(100, Math.round((value / total) * 100))) : 0;
  const stroke = 6;
  const radius = (size - stroke) / 2;
  const circumference = 2 * Math.PI * radius;
  const offset = circumference * (1 - pct / 100);
  const strokeColor = tone === 'ok' ? 'var(--ok)' : tone === 'warn' ? 'var(--warn)' : tone === 'risk' ? 'var(--risk)' : tone === 'accent' ? 'var(--accent-primary)' : 'var(--none-bar)';
  return (
    <div className="inline-flex shrink-0 flex-col items-center gap-1" title={label ? `${label}: ${pct}%` : `${pct}%`}>
      <div className="relative flex items-center justify-center" style={{ width: size, height: size }}>
        <svg width={size} height={size} viewBox={`0 0 ${size} ${size}`} className="-rotate-90" aria-hidden="true">
          <circle cx={size / 2} cy={size / 2} r={radius} fill="none" stroke="var(--bg-subtle)" strokeWidth={stroke} />
          <circle
            cx={size / 2}
            cy={size / 2}
            r={radius}
            fill="none"
            stroke={strokeColor}
            strokeWidth={stroke}
            strokeLinecap="round"
            strokeDasharray={circumference}
            strokeDashoffset={offset}
            className="transition-[stroke-dashoffset] duration-300"
          />
        </svg>
        <span className="mono-metric absolute text-[13px] font-semibold text-ink">{pct}%</span>
      </div>
      {label && <span className="text-[11px] font-medium text-ink-3">{label}</span>}
    </div>
  );
}

/** In-app replacement for window.confirm built on the native dialog modal. */
export function ConfirmModal({
  title,
  message,
  confirmLabel = 'Confirm',
  danger = true,
  busy = false,
  onConfirm,
  onCancel,
}: {
  title: ReactNode;
  message: ReactNode;
  confirmLabel?: string;
  danger?: boolean;
  busy?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}) {
  return (
    <Modal title={title} onClose={onCancel}>
      <p className="text-[13.5px] leading-relaxed text-ink-2">{message}</p>
      <div className="flex justify-end gap-2 pt-1">
        <button type="button" onClick={onCancel} disabled={busy} className="btn-ghost">Cancel</button>
        <button
          type="button"
          onClick={onConfirm}
          disabled={busy}
          className={danger ? 'btn-danger' : 'btn-primary'}
        >
          {busy && <Spinner />}{confirmLabel}
        </button>
      </div>
    </Modal>
  );
}

/** Standardized action button backed by shared size & variant classes. */
export function Button({
  variant = 'secondary',
  size = 'md',
  iconOnly = false,
  loading = false,
  icon: Icon,
  className = '',
  disabled,
  children,
  ...rest
}: ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: ButtonVariant;
  size?: ButtonSize;
  iconOnly?: boolean;
  loading?: boolean;
  icon?: LucideIcon;
}) {
  return (
    <button
      {...rest}
      disabled={disabled || loading}
      className={buttonClasses({ variant, size, iconOnly, className })}
    >
      {loading ? <Spinner /> : Icon && <Icon className={size === 'sm' ? 'h-3.5 w-3.5' : 'h-4 w-4'} />}
      {children}
    </button>
  );
}

/** Breadcrumb trail for consistent header and workspace navigation. */
export interface BreadcrumbItem { label: string; to?: string }

export function Breadcrumbs({ items }: { items: BreadcrumbItem[] }) {
  if (items.length === 0) return null;
  return (
    <nav aria-label="Breadcrumb" className="flex min-w-0 items-center gap-1.5 text-[13px]">
      {items.map((item, idx) => {
        const isLast = idx === items.length - 1;
        return (
          <span key={`${item.label}-${idx}`} className={`flex min-w-0 items-center gap-1.5 ${!isLast && idx === 0 && items.length > 2 ? 'max-lg:hidden' : ''}`}>
            {idx > 0 && <ChevronRight className="h-3.5 w-3.5 shrink-0 text-ink-3" />}
            {isLast ? (
              <h1 className="truncate text-sm font-semibold tracking-tight text-ink">{item.label}</h1>
            ) : item.to ? (
              <Link to={item.to} className="truncate font-medium text-ink-2 transition-colors hover:text-ink">{item.label}</Link>
            ) : (
              <span className="truncate text-ink-3">{item.label}</span>
            )}
          </span>
        );
      })}
    </nav>
  );
}

/** Standardized page-level intro header with optional actions. */
export function PageHeader({ title, subtitle, action }: { title: ReactNode; subtitle?: ReactNode; action?: ReactNode }) {
  return (
    <div className="flex flex-wrap items-start justify-between gap-4">
      <div className="min-w-0">
        <h2 className="type-page-title">{title}</h2>
        {subtitle && <p className="mt-1 max-w-[70ch] text-sm leading-relaxed text-ink-2">{subtitle}</p>}
      </div>
      {action && <div className="flex flex-wrap items-center gap-2">{action}</div>}
    </div>
  );
}

/** Reusable slide-over drawer for responsive navigation and detail panels. */
export function Drawer({
  open,
  side = 'left',
  label,
  onClose,
  children,
}: {
  open: boolean;
  side?: 'left' | 'right';
  label: string;
  onClose: () => void;
  children: ReactNode;
}) {
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open, onClose]);

  if (!open) return null;
  const edge = side === 'left' ? 'left-0 border-r' : 'right-0 border-l';
  return (
    <div className="fixed inset-0 z-50" role="dialog" aria-modal="true" aria-label={label}>
      <button type="button" aria-label={`Close ${label}`} onClick={onClose} className="absolute inset-0 h-full w-full bg-slate-950/45" />
      <div className={`absolute inset-y-0 ${edge} w-72 max-w-[85vw] bg-surface shadow-float`}>
        {children}
      </div>
    </div>
  );
}

/** Compact health/state pill with semantic indicator dot. */
export function StatusDot({ tone, label, title }: { tone: Tone; label: string; title?: string }) {
  return (
    <span title={title} className="inline-flex items-center gap-1.5 rounded-full border border-hairline bg-subtle px-2.5 py-1 text-xs font-medium text-ink-2">
      <span className={`h-2 w-2 shrink-0 rounded-full ${TONES[tone].bar}`} />
      <span>{label}</span>
    </span>
  );
}

/** Consistent data table wrapper with responsive horizontal scrolling. */
export function DataTable({ children, className = '' }: { children: ReactNode; className?: string }) {
  return (
    <div className={`overflow-x-auto rounded-lg border border-hairline ${className}`}>
      <table className="data-table">{children}</table>
    </div>
  );
}
