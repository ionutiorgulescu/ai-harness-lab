import type { RunEvent } from '../api/types';
import ui from '../shared/ui.module.css';
import { seconds } from '../shared/format';
import { spans, type Lane } from './spans';
import styles from './Timeline.module.css';

const LANES: { lane: Lane; name: string }[] = [
  { lane: 'model', name: 'model calls' },
  { lane: 'tool', name: 'tools' },
  { lane: 'save', name: 'saves · postgres' },
];

/**
 * Where the run's time went: model calls, tool calls and saves on one time axis, from the run's
 * creation. While it runs, the axis grows with the clock, a cursor shows "now", and the piece in
 * progress grows with it. A try abandoned by a dead process stays, striped red.
 */
export function Timeline({
  events,
  startedAt,
  now,
  running,
}: {
  events: readonly RunEvent[];
  startedAt: string;
  now: number;
  running: boolean;
}) {
  const bars = spans(events, startedAt, running ? now : undefined);
  const lastEvent = Math.max(0, ...bars.map((bar) => bar.to));
  const elapsed = running ? Math.max(lastEvent, now - Date.parse(startedAt)) : lastEvent;
  const total = Math.max(elapsed * 1.05, 1000);
  const pct = (ms: number) => `${((ms / total) * 100).toFixed(2)}%`;
  const ticks = axis(total);

  return (
    <section className={`${ui.panel} ${styles.timeline}`} aria-label="Timeline">
      <h2 className={ui.label}>Timeline</h2>
      <div className={styles.lanes}>
        {LANES.map(({ lane, name }) => (
          <div key={lane} className={styles.lane}>
            <span className={styles.name}>{name}</span>
            <div className={styles.track}>
              {bars
                .filter((bar) => bar.lane === lane)
                .map((bar) => (
                  <span
                    key={bar.key}
                    className={styles.span}
                    data-lane={lane}
                    data-state={bar.state}
                    title={bar.label}
                    style={{ left: pct(bar.from), width: pct(bar.to - bar.from) }}
                  />
                ))}
              {running && <span className={styles.cursor} style={{ left: pct(elapsed) }} />}
            </div>
          </div>
        ))}
        <div className={styles.lane}>
          <span />
          <div className={styles.axis}>
            {ticks.map((ms) => (
              <span key={ms} style={{ left: pct(ms) }}>
                {seconds(ms)}
              </span>
            ))}
          </div>
        </div>
      </div>
    </section>
  );
}

/** About five round tick marks for an axis `total` ms long. */
function axis(total: number): number[] {
  const steps = [500, 1000, 2000, 5000, 10_000, 15_000, 30_000, 60_000, 120_000, 300_000];
  const step = steps.find((s) => total / s <= 6) ?? 600_000;
  const ticks: number[] = [];
  for (let ms = 0; ms <= total; ms += step) ticks.push(ms);
  return ticks;
}
