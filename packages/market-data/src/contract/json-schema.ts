import { z } from 'zod';

import {
  SNAPSHOT_SCHEMA_VERSION,
  snapshotManifestSchema,
  tickerSnapshotSchema,
  universeSchema,
} from './schema.js';

/**
 * The snapshot contract as a language-neutral JSON Schema (draft 2020-12).
 *
 * The zod schemas in schema.ts stay the single source of truth. This module derives
 * `contracts/market-snapshot.schema.json` from them so the Java and Python services can
 * validate the same files without Node. A test fails if the committed file drifts.
 *
 * Each top-level file type is a named entry under `$defs`; consumers validate against
 * `<$id>#/$defs/TickerSnapshot` and so on.
 */

export const SNAPSHOT_JSON_SCHEMA_ID = `urn:harness-lab:market-snapshot:v${SNAPSHOT_SCHEMA_VERSION}`;

/** Default location, relative to the repository root. */
export const SNAPSHOT_JSON_SCHEMA_PATH = 'contracts/market-snapshot.schema.json';

const ROOT_SCHEMAS = {
  /** fixtures/data/<SYMBOL>.json */
  TickerSnapshot: tickerSnapshotSchema,
  /** fixtures/data/manifest.json */
  SnapshotManifest: snapshotManifestSchema,
  /** fixtures/universe.json */
  Universe: universeSchema,
} as const;

export function buildSnapshotJsonSchema(): Record<string, unknown> {
  const defs = Object.fromEntries(
    Object.entries(ROOT_SCHEMAS).map(([name, schema]) => {
      // 'throw': fail loudly if a zod feature has no JSON Schema equivalent,
      // instead of silently emitting a looser schema than zod enforces.
      const converted = z.toJSONSchema(schema, {
        target: 'draft-2020-12',
        unrepresentable: 'throw',
      });
      // Only the document root declares the dialect.
      const { $schema: _dialect, ...definition } = converted;
      return [name, definition];
    }),
  );

  return {
    $schema: 'https://json-schema.org/draft/2020-12/schema',
    $id: SNAPSHOT_JSON_SCHEMA_ID,
    title: 'Market data snapshot',
    description:
      'Files written by `pnpm data:snapshot`. Missing values are null, never omitted; ' +
      'ratios are fractions unless a field says otherwise.',
    $comment:
      'Generated from packages/market-data/src/contract/schema.ts by `pnpm contracts:generate`. Do not edit.',
    $defs: defs,
  };
}

/** Stable text form: two-space indent and a trailing newline, so diffs stay clean. */
export function serializeJsonSchema(schema: Record<string, unknown>): string {
  return `${JSON.stringify(schema, null, 2)}\n`;
}
