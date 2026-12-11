import { describe, expect, it } from 'vitest';
import type { PriceSeries } from '../api/types';
import { HEIGHT, PAD, WIDTH, layout, nearest, niceTicks } from './chart';

const series = (symbol: string, closes: number[]): PriceSeries => ({
  symbol,
  prices: closes.map((adjClose, i) => ({
    date: `2022-01-0${String(i + 3)}`,
    close: adjClose,
    adjClose,
  })),
});

describe('layout', () => {
  it('shows one symbol at its prices', () => {
    const plot = layout([series('KO', [50, 55, 60])], '2022-01-03', '2022-01-05');

    expect(plot.indexed).toBe(false);
    expect(plot.lines[0]?.values).toEqual([50, 55, 60]);
    const points = plot.lines[0]?.points ?? [];
    expect(points[0]?.x).toBe(PAD.left);
    expect(points[2]?.x).toBe(WIDTH - PAD.right);
    expect(points[2]?.y).toBeLessThan(points[0]?.y ?? 0); // higher price, higher up
    expect(Math.max(...points.map((p) => p.y))).toBeLessThanOrEqual(HEIGHT - PAD.bottom);
  });

  it('compares several symbols from 100 at the start', () => {
    const plot = layout(
      [series('KO', [50, 55, 60]), series('PEP', [200, 190, 210])],
      '2022-01-03',
      '2022-01-05',
    );

    expect(plot.indexed).toBe(true);
    expect(plot.lines.map((line) => line.values.map((v) => Math.round(v * 100) / 100))).toEqual([
      [100, 110, 120],
      [100, 95, 105],
    ]);
  });
});

describe('niceTicks', () => {
  it('gives round values inside the range', () => {
    expect(niceTicks(52.3, 67.8)).toEqual([55, 60, 65]);
    expect(niceTicks(93, 121)).toEqual([100, 110, 120]);
  });
});

describe('nearest', () => {
  it('finds the trading day closest to a time', () => {
    const dates = ['2022-01-03', '2022-01-04', '2022-01-07'];
    expect(nearest(dates, Date.parse('2022-01-06T00:00:00Z'))).toBe(2);
    expect(nearest(dates, Date.parse('2022-01-01T00:00:00Z'))).toBe(0);
  });
});
