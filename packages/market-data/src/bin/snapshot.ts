/**
 * Market-data snapshot CLI.
 *
 *   pnpm data:snapshot                          all tickers in fixtures/universe.json
 *   pnpm data:snapshot --symbols AAPL,MSFT      a subset
 *   pnpm data:snapshot --force                  re-download even if files exist
 *   pnpm data:snapshot --to 2026-11-28          pin the end date for a reproducible dataset
 *   pnpm data:snapshot --symbols SNOW --allow-new   a ticker that isn't in the universe (the
 *                                                API fetches a ticker the first time it is asked about)
 *
 * Exits with code 1 if any ticker failed (re-running resumes from where it stopped).
 */
import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { parseArgs } from 'node:util';

import { runSnapshot, type SnapshotLogger } from '../snapshot/run.js';
import { universeSchema } from '../contract/schema.js';
import { YahooMarketDataSource } from '../snapshot/source.js';

const USAGE = `Usage: data:snapshot [--symbols AAPL,MSFT] [--allow-new] [--force] [--from YYYY-MM-DD] [--to YYYY-MM-DD]
                     [--universe fixtures/universe.json] [--out fixtures/data] [--throttle-ms 1000]`;

const logger: SnapshotLogger = {
  info: (message) => process.stdout.write(`${message}\n`),
  warn: (message) => process.stderr.write(`warn  ${message}\n`),
  error: (message) => process.stderr.write(`error ${message}\n`),
};

/** As the API accepts one: letters, digits and . ^ = - (BRK-B, ^GSPC, EURUSD=X). */
const SYMBOL = /^[A-Z0-9.^=-]{1,15}$/;

function parseDate(value: string, flag: string): Date {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value) || Number.isNaN(Date.parse(value))) {
    throw new Error(`--${flag} must be a date like 2016-01-01, got "${value}"`);
  }
  return new Date(`${value}T00:00:00.000Z`);
}

async function main(): Promise<number> {
  const { values } = parseArgs({
    options: {
      symbols: { type: 'string' },
      'allow-new': { type: 'boolean', default: false },
      force: { type: 'boolean', default: false },
      from: { type: 'string', default: '2016-01-01' },
      to: { type: 'string' },
      universe: { type: 'string', default: 'fixtures/universe.json' },
      out: { type: 'string', default: 'fixtures/data' },
      'throttle-ms': { type: 'string', default: '1000' },
      help: { type: 'boolean', default: false },
    },
    strict: true,
  });

  if (values.help) {
    process.stdout.write(`${USAGE}\n`);
    return 0;
  }

  const universe = universeSchema.parse(
    JSON.parse(await readFile(resolve(values.universe), 'utf8')),
  );
  const known = new Set(universe.tickers.map((ticker) => ticker.symbol));

  const symbols = values.symbols
    ? values.symbols.split(',').map((symbol) => symbol.trim().toUpperCase())
    : [...known];
  const invalid = symbols.filter((symbol) => !SYMBOL.test(symbol));
  if (invalid.length > 0) {
    throw new Error(`Not a ticker symbol: ${invalid.join(', ')}`);
  }
  const unknown = symbols.filter((symbol) => !known.has(symbol));
  if (unknown.length > 0 && !values['allow-new']) {
    throw new Error(
      `Not in the universe: ${unknown.join(', ')}. Add them to ${values.universe} first.`,
    );
  }

  const throttleMs = Number(values['throttle-ms']);
  if (!Number.isInteger(throttleMs) || throttleMs < 0) {
    throw new Error('--throttle-ms must be a non-negative integer');
  }

  const source = new YahooMarketDataSource();
  const range = {
    from: parseDate(values.from, 'from'),
    to: values.to === undefined ? undefined : parseDate(values.to, 'to'),
  };
  const outDir = resolve(values.out);

  logger.info(
    `Snapshot of ${symbols.length} tickers from ${source.name} ${source.version} → ${outDir}` +
      (values.force ? ' (forced)' : ''),
  );
  const started = Date.now();
  const report = await runSnapshot({
    source,
    symbols,
    outDir,
    range,
    force: values.force,
    throttleMs,
    logger,
  });

  const seconds = ((Date.now() - started) / 1000).toFixed(1);
  logger.info(
    `Done in ${seconds}s: ${report.fetched.length} fetched, ${report.cached.length} kept, ${report.failed.length} failed.`,
  );
  if (report.failed.length > 0) {
    logger.error(
      `Failed: ${report.failed.map((f) => f.symbol).join(', ')}. Re-run to retry only those.`,
    );
    return 1;
  }
  return 0;
}

main().then(
  (code) => {
    process.exitCode = code;
  },
  (error: unknown) => {
    logger.error(error instanceof Error ? error.message : String(error));
    process.stderr.write(`${USAGE}\n`);
    process.exitCode = 1;
  },
);
