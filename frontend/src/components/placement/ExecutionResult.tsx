import { Badge, Notice } from '../kit';
import { OUTCOMES, type Execution } from '../../learning/placement';

const Block = ({ label, text }: { label: string; text: string }) => (
  <div className="min-w-0"><div className="text-[11px] text-ink-3">{label}</div><pre className="mt-0.5 overflow-x-auto rounded bg-subtle px-2 py-1.5 font-mono text-xs">{text || ' '}</pre></div>
);

/** What happened when the program ran. Nothing is claimed about one that did not run. */
export default function ExecutionResult({ execution }: { execution: Execution }) {
  if (execution.status !== 'EXECUTED') {
    const compile = execution.status === 'COMPILE_ERROR';
    return (
      <Notice tone={compile ? 'risk' : 'warn'} title={compile ? 'Your program does not compile' : 'Your program was not run'} role="status">
        {execution.message && <pre className="mt-1 max-h-48 overflow-auto whitespace-pre-wrap font-mono text-xs">{execution.message}</pre>}
      </Notice>
    );
  }
  return (
    <div role="status" className="space-y-2">
      <p className="text-[13px] font-medium">Your program passed <span className="mono-metric">{execution.passed} of {execution.total}</span> tests</p>
      <ul className="space-y-1.5">
        {(execution.tests ?? []).map((t) => (
          <li key={t.name} className="rounded-lg border px-3 py-2 text-[13px]">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span>{t.name}{t.hidden && <span className="text-ink-3"> (hidden)</span>}</span>
              <span className="flex items-center gap-2">{t.ms != null && <span className="mono-metric text-xs text-ink-3">{t.ms} ms</span>}<Badge tone={t.outcome === 'PASSED' ? 'ok' : 'risk'}>{OUTCOMES[t.outcome] ?? t.outcome}</Badge></span>
            </div>
            {t.outcome !== 'PASSED' && !t.hidden && (
              <div className="mt-2 grid gap-2 sm:grid-cols-3"><Block label="Input" text={t.stdin ?? ''} /><Block label="Expected" text={t.expected ?? ''} /><Block label={t.error ? 'Error' : 'Your output'} text={t.error || t.actual || ''} /></div>
            )}
          </li>
        ))}
      </ul>
    </div>
  );
}
