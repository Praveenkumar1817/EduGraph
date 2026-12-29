/** What the student is trying out on the graph page. It lives in the browser only. */
export interface Simulation {
  /** Days from today, 0 to MAX_DAY_OFFSET */
  dayOffset: number;
  /** Concepts assumed to be mastered */
  assumed: ReadonlySet<string>;
}

export type SimulationAction =
  | { type: 'set-day'; day: number }
  | { type: 'toggle-mastered'; conceptId: string }
  | { type: 'reset-day' }
  | { type: 'reset-what-if' }
  | { type: 'reset' };

export const MAX_DAY_OFFSET = 14;

export const NO_SIMULATION: Simulation = { dayOffset: 0, assumed: new Set() };

export function simulationReducer(state: Simulation, action: SimulationAction): Simulation {
  switch (action.type) {
    case 'set-day': {
      const day = Number.isFinite(action.day) ? Math.round(action.day) : 0;
      return { ...state, dayOffset: Math.min(MAX_DAY_OFFSET, Math.max(0, day)) };
    }
    case 'toggle-mastered': {
      const assumed = new Set(state.assumed);
      if (!assumed.delete(action.conceptId)) assumed.add(action.conceptId);
      return { ...state, assumed };
    }
    case 'reset-day':
      return { ...state, dayOffset: 0 };
    case 'reset-what-if':
      return { ...state, assumed: NO_SIMULATION.assumed };
    case 'reset':
      return NO_SIMULATION;
  }
}

export function dayLabel(dayOffset: number): string {
  return dayOffset === 0 ? 'Today' : `Day +${dayOffset}`;
}
