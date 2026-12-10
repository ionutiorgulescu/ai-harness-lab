// @vitest-environment node
import { readFile } from 'node:fs/promises';
import { describe, expect, it } from 'vitest';
import { generate, OUTPUT } from './generate.ts';

describe('API types', () => {
  it('match contracts/api.openapi.yaml (run `pnpm web:types` after changing it)', async () => {
    expect(await readFile(OUTPUT, 'utf8')).toBe(await generate());
  });
});
