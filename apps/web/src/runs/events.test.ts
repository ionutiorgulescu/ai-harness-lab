import { describe as group, expect, it } from 'vitest';
import { EVENTS } from '../test/fixtures';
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
      'step 1 · TOOL_CALLS · 1 tool call · 1551 + 52 tokens · 5143 ms',
      'get_risk_stats · SUCCEEDED · 11 ms',
      'step 2 · STOP · 0 tool calls · 1805 + 99 tokens · 2717 ms',
      'answered · 2 steps · 3507 tokens · active 7.9 s',
    ]);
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
  it('places each call so it ends when its event was saved', () => {
    const bars = spans(EVENTS, '2026-12-10T09:30:00.000Z');
    expect(bars.filter((bar) => bar.lane === 'model')).toMatchObject([
      { from: 57, to: 5200 },
      { from: 5243, to: 7960 },
    ]);
    expect(bars.filter((bar) => bar.lane === 'tool')).toMatchObject([{ from: 5219, to: 5230 }]);
    expect(bars.filter((bar) => bar.lane === 'save')).toHaveLength(5);
  });
});
