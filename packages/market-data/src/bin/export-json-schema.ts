/**
 * Writes the snapshot JSON Schema for the other services.
 *
 *   pnpm contracts:generate
 *
 * Run it after changing contract/schema.ts and commit the result; the drift test fails otherwise.
 */
import { mkdir, writeFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';

import {
  SNAPSHOT_JSON_SCHEMA_PATH,
  buildSnapshotJsonSchema,
  serializeJsonSchema,
} from '../contract/json-schema.js';

const outPath = resolve(SNAPSHOT_JSON_SCHEMA_PATH);
await mkdir(dirname(outPath), { recursive: true });
await writeFile(outPath, serializeJsonSchema(buildSnapshotJsonSchema()), 'utf8');
process.stdout.write(`Wrote ${SNAPSHOT_JSON_SCHEMA_PATH}\n`);
