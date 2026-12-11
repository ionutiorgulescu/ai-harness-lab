import createClient from 'openapi-fetch';
import type { paths } from './schema';
import type {
  Decision,
  MarketStatus,
  Order,
  Portfolio,
  PriceSeries,
  Problem,
  Refresh,
  Run,
  RunPage,
  SourceArticle,
} from './types';

/**
 * The typed HTTP client for the Java API, generated from the contract: paths, parameters and
 * bodies are checked by tsc (like a NestJS client built from its Swagger document). In the browser
 * `/api` is the Vite proxy to the service; `fetch` is looked up on each call so tests can stub it.
 */
const api = createClient<paths>({
  baseUrl: new URL('/api', globalThis.location.origin).href,
  fetch: (request) => globalThis.fetch(request),
});

/** A problem response (RFC 9457) from the API, or a network failure (status 0). */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly problem?: Problem,
  ) {
    super(problem?.detail ?? problem?.title ?? `The API answered ${status}`);
    this.name = 'ApiError';
  }
}

function unwrap<T>(result: { data?: T; error?: Problem; response: Response }): T {
  if (result.data) return result.data;
  throw new ApiError(result.response.status, result.error);
}

/**
 * Asks a question. The idempotency key is made once per question by the caller, so a retry of
 * the same request returns the run it already started instead of starting a second one.
 */
export async function askQuestion(question: string, idempotencyKey: string): Promise<Run> {
  return unwrap(
    await api.POST('/runs', {
      body: { question },
      params: { header: { 'Idempotency-Key': idempotencyKey } },
    }),
  );
}

/** A page of runs, newest first; `cursor` is the previous page's `next`. */
export async function listRuns(cursor?: string): Promise<RunPage> {
  return unwrap(await api.GET('/runs', { params: { query: cursor ? { cursor } : {} } }));
}

export async function getRun(id: string): Promise<Run> {
  return unwrap(await api.GET('/runs/{id}', { params: { path: { id } } }));
}

export async function cancelRun(id: string): Promise<Run> {
  return unwrap(await api.POST('/runs/{id}/cancel', { params: { path: { id } } }));
}

/** Takes a finished run off the runs list; its record is kept. A 409: it is still going. */
export async function hideRun(id: string): Promise<void> {
  const { error, response } = await api.DELETE('/runs/{id}', { params: { path: { id } } });
  if (!response.ok) throw new ApiError(response.status, error);
}

/**
 * Approves or denies the call a paused run waits on; the run is queued again. A note goes to the
 * model when the call is denied. A 409 means the run isn't waiting (any more).
 */
export async function decideApproval(id: string, decision: Decision, note?: string): Promise<Run> {
  return unwrap(
    await api.POST('/runs/{id}/approval', {
      params: { path: { id } },
      body: note ? { decision, note } : { decision },
    }),
  );
}

/** The news articles a run read, with links from the database (never from the model). */
export async function getRunSources(id: string): Promise<SourceArticle[]> {
  const sources = unwrap(await api.GET('/runs/{id}/sources', { params: { path: { id } } }));
  return sources.articles;
}

/** A ticker's daily closes from `from` to `to`, oldest first. */
export async function getPrices(symbol: string, from: string, to: string): Promise<PriceSeries> {
  return unwrap(await api.GET('/market/prices', { params: { query: { symbol, from, to } } }));
}

/** How recent the market data is, and the refresh running now or the last one. */
export async function getMarketStatus(): Promise<MarketStatus> {
  return unwrap(await api.GET('/market/status'));
}

/** Starts fetching every ticker again, in the background. */
export async function refreshMarketData(): Promise<Refresh> {
  return unwrap(await api.POST('/market/refresh'));
}

/** The paper account as it stands. */
export async function getPortfolio(): Promise<Portfolio> {
  return unwrap(await api.GET('/portfolio'));
}

/** The paper account's latest orders, newest first. */
export async function listOrders(): Promise<Order[]> {
  return unwrap(await api.GET('/portfolio/orders')).orders;
}

/** The run's live events (Server-Sent Events), for EventSource. */
export function eventStreamUrl(id: string): string {
  return `/api/runs/${encodeURIComponent(id)}/events/stream`;
}
