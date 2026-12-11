import { describe, expect, it } from 'vitest';
import { chartsOf, sourcesOf } from './evidence';
import { KO_2022, KO_RISK, PEP_2022, answered, call } from './fixtures';

describe('chartsOf', () => {
  it('puts the symbols of one period on one chart, with the drawdowns the run measured', () => {
    const run = answered([
      call('c1', 'get_prices', KO_2022),
      call('c2', 'get_prices', PEP_2022),
      call('c3', 'get_risk_stats', KO_RISK),
      call('c4', 'get_prices', { symbol: 'KO', from: '2023-01-01', to: '2023-06-30' }),
    ]);

    expect(chartsOf(run)).toEqual([
      {
        from: '2022-01-01',
        to: '2022-12-31',
        symbols: ['KO', 'PEP'],
        drawdowns: [{ symbol: 'KO', pct: -16.2, peak: '2022-04-25', trough: '2022-09-30' }],
      },
      { from: '2023-01-01', to: '2023-06-30', symbols: ['KO'], drawdowns: [] },
    ]);
  });

  it('draws nothing from a call that failed, was refused, or returned something else', () => {
    const run = answered([
      call('c1', 'get_prices', KO_2022, 'FAILED'),
      call('c2', 'get_prices', KO_2022, 'DENIED'),
      call('c3', 'get_prices', 'No prices for KO between …'),
      call('c4', 'get_prices', { symbol: 'KO', from: 'yesterday', to: '2022-12-31' }),
      call('c5', 'get_quote', { symbol: 'KO' }),
    ]);

    expect(chartsOf(run)).toEqual([]);
  });
});

describe('sourcesOf', () => {
  it('lists each data call once, in order, and leaves out changes', () => {
    const run = answered([
      call('c1', 'get_prices', KO_2022),
      call('c2', 'get_risk_stats', KO_RISK),
      call('c3', 'get_prices', KO_2022), // the same again
      call('c4', 'get_financials', { symbol: 'AAPL', period: 'annual' }),
      call('c5', 'get_news', { symbol: 'KO', articles: [] }),
      call('c6', 'run_python', 'max drawdown: -16.2'),
      call('c7', 'add_to_watchlist', { symbol: 'KO' }),
      call('c8', 'get_quote', { symbol: 'PEP' }, 'FAILED'),
    ]);

    expect(sourcesOf(run).map((s) => `${s.label}: ${s.detail}`)).toEqual([
      'Prices: KO · 2022-01-01 → 2022-12-31',
      'Risk stats: KO · 2022-01-01 → 2022-12-31 · from the same prices',
      'Financials: AAPL · annual',
      'News: KO',
      'Computed: in the sandbox',
    ]);
  });

  it('says how recent the data was for a call with no period, and when it was not refreshed', () => {
    const run = answered([
      call('c1', 'get_quote', { symbol: 'MSFT', dataAsOf: '2026-12-10' }),
      call('c2', 'get_prices', { ...KO_2022, dataAsOf: '2026-12-10' }), // its period says it
      call('c3', 'get_news', {
        symbol: 'SNOW',
        dataAsOf: '2026-12-01',
        dataWarning: "Couldn't refresh SNOW from Yahoo Finance just now",
      }),
    ]);

    expect(sourcesOf(run).map((s) => `${s.label}: ${s.detail}`)).toEqual([
      'Quote: MSFT · data to 2026-12-10',
      'Prices: KO · 2022-01-01 → 2022-12-31',
      'News: SNOW · data to 2026-12-01 · not refreshed',
    ]);
  });
});
