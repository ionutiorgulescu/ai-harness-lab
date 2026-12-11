import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Order, Portfolio } from '../api/types';
import { FakeEventSource, RUN_ID } from '../test/fixtures';
import { found, isRunsList, json, renderApp } from '../test/render';

const ACCOUNT: Portfolio = {
  startingCash: 100_000,
  cash: 98_587.6,
  positionsValue: 1_402.4,
  totalValue: 99_990,
  profitLoss: -10,
  positions: [
    { symbol: 'KO', shares: 10, averageCost: 60.18, price: 59.24, value: 592.4, profitLoss: -9.4 },
    { symbol: 'PEP', shares: 5, averageCost: 162.12, price: 162, value: 810, profitLoss: -0.6 },
  ],
  watchlist: [
    {
      symbol: 'KO',
      reason: 'Defensive consumer name',
      addedAt: new Date().toISOString(),
      runId: RUN_ID,
    },
  ],
};

const ORDERS: Order[] = [
  {
    id: 2,
    symbol: 'PEP',
    side: 'buy',
    quantity: 5,
    price: 162.12,
    total: 810.6,
    placedAt: new Date().toISOString(),
    runId: RUN_ID,
  },
  {
    id: 1,
    symbol: 'KO',
    side: 'buy',
    quantity: 10,
    price: 60.18,
    total: 601.8,
    placedAt: new Date().toISOString(),
  },
];

const EMPTY: Portfolio = {
  startingCash: 100_000,
  cash: 100_000,
  positionsValue: 0,
  totalValue: 100_000,
  profitLoss: 0,
  positions: [],
  watchlist: [],
};

describe('PortfolioPage', () => {
  const fetch = vi.fn<(request: Request) => Promise<Response>>();
  let account = ACCOUNT;
  let orders = ORDERS;

  const accountReads = () =>
    fetch.mock.calls.filter(([request]) => new URL(request.url).pathname === '/api/portfolio')
      .length;

  beforeEach(() => {
    account = ACCOUNT;
    orders = ORDERS;
    fetch.mockImplementation((request) => {
      const path = new URL(request.url).pathname;
      if (isRunsList(request)) return Promise.resolve(json({ items: [] }));
      if (path === '/api/portfolio') return Promise.resolve(json(account));
      if (path === '/api/portfolio/orders') return Promise.resolve(json({ orders }));
      return Promise.resolve(json({ title: 'Not here' }, 404));
    });
    vi.stubGlobal('fetch', fetch);
    vi.stubGlobal('EventSource', FakeEventSource);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    fetch.mockReset();
  });

  it('sums the account up, a loss in red with its sign', async () => {
    renderApp('/portfolio');

    const summary = await screen.findByRole('region', { name: 'Summary' });
    expect(within(summary).getByText('$99,990.00')).toBeInTheDocument();
    expect(within(summary).getByText('$98,587.60')).toBeInTheDocument();
    const loss = within(summary).getByText('−$10.00');
    expect(loss.closest('[data-trend]')).toHaveAttribute('data-trend', 'down');
    expect(within(summary).getByText(/−0\.0% since \$100,000\.00/)).toBeInTheDocument();
    expect(within(summary).getByText(/not live quotes/)).toBeInTheDocument();
  });

  it('lists the positions with their profit and weight', async () => {
    renderApp('/portfolio');

    const positions = await screen.findByRole('region', { name: 'Positions' });
    const ko = within(positions).getByRole('row', { name: /^KO/ });
    expect(within(ko).getByText('$60.18')).toBeInTheDocument();
    expect(within(ko).getByText('−$9.40 (−1.6%)')).toHaveAttribute('data-trend', 'down');
    expect(within(ko).getByText('0.6%')).toBeInTheDocument(); // 592.40 of 99,990
  });

  it('links each order and watchlist entry to the run it came from', async () => {
    renderApp('/portfolio');

    const list = await screen.findByRole('region', { name: 'Orders' });
    const rows = await within(list).findAllByRole('row');
    expect(rows.map((row) => row.textContent)).toEqual([
      expect.stringContaining('When'),
      expect.stringContaining('Buy 5 PEP'),
      expect.stringContaining('Buy 10 KO'),
    ]);
    expect(
      within(found(rows[1], 'the PEP order')).getByRole('link', { name: 'open run' }),
    ).toHaveAttribute('href', `/runs/${RUN_ID}`);
    expect(within(found(rows[2], 'the KO order')).queryByRole('link')).toBeNull(); // no run on its key

    const watchlist = screen.getByRole('region', { name: 'Watchlist' });
    expect(within(watchlist).getByText('Defensive consumer name')).toBeInTheDocument();
    expect(within(watchlist).getByRole('link', { name: 'open run' })).toHaveAttribute(
      'href',
      `/runs/${RUN_ID}`,
    );
  });

  it('says so when the account is empty', async () => {
    account = EMPTY;
    orders = [];
    renderApp('/portfolio');

    expect(await screen.findByText(/No shares held yet/)).toBeInTheDocument();
    expect(await screen.findByText('No orders yet.')).toBeInTheDocument();
    expect(screen.getByText('Nothing on the watchlist.')).toBeInTheDocument();
    const pl = within(screen.getByRole('region', { name: 'Summary' }))
      .getByText('Profit / loss')
      .closest('[data-trend]');
    expect(pl).toHaveAttribute('data-trend', 'flat'); // neither gain nor loss
    expect(pl).toHaveTextContent('$0.00');
  });

  it('is reached from the header, and reads the account again on every visit', async () => {
    renderApp(`/`);
    const user = userEvent.setup();

    await user.click(await screen.findByRole('link', { name: 'PORTFOLIO' }));
    await screen.findByRole('region', { name: 'Summary' });
    expect(screen.getByRole('link', { name: 'PORTFOLIO' })).toHaveAttribute('aria-current', 'page');
    expect(accountReads()).toBe(1);

    await user.click(screen.getByRole('link', { name: 'New question' }));
    await user.click(await screen.findByRole('link', { name: 'PORTFOLIO' }));
    await screen.findByRole('region', { name: 'Summary' });
    await vi.waitFor(() => {
      expect(accountReads()).toBe(2);
    }); // an approved order may have filled
  });
});
