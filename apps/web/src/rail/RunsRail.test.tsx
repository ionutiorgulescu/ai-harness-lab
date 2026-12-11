import { act, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { RunPage, RunSummary } from '../api/types';
import { FakeEventSource, RUN_ID, run } from '../test/fixtures';
import { isRunsList, json, renderApp } from '../test/render';
import { POLL_MS, anyActive } from './RunsRail';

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
      'Compare KO and PEP in 2022.running4 min ago1 step · 1.6K tok',
      "What was KO's max drawdown in 2022?answered4 min ago2 steps · 3.5K tok",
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

  describe('removing a run', () => {
    const deletes = () => fetch.mock.calls.filter(([request]) => request.method === 'DELETE');

    /** DELETE answers `status`; a run that is removed (204) leaves the list. */
    const deleteAnswers = (status: number) => {
      const list = fetch.getMockImplementation();
      fetch.mockImplementation((request) => {
        if (request.method !== 'DELETE') return list?.(request) ?? Promise.resolve(json({}));
        if (status !== 204) {
          return Promise.resolve(
            json(
              { title: 'Conflict', status, detail: 'Run is still running: cancel it first' },
              status,
            ),
          );
        }
        const id = new URL(request.url).pathname.split('/').at(-1);
        pages = { '': { items: (pages['']?.items ?? []).filter((item) => item.id !== id) } };
        return Promise.resolve(new Response(null, { status: 204 }));
      });
    };

    it('offers an × on finished runs only, and asks before removing', async () => {
      pages = {
        '': {
          items: [
            summary({ question: 'Still going?', status: 'running' }),
            summary({ question: 'Done?' }),
          ],
        },
      };
      deleteAnswers(204);
      renderApp('/');

      const rail = await screen.findByRole('navigation', { name: 'Runs' });
      await within(rail).findByRole('link', { name: /Done\?/ });
      expect(within(rail).queryByRole('button', { name: 'Remove “Still going?”' })).toBeNull();

      await userEvent.click(within(rail).getByRole('button', { name: 'Remove “Done?”' }));
      const dialog = screen.getByRole('dialog', { name: 'Remove this run?' });
      expect(dialog).toHaveTextContent('Done?');
      expect(within(dialog).getByRole('button', { name: 'CANCEL' })).toHaveFocus();

      await userEvent.click(within(dialog).getByRole('button', { name: 'CANCEL' }));
      expect(screen.queryByRole('dialog')).toBeNull();
      expect(deletes()).toHaveLength(0);
      expect(within(rail).getByRole('link', { name: /Done\?/ })).toBeInTheDocument();
    });

    it('removes the run once confirmed, and leaves its page if it was open', async () => {
      pages = { '': { items: [summary({ id: RUN_ID, question: 'Done?' })] } };
      deleteAnswers(204);
      renderApp(`/runs/${RUN_ID}`);

      const rail = await screen.findByRole('navigation', { name: 'Runs' });
      await userEvent.click(await within(rail).findByRole('button', { name: 'Remove “Done?”' }));
      await userEvent.click(screen.getByRole('button', { name: 'REMOVE' }));

      expect(await screen.findByText('No runs yet.')).toBeInTheDocument();
      expect(deletes().map(([request]) => new URL(request.url).pathname)).toEqual([
        `/api/runs/${RUN_ID}`,
      ]);
      expect(screen.queryByRole('dialog')).toBeNull();
      expect(screen.getByText('Start a run')).toBeInTheDocument(); // back on the home page
    });

    it('keeps the dialog open and says why when the API refuses', async () => {
      pages = { '': { items: [summary({ question: 'Done?' })] } };
      deleteAnswers(409);
      renderApp('/');

      await userEvent.click(await screen.findByRole('button', { name: 'Remove “Done?”' }));
      await userEvent.click(screen.getByRole('button', { name: 'REMOVE' }));

      const dialog = screen.getByRole('dialog', { name: 'Remove this run?' });
      expect(await within(dialog).findByRole('alert')).toHaveTextContent('cancel it first');
      expect(screen.getByRole('link', { name: /Done\?/ })).toBeInTheDocument();
    });
  });

  it('says so when there are no runs yet', async () => {
    pages = {};
    renderApp('/');

    expect(await screen.findByText('No runs yet.')).toBeInTheDocument();
  });

  it('+ new opens a new conversation with the cursor in the question box', async () => {
    renderApp(`/runs/${RUN_ID}`);
    const user = userEvent.setup();
    const newRun = await screen.findByRole('link', { name: '+ new' });
    expect(newRun).not.toHaveAttribute('aria-current');

    await user.click(newRun);
    expect(await screen.findByRole('heading', { name: 'Start a run' })).toBeInTheDocument();
    expect(newRun).toHaveAttribute('aria-current', 'page'); // what is on screen now
    expect(screen.getByRole('textbox', { name: 'Your question' })).toHaveFocus();

    // On `/` already: still does something, and stays there.
    screen.getByRole('textbox', { name: 'Your question' }).blur();
    await user.click(newRun);
    expect(screen.getByRole('textbox', { name: 'Your question' })).toHaveFocus();
    expect(screen.getByRole('heading', { name: 'Start a run' })).toBeInTheDocument();
  });
});

describe('anyActive', () => {
  it('is true while any listed run is queued or running', () => {
    expect(anyActive([{ items: [summary(), summary({ status: 'queued' })] }])).toBe(true);
    expect(anyActive([{ items: [summary(), summary({ status: 'failed' })] }])).toBe(false);
    expect(anyActive(undefined)).toBe(false);
  });
});
