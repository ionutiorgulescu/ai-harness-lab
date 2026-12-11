import { useInfiniteQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, NavLink, useLocation, useMatch } from 'react-router';
import { listRuns } from '../api/client';
import { QUESTION_ID } from '../composer/Composer';
import type { RunPage, RunStatus, RunSummary } from '../api/types';
import { ago, compact } from '../shared/format';
import { useNow } from '../shared/useNow';
import ui from '../shared/ui.module.css';
import { RemoveRun } from './RemoveRun';
import styles from './RunsRail.module.css';

/** While a run in the list is still going, read the list again this often. */
export const POLL_MS = 3000;

const ACTIVE: ReadonlySet<RunStatus> = new Set(['queued', 'running', 'awaiting_approval']);

/** Whether any listed run is still queued or running. */
export function anyActive(pages: readonly RunPage[] | undefined): boolean {
  return (pages ?? []).some((page) => page.items.some((run) => ACTIVE.has(run.status)));
}

/**
 * Every run, newest first, a page at a time (`GET /runs` with a cursor). While one is queued or
 * running, the list is read again every few seconds so its status moves on its own; once all have
 * finished, it stops asking. The open run is marked. A finished run has an × that takes it off the
 * list, after asking. On narrow screens the rail is a drawer.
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
  const [removing, setRemoving] = useState<RunSummary | null>(null);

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
          {/* Marked on `/`, where it already is: there a click only puts the cursor in the box. */}
          <NavLink
            to="/"
            end
            className={() => styles.new}
            onClick={() => {
              setDrawerOn(null);
              document.getElementById(QUESTION_ID)?.focus();
            }}
          >
            + new
          </NavLink>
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
            <li key={run.id} className={styles.item}>
              <Link
                to={`/runs/${run.id}`}
                className={styles.run}
                aria-current={run.id === open ? 'page' : undefined}
                title={run.question}
              >
                <span className={styles.question}>{run.question}</span>
                <span className={styles.meta}>
                  <span className={`${ui.chip} ${styles.chip}`} data-status={run.status}>
                    {run.status.replace('_', ' ')}
                  </span>
                  <span>{ago(run.createdAt, now)}</span>
                  <span className={styles.size}>
                    {run.steps} {run.steps === 1 ? 'step' : 'steps'} · {compact(run.tokens)} tok
                  </span>
                </span>
              </Link>
              {!ACTIVE.has(run.status) && (
                <button
                  type="button"
                  className={styles.remove}
                  aria-label={`Remove “${run.question}”`}
                  title="Remove from the list"
                  onClick={() => {
                    setRemoving(run);
                  }}
                >
                  ×
                </button>
              )}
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
      <RemoveRun
        run={removing}
        onClose={() => {
          setRemoving(null);
        }}
      />
    </>
  );
}
