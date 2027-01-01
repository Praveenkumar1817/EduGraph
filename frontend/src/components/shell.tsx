import { createContext, useContext, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { LOCAL_LEARNER_ID } from '../auth';

interface Shell {
  /** Where the header of the shell takes the actions of a page */
  actions: HTMLElement | null;
  learner: string;
}

export const ShellContext = createContext<Shell>({ actions: null, learner: LOCAL_LEARNER_ID });

/** Puts the actions of a page into the header. */
export function HeaderActions({ children }: { children: ReactNode }) {
  const { actions } = useContext(ShellContext);
  return actions && createPortal(children, actions);
}

const noop = () => {};

/** Stable single-learner identity shared across all student modules. */
export function useGlobalLearner(): [string, (id: string) => void] {
  const { learner } = useContext(ShellContext);
  return [learner || LOCAL_LEARNER_ID, noop];
}
