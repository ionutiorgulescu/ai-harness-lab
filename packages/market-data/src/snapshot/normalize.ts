import {
  FINANCIAL_LINES,
  SNAPSHOT_SCHEMA_VERSION,
  tickerSnapshotSchema,
  type FinancialLine,
  type FinancialPeriod,
  type KeyStats,
  type NewsItem,
  type PriceBar,
  type Profile,
  type Quote,
  type TickerSnapshot,
} from '../contract/schema.js';

/**
 * Normalizers: Yahoo-shaped responses in, our snapshot schema out.
 *
 * This is an anti-corruption layer. The input types below describe only the fields we
 * read, so these functions don't depend on yahoo-finance2's types and are tested with
 * small hand-written inputs. Every function is pure; bad or missing values become
 * `null` (or the row is dropped) instead of throwing.
 */

type RawRecord = Readonly<Record<string, unknown>>;

export interface RawChart {
  readonly quotes: readonly {
    readonly date: Date;
    readonly open: number | null;
    readonly high: number | null;
    readonly low: number | null;
    readonly close: number | null;
    readonly volume: number | null;
    readonly adjclose?: number | null | undefined;
  }[];
  readonly events?:
    | {
        readonly dividends?:
          readonly { readonly date: Date; readonly amount: number }[] | undefined;
        readonly splits?:
          | readonly {
              readonly date: Date;
              readonly numerator: number;
              readonly denominator: number;
            }[]
          | undefined;
      }
    | undefined;
}

export interface RawQuoteSummary {
  readonly assetProfile?: RawRecord | undefined;
  readonly summaryDetail?: RawRecord | undefined;
  readonly defaultKeyStatistics?: RawRecord | undefined;
  readonly financialData?: RawRecord | undefined;
  readonly calendarEvents?: RawRecord | undefined;
}

export type RawFinancialRow = RawRecord & { readonly date: Date };

export interface RawNewsItem {
  readonly uuid: string;
  readonly title: string;
  readonly publisher: string;
  readonly link: string;
  readonly providerPublishTime: Date;
  readonly relatedTickers?: readonly string[] | undefined;
}

export interface RawTickerData {
  readonly chart: RawChart;
  readonly quoteSummary: RawQuoteSummary;
  readonly quote: RawRecord;
  readonly financials: {
    readonly annual: readonly RawFinancialRow[];
    readonly quarterly: readonly RawFinancialRow[];
  };
  readonly news: readonly RawNewsItem[];
}

// --- Value helpers -----------------------------------------------------------------

function num(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) ? value : null;
}

function int(value: unknown): number | null {
  const n = num(value);
  return n !== null && Number.isInteger(n) ? n : null;
}

function str(value: unknown): string | null {
  return typeof value === 'string' && value.trim() !== '' ? value.trim() : null;
}

function validDate(value: unknown): Date | null {
  return value instanceof Date && !Number.isNaN(value.getTime()) ? value : null;
}

/**
 * Trading-day date as `YYYY-MM-DD`. Yahoo stamps daily bars at the US session open
 * (13:30 or 14:30 UTC), so the UTC calendar date is the exchange's trading date.
 */
function toTradingDate(date: Date): string {
  return date.toISOString().slice(0, 10);
}

function sortedByDate<T extends { date: string }>(items: Iterable<T>): T[] {
  return [...items].sort((a, b) => a.date.localeCompare(b.date));
}

// --- Prices ------------------------------------------------------------------------

export interface NormalizedChart {
  bars: PriceBar[];
  dividends: { date: string; amount: number }[];
  splits: { date: string; numerator: number; denominator: number }[];
  /** Bars dropped because a price or the volume was missing (e.g. half-empty rows). */
  droppedBars: number;
}

