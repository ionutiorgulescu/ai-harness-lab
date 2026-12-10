import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

// The Java API (services/api) listens on 8090. In development the browser talks only to Vite,
// which forwards /api/* there: same origin, so no CORS, and the event stream passes straight
// through (like a NestJS app behind a reverse proxy).
const API = process.env.API_URL ?? 'http://127.0.0.1:8090';

export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1', // like the API and the gateway: this machine only
    port: 5173,
    strictPort: true,
    proxy: {
      '/api': { target: API, rewrite: (path) => path.replace(/^\/api/, '') },
    },
  },
  test: {
    name: 'web',
    environment: 'jsdom',
    include: ['src/**/*.test.{ts,tsx}', 'scripts/**/*.test.ts'],
    setupFiles: ['src/test/setup.ts'],
  },
});
