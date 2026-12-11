import { act, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { MarketStatus } from '../api/types';
import { FakeEventSource } from '../test/fixtures';
import { isRunsList, json, renderApp } from '../test/render';
import { REFRESH_POLL_MS } from './DataStatus';

const LIVE: MarketStatus = {
  live: true,
  tickers: 48,
  asOf: '2026-12-10',
  fetchedAt: '2026-12-11T09:00:00Z',
};

describe('the data status in the header', () => {
  const fetch = vi.fn<(request: Request) => Promise<Response>>();
  let status: MarketStatus = LIVE;
  let refresh: Response | undefined;

  const posts = () =>
    fetch.mock.calls.filter(
      ([request]) =>
        request.method === 'POST' && new URL(request.url).pathname === '/api/market/refresh',
    );

  beforeEach(() => {
    status = LIVE;
    refresh = undefined;
    fetch.mockImplementation((request) => {
      const path = new URL(request.url).pathname;
      if (isRunsList(request)) return Promise.resolve(json({ items: [] }));
      if (path === '/api/market/status') return Promise.resolve(json(status));
      if (path === '/api/market/refresh') {
        return Promise.resolve(
          refresh ??
            json(
              { running: true, done: 0, total: 48, failed: [], startedAt: '2026-12-11T10:00:00Z' },
              202,
            ),
        );
      }
      return Promise.resolve(json({ title: 'Not here' }, 404));
    });
    vi.stubGlobal('fetch', fetch);
    vi.stubGlobal('EventSource', FakeEventSource);
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
    fetch.mockReset();
  });

  it('shows how recent the data is, with a way to refresh it all', async () => {
    renderApp('/');

    expect(await screen.findByText('to 2026-12-10')).toHaveAttribute(
      'title',
      'Last fetched 2026-12-11T09:00:00Z',
    );
    expect(screen.getByRole('button', { name: '↻ REFRESH ALL' })).toBeEnabled();
    expect(screen.queryByText('offline')).toBeNull();
  });

  it('offline, says so and offers no refresh', async () => {
    status = { ...LIVE, live: false };
    renderApp('/');

    expect(await screen.findByText('offline')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '↻ REFRESH ALL' })).toBeNull();
  });

  it('refreshes in the background, shows its progress, then what failed', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    renderApp('/');
    const user = userEvent.setup({ advanceTimers: (ms) => vi.advanceTimersByTime(ms) });

    await user.click(await screen.findByRole('button', { name: '↻ REFRESH ALL' }));
    expect(posts()).toHaveLength(1);
    expect(await screen.findByRole('status')).toHaveTextContent('refreshing 0 / 48');
    expect(screen.getByRole('button', { name: '↻ REFRESH ALL' })).toBeDisabled();

    status = {
      ...LIVE,
      refresh: {
        running: true,
        done: 30,
        total: 48,
        failed: [],
        startedAt: '2026-12-11T10:00:00Z',
      },
    };
    await act(() => vi.advanceTimersByTimeAsync(REFRESH_POLL_MS));
    expect(screen.getByRole('status')).toHaveTextContent('refreshing 30 / 48');

    status = {
      ...LIVE,
      asOf: '2026-12-11',
      refresh: {
        running: false,
        done: 48,
        total: 48,
        failed: ['SNOW'],
        startedAt: '2026-12-11T10:00:00Z',
        finishedAt: '2026-12-11T10:01:10Z',
      },
    };
    await act(() => vi.advanceTimersByTimeAsync(REFRESH_POLL_MS));
    expect(screen.getByText('to 2026-12-11')).toBeInTheDocument();
    expect(screen.getByText('1 failed')).toHaveAttribute('title', 'SNOW'); // kept its data
    expect(screen.queryByRole('status')).toBeNull();
    expect(screen.getByRole('button', { name: '↻ REFRESH ALL' })).toBeEnabled();
  });

  it('says why a refresh could not start', async () => {
    refresh = json(
      { title: 'Conflict', status: 409, detail: 'A refresh is already running.' },
      409,
    );
    renderApp('/');
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: '↻ REFRESH ALL' }));
    const header = screen.getByRole('banner');
    expect(await within(header).findByRole('alert')).toHaveTextContent(
      'A refresh is already running.',
    );
  });
});
