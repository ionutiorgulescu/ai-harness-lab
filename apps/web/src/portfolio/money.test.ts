import { describe, expect, it } from 'vitest';
import { signedPct, signedUsd, trend, usd } from './money';

describe('money', () => {
  it('writes dollars with cents and a real minus sign', () => {
    expect(usd(1234.5)).toBe('$1,234.50');
    expect(signedUsd(4.1)).toBe('+$4.10');
    expect(signedUsd(-12)).toBe('−$12.00');
    expect(signedUsd(0)).toBe('$0.00');
  });

  it('writes a share of a whole, or nothing for a share of nothing', () => {
    expect(signedPct(6.78, 100)).toBe('+6.8%');
    expect(signedPct(-1, 64)).toBe('−1.6%');
    expect(signedPct(0, 100)).toBe('0.0%');
    expect(signedPct(5, 0)).toBe('');
  });

  it('tells a gain from a loss', () => {
    expect(trend(1)).toBe('up');
    expect(trend(-1)).toBe('down');
    expect(trend(0)).toBe('flat');
    expect(trend(undefined)).toBe('flat');
  });
});
