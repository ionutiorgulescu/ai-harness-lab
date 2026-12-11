import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { getMarketStatus, refreshMarketData } from '../api/client';
import type { MarketStatus } from '../api/types';
import styles from './DataStatus.module.css';

/** While a refresh runs, how often its progress is read. */
export const REFRESH_POLL_MS = 2000;

/**
 * How recent the market data is, in the header, and "Refresh all". Live, a ticker is also fetched
 * on its own the first time it is asked about and once it is a day old (ADR 0020); refreshing all
 * first saves the first questions of a session the wait.
 */
export function DataStatus() {
  const queryClient = useQueryClient();
  const status = useQuery({
    queryKey: ['market', 'status'],
    queryFn: getMarketStatus,
    refetchInterval: (query) => (query.state.data?.refresh?.running ? REFRESH_POLL_MS : false),
  });
  const refresh = useMutation({
    mutationFn: refreshMarketData,
    onSuccess: (started) => {
      queryClient.setQueryData<MarketStatus>(['market', 'status'], (current) =>
        current ? { ...current, refresh: started } : current,
      );
    },
  });

  const data = status.data;
  if (!data) return null;
  const running = data.refresh?.running ?? false;
  const failed = data.refresh && !running ? data.refresh.failed : [];

  return (
    <div className={styles.data}>
      <span className={styles.label}>DATA</span>
      <span title={data.fetchedAt ? `Last fetched ${data.fetchedAt}` : undefined}>
        {data.asOf ? `to ${data.asOf}` : 'none yet'}
      </span>
      {!data.live && <span className={styles.offline}>offline</span>}
      {running && data.refresh && (
        <span role="status" className={styles.progress}>
          refreshing {data.refresh.done} / {data.refresh.total}
        </span>
      )}
      {failed.length > 0 && (
        <span className={styles.failed} title={failed.join(', ')}>
          {failed.length} failed
        </span>
      )}
      {refresh.isError && (
        <span role="alert" className={styles.failed}>
          {refresh.error.message}
        </span>
      )}
      {data.live && (
        <button
          type="button"
          className={styles.refresh}
          disabled={running || refresh.isPending}
          onClick={() => {
            refresh.mutate();
          }}
        >
          ↻ REFRESH ALL
        </button>
      )}
    </div>
  );
}