export function normalizeChart(raw: RawChart): NormalizedChart {
  const byDate = new Map<string, PriceBar>();
  let droppedBars = 0;

  for (const quote of raw.quotes) {
    const date = validDate(quote.date);
    const open = num(quote.open);
    const high = num(quote.high);
    const low = num(quote.low);
    const close = num(quote.close);
    const volume = int(quote.volume);
    if (
      !date ||
      open === null ||
      high === null ||
      low === null ||
      close === null ||
      volume === null
    ) {
      droppedBars++;
      continue;
    }
    // Later rows win: Yahoo occasionally repeats the latest session.
    byDate.set(toTradingDate(date), {
      date: toTradingDate(date),
      open,
      high,
      low,
      close,
      adjClose: num(quote.adjclose) ?? close,
      volume,
    });
  }

  const dividends = (raw.events?.dividends ?? []).flatMap((event) => {
    const date = validDate(event.date);
    const amount = num(event.amount);
    return date && amount !== null ? [{ date: toTradingDate(date), amount }] : [];
  });

  const splits = (raw.events?.splits ?? []).flatMap((event) => {
    const date = validDate(event.date);
    const numerator = num(event.numerator);
    const denominator = num(event.denominator);
    return date && numerator !== null && denominator !== null && denominator !== 0
      ? [{ date: toTradingDate(date), numerator, denominator }]
      : [];
  });

  return {
    bars: sortedByDate(byDate.values()),
    dividends: sortedByDate(dividends),
    splits: sortedByDate(splits),
    droppedBars,
  };
}

// --- Profile, key stats, quote -----------------------------------------------------

export function normalizeProfile(
  symbol: string,
  summary: RawQuoteSummary,
  quote: RawRecord,
): Profile {
  const profile = summary.assetProfile ?? {};
  return {
    name: str(quote.longName) ?? str(quote.shortName) ?? symbol,
    quoteType: str(quote.quoteType) ?? 'UNKNOWN',
    exchange: str(quote.fullExchangeName),
    currency: str(quote.currency),
    sector: str(profile.sector),
    industry: str(profile.industry),
    country: str(profile.country),
    employees: int(profile.fullTimeEmployees),
    website: str(profile.website),
    summary: str(profile.longBusinessSummary),
  };
}

export function normalizeKeyStats(summary: RawQuoteSummary): KeyStats {
  const detail = summary.summaryDetail ?? {};
  const stats = summary.defaultKeyStatistics ?? {};
  const financial = summary.financialData ?? {};
  const earnings = summary.calendarEvents?.earnings as RawRecord | undefined;
  const earningsDates = Array.isArray(earnings?.earningsDate) ? earnings.earningsDate : [];
  const nextEarnings = earningsDates.map(validDate).find((date) => date !== null);

  return {
    marketCap: num(detail.marketCap),
    enterpriseValue: num(stats.enterpriseValue),
    trailingPE: num(detail.trailingPE),
    forwardPE: num(detail.forwardPE) ?? num(stats.forwardPE),
    priceToBook: num(stats.priceToBook),
    beta: num(detail.beta) ?? num(stats.beta),
    dividendYield: num(detail.dividendYield),
    trailingEps: num(stats.trailingEps),
    forwardEps: num(stats.forwardEps),
    profitMargin: num(financial.profitMargins) ?? num(stats.profitMargins),
    operatingMargin: num(financial.operatingMargins),
    grossMargin: num(financial.grossMargins),
    revenueGrowth: num(financial.revenueGrowth),
    earningsGrowth: num(financial.earningsGrowth),
    returnOnEquity: num(financial.returnOnEquity),
    returnOnAssets: num(financial.returnOnAssets),
    debtToEquityPct: num(financial.debtToEquity),
    currentRatio: num(financial.currentRatio),
    totalRevenue: num(financial.totalRevenue),
    totalCash: num(financial.totalCash),
    totalDebt: num(financial.totalDebt),
    freeCashflow: num(financial.freeCashflow),
    sharesOutstanding: num(stats.sharesOutstanding),
    fiftyTwoWeekHigh: num(detail.fiftyTwoWeekHigh),
    fiftyTwoWeekLow: num(detail.fiftyTwoWeekLow),
    nextEarningsDate: nextEarnings ? toTradingDate(nextEarnings) : null,
  };
}

export function normalizeQuote(quote: RawRecord): Quote {
  return {
    price: num(quote.regularMarketPrice),
    previousClose: num(quote.regularMarketPreviousClose),
    currency: str(quote.currency),
    marketTime: validDate(quote.regularMarketTime)?.toISOString() ?? null,
  };
}

// --- Financial statements ----------------------------------------------------------

/**
 * Where each of our lines comes from in Yahoo's fundamentals time series, in order of
 * preference. `Record<FinancialLine, ...>` makes the mapping exhaustive at compile time.
 */
