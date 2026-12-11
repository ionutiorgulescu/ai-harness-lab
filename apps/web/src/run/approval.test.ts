import { describe, expect, it } from 'vitest';
import { action, details } from './approval';

describe('a waiting call in words', () => {
  it('says what an order or a watch would do', () => {
    expect(action('place_paper_order', { symbol: 'KO', side: 'buy', quantity: 10 })).toBe(
      'Buy 10 KO',
    );
    expect(action('place_paper_order', { symbol: 'KO', side: 'sell', quantity: 4 })).toBe(
      'Sell 4 KO',
    );
    expect(action('add_to_watchlist', { symbol: 'PEP', reason: 'Defensive' })).toBe('Watch PEP');
  });

  it('falls back to the tool name, and lists the arguments as text', () => {
    expect(action('record_trade', { symbol: 'KO' })).toBe('record_trade');
    expect(details({ symbol: 'KO', quantity: 10, tags: ['a'] })).toEqual([
      ['symbol', 'KO'],
      ['quantity', '10'],
      ['tags', '["a"]'],
    ]);
  });
});
