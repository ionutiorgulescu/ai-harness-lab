import openapiTS, { astToString } from 'openapi-typescript';

export const CONTRACT = new URL('../../../contracts/api.openapi.yaml', import.meta.url);
export const OUTPUT = new URL('../src/api/schema.d.ts', import.meta.url);

const HEADER = '// Generated from contracts/api.openapi.yaml by `pnpm web:types`. Do not edit.\n\n';

/** The TypeScript types for the API contract, as the file's exact text. */
export async function generate(): Promise<string> {
  return HEADER + astToString(await openapiTS(CONTRACT));
}
