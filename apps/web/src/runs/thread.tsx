import { createContext, use, useCallback, useMemo, useState, type ReactNode } from 'react';

interface Thread {
  /** The runs asked in this tab, oldest first. */
  runIds: readonly string[];
  add: (runId: string) => void;
}

const ThreadContext = createContext<Thread | null>(null);

/**
 * The conversation: the runs asked in this browser tab. Each run is its own question and answer
 * (the agent doesn't see earlier ones), so this is only what the page shows, kept in memory.
 */
export function ThreadProvider({ children }: { children: ReactNode }) {
  const [runIds, setRunIds] = useState<readonly string[]>([]);
  const add = useCallback((runId: string) => {
    setRunIds((ids) => (ids.includes(runId) ? ids : [...ids, runId]));
  }, []);
  const value = useMemo(() => ({ runIds, add }), [runIds, add]);
  return <ThreadContext value={value}>{children}</ThreadContext>;
}

export function useThread(): Thread {
  const thread = use(ThreadContext);
  if (!thread) throw new Error('useThread needs a ThreadProvider');
  return thread;
}
