// @ts-check
import js from '@eslint/js';
import prettier from 'eslint-config-prettier';
import globals from 'globals';
import tseslint from 'typescript-eslint';

export default tseslint.config(
  {
    // ESLint (unlike Prettier) doesn't read .gitignore, so generated and vendored trees are listed here.
    ignores: [
      '**/dist/**',
      '**/coverage/**',
      'fixtures/data/**',
      '.local/**',
      '**/.venv/**',
      '**/build/**', // Gradle output, e.g. HTML test reports
      '**/.gradle/**',
    ],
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

  // market-data layering: bin → snapshot → contract. The contract depends on nothing of ours.
  {
    files: ['packages/market-data/src/contract/**/*.ts'],
    rules: {
      '@typescript-eslint/no-restricted-imports': [
        'error',
        {
          patterns: [
            {
              group: ['../snapshot/*', '../bin/*', 'yahoo-finance2'],
              message: 'contract/ is the stable data format: it must not depend on the downloader.',
            },
          ],
        },
      ],
    },
  },
  {
    files: ['packages/market-data/src/snapshot/**/*.ts'],
    rules: {
      '@typescript-eslint/no-restricted-imports': [
        'error',
        {
          patterns: [
            {
              group: ['../bin/*'],
              message: 'Entrypoints in bin/ depend on snapshot/, not the reverse.',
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
