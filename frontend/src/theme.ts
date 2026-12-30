import { useSyncExternalStore } from 'react';

export type Theme = 'light' | 'dark';

const KEY = 'edugraph.theme';
const listeners = new Set<() => void>();

/** Light unless dark was chosen here before. index.html applies the stored choice before the first paint. */
const current = (): Theme => (document.documentElement.dataset.theme === 'dark' ? 'dark' : 'light');

function toggle() {
  const next: Theme = current() === 'dark' ? 'light' : 'dark';
  if (next === 'dark') document.documentElement.dataset.theme = 'dark';
  else delete document.documentElement.dataset.theme;
  try {
    localStorage.setItem(KEY, next);
  } catch { /* the choice then lasts until the page is closed */ }
  listeners.forEach((notify) => notify());
}

export function useTheme(): [Theme, () => void] {
  const theme = useSyncExternalStore((notify) => {
    listeners.add(notify);
    return () => listeners.delete(notify);
  }, current);
  return [theme, toggle];
}
