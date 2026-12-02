import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { dirname, join } from 'node:path';

import YahooFinance from 'yahoo-finance2';

import type { RawFinancialRow, RawTickerData } from './normalize.js';

/**
 * Where raw market data comes from. The snapshot runner depends on this interface,
 * so tests use an in-memory fake and only this file knows about yahoo-finance2.
 */
export interface MarketDataSource {
  readonly name: string;
  readonly version: string;
  fetchTicker(symbol: string, range: FetchRange): Promise<RawTickerData>;
}

export interface FetchRange {
  readonly from: Date;
  /** Inclusive end of the price history. Defaults to "now" at the source. */
  readonly to?: Date | undefined;
}

const QUOTE_SUMMARY_MODULES = [
  'assetProfile',
  'summaryDetail',
  'defaultKeyStatistics',
  'financialData',
  'calendarEvents',
] as const;

const NEWS_COUNT = 10;

export class YahooMarketDataSource implements MarketDataSource {
  readonly name = 'yahoo-finance2';
  readonly version = installedVersion('yahoo-finance2');

  private readonly client = new YahooFinance({ suppressNotices: ['yahooSurvey'] });

  async fetchTicker(symbol: string, range: FetchRange): Promise<RawTickerData> {
    const period2 = range.to ?? new Date();

    // One ticker's calls run in parallel; the runner throttles between tickers.
    const [chart, quoteSummary, quote, annual, quarterly, search] = await Promise.all([
      this.client.chart(symbol, { period1: range.from, period2, interval: '1d' }),
      this.client.quoteSummary(symbol, { modules: [...QUOTE_SUMMARY_MODULES] }),
      this.client.quote(symbol),
      this.client.fundamentalsTimeSeries(symbol, {
        period1: range.from,
        period2,
        type: 'annual',
        module: 'all',
      }),
      this.client.fundamentalsTimeSeries(symbol, {
        period1: range.from,
        period2,
        type: 'quarterly',
        module: 'all',
      }),
      this.client.search(symbol, { newsCount: NEWS_COUNT, quotesCount: 0 }),
    ]);

    return {
      chart,
      quoteSummary,
      quote,
      financials: { annual: toRawRows(annual), quarterly: toRawRows(quarterly) },
      news: search.news,
    };
  }
}

/**
 * Yahoo's statement rows are closed interfaces (no index signature), but the normalizer
 * reads statement lines by name. Spreading into a plain object type bridges the two
 * without an unchecked cast.
 */
function toRawRows(rows: readonly { readonly date: Date }[]): RawFinancialRow[] {
  return rows.map((row) => ({ ...row }));
}

/**
 * Reads an installed package's version. yahoo-finance2 doesn't export its package.json,
 * so we locate it next to the resolved entry point.
 */
function installedVersion(packageName: string): string {
  const require = createRequire(import.meta.url);
  let dir = dirname(require.resolve(packageName));
  for (;;) {
    try {
      const manifest = JSON.parse(readFileSync(join(dir, 'package.json'), 'utf8')) as {
        name?: string;
        version?: string;
      };
      if (manifest.name === packageName && manifest.version) return manifest.version;
    } catch {
      // No package.json at this level; keep walking up.
    }
    const parent = dirname(dir);
    if (parent === dir) return 'unknown';
    dir = parent;
  }
}
