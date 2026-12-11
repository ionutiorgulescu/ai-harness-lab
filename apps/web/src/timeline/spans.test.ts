import { describe, expect, it } from 'vitest';
import { EVENTS, KILLED } from '../test/fixtures';
import { spans } from './spans';

describe('spans', () => {
  const start = '2026-12-10T09:30:00.000Z';

  it('draws each call from its started event to its result', () => {
    const bars = spans(EVENTS, start);
    expect(bars.filter((bar) => bar.lane === 'model')).toMatchObject([
      { from: 120, to: 5200, state: 'done' },
      { from: 5240, to: 7960, state: 'done' },
    ]);
    expect(bars.filter((bar) => bar.lane === 'tool')).toMatchObject([
      { from: 5215, to: 5230, state: 'done' },
    ]);
    expect(bars.filter((bar) => bar.lane === 'save')).toHaveLength(8);
  });

  it('grows the call in progress up to now', () => {
    const bars = spans(EVENTS.slice(0, 2), start, Date.parse(start) + 3000);
    expect(bars.filter((bar) => bar.lane === 'model')).toMatchObject([
      { from: 120, to: 3000, state: 'open' },
    ]);
  });

  it("keeps a dead process's try as an abandoned bar", () => {
    const bars = spans(KILLED, start, Date.parse(start) + 22_000);
    expect(bars.filter((bar) => bar.lane === 'model')).toMatchObject([
      { from: 120, to: 5200, state: 'done' },
      { from: 5240, to: 21_000, state: 'abandoned' },
      { from: 21_000, to: 22_000, state: 'open' },
    ]);
  });

  it('falls back to ms for runs saved before started events', () => {
    const old = EVENTS.filter((event) => !event.type.endsWith('.started'));
    expect(spans(old, start).filter((bar) => bar.lane === 'model')).toMatchObject([
      { from: 130, to: 5200 },
      { from: 5250, to: 7960 },
    ]);
  });
});
