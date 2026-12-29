import { createContext } from 'react';
import type { WhatIfResult } from '../learning/whatIf';

export interface GraphSimulation {
  /** When the page was loaded: "today" on the slider */
  now: number;
  dayOffset: number;
  whatIf: WhatIfResult;
  /** Whether any concept is assumed to be mastered */
  assuming: boolean;
  toggleMastered: (conceptId: string) => void;
}

/** Reaches the nodes without rebuilding them, so moving the slider does not touch the layout. */
export const GraphSimulationContext = createContext<GraphSimulation | null>(null);
