import { defineConfig } from 'vitest/config';

export default defineConfig({
  test: {
    // Every workspace package/app with a vitest config (or tests) is its own project.
    projects: ['packages/*', 'apps/*'],
    passWithNoTests: true,
    coverage: {
      provider: 'v8',
      include: ['packages/harness-core/src/**/*.ts'],
      exclude: ['**/*.test.ts', '**/index.ts'],
      reporter: ['text', 'html', 'lcov'],
    },
  },
});
