import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { join, resolve } from 'node:path';

import { Ajv2020 } from 'ajv/dist/2020.js';
import ajvFormats from 'ajv-formats';
import { describe, expect, it } from 'vitest';

import {
  SNAPSHOT_JSON_SCHEMA_ID,
  SNAPSHOT_JSON_SCHEMA_PATH,
  buildSnapshotJsonSchema,
  serializeJsonSchema,
} from './json-schema.js';
import {
  FINANCIAL_LINES,
  keyStatsSchema,
  snapshotManifestSchema,
  tickerSnapshotSchema,
  universeSchema,
  type TickerSnapshot,
} from './schema.js';

// ajv-formats is CommonJS: under NodeNext the default import is the module object.
const addFormats = ajvFormats.default;

const repoRoot = resolve(import.meta.dirname, '../../../..');

/** An independent validator, standing in for the Java and Python consumers. */
function contractValidator(name: 'TickerSnapshot' | 'SnapshotManifest' | 'Universe') {
  const ajv = new Ajv2020({ strict: true, allErrors: true });
  addFormats(ajv);
  ajv.addSchema(buildSnapshotJsonSchema());
  const validate = ajv.getSchema(`${SNAPSHOT_JSON_SCHEMA_ID}#/$defs/${name}`);
  if (!validate) throw new Error(`No definition ${name} in the contract`);
  return validate;
}

/**
 * A minimal valid ticker file, built from the contract alone (no normalizer), so this
 * folder never depends on the downloader. The type annotation keeps it in step with zod.
 */
const validSnapshot = (): TickerSnapshot => {
  const nulls = <K extends string>(keys: readonly K[]) =>
    Object.fromEntries(keys.map((key) => [key, null])) as Record<K, null>;
  return {
    schemaVersion: 1,
    symbol: 'EXMP',
    fetchedAt: '2024-01-04T00:00:00.000Z',
    source: { library: 'yahoo-finance2', version: '4.0.6' },
    profile: {
      ...nulls([
        'exchange',
        'currency',
        'sector',
        'industry',
        'country',
        'employees',
        'website',
        'summary',
      ]),
      name: 'Example Corp',
      quoteType: 'EQUITY',
    },
    keyStats: nulls(keyStatsSchema.keyof().options),
    quote: { price: 11, previousClose: 10, currency: 'USD', marketTime: null },
    prices: {
      interval: '1d',
      bars: [
        { date: '2024-01-02', open: 10, high: 12, low: 9, close: 11, adjClose: 11, volume: 1_000 },
      ],
    },
    dividends: [],
    splits: [],
    financials: {
      annual: [
        {
          periodEnd: '2023-12-31',
          periodType: 'annual',
          ...nulls(FINANCIAL_LINES),
          totalRevenue: 100,
        },
      ],
      quarterly: [],
    },
    news: [],
  };
};

describe('snapshot JSON Schema contract', () => {
  it('matches the committed contracts file (run `pnpm contracts:generate` if this fails)', () => {
    const committed = readFileSync(join(repoRoot, SNAPSHOT_JSON_SCHEMA_PATH), 'utf8');
    expect(committed).toBe(serializeJsonSchema(buildSnapshotJsonSchema()));
  });

  it('accepts a snapshot that zod accepts', () => {
    const snapshot = validSnapshot();
    expect(tickerSnapshotSchema.safeParse(snapshot).success).toBe(true);
    expect(contractValidator('TickerSnapshot')(snapshot)).toBe(true);
  });

  // Each case breaks one rule; zod and the exported schema must both reject it.
  const invalid: [string, (snapshot: Record<string, unknown>) => unknown][] = [
    ['a missing key', ({ quote: _quote, ...rest }) => rest],
    ['an unknown key', (snapshot) => ({ ...snapshot, extra: true })],
    ['a wrong schema version', (snapshot) => ({ ...snapshot, schemaVersion: 2 })],
    ['a malformed timestamp', (snapshot) => ({ ...snapshot, fetchedAt: '2024-01-04' })],
    [
      'a negative volume',
      (snapshot) => {
        const copy = structuredClone(snapshot) as TickerSnapshot;
        copy.prices.bars = copy.prices.bars.map((bar) => ({ ...bar, volume: -1 }));
        return copy;
      },
    ],
  ];

  it.each(invalid)('rejects %s, like zod does', (_label, breakIt) => {
    const broken = breakIt(validSnapshot());
    expect(tickerSnapshotSchema.safeParse(broken).success).toBe(false);
    expect(contractValidator('TickerSnapshot')(broken)).toBe(false);
  });

  it('accepts the committed universe file', () => {
    const universe: unknown = JSON.parse(
      readFileSync(join(repoRoot, 'fixtures/universe.json'), 'utf8'),
    );
    expect(universeSchema.safeParse(universe).success).toBe(true);
    expect(contractValidator('Universe')(universe)).toBe(true);
  });

  // The downloaded dataset is not committed, so this runs only where it exists.
  const dataDir = join(repoRoot, 'fixtures/data');
  it.runIf(existsSync(join(dataDir, 'manifest.json')))(
    'accepts every file in the local snapshot',
    () => {
      const validateTicker = contractValidator('TickerSnapshot');
      const validateManifest = contractValidator('SnapshotManifest');
      for (const file of readdirSync(dataDir).filter((name) => name.endsWith('.json'))) {
        const data: unknown = JSON.parse(readFileSync(join(dataDir, file), 'utf8'));
        if (file === 'manifest.json') {
          expect(snapshotManifestSchema.safeParse(data).success).toBe(true);
          expect(validateManifest(data), file).toBe(true);
        } else {
          expect(validateTicker(data), `${file}: ${JSON.stringify(validateTicker.errors)}`).toBe(
            true,
          );
        }
      }
    },
  );
});
