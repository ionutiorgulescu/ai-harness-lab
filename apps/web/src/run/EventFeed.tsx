import type { RunEvent } from '../api/types';
import ui from '../shared/ui.module.css';
import { describe } from '../events/describe';
import { seconds } from '../shared/format';
import styles from './EventFeed.module.css';
import type { Connection } from '../events/useRunEvents';

const CONNECTION: Record<Connection, string> = {
  connecting: 'connecting…',
  live: 'live',
  reconnecting: 'reconnecting…',
  done: 'closed',
};

/** The run's events as the stream delivers them, newest first. */
export function EventFeed({
  events,
  connection,
  startedAt,
}: {
  events: readonly RunEvent[];
  connection: Connection;
  startedAt: string;
}) {
  const start = Date.parse(startedAt);
  return (
    <aside className={`${ui.panel} ${styles.feed}`} aria-label="Event stream">
      <h2 className={ui.label}>
        Event stream · SSE <span className={styles.connection}>{CONNECTION[connection]}</span>
      </h2>
      <ol className={styles.events} reversed>
        {[...events].reverse().map((event) => {
          const { title, detail, tone } = describe(event);
          return (
            <li key={event.seq} className={styles.event} data-tone={tone}>
              <div className={styles.top}>
                <span className={styles.name}>{title}</span>
                <span>
                  id {event.seq} · {seconds(Date.parse(event.createdAt) - start)}
                </span>
              </div>
              <div className={styles.detail}>{detail}</div>
            </li>
          );
        })}
      </ol>
    </aside>
  );
}
