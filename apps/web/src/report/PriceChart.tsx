import { useQueries } from '@tanstack/react-query';
import { useState } from 'react';
import { getPrices } from '../api/client';
import type { PriceSeries } from '../api/types';
import { HEIGHT, PAD, WIDTH, layout, nearest, timeAt } from './chart';
import type { Chart } from './evidence';
import styles from './Report.module.css';

/** Line colours, in the console's palette, by the symbol's place in the chart. */
const COLORS = ['var(--cyan)', 'var(--violet)', 'var(--mint)', 'var(--amber)'];

const money = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' });

function label(value: number, indexed: boolean): string {
  return indexed ? value.toFixed(1) : money.format(value);
}

/**
 * A line chart of the closes behind the answer: the symbols and period the run's own price calls
 * used, read from the snapshot (`GET /market/prices`). Hovering shows each line's value on the
 * nearest trading day; a drawdown the run measured is marked from its peak to its trough. A plain
 * SVG, no chart library; screen readers get a summary table instead.
 */
export function PriceChart({ chart }: { chart: Chart }) {
  const results = useQueries({
    queries: chart.symbols.map((symbol) => ({
      queryKey: ['prices', symbol, chart.from, chart.to],
      queryFn: () => getPrices(symbol, chart.from, chart.to),
      staleTime: Infinity, // the snapshot doesn't change while the console is open
    })),
  });
  const [hover, setHover] = useState<number | null>(null);

  if (results.some((r) => r.isError)) {
    return <p className={styles.note}>Couldn&apos;t load the prices for the chart.</p>;
  }
  const series = results.map((r) => r.data).filter((s): s is PriceSeries => s !== undefined);
  if (series.length < chart.symbols.length) {
    return <div className={styles.loading} aria-label="Loading the chart" />;
  }
  const plot = layout(series, chart.from, chart.to);
  const first = plot.lines[0];
  if (!first) return <p className={styles.note}>No trading days in this period.</p>;

  const title = `${chart.symbols.join(' vs ')} · ${chart.from} → ${chart.to}`;
  const index = hover === null ? null : Math.min(hover, first.dates.length - 1);
  const hoverDate = index === null ? undefined : first.dates[index];

  return (
    <figure className={styles.figure}>
      <figcaption className={styles.caption}>
        <span>{title}</span>
        <span className={styles.legend}>
          {plot.lines.map((line, i) => (
            <span key={line.symbol} style={{ color: COLORS[i % COLORS.length] }}>
              ● {line.symbol}
            </span>
          ))}
          {plot.indexed && <span className={styles.unit}>start = 100</span>}
        </span>
      </figcaption>
      <svg
        className={styles.chart}
        viewBox={`0 0 ${WIDTH} ${HEIGHT}`}
        role="img"
        aria-label={`${title}: adjusted closes${plot.indexed ? ', each scaled to start at 100' : ''}`}
        onPointerMove={(event) => {
          const box = event.currentTarget.getBoundingClientRect();
          const xPos = ((event.clientX - box.left) / box.width) * WIDTH;
          setHover(nearest(first.dates, timeAt(xPos, chart.from, chart.to)));
        }}
        onPointerLeave={() => {
          setHover(null);
        }}
      >
        {plot.ticks.map((tick) => (
          <g key={tick.value}>
            <line
              className={styles.grid}
              x1={PAD.left}
              x2={WIDTH - PAD.right}
              y1={tick.y}
              y2={tick.y}
            />
            <text
              className={styles.axis}
              x={PAD.left - 6}
              y={tick.y}
              textAnchor="end"
              dominantBaseline="middle"
            >
              {plot.indexed ? tick.value : money.format(tick.value).replace(/\.00$/, '')}
            </text>
          </g>
        ))}
        {plot.dateTicks.map((tick, i) => (
          <text
            key={tick.date}
            className={styles.axis}
            x={tick.x}
            y={HEIGHT - 8}
            textAnchor={i === 0 ? 'start' : i === plot.dateTicks.length - 1 ? 'end' : 'middle'}
          >
            {tick.date}
          </text>
        ))}
        {chart.drawdowns.map((dd) => {
          const line = plot.lines.find((l) => l.symbol === dd.symbol);
          const at = (date: string) => line?.points[line.dates.indexOf(date)];
          const peak = at(dd.peak);
          const trough = at(dd.trough);
          if (!peak || !trough) return null;
          return (
            <g key={dd.symbol} className={styles.drawdown}>
              <rect
                x={peak.x}
                y={PAD.top}
                width={Math.max(trough.x - peak.x, 1)}
                height={HEIGHT - PAD.top - PAD.bottom}
              />
              <circle cx={peak.x} cy={peak.y} r={3.5} />
              <circle cx={trough.x} cy={trough.y} r={3.5} />
              <text x={trough.x} y={trough.y + 14} textAnchor="middle">
                {dd.pct.toFixed(1)}%
              </text>
            </g>
          );
        })}
        {plot.lines.map((line, i) => (
          <polyline
            key={line.symbol}
            className={styles.line}
            style={{ stroke: COLORS[i % COLORS.length] }}
            points={line.points.map((p) => `${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(' ')}
          />
        ))}
        {hoverDate && (
          <g className={styles.cursor}>
            <line
              x1={plot.x(hoverDate)}
              x2={plot.x(hoverDate)}
              y1={PAD.top}
              y2={HEIGHT - PAD.bottom}
            />
            {plot.lines.map((line, i) => {
              const p = line.points[line.dates.indexOf(hoverDate)];
              return p ? (
                <circle
                  key={line.symbol}
                  cx={p.x}
                  cy={p.y}
                  r={3}
                  style={{ fill: COLORS[i % COLORS.length] }}
                />
              ) : null;
            })}
          </g>
        )}
      </svg>
      <p className={styles.readout} aria-live="polite">
        {hoverDate
          ? `${hoverDate} · ` +
            plot.lines
              .map((line) => {
                const v = line.values[line.dates.indexOf(hoverDate)];
                return `${line.symbol} ${v === undefined ? '–' : label(v, plot.indexed)}`;
              })
              .join(' · ')
          : 'Hover over the chart to read a day.'}
      </p>
      <table className={styles.hidden}>
        <caption>{title}</caption>
        <thead>
          <tr>
            <th scope="col">Symbol</th>
            <th scope="col">First</th>
            <th scope="col">Last</th>
            <th scope="col">Low</th>
            <th scope="col">High</th>
          </tr>
        </thead>
        <tbody>
          {plot.lines.map((line) => (
            <tr key={line.symbol}>
              <th scope="row">{line.symbol}</th>
              <td>{label(line.values[0] ?? 0, plot.indexed)}</td>
              <td>{label(line.values.at(-1) ?? 0, plot.indexed)}</td>
              <td>{label(Math.min(...line.values), plot.indexed)}</td>
              <td>{label(Math.max(...line.values), plot.indexed)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </figure>
  );
}
