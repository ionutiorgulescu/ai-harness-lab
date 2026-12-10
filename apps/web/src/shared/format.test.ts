import { describe, expect, it } from 'vitest';
import { ago, seconds } from './format';

describe('seconds', () => {
  it('shows milliseconds as seconds with one decimal', () => {
    expect(seconds(7870)).toBe('7.9 s');
    expect(seconds(0)).toBe('0.0 s');
  });
});

describe('ago', () => {
  const now = Date.parse('2026-12-10T12:00:00Z');

  it('says how long ago, in words a list can show', () => {
    expect(ago('2026-12-10T11:59:30Z', now)).toBe('just now');
    expect(ago('2026-12-10T11:56:00Z', now)).toBe('4 min ago');
    expect(ago('2026-12-10T09:00:00Z', now)).toBe('3 h ago');
    expect(ago('2026-12-08T09:00:00Z', now)).toMatch(/Dec 8|8 Dec/);
  });
});
