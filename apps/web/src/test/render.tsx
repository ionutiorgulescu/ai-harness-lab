import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { Console } from '../app/Console';
import { ThreadProvider } from '../app/thread';

/** The app as App.tsx builds it, at `path`, with no retries (failures show at once). */
export function renderApp(path: string) {
  const queryClient = new QueryClient({
    // as the app's, but no retries: two components reading one run within a second share it
    defaultOptions: { queries: { retry: false, staleTime: 1000 }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <ThreadProvider>
        <MemoryRouter initialEntries={[path]}>
          <Console />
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

/** The runs list request the rail sends on every page. */
export function isRunsList(request: Request): boolean {
  return request.method === 'GET' && new URL(request.url).pathname === '/api/runs';
}

/** The market data's status, which the header reads on every page. */
export function isDataStatus(request: Request): boolean {
  return request.method === 'GET' && new URL(request.url).pathname === '/api/market/status';
}

/**
 * The requests that are not the rail's list or the header's data status: what a test about a
 * page sent.
 */
export function pageRequests(calls: readonly (readonly [Request])[]): Request[] {
  return calls
    .map(([request]) => request)
    .filter((request) => !isRunsList(request) && !isDataStatus(request));
}
