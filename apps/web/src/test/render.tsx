import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router';
import { Composer } from '../runs/Composer';
import { HomePage } from '../runs/HomePage';
import { RunPage } from '../runs/RunPage';
import { ThreadProvider } from '../runs/thread';

/** The app as App.tsx builds it, at `path`, with no retries (failures show at once). */
export function renderApp(path: string) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <ThreadProvider>
        <MemoryRouter initialEntries={[path]}>
          <Routes>
            <Route path="/" element={<HomePage />} />
            <Route path="/runs/:id" element={<RunPage />} />
          </Routes>
          <Composer />
        </MemoryRouter>
      </ThreadProvider>
    </QueryClientProvider>,
  );
}

/** A JSON response, as the API sends it. */
export function json(body: unknown, status = 200): Response {
  const type = status >= 400 ? 'application/problem+json' : 'application/json';
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': type } });
}

/** `value`, or a failed test if there is none: for lookups that must have found something. */
export function found<T>(value: T | undefined, what: string): T {
  if (value === undefined) throw new Error(`Expected ${what}`);
  return value;
}
