/**
 * Public API: the snapshot contract and pure normalizers.
 *
 * The downloader (Yahoo client, runner, CLI) is deliberately not exported, so consumers
 * such as agent tools never load yahoo-finance2. It runs via `pnpm data:snapshot`.
 */
export * from './snapshot/schema.js';
export {
  buildTickerSnapshot,
  normalizeChart,
  normalizeFinancials,
  normalizeKeyStats,
  normalizeNews,
  normalizeProfile,
  normalizeQuote,
} from './snapshot/normalize.js';
export type {
  NormalizedChart,
  RawChart,
  RawFinancialRow,
  RawNewsItem,
  RawQuoteSummary,
  RawTickerData,
  SnapshotMeta,
} from './snapshot/normalize.js';
