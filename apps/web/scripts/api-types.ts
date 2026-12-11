// Writes src/api/schema.d.ts from contracts/api.openapi.yaml (pnpm web:types). The file is
// committed; a test fails if it no longer matches the contract.
import { writeFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { generate, OUTPUT } from './generate.ts';

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  await writeFile(OUTPUT, await generate());
}
