import { z } from 'zod';

/**
 * The snapshot file format: our own contract for market data.
 *
 * Agent tools read only this format, never Yahoo's raw responses. If Yahoo or
 * yahoo-finance2 changes, only the normalizers (normalize.ts) change; tools, evals
 * and stored snapshots keep working. Bump SNAPSHOT_SCHEMA_VERSION on breaking changes.
 *
 * Conventions:
 * - Missing values are `null`, never omitted, so every file has the same keys.
 * - Dates are ISO strings: `YYYY-MM-DD` for trading days and period ends,
 *   full ISO date-times for timestamps.
 * - Ratios are fractions (0.25 = 25%) unless the field says otherwise.
 * - Objects are strict: unknown keys are rejected, not silently stripped, so a file
 *   from a different schema version fails loudly (same rule as the exported JSON Schema).
 */

export const SNAPSHOT_SCHEMA_VERSION = 1;

const tradingDate = z.iso.date();
const timestamp = z.iso.datetime();
const amount = z.number();
const nullableAmount = amount.nullable();

// --- Universe (committed in fixtures/universe.json) -------------------------------

export const universeSchema = z.strictObject({
  description: z.string(),
  tickers: z
    .array(
      z.strictObject({
        symbol: z.string().regex(/^[A-Z][A-Z0-9.-]{0,9}$/),
        type: z.enum(['equity', 'etf']),
      }),
    )
    .min(1),
});
export type Universe = z.infer<typeof universeSchema>;

// --- Per-ticker snapshot -----------------------------------------------------------

export const priceBarSchema = z.strictObject({
  date: tradingDate,
  open: amount,
  high: amount,
  low: amount,
  close: amount,
  /** Close adjusted for splits and dividends: use this for returns. */
  adjClose: amount,
  volume: z.number().int().nonnegative(),
});
export type PriceBar = z.infer<typeof priceBarSchema>;

export const dividendSchema = z.strictObject({ date: tradingDate, amount });
export const splitSchema = z.strictObject({
  date: tradingDate,
  numerator: amount,
  denominator: amount,
});

export const profileSchema = z.strictObject({
  name: z.string(),
  quoteType: z.string(),
  exchange: z.string().nullable(),
  currency: z.string().nullable(),
  sector: z.string().nullable(),
  industry: z.string().nullable(),
  country: z.string().nullable(),
  employees: z.number().int().nullable(),
  website: z.string().nullable(),
  summary: z.string().nullable(),
});
export type Profile = z.infer<typeof profileSchema>;

export const keyStatsSchema = z.strictObject({
  marketCap: nullableAmount,
  enterpriseValue: nullableAmount,
  trailingPE: nullableAmount,
  forwardPE: nullableAmount,
  priceToBook: nullableAmount,
  beta: nullableAmount,
  dividendYield: nullableAmount,
  trailingEps: nullableAmount,
  forwardEps: nullableAmount,
  profitMargin: nullableAmount,
  operatingMargin: nullableAmount,
  grossMargin: nullableAmount,
  revenueGrowth: nullableAmount,
  earningsGrowth: nullableAmount,
  returnOnEquity: nullableAmount,
  returnOnAssets: nullableAmount,
  /** Yahoo reports this as a percentage: 150 means debt is 1.5x equity. */
  debtToEquityPct: nullableAmount,
  currentRatio: nullableAmount,
  totalRevenue: nullableAmount,
  totalCash: nullableAmount,
  totalDebt: nullableAmount,
  freeCashflow: nullableAmount,
  sharesOutstanding: nullableAmount,
  fiftyTwoWeekHigh: nullableAmount,
  fiftyTwoWeekLow: nullableAmount,
  nextEarningsDate: tradingDate.nullable(),
});
export type KeyStats = z.infer<typeof keyStatsSchema>;

export const quoteSchema = z.strictObject({
  price: nullableAmount,
  previousClose: nullableAmount,
  currency: z.string().nullable(),
  marketTime: timestamp.nullable(),
});
export type Quote = z.infer<typeof quoteSchema>;

/** Statement lines kept from Yahoo's fundamentals time series. */
export const FINANCIAL_LINES = [
  'totalRevenue',
  'costOfRevenue',
  'grossProfit',
  'researchAndDevelopment',
  'operatingIncome',
  'ebitda',
  'netIncome',
  'dilutedEps',
  'dilutedAverageShares',
  'totalAssets',
  'totalLiabilities',
  'stockholdersEquity',
  'totalDebt',
  'cashAndEquivalents',
  'operatingCashFlow',
  'capitalExpenditure',
  'freeCashFlow',
  'dividendsPaid',
  'shareRepurchases',
] as const;
export type FinancialLine = (typeof FINANCIAL_LINES)[number];

// Object.fromEntries loses key types; the cast restores them from FINANCIAL_LINES.
const financialLinesShape = Object.fromEntries(
  FINANCIAL_LINES.map((line) => [line, nullableAmount]),
) as Record<FinancialLine, typeof nullableAmount>;

export const financialPeriodSchema = z.strictObject({
  periodEnd: tradingDate,
  periodType: z.enum(['annual', 'quarterly']),
  ...financialLinesShape,
});
export type FinancialPeriod = z.infer<typeof financialPeriodSchema>;

/**
 * A news headline. **Untrusted input**: titles are third-party text and may contain
 * instructions aimed at the agent. Tools must label it as untrusted (block 2.2).
 */
export const newsItemSchema = z.strictObject({
  id: z.string(),
  title: z.string(),
  publisher: z.string(),
  publishedAt: timestamp,
  link: z.string(),
  relatedTickers: z.array(z.string()),
});
export type NewsItem = z.infer<typeof newsItemSchema>;

export const tickerSnapshotSchema = z.strictObject({
  schemaVersion: z.literal(SNAPSHOT_SCHEMA_VERSION),
  symbol: z.string(),
  fetchedAt: timestamp,
  source: z.strictObject({ library: z.literal('yahoo-finance2'), version: z.string() }),
  profile: profileSchema,
  keyStats: keyStatsSchema,
  quote: quoteSchema,
  prices: z.strictObject({
    interval: z.literal('1d'),
    bars: z.array(priceBarSchema),
  }),
  dividends: z.array(dividendSchema),
  splits: z.array(splitSchema),
  financials: z.strictObject({
    annual: z.array(financialPeriodSchema),
    quarterly: z.array(financialPeriodSchema),
  }),
  news: z.array(newsItemSchema),
});
export type TickerSnapshot = z.infer<typeof tickerSnapshotSchema>;

// --- Snapshot manifest (fixtures/data/manifest.json) -------------------------------

/** Describes the whole dataset: what was asked for, and what is on disk. */
export const snapshotManifestSchema = z.strictObject({
  schemaVersion: z.literal(SNAPSHOT_SCHEMA_VERSION),
  updatedAt: timestamp,
  source: z.strictObject({ library: z.string(), version: z.string() }),
  range: z.strictObject({ from: tradingDate, to: tradingDate.nullable() }),
  tickers: z.array(
    z.strictObject({
      symbol: z.string(),
      /** fetched: downloaded in this run · cached: kept from an earlier run · failed: not on disk */
      status: z.enum(['fetched', 'cached', 'failed']),
      error: z.string().nullable(),
    }),
  ),
});
export type SnapshotManifest = z.infer<typeof snapshotManifestSchema>;
