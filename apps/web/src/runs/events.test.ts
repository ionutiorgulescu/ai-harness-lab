import type { RunEvent } from '../api/types';
import { describe as group, expect, it } from 'vitest';
import { EVENTS, KILLED } from '../test/fixtures';
import { found } from '../test/render';
import { describe, merge, spans, totals } from './events';

group('merge', () => {
  it('keeps each event once, in order, when a reconnect sends some again', () => {
    const [created, replied, toolDone] = EVENTS.map((event) => found(event, 'an event'));
    const first = merge([], [found(created, 'event 1'), found(toolDone, 'event 3')]);
    const merged = merge(first, [found(replied, 'event 2'), found(toolDone, 'event 3')]);
    expect(merged.map((event) => event.seq)).toEqual([1, 2, 3]);
  });
});

group('describe', () => {
  it('says what each event means, in figures', () => {
    expect(EVENTS.map((event) => describe(event).detail)).toEqual([
      'prompt research-agent@v3 · 9 tools',
      'step 1 · pid 97327',
      'step 1 · TOOL_CALLS · 1 tool call · 1551 + 52 tokens · 5070 ms',
      'get_risk_stats · pid 97327',
      'get_risk_stats · SUCCEEDED · 11 ms',
      'step 2 · pid 97327',
      'step 2 · STOP · 0 tool calls · 1805 + 99 tokens · 2710 ms',
      'answered · 2 steps · 3507 tokens · active 7.9 s',
    ]);
  });

  it('says which policy rule refused a call', () => {
    const denied: RunEvent = {
      seq: 9,
      type: 'tool.finished',
      createdAt: '2026-12-10T09:30:09.000Z',
      data: {
        step: 3,
        callId: 'call_6',
        tool: 'record_trade',
        status: 'DENIED',
        ms: 0,
        rule: 'write-budget',
      },
    };
    expect(describe(denied)).toEqual({
      title: 'tool.finished',
      detail: 'record_trade · DENIED by write-budget',
      tone: 'bad',
    });
  });

  it('flags a piece started again by another process', () => {
    const restarted = describe(found(KILLED.at(-1), 'the restarted piece'));
    expect(restarted).toEqual({
      title: 'model.started',
      detail: 'step 2 · pid 97404 · attempt 2',
      tone: 'bad',
    });
  });

  it('marks failures', () => {
    expect(
      describe({
        seq: 9,
        type: 'tool.finished',
        createdAt: '2026-12-10T09:30:00Z',
        data: { step: 1, callId: 'c', tool: 'run_python', status: 'CRASHED', ms: 3 },
      }).tone,
    ).toBe('bad');
  });
});

group('totals', () => {
  it('counts steps and tokens from the model replies', () => {
    expect(totals(EVENTS)).toEqual({ steps: 2, tokens: 3507 });
  });
});

group('spans', () => {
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
