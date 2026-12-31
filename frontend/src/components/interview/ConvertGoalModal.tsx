import { useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { ArrowRight, CircleCheck } from 'lucide-react';
import { Labeled, Modal, Notice, plural, reasonOf, Spinner } from '../kit';
import type { GoalLink } from '../../learning/interview';

/** Asks how much time there is, makes the plan, and leads to where it is approved */
export default function ConvertGoalModal({ concepts, onConvert, onClose }: {
  /** What the plan starts with; without it, what went wrong in the session comes first */
  concepts?: string[];
  onConvert: (deadlineDays: number, dailyMinutes: number) => Promise<GoalLink>;
  onClose: () => void;
}) {
  const [days, setDays] = useState(14);
  const [minutes, setMinutes] = useState(60);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [goal, setGoal] = useState<GoalLink | null>(null);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (saving) return;
    setSaving(true);
    setError(null);
    try {
      setGoal(await onConvert(days, minutes));
    } catch (err) {
      setError(reasonOf(err, 'The plan could not be made. Please try again.'));
    } finally {
      setSaving(false);
    }
  };

  return (
    <Modal title="Turn gaps into a study goal" onClose={onClose}>
      {goal ? (
        <>
          <Notice tone="ok" icon={CircleCheck} role="status" title={goal.title}>
            {goal.existing
              ? 'This session already has a study goal, so no second one was made.'
              : `The plan has ${plural(goal.planItemCount, 'step')}. Nothing starts until you approve it.`}
          </Notice>
          <div className="flex justify-end gap-2">
            <button type="button" onClick={onClose} className="btn-ghost">Stay here</button>
            <Link to="/intelligence" className="btn-primary">Open the plan <ArrowRight className="h-4 w-4" /></Link>
          </div>
        </>
      ) : (
        <form onSubmit={submit} className="space-y-4">
          <p className="text-[13.5px] leading-relaxed text-ink-2">
            {concepts?.length
              ? <>You get a day-by-day plan for <span className="font-medium text-ink">{concepts.join(', ')}</span>, and for what they build on.</>
              : 'You get a day-by-day plan for what went wrong in this session and for your most important gaps.'}
          </p>
          <div className="grid grid-cols-2 gap-4">
            <Labeled label="Days until the interview">
              <input type="number" required min={1} max={90} value={days || ''} onChange={(e) => setDays(Number(e.target.value))} className="field tabular-nums" />
            </Labeled>
            <Labeled label="Minutes per day">
              <input type="number" required min={15} max={480} step={5} value={minutes || ''} onChange={(e) => setMinutes(Number(e.target.value))} className="field tabular-nums" />
            </Labeled>
          </div>
          {error && <Notice tone="risk" role="alert">{error}</Notice>}
          <div className="flex justify-end gap-2 pt-1">
            <button type="button" onClick={onClose} disabled={saving} className="btn-ghost">Cancel</button>
            <button type="submit" disabled={saving} className="btn-primary">{saving && <Spinner />}{saving ? 'Making your plan' : 'Make my plan'}</button>
          </div>
        </form>
      )}
    </Modal>
  );
}
