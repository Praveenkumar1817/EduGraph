import { AppWindow, Binary, BrainCircuit, BriefcaseBusiness, ChartNoAxesColumn, Database, Play, Server, ServerCog, type LucideIcon } from 'lucide-react';
import { Card, Labeled, Spinner } from '../kit';
import type { RoleProfile } from '../../learning/interview';

const ICONS: Record<string, LucideIcon> = {
  'backend-developer': Server,
  'dsa-sde1': Binary,
  'devops-engineer': ServerCog,
  'data-engineer': Database,
  'fullstack-engineer': AppWindow,
  'ai-ml-engineer': BrainCircuit,
};
const LENGTHS = [3, 5, 9];

/** Which role to prepare for, and the two ways to go on from there */
export default function RoleSelectorCard({ roles, roleId, company, questionCount, busy, onRole, onCompany, onQuestionCount, onAnalyze, onStart }: {
  roles: RoleProfile[];
  roleId: string | null;
  company: string;
  questionCount: number;
  busy: 'analyze' | 'start' | null;
  onRole: (roleId: string) => void;
  onCompany: (company: string) => void;
  onQuestionCount: (count: number) => void;
  onAnalyze: () => void;
  onStart: () => void;
}) {
  const role = roles.find((r) => r.roleId === roleId);
  return (
    <Card icon={BriefcaseBusiness} title="Which role are you preparing for?" hint="Readiness is measured on your own answers, and every question comes from the material you uploaded.">
      <div role="group" aria-label="Role" className="grid gap-2.5 sm:grid-cols-2 lg:grid-cols-3">
        {roles.map((r) => {
          const Icon = ICONS[r.roleId] ?? BriefcaseBusiness;
          return (
            <button
              key={r.roleId} type="button" aria-pressed={r.roleId === roleId} onClick={() => onRole(r.roleId)}
              className={`choice flex flex-col items-start ${r.roleId === roleId ? 'choice-picked' : ''}`}
            >
              <Icon className={`h-4 w-4 ${r.roleId === roleId ? 'text-accent-text' : 'text-ink-3'}`} />
              <span className="mt-2 font-medium leading-snug">{r.title}</span>
              <span className="mt-1 text-xs leading-relaxed text-ink-2">{r.description}</span>
            </button>
          );
        })}
      </div>

      {role && role.typicalInterviewRounds.length > 0 && (
        <p className="mt-4 text-[13px] leading-relaxed text-ink-2">
          <span className="font-medium text-ink">Typical rounds:</span> {role.typicalInterviewRounds.join(', ')}
        </p>
      )}

      <form
        onSubmit={(e) => { e.preventDefault(); onAnalyze(); }}
        className="mt-5 flex flex-wrap items-end gap-3 border-t pt-5"
      >
        <Labeled label="Target company (optional)" className="min-w-48 flex-1">
          <input type="text" value={company} maxLength={120} onChange={(e) => onCompany(e.target.value)} placeholder="e.g. Zoho" className="field" />
        </Labeled>
        <Labeled label="Drill length" className="w-36 max-sm:flex-1">
          <select value={questionCount} onChange={(e) => onQuestionCount(Number(e.target.value))} className="field">
            {LENGTHS.map((n) => <option key={n} value={n}>{n} questions</option>)}
          </select>
        </Labeled>
        <div className="flex flex-wrap gap-2 max-sm:w-full">
          <button type="submit" disabled={!roleId || busy !== null} className="btn-secondary !h-9 max-sm:flex-1">
            {busy === 'analyze' ? <Spinner /> : <ChartNoAxesColumn className="h-4 w-4" />} Analyze Readiness
          </button>
          <button type="button" onClick={onStart} disabled={!roleId || busy !== null} className="btn-primary !h-9 max-sm:flex-1">
            {busy === 'start' ? <Spinner /> : <Play className="h-4 w-4" />} Start Mock Drill
          </button>
        </div>
      </form>
    </Card>
  );
}
