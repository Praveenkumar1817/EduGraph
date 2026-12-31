import { useCallback, useEffect, useRef, useState } from 'react';
import axios from 'axios';

export const API = '/api/placement';

/** Loads something of the placement API. An answer for another path or learner than the current one is dropped. */
export function usePlacement<T>(path: string | null, userId: string) {
  const [state, setState] = useState<{ key: string; data: T | null; failed: boolean; status?: number }>({ key: '', data: null, failed: false });
  const key = `${userId} ${path}`;
  const wanted = useRef(key);
  wanted.current = key;

  const reload = useCallback(async () => {
    if (path == null) return;
    try {
      const { data } = await axios.get<T>(`${API}${path}`, { headers: { 'X-User-Id': userId } });
      if (wanted.current === key) setState({ key, data, failed: false });
    } catch (err) {
      console.error(err);
      const status = (err as { response?: { status?: number } }).response?.status;
      if (wanted.current === key) setState((s) => ({ key, data: s.key === key ? s.data : null, failed: true, status }));
    }
  }, [path, userId, key]);

  useEffect(() => { reload(); }, [reload]);
  const current = state.key === key;
  return {
    data: current ? state.data : null, failed: current && state.failed, status: current ? state.status : undefined, reload,
    setData: (data: T) => setState({ key, data, failed: false }),
  };
}
