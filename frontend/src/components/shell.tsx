import { createContext, useContext, useEffect, type ReactNode } from 'react';
import { createPortal } from 'react-dom';

interface Shell {
  /** Where the header of the shell takes the actions of a page */
  actions: HTMLElement | null;
  learner: string;
  setLearner: (learner: string | null) => void;
}

export const ShellContext = createContext<Shell>({ actions: null, learner: 'default-user', setLearner: () => {} });

/** Puts the actions of a page into the header. */
export function HeaderActions({ children }: { children: ReactNode }) {
  const { actions } = useContext(ShellContext);
  return actions && createPortal(children, actions);
}

/** Tells the shell whose data the page shows, for as long as the page is open. */
export function useShellLearner(learner: string) {
  const { setLearner } = useContext(ShellContext);
  useEffect(() => {
    setLearner(learner);
  }, [learner, setLearner]);
}

export function useGlobalLearner(): [string, (id: string) => void] {
  const { learner, setLearner } = useContext(ShellContext);
  return [learner, (id: string) => setLearner(id)];
}
