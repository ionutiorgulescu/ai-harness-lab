import type { PriceSeries } from '../api/types';

/** The chart's drawing area, in SVG units; the SVG scales to its column. */
export const WIDTH = 640;
export const HEIGHT = 220;
export const PAD = { top: 12, right: 14, bottom: 26, left: 52 } as const;

/** One symbol's line: its values (price, or 100 = the period's first day) and where they go. */
export interface Line {
  symbol: string;
  dates: string[];
  values: number[];
  points: { x: number; y: number }[];
}

export interface Layout {
  /** Several symbols are compared from 100 at the start; one symbol shows its price. */
  indexed: boolean;
  lines: Line[];
  ticks: { value: number; y: number }[];
  dateTicks: { date: string; x: number }[];
  x: (date: string) => number;
  y: (value: number) => number;
}

const DAY_MS = 86_400_000;

function time(date: string): number {
  return Date.parse(`${date}T00:00:00Z`);
}

/** About four round values covering [min, max]: 1, 2, 2.5 or 5 times a power of ten apart. */
export function niceTicks(min: number, max: number): number[] {
  if (min === max) return [min];
  const rough = (max - min) / 4;
  const power = 10 ** Math.floor(Math.log10(rough));
  const step = [1, 2, 2.5, 5, 10].map((m) => m * power).find((s) => s >= rough) ?? 10 * power;
  const ticks: number[] = [];
  for (let v = Math.ceil(min / step) * step; v <= max + step * 1e-9; v += step) {
    ticks.push(Number(v.toFixed(10)));
  }
  return ticks;
}

/**
 * Lays out the series on one time axis. Prices are the adjusted closes (splits and dividends
 * included), so a line's rise is the total return the tools report. With several symbols each is
 * scaled to start at 100, so the lines compare performance, not price levels.
 */
export function layout(series: readonly PriceSeries[], from: string, to: string): Layout {
  const indexed = series.length > 1;
  const shown = series.filter((s) => s.prices.length > 0);
  const valuesOf = (s: PriceSeries) => {
    const first = s.prices[0]?.adjClose ?? 1;
    return s.prices.map((p) => (indexed ? (p.adjClose / first) * 100 : p.adjClose));
  };
  const all = shown.flatMap(valuesOf);
  const low = Math.min(...all);
  const high = Math.max(...all);
  const margin = (high - low) * 0.06 || Math.abs(high) * 0.05 || 1;
  const min = low - margin;
  const max = high + margin;
  const start = time(from);
  const span = Math.max(time(to) - start, DAY_MS);
  const plotW = WIDTH - PAD.left - PAD.right;
  const plotH = HEIGHT - PAD.top - PAD.bottom;
  const x = (date: string) => PAD.left + ((time(date) - start) / span) * plotW;
  const y = (value: number) => PAD.top + (1 - (value - min) / (max - min)) * plotH;
  const lines = shown.map((s) => {
    const values = valuesOf(s);
    const dates = s.prices.map((p) => p.date);
    return {
      symbol: s.symbol,
      dates,
      values,
      points: dates.map((d, i) => ({ x: x(d), y: y(values[i] ?? 0) })),
    };
  });
  const dates = lines[0]?.dates ?? [];
  const pick = [0, Math.floor((dates.length - 1) / 2), dates.length - 1];
  const dateTicks = [...new Set(pick)]
    .map((i) => dates[i])
    .filter((d): d is string => d !== undefined)
    .map((date) => ({ date, x: x(date) }));
  const ticks = niceTicks(low, high)
    .filter((v) => v >= min && v <= max)
    .map((value) => ({ value, y: y(value) }));
  return { indexed, lines, ticks, dateTicks, x, y };
}

/** The index of the date nearest to `target` in a sorted list. */
export function nearest(dates: readonly string[], target: number): number {
  let best = 0;
  let bestGap = Infinity;
  dates.forEach((d, i) => {
    const gap = Math.abs(time(d) - target);
    if (gap < bestGap) {
      best = i;
      bestGap = gap;
    }
  });
  return best;
}

/** The time at an x position on the chart (the inverse of the layout's x). */
export function timeAt(xPos: number, from: string, to: string): number {
  const start = time(from);
  const span = Math.max(time(to) - start, DAY_MS);
  const plotW = WIDTH - PAD.left - PAD.right;
  return start + ((xPos - PAD.left) / plotW) * span;
}
