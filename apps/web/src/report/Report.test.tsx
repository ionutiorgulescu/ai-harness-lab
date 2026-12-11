import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { PriceSeries, SourceArticle } from '../api/types';
import { RUN_ID } from '../test/fixtures';
import { json } from '../test/render';
import { KO_2022, KO_RISK, PEP_2022, answered, call } from './fixtures';
import { Report } from './Report';

const prices = (symbol: string): PriceSeries => ({
  symbol,
  prices: ['2022-01-03', '2022-04-25', '2022-09-30', '2022-12-30'].map((date, i) => ({
    date,
    close: 60 + i,
    adjClose: [60, 66.2, 55.5, 64][i] ?? 60,
  })),
});

const ARTICLE: SourceArticle = {
  callId: 'c2',
  symbol: 'KO',
  title: 'Coca-Cola raises its dividend',
  publisher: 'Motley Fool',
  publishedAt: '2026-12-02T08:25:02Z',
  url: 'https://www.fool.com/investing/ko-dividend',
  domain: 'www.fool.com',
};

function renderReport(run: ReturnType<typeof answered>) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <Report run={run} />
    </QueryClientProvider>,
  );
}

describe('Report', () => {
  const fetch = vi.fn<(request: Request) => Promise<Response>>();

  beforeEach(() => {
    fetch.mockImplementation((request) => {
      const url = new URL(request.url);
      if (url.pathname === '/api/market/prices') {
        return Promise.resolve(json(prices(url.searchParams.get('symbol') ?? '')));
      }
      if (url.pathname === `/api/runs/${RUN_ID}/sources`) {
        return Promise.resolve(json({ articles: [ARTICLE] }));
      }
      return Promise.resolve(json({ title: 'Not Found', status: 404 }, 404));
    });
    vi.stubGlobal('fetch', fetch);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    fetch.mockReset();
  });

  it('charts the prices the run used, for its own symbols and period', async () => {
    renderReport(answered([call('c1', 'get_prices', KO_2022), call('c2', 'get_prices', PEP_2022)]));

    const chart = await screen.findByRole('img', { name: /KO vs PEP · 2022-01-01 → 2022-12-31/ });
    expect(chart.getAttribute('aria-label')).toContain('each scaled to start at 100');
    expect(chart.querySelectorAll('polyline')).toHaveLength(2);
    const asked = fetch.mock.calls.map(([request]) => new URL(request.url).search).sort();
    expect(asked).toEqual([
      '?symbol=KO&from=2022-01-01&to=2022-12-31',
      '?symbol=PEP&from=2022-01-01&to=2022-12-31',
    ]);
  });

  it('marks the drawdown the run measured', async () => {
    renderReport(answered([call('c1', 'get_risk_stats', KO_RISK)]));

    const chart = await screen.findByRole('img', { name: /KO · 2022/ });
    expect(within(chart).getByText('-16.2%')).toBeInTheDocument();
    expect(fetch.mock.calls.some(([request]) => request.url.includes('/sources'))).toBe(false); // no news read
  });

  it('lists the sources, with news links from the API, never from the answer', async () => {
    renderReport(
      answered(
        [call('c1', 'get_prices', KO_2022), call('c2', 'get_news', { symbol: 'KO', articles: [] })],
        'Read [this](https://evil.example/) for more.',
      ),
    );

    const sources = await screen.findByRole('region', { name: 'Sources' });
    const link = await within(sources).findByRole('link', {
      name: 'Coca-Cola raises its dividend',
    });
    expect(link).toHaveAttribute('href', 'https://www.fool.com/investing/ko-dividend');
    expect(link).toHaveAttribute('target', '_blank');
    expect(link).toHaveAttribute('rel', 'noopener noreferrer');
    expect(sources).toHaveTextContent('www.fool.com ↗ · Motley Fool · 2026-12-02');
    expect(sources).toHaveTextContent('Prices KO · 2022-01-01 → 2022-12-31');
    expect(within(sources).getAllByRole('link')).toHaveLength(1);
    expect(sources).not.toHaveTextContent('evil.example');
  });

  it('shows nothing for a run that read no data', () => {
    const { container } = renderReport(
      answered([call('c1', 'add_to_watchlist', { symbol: 'KO' })]),
    );

    expect(container).toBeEmptyDOMElement();
  });
});
