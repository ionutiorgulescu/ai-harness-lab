import { defineProject } from 'vitest/config';

export default defineProject({
  test: {
    name: 'harness-core',
    include: ['src/**/*.test.ts'],
  },
});
