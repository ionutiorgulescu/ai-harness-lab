import { mkdtemp, readdir, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import type { RawTickerData } from './normalize.js';
import { runSnapshot } from './run.js';
import { snapshotManifestSchema, tickerSnapshotSchema } from '../contract/schema.js';
import type { MarketDataSource } from './source.js';

const rawTicker = (close = 10): RawTickerData => ({
  chart: {
    quotes: [
      { date: new Date('2024-01-02T14:30:00Z'), open: 9, high: 11, low: 8, close, volume: 100 },
    ],
  },
  quoteSummary: {},
  quote: { longName: 'Example', quoteType: 'EQUITY' },
  financials: { annual: [], quarterly: [] },
  news: [],
});

/** In-memory source: each symbol maps to a queue of results, one per call. */
class FakeSource implements MarketDataSource {
  readonly name = 'fake';
  readonly version = '1.0.0';
  readonly calls: string[] = [];

  constructor(private readonly responses: Record<string, (RawTickerData | Error)[]>) {}

  fetchTicker(symbol: string): Promise<RawTickerData> {
    this.calls.push(symbol);
    const next = this.responses[symbol]?.shift() ?? new Error(`no data for ${symbol}`);
    return next instanceof Error ? Promise.reject(next) : Promise.resolve(next);
  }
}

describe('runSnapshot', () => {
  let outDir: string;
  const sleeps: number[] = [];
  const sleep = (ms: number) => {
    sleeps.push(ms);
    return Promise.resolve();
  };
  const range = { from: new Date('2016-01-01T00:00:00Z') };
  const now = () => new Date('2024-01-03T00:00:00Z');

  beforeEach(async () => {
    outDir = await mkdtemp(join(tmpdir(), 'snapshot-test-'));
    sleeps.length = 0;
  });

  afterEach(async () => {
    await rm(outDir, { recursive: true, force: true });
  });

  const readJson = async (file: string): Promise<unknown> =>
    JSON.parse(await readFile(join(outDir, file), 'utf8'));

  it('writes one valid file per ticker and a manifest', async () => {
    const source = new FakeSource({ AAA: [rawTicker()], BBB: [rawTicker()] });

    const report = await runSnapshot({
      source,
      symbols: ['AAA', 'BBB'],
      outDir,
      range,
      sleep,
      now,
    });

    expect(report.fetched).toEqual(['AAA', 'BBB']);
    expect(tickerSnapshotSchema.safeParse(await readJson('AAA.json')).success).toBe(true);
    const manifest = snapshotManifestSchema.parse(await readJson('manifest.json'));
    expect(manifest.tickers.map((t) => [t.symbol, t.status])).toEqual([
      ['AAA', 'fetched'],
      ['BBB', 'fetched'],
    ]);
    expect(manifest.source).toEqual({ library: 'fake', version: '1.0.0' });
  });

  it('throttles between network fetches, not before the first one', async () => {
    const source = new FakeSource({ AAA: [rawTicker()], BBB: [rawTicker()], CCC: [rawTicker()] });

    await runSnapshot({
      source,
      symbols: ['AAA', 'BBB', 'CCC'],
      outDir,
      range,
      sleep,
      now,
      throttleMs: 500,
    });

    expect(sleeps).toEqual([500, 500]);
  });

  it('resumes: keeps valid files and only fetches what is missing', async () => {
    await runSnapshot({
      source: new FakeSource({ AAA: [rawTicker()] }),
      symbols: ['AAA'],
      outDir,
      range,
      sleep,
      now,
    });
    const source = new FakeSource({ BBB: [rawTicker()] });

    const report = await runSnapshot({
      source,
      symbols: ['AAA', 'BBB'],
      outDir,
      range,
      sleep,
      now,
    });

    expect(source.calls).toEqual(['BBB']);
    expect(report.cached).toEqual(['AAA']);
    expect(report.fetched).toEqual(['BBB']);
  });

  it('re-fetches a corrupt file, and everything when forced', async () => {
    await writeFile(join(outDir, 'AAA.json'), '{"half": ', 'utf8');
    const source = new FakeSource({ AAA: [rawTicker(), rawTicker(12)] });

    await runSnapshot({ source, symbols: ['AAA'], outDir, range, sleep, now });
    await runSnapshot({ source, symbols: ['AAA'], outDir, range, sleep, now, force: true });

    expect(source.calls).toEqual(['AAA', 'AAA']);
    const snapshot = tickerSnapshotSchema.parse(await readJson('AAA.json'));
    expect(snapshot.prices.bars[0]?.close).toBe(12);
  });

  it('retries a failing fetch with exponential backoff', async () => {
    const source = new FakeSource({
      AAA: [new Error('HTTP 429'), new Error('HTTP 503'), rawTicker()],
    });

    const report = await runSnapshot({
      source,
      symbols: ['AAA'],
      outDir,
      range,
      sleep,
      now,
      retries: 2,
      retryBaseDelayMs: 100,
    });

    expect(report.fetched).toEqual(['AAA']);
    expect(sleeps).toEqual([100, 200]);
  });

  it('records a ticker that keeps failing and continues with the rest', async () => {
    const source = new FakeSource({
      BAD: [new Error('HTTP 404'), new Error('HTTP 404')],
      GOOD: [rawTicker()],
    });

    const report = await runSnapshot({
      source,
      symbols: ['BAD', 'GOOD'],
      outDir,
      range,
      sleep,
      now,
      retries: 1,
    });

    expect(report.failed).toEqual([{ symbol: 'BAD', error: 'HTTP 404' }]);
    expect(report.fetched).toEqual(['GOOD']);
    const manifest = snapshotManifestSchema.parse(await readJson('manifest.json'));
    expect(manifest.tickers.find((t) => t.symbol === 'BAD')).toEqual({
      symbol: 'BAD',
      status: 'failed',
      error: 'HTTP 404',
    });
  });

  it('does not retry data that fails schema validation, and writes no file for it', async () => {
    // A negative volume survives normalization but violates the schema.
    const invalid: RawTickerData = {
      ...rawTicker(),
      chart: {
        quotes: [
          {
            date: new Date('2024-01-02T14:30:00Z'),
            open: 9,
            high: 11,
            low: 8,
            close: 10,
            volume: -1,
          },
        ],
      },
    };
    const source = new FakeSource({ BAD: [invalid, rawTicker()] });

    const report = await runSnapshot({
      source,
      symbols: ['BAD'],
      outDir,
      range,
      sleep,
      now,
      retries: 2,
    });

    expect(source.calls).toEqual(['BAD']);
    expect(sleeps).toEqual([]);
    expect(report.failed).toHaveLength(1);
    expect(await readdir(outDir)).toEqual(['manifest.json']);
  });

  it('keeps other tickers in the manifest after a partial run', async () => {
    await runSnapshot({
      source: new FakeSource({ AAA: [rawTicker()], BBB: [rawTicker()] }),
      symbols: ['AAA', 'BBB'],
      outDir,
      range,
      sleep,
      now,
    });

    await runSnapshot({
      source: new FakeSource({ BBB: [rawTicker()] }),
      symbols: ['BBB'],
      outDir,
      range,
      sleep,
      now,
      force: true,
    });

    const manifest = snapshotManifestSchema.parse(await readJson('manifest.json'));
    expect(manifest.tickers.map((t) => t.symbol)).toEqual(['AAA', 'BBB']);
  });

  it('leaves no temp files behind', async () => {
    await runSnapshot({
      source: new FakeSource({ AAA: [rawTicker()] }),
      symbols: ['AAA'],
      outDir,
      range,
      sleep,
      now,
    });

    expect((await readdir(outDir)).sort()).toEqual(['AAA.json', 'manifest.json']);
  });
});
