import { createContext, use, useCallback, useMemo, useState, type ReactNode } from 'react';

interface Thread {
  /** The runs of this conversation, oldest first. */
  runIds: readonly string[];
  /** A question just asked: it follows the ones before. */
  add: (runId: string) => void;
  /** A run opened by its URL or from the list: shown on its own, unless it is part of this one. */
  open: (runId: string) => void;
  /** A new conversation: nothing asked yet. */
  clear: () => void;
}

const ThreadContext = createContext<Thread | null>(null);

/**
 * The conversation: the questions asked one after another in this browser tab. Each run is its
 * own question and answer (the agent doesn't see earlier ones), so this is only what the page
 * shows, kept in memory. The home page starts a new one.
 */
export function ThreadProvider({ children }: { children: ReactNode }) {
  const [runIds, setRunIds] = useState<readonly string[]>([]);
  const add = useCallback((runId: string) => {
    setRunIds((ids) => (ids.includes(runId) ? ids : [...ids, runId]));
  }, []);
  const open = useCallback((runId: string) => {
    setRunIds((ids) => (ids.includes(runId) ? ids : [runId]));
  }, []);
  const clear = useCallback(() => {
    setRunIds((ids) => (ids.length === 0 ? ids : []));
  }, []);
  const value = useMemo(() => ({ runIds, add, open, clear }), [runIds, add, open, clear]);
  return <ThreadContext value={value}>{children}</ThreadContext>;
}

export function useThread(): Thread {
  const thread = use(ThreadContext);
  if (!thread) throw new Error('useThread needs a ThreadProvider');
  return thread;
}