const FINANCIAL_SOURCE_KEYS: Record<FinancialLine, readonly string[]> = {
  totalRevenue: ['totalRevenue'],
  costOfRevenue: ['costOfRevenue'],
  grossProfit: ['grossProfit'],
  researchAndDevelopment: ['researchAndDevelopment'],
  operatingIncome: ['operatingIncome'],
  ebitda: ['EBITDA'],
  netIncome: ['netIncomeCommonStockholders', 'netIncome'],
  dilutedEps: ['dilutedEPS'],
  dilutedAverageShares: ['dilutedAverageShares'],
  totalAssets: ['totalAssets'],
  totalLiabilities: ['totalLiabilitiesNetMinorityInterest'],
  stockholdersEquity: ['stockholdersEquity'],
  totalDebt: ['totalDebt'],
  cashAndEquivalents: ['cashAndCashEquivalents'],
  operatingCashFlow: ['operatingCashFlow'],
  capitalExpenditure: ['capitalExpenditure'],
  freeCashFlow: ['freeCashFlow'],
  dividendsPaid: ['cashDividendsPaid'],
  shareRepurchases: ['repurchaseOfCapitalStock'],
};

export function normalizeFinancials(
  rows: readonly RawFinancialRow[],
  periodType: FinancialPeriod['periodType'],
): FinancialPeriod[] {
  const byPeriodEnd = new Map<string, FinancialPeriod>();

  for (const row of rows) {
    const date = validDate(row.date);
    if (!date) continue;

    const lines = Object.fromEntries(
      FINANCIAL_LINES.map((line) => {
        const value = FINANCIAL_SOURCE_KEYS[line]
          .map((key) => num(row[key]))
          .find((candidate) => candidate !== null);
        return [line, value ?? null];
      }),
    ) as Record<FinancialLine, number | null>;

    // Yahoo pads series with periods that have no reported values; skip those.
    if (Object.values(lines).every((value) => value === null)) continue;

    const periodEnd = toTradingDate(date);
    byPeriodEnd.set(periodEnd, { periodEnd, periodType, ...lines });
  }

  return [...byPeriodEnd.values()].sort((a, b) => a.periodEnd.localeCompare(b.periodEnd));
}

// --- News --------------------------------------------------------------------------

/**
 * Headlines are kept verbatim. They are untrusted third-party text; labelling them for
 * the model is the tool layer's job (block 2.2), not the snapshot's.
 */
export function normalizeNews(items: readonly RawNewsItem[]): NewsItem[] {
  const byId = new Map<string, NewsItem>();
  for (const item of items) {
    const publishedAt = validDate(item.providerPublishTime);
    const id = str(item.uuid);
    const title = str(item.title);
    if (!publishedAt || !id || !title) continue;
    byId.set(id, {
      id,
      title,
      publisher: str(item.publisher) ?? 'unknown',
      publishedAt: publishedAt.toISOString(),
      link: item.link,
      relatedTickers: [...(item.relatedTickers ?? [])],
    });
  }
  // Newest first, the order a reader expects.
  return [...byId.values()].sort((a, b) => b.publishedAt.localeCompare(a.publishedAt));
}

// --- Whole ticker ------------------------------------------------------------------

export interface SnapshotMeta {
  readonly symbol: string;
  readonly fetchedAt: Date;
  readonly libraryVersion: string;
}

/**
 * Assembles and validates a complete ticker snapshot. Validation against the schema is
 * the final guard: a file that doesn't match our contract is never written.
 */
export function buildTickerSnapshot(raw: RawTickerData, meta: SnapshotMeta): TickerSnapshot {
  const chart = normalizeChart(raw.chart);
  return tickerSnapshotSchema.parse({
    schemaVersion: SNAPSHOT_SCHEMA_VERSION,
    symbol: meta.symbol,
    fetchedAt: meta.fetchedAt.toISOString(),
    source: { library: 'yahoo-finance2', version: meta.libraryVersion },
    profile: normalizeProfile(meta.symbol, raw.quoteSummary, raw.quote),
    keyStats: normalizeKeyStats(raw.quoteSummary),
    quote: normalizeQuote(raw.quote),
    prices: { interval: '1d', bars: chart.bars },
    dividends: chart.dividends,
    splits: chart.splits,
    financials: {
      annual: normalizeFinancials(raw.financials.annual, 'annual'),
      quarterly: normalizeFinancials(raw.financials.quarterly, 'quarterly'),
    },
    news: normalizeNews(raw.news),
  } satisfies TickerSnapshot);
}
