import { mkdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { basename, dirname, join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';

import { buildTickerSnapshot } from './normalize.js';
import {
  SNAPSHOT_SCHEMA_VERSION,
  snapshotManifestSchema,
  tickerSnapshotSchema,
  type SnapshotManifest,
} from '../contract/schema.js';
import type { FetchRange, MarketDataSource } from './source.js';

export interface SnapshotLogger {
  info(message: string): void;
  warn(message: string): void;
  error(message: string): void;
}

export interface RunSnapshotOptions {
  readonly source: MarketDataSource;
  readonly symbols: readonly string[];
  readonly outDir: string;
  readonly range: FetchRange;
  /** Re-download tickers that already have a valid file. Default: false (resume). */
  readonly force?: boolean;
  /** Pause between tickers that hit the network, to be polite to the API. */
  readonly throttleMs?: number;
  /** Extra attempts per ticker after the first one fails. */
  readonly retries?: number;
  /** Delay before the first retry; doubles on every further retry. */
  readonly retryBaseDelayMs?: number;
  readonly logger?: SnapshotLogger;
  /** Injected for tests, so they don't actually wait. */
  readonly sleep?: (ms: number) => Promise<void>;
  readonly now?: () => Date;
}

export interface SnapshotReport {
  readonly manifest: SnapshotManifest;
  readonly fetched: readonly string[];
  readonly cached: readonly string[];
  readonly failed: readonly { readonly symbol: string; readonly error: string }[];
}

const MANIFEST_FILE = 'manifest.json';

const silentLogger: SnapshotLogger = {
  info: () => undefined,
  warn: () => undefined,
  error: () => undefined,
};

/**
 * Downloads a snapshot for each symbol and writes one JSON file per ticker plus a manifest.
 *
 * - Resumable: a ticker with a valid file on disk is kept, so a re-run after a crash or
 *   rate limit only fetches what is missing.
 * - Isolated failures: one failing ticker is recorded and the run continues.
 * - Retries with exponential backoff, but only for fetching. A response that doesn't
 *   match our schema fails immediately, since retrying can't fix it.
 * - Atomic writes: files are written to a temp name and renamed, so a crash never
 *   leaves a half-written file that looks valid.
 */
export async function runSnapshot(options: RunSnapshotOptions): Promise<SnapshotReport> {
  const {
    source,
    symbols,
    outDir,
    range,
    force = false,
    throttleMs = 1_000,
    retries = 2,
    retryBaseDelayMs = 2_000,
    logger = silentLogger,
    sleep = (ms: number) => delay(ms),
    now = () => new Date(),
  } = options;

  await mkdir(outDir, { recursive: true });

  const fetched: string[] = [];
  const cached: string[] = [];
  const failed: { symbol: string; error: string }[] = [];
  let hitNetwork = false;

  for (const [index, symbol] of symbols.entries()) {
    const progress = `[${index + 1}/${symbols.length}] ${symbol}`;
    const file = join(outDir, `${symbol}.json`);

    if (!force && (await isValidSnapshotFile(file))) {
      cached.push(symbol);
      logger.info(`${progress}: kept existing file`);
      continue;
    }

    if (hitNetwork) await sleep(throttleMs);
    hitNetwork = true;

    try {
      const raw = await withRetry(() => source.fetchTicker(symbol, range), {
        retries,
        baseDelayMs: retryBaseDelayMs,
        sleep,
        onRetry: (attempt, error, waitMs) => {
          logger.warn(
            `${progress}: attempt ${attempt} failed (${errorMessage(error)}), retrying in ${waitMs} ms`,
          );
        },
      });
      const snapshot = buildTickerSnapshot(raw, {
        symbol,
        fetchedAt: now(),
        libraryVersion: source.version,
      });
      await writeJsonAtomic(file, snapshot);
      fetched.push(symbol);
      logger.info(
        `${progress}: ${snapshot.prices.bars.length} bars, ` +
          `${snapshot.financials.annual.length} annual + ${snapshot.financials.quarterly.length} quarterly periods, ` +
          `${snapshot.news.length} news`,
      );
    } catch (error) {
      failed.push({ symbol, error: errorMessage(error) });
      logger.error(`${progress}: failed: ${errorMessage(error)}`);
    }
  }

  const manifest = await updateManifest(outDir, {
    updatedAt: now(),
    source,
    range,
    results: [
      ...fetched.map((symbol) => ({ symbol, status: 'fetched' as const, error: null })),
      ...cached.map((symbol) => ({ symbol, status: 'cached' as const, error: null })),
      ...failed.map(({ symbol, error }) => ({ symbol, status: 'failed' as const, error })),
    ],
  });

  return { manifest, fetched, cached, failed };
}

// --- Helpers -----------------------------------------------------------------------

interface RetryOptions {
  readonly retries: number;
  readonly baseDelayMs: number;
  readonly sleep: (ms: number) => Promise<void>;
  readonly onRetry: (attempt: number, error: unknown, waitMs: number) => void;
}

async function withRetry<T>(operation: () => Promise<T>, options: RetryOptions): Promise<T> {
  for (let attempt = 1; ; attempt++) {
    try {
      return await operation();
    } catch (error) {
      if (attempt > options.retries) throw error;
      const waitMs = options.baseDelayMs * 2 ** (attempt - 1);
      options.onRetry(attempt, error, waitMs);
      await options.sleep(waitMs);
    }
  }
}

async function isValidSnapshotFile(file: string): Promise<boolean> {
  try {
    return tickerSnapshotSchema.safeParse(JSON.parse(await readFile(file, 'utf8'))).success;
  } catch {
    return false; // missing or unreadable: fetch it again
  }
}

async function writeJsonAtomic(file: string, data: unknown, pretty = false): Promise<void> {
  const temp = join(dirname(file), `.${basename(file)}.${process.pid}.tmp`);
  try {
    await writeFile(temp, `${JSON.stringify(data, null, pretty ? 2 : undefined)}\n`, 'utf8');
    await rename(temp, file);
  } catch (error) {
    await rm(temp, { force: true });
    throw error;
  }
}

/**
 * Merges this run's results into the existing manifest, so a partial run
 * (e.g. `--symbols AAPL`) doesn't drop the other tickers from it.
 */
async function updateManifest(
  outDir: string,
  update: {
    updatedAt: Date;
    source: MarketDataSource;
    range: FetchRange;
    results: SnapshotManifest['tickers'];
  },
): Promise<SnapshotManifest> {
  const file = join(outDir, MANIFEST_FILE);
  const previous = await readManifest(file);

  const bySymbol = new Map(previous?.tickers.map((ticker) => [ticker.symbol, ticker]));
  for (const result of update.results) bySymbol.set(result.symbol, result);

  const manifest = snapshotManifestSchema.parse({
    schemaVersion: SNAPSHOT_SCHEMA_VERSION,
    updatedAt: update.updatedAt.toISOString(),
    source: { library: update.source.name, version: update.source.version },
    range: {
      from: update.range.from.toISOString().slice(0, 10),
      to: update.range.to?.toISOString().slice(0, 10) ?? null,
    },
    tickers: [...bySymbol.values()].sort((a, b) => a.symbol.localeCompare(b.symbol)),
  } satisfies SnapshotManifest);

  await writeJsonAtomic(file, manifest, true);
  return manifest;
}

async function readManifest(file: string): Promise<SnapshotManifest | null> {
  try {
    const result = snapshotManifestSchema.safeParse(JSON.parse(await readFile(file, 'utf8')));
    return result.success ? result.data : null;
  } catch {
    return null;
  }
}

function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : String(error);
}
