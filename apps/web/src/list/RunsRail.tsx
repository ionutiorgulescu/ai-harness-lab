import { useInfiniteQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useLocation, useMatch } from 'react-router';
import { listRuns } from '../api/client';
import type { RunPage, RunStatus } from '../api/types';
import { useNow } from '../runs/useNow';
import ui from '../ui/ui.module.css';
import styles from './RunsRail.module.css';

/** While a run in the list is still going, read the list again this often. */
export const POLL_MS = 3000;

const ACTIVE: ReadonlySet<RunStatus> = new Set(['queued', 'running']);

/** Whether any listed run is still queued or running. */
export function anyActive(pages: readonly RunPage[] | undefined): boolean {
  return (pages ?? []).some((page) => page.items.some((run) => ACTIVE.has(run.status)));
}

/** "just now", "4 min ago", "3 h ago", or the date for anything older than a day. */
export function ago(at: string, now: number): string {
  const seconds = Math.max(0, (now - Date.parse(at)) / 1000);
  if (seconds < 45) return 'just now';
  if (seconds < 3600) return `${Math.round(seconds / 60)} min ago`;
  if (seconds < 86_400) return `${Math.round(seconds / 3600)} h ago`;
  return new Date(at).toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
}

/**
 * Every run, newest first, a page at a time (`GET /runs` with a cursor). While one is queued or
 * running, the list is read again every few seconds so its status moves on its own; once all have
 * finished, it stops asking. The open run is marked. On narrow screens the rail is a drawer.
 */
export function RunsRail() {
  const runs = useInfiniteQuery({
    queryKey: ['runs'],
    queryFn: ({ pageParam }) => listRuns(pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next,
    refetchInterval: (query) => (anyActive(query.state.data?.pages) ? POLL_MS : false),
  });
  const open = useMatch('/runs/:id')?.params.id;
  const now = useNow(true, 30_000);
  // The drawer is open for the page it was opened on: picking a run moves on, and closes it.
  const { pathname } = useLocation();
  const [drawerOn, setDrawerOn] = useState<string | null>(null);
  const drawer = drawerOn === pathname;

  const items = runs.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <>
      <button
        type="button"
        className={`${ui.button} ${styles.toggle}`}
        aria-expanded={drawer}
        aria-controls="runs-rail"
        onClick={() => {
          setDrawerOn(drawer ? null : pathname);
        }}
      >
        ☰ RUNS
      </button>
      <nav
        id="runs-rail"
        className={`${ui.panel} ${styles.rail}`}
        data-open={drawer}
        aria-label="Runs"
      >
        <div className={styles.head}>
          <h2 className={ui.label}>Runs</h2>
          <Link to="/" className={styles.new}>
            + new
          </Link>
        </div>
        {runs.isError && (
          <p className={styles.note} aria-live="polite">
            Couldn&apos;t load the runs.{' '}
            <button type="button" className={styles.link} onClick={() => void runs.refetch()}>
              Try again
            </button>
          </p>
        )}
        {runs.isSuccess && items.length === 0 && <p className={styles.note}>No runs yet.</p>}
        <ol className={styles.list}>
          {items.map((run) => (
            <li key={run.id}>
              <Link
                to={`/runs/${run.id}`}
                className={styles.run}
                aria-current={run.id === open ? 'page' : undefined}
                title={run.question}
              >
                <span className={styles.question}>{run.question}</span>
                <span className={styles.meta}>
                  <span className={`${ui.chip} ${styles.chip}`} data-status={run.status}>
                    {run.status}
                  </span>
                  <span>{ago(run.createdAt, now)}</span>
                  <span>
                    {run.steps} {run.steps === 1 ? 'step' : 'steps'} ·{' '}
                    {run.tokens.toLocaleString('en-US')} tok
                  </span>
                </span>
              </Link>
            </li>
          ))}
        </ol>
        {runs.hasNextPage && (
          <button
            type="button"
            className={`${ui.button} ${styles.more}`}
            disabled={runs.isFetchingNextPage}
            onClick={() => void runs.fetchNextPage()}
          >
            {runs.isFetchingNextPage ? 'LOADING…' : 'LOAD MORE'}
          </button>
        )}
      </nav>
    </>
  );
}
