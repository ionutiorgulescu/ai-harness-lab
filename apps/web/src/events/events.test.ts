import { describe, expect, it } from 'vitest';
import { EVENTS } from '../test/fixtures';
import { found } from '../test/render';
import { merge, totals } from './events';

describe('merge', () => {
  it('keeps each event once, in order, when a reconnect sends some again', () => {
    const [created, replied, toolDone] = EVENTS.map((event) => found(event, 'an event'));
    const first = merge([], [found(created, 'event 1'), found(toolDone, 'event 3')]);
    const merged = merge(first, [found(replied, 'event 2'), found(toolDone, 'event 3')]);
    expect(merged.map((event) => event.seq)).toEqual([1, 2, 3]);
  });
});

describe('totals', () => {
  it('counts steps and tokens from the model replies', () => {
    expect(totals(EVENTS)).toEqual({ steps: 2, tokens: 3507 });
  });
});
