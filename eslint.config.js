// @ts-check
import js from '@eslint/js';
import prettier from 'eslint-config-prettier';
import globals from 'globals';
import tseslint from 'typescript-eslint';

/**
 * Infrastructure that must never leak into the harness core.
 * The core defines interfaces; adapters in other packages implement them.
 * See docs/adr/0001-framework-free-harness-core.md.
 */
const INFRASTRUCTURE_MODULES = [
  '@nestjs/*',
  'bullmq',
  'ioredis',
  'drizzle-orm',
  'drizzle-orm/*',
  'pg',
  'dockerode',
  'ollama',
  'yahoo-finance2',
  '@aws-sdk/*',
  '@harness-lab/*',
];

export default tseslint.config(
  {
    ignores: ['**/dist/**', '**/coverage/**', 'fixtures/data/**', '.local/**'],
  },

  js.configs.recommended,
  ...tseslint.configs.strictTypeChecked,
  ...tseslint.configs.stylisticTypeChecked,

  {
    languageOptions: {
      globals: globals.node,
      parserOptions: {
        projectService: {
          allowDefaultProject: ['vitest.config.ts', 'packages/*/vitest.config.ts'],
        },
        tsconfigRootDir: import.meta.dirname,
      },
    },
    rules: {
      '@typescript-eslint/consistent-type-imports': 'error',
      '@typescript-eslint/no-unused-vars': [
        'error',
        { argsIgnorePattern: '^_', varsIgnorePattern: '^_' },
      ],
      '@typescript-eslint/restrict-template-expressions': ['error', { allowNumber: true }],
      eqeqeq: ['error', 'always'],
      'no-console': 'error',
    },
  },

  // Architecture boundary: the harness core stays framework-free.
  {
    files: ['packages/harness-core/src/**/*.ts'],
    rules: {
      '@typescript-eslint/no-restricted-imports': [
        'error',
        {
          patterns: [
            {
              group: INFRASTRUCTURE_MODULES,
              message:
                'harness-core must stay framework-free: define an interface here and implement it in an adapter package (ADR 0001).',
            },
          ],
        },
      ],
    },
  },

  // Plain JS config files are not part of any tsconfig, so skip type-aware rules.
  {
    files: ['**/*.js', '**/*.mjs', '**/*.cjs'],
    ...tseslint.configs.disableTypeChecked,
  },

  // Must stay last: turns off stylistic rules that Prettier owns.
  prettier,
);
