import { useEffect, useState } from 'react';
import type { RunEvent } from '../api/types';
import { useNow } from '../shared/useNow';

/** How much faster than real time a replay runs. */
export const REPLAY_SPEED = 4;

/**
 * Replays a finished run's events at their real pace, `REPLAY_SPEED` times faster: while it
 * plays, `events` holds only what has "happened" so far. `round` changes with each replay, so a
 * component keyed on it starts from scratch.
 */
export function useReplay(all: readonly RunEvent[]): {
  events: readonly RunEvent[];
  replaying: boolean;
  round: number;
  start: () => void;
} {
  const [round, setRound] = useState(0);
  const [startedAt, setStartedAt] = useState<number | null>(null);
  const replaying = startedAt !== null;
  const now = useNow(replaying, 50);

  const first = all[0] ? Date.parse(all[0].createdAt) : 0;
  const last = all.at(-1);
  const length = last ? (Date.parse(last.createdAt) - first) / REPLAY_SPEED : 0;

  useEffect(() => {
    if (startedAt === null) return;
    const end = setTimeout(() => {
      setStartedAt(null);
    }, length + 600);
    return () => {
      clearTimeout(end);
    };
  }, [startedAt, length]);

  const elapsed = startedAt === null ? 0 : Math.max(0, now - startedAt) * REPLAY_SPEED;
  return {
    events: replaying ? all.filter((e) => Date.parse(e.createdAt) - first <= elapsed) : all,
    replaying,
    round,
    start: () => {
      setRound((r) => r + 1);
      setStartedAt(Date.now());
    },
  };
}
