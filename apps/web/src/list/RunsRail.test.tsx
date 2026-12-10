import { act, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { RunPage, RunSummary } from '../api/types';
import { FakeEventSource, RUN_ID, run } from '../test/fixtures';
import { isRunsList, json, renderApp } from '../test/render';
import { POLL_MS, ago, anyActive } from './RunsRail';

const summary = (overrides: Partial<RunSummary> = {}): RunSummary => ({
  id: crypto.randomUUID(),
  question: "What was KO's max drawdown in 2022?",
  status: 'answered',
  steps: 2,
  tokens: 3507,
  createdAt: new Date(Date.now() - 4 * 60_000).toISOString(),
  finishedAt: new Date().toISOString(),
  ...overrides,
});

describe('RunsRail', () => {
  const fetch = vi.fn<(request: Request) => Promise<Response>>();
  let pages: Record<string, RunPage> = {};

  const listCalls = () =>
    fetch.mock.calls.map(([request]) => request).filter((request) => isRunsList(request));

  beforeEach(() => {
    FakeEventSource.instances = [];
    fetch.mockImplementation((request) => {
      if (!isRunsList(request)) return Promise.resolve(json(run({ status: 'answered' })));
      const cursor = new URL(request.url).searchParams.get('cursor') ?? '';
      return Promise.resolve(json(pages[cursor] ?? { items: [] }));
    });
    vi.stubGlobal('fetch', fetch);
    vi.stubGlobal('EventSource', FakeEventSource);
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
    fetch.mockReset();
  });

  it('lists the runs, newest first, and marks the one that is open', async () => {
    pages = {
      '': {
        items: [
          summary({
            question: 'Compare KO and PEP in 2022.',
            status: 'running',
            steps: 1,
            tokens: 1601,
          }),
          summary({ id: RUN_ID }),
        ],
      },
    };
    renderApp(`/runs/${RUN_ID}`);

    const rail = await screen.findByRole('navigation', { name: 'Runs' });
    const links = await within(rail).findAllByRole('link', { name: /KO/ });
    expect(links.map((link) => link.textContent)).toEqual([
      'Compare KO and PEP in 2022.running4 min ago1 step · 1,601 tok',
      "What was KO's max drawdown in 2022?answered4 min ago2 steps · 3,507 tok",
    ]);
    expect(links[1]).toHaveAttribute('aria-current', 'page');
    expect(links[0]).not.toHaveAttribute('aria-current');
  });

  it('loads the next page with the cursor it was given', async () => {
    pages = {
      '': { items: [summary({ question: 'Newest?' })], next: 'c2' },
      c2: { items: [summary({ question: 'Oldest?' })] },
    };
    renderApp('/');

    await userEvent.click(await screen.findByRole('button', { name: 'LOAD MORE' }));

    expect(await screen.findByRole('link', { name: /Oldest\?/ })).toBeInTheDocument();
    expect(new URL(listCalls().at(-1)?.url ?? '').searchParams.get('cursor')).toBe('c2');
    expect(screen.queryByRole('button', { name: 'LOAD MORE' })).not.toBeInTheDocument();
  });

  it('reads the list again while a run is going, and stops once all have finished', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    pages = { '': { items: [summary({ status: 'running' })] } };
    renderApp('/');
    await screen.findByText('running');
    expect(listCalls()).toHaveLength(1);

    pages = { '': { items: [summary({ status: 'answered' })] } };
    await act(() => vi.advanceTimersByTimeAsync(POLL_MS));
    expect(await screen.findByText('answered')).toBeInTheDocument();
    expect(listCalls()).toHaveLength(2);

    await act(() => vi.advanceTimersByTimeAsync(POLL_MS * 3));
    expect(listCalls()).toHaveLength(2); // nothing left to watch
  });

  it('says so when there are no runs yet', async () => {
    pages = {};
    renderApp('/');

    expect(await screen.findByText('No runs yet.')).toBeInTheDocument();
  });
});

describe('anyActive', () => {
  it('is true while any listed run is queued or running', () => {
    expect(anyActive([{ items: [summary(), summary({ status: 'queued' })] }])).toBe(true);
    expect(anyActive([{ items: [summary(), summary({ status: 'failed' })] }])).toBe(false);
    expect(anyActive(undefined)).toBe(false);
  });
});

describe('ago', () => {
  const now = Date.parse('2026-12-10T12:00:00Z');

  it('says how long ago, in words a list can show', () => {
    expect(ago('2026-12-10T11:59:30Z', now)).toBe('just now');
    expect(ago('2026-12-10T11:56:00Z', now)).toBe('4 min ago');
    expect(ago('2026-12-10T09:00:00Z', now)).toBe('3 h ago');
    expect(ago('2026-12-08T09:00:00Z', now)).toMatch(/Dec 8|8 Dec/);
  });
});
