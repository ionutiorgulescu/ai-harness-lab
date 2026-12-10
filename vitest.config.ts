import { defineConfig } from 'vitest/config';

export default defineConfig({
  test: {
    // Every workspace package/app with a vitest config (or tests) is its own project.
    projects: ['packages/*', 'apps/*'],
    passWithNoTests: true,
    coverage: {
      provider: 'v8',
      include: ['packages/*/src/**/*.ts', 'apps/*/src/**/*.{ts,tsx}'],
      exclude: [
        '**/*.test.{ts,tsx}',
        '**/index.ts',
        '**/*.d.ts',
        '**/main.tsx',
        'apps/*/src/test/**', // test setup and helpers, not the app
      ],
      reporter: ['text', 'html', 'lcov'],
    },
  },
});
