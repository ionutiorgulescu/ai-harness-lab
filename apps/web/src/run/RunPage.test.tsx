import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { EVENTS, FakeEventSource, RUN_ID, run } from '../test/fixtures';
import { found, isRunsList, json, renderApp } from '../test/render';

describe('a run, live', () => {
  const fetch = vi.fn<(request: Request) => Promise<Response>>();
  let current = run();

  beforeEach(() => {
    FakeEventSource.instances = [];
    current = run();
    fetch.mockImplementation((request) =>
      Promise.resolve(
        isRunsList(request)
          ? json({ items: [] })
          : request.method === 'POST'
            ? json({ ...current, status: 'cancelled' })
            : json(current),
      ),
    );
    vi.stubGlobal('fetch', fetch);
    vi.stubGlobal('EventSource', FakeEventSource);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    fetch.mockReset();
  });

  const stream = () => found(FakeEventSource.instances[0], 'an open EventSource');

  it('shows events as they arrive, then the answer, and closes the stream', async () => {
    renderApp(`/runs/${RUN_ID}`);
    expect(await screen.findByRole('status')).toHaveTextContent('running');
    expect(stream().url).toBe(`/api/runs/${RUN_ID}/events/stream`);

    act(() => {
      stream().open();
      EVENTS.slice(0, 5).forEach((event) => {
        stream().emit(event);
      });
    });
    const feed = screen.getByRole('complementary', { name: 'Event stream' });
    expect(within(feed).getAllByRole('listitem')).toHaveLength(5);
    expect(within(feed).getByText('get_risk_stats · SUCCEEDED · 11 ms')).toBeInTheDocument();
    expect(feed).toHaveTextContent('live');

    current = run({
      status: 'answered',
      outcome: 'answered',
      answer: 'KO fell **16.66%** at worst in 2022.',
    });
    act(() => {
      EVENTS.slice(5).forEach((event) => {
        stream().emit(event);
      });
    });

    expect(await screen.findByText('16.66%')).toContainHTML('<strong>16.66%</strong>');
    expect(await screen.findByRole('status')).toHaveTextContent('answered');
    expect(screen.getByText('3,507')).toBeInTheDocument(); // tokens, from the events
    expect(stream().readyState).toBe(FakeEventSource.CLOSED);
    expect(feed).toHaveTextContent('closed');
  });

  it('cancels a running run', async () => {
    renderApp(`/runs/${RUN_ID}`);

    await userEvent.click(await screen.findByRole('button', { name: 'CANCEL' }));

    const post = found(
      fetch.mock.calls.map((call) => call[0]).find((request) => request.method === 'POST'),
      'a POST',
    );
    expect(new URL(post.url).pathname).toBe(`/api/runs/${RUN_ID}/cancel`);
    expect(await screen.findByRole('status')).toHaveTextContent('cancelled');
    expect(screen.queryByRole('button', { name: 'CANCEL' })).not.toBeInTheDocument();
  });

  const runReads = () =>
    fetch.mock.calls.filter(([request]) => new URL(request.url).pathname === `/api/runs/${RUN_ID}`)
      .length;

  it('reads a finished run once, though it replays its events on opening', async () => {
    current = run({ status: 'answered', outcome: 'answered', answer: 'Done.' });
    renderApp(`/runs/${RUN_ID}`);
    expect(await screen.findByRole('status')).toHaveTextContent('answered');

    act(() => {
      stream().open();
      EVENTS.forEach((event) => {
        stream().emit(event);
      });
    });

    expect(await screen.findByText('3,507')).toBeInTheDocument(); // the replay was seen
    expect(runReads()).toBe(1);
  });

  it('reads the run again when its last event lands before the first read', async () => {
    let answer: (response: Response) => void = () => undefined;
    const fast = fetch.getMockImplementation();
    fetch.mockImplementation((request) =>
      runReads() === 1 && new URL(request.url).pathname === `/api/runs/${RUN_ID}`
        ? new Promise((resolve) => {
            answer = resolve; // the first read is slow, and sees the run still running
          })
        : found(fast, 'the usual answers')(request),
    );
    renderApp(`/runs/${RUN_ID}`);

    act(() => {
      stream().open();
      EVENTS.forEach((event) => {
        stream().emit(event);
      });
    });
    current = run({ status: 'answered', outcome: 'answered', answer: 'Done.' });
    act(() => {
      answer(json(run()));
    });

    await waitFor(() => {
      expect(screen.getByRole('status')).toHaveTextContent('answered');
    });
    expect(runReads()).toBe(2);
  });

  it('says so when the run does not exist', async () => {
    fetch.mockImplementation(() =>
      Promise.resolve(
        json({ title: 'Not Found', status: 404, detail: `No run with id ${RUN_ID}` }, 404),
      ),
    );
    renderApp(`/runs/${RUN_ID}`);

    expect(await screen.findByRole('alert')).toHaveTextContent(`No run with id ${RUN_ID}`);
  });

  it("renders the model's Markdown without letting it inject HTML", async () => {
    current = run({
      status: 'answered',
      outcome: 'answered',
      answer: 'Fine <img src=x onerror="alert(1)"> text',
    });
    const { container } = renderApp(`/runs/${RUN_ID}`);

    expect(await screen.findByText(/Fine/)).toBeInTheDocument();
    expect(container.querySelector('img')).toBeNull();
  });

  it('shows a paused run waiting for a person, which can still be cancelled', async () => {
    current = run({
      status: 'awaiting_approval',
      pendingApproval: {
        callId: 'call_1',
        tool: 'record_trade',
        arguments: { symbol: 'KO', quantity: 10 },
        rule: 'money-needs-approval',
        reason: 'It moves money (paper money): a person decides',
        requestedAt: '2026-12-10T09:30:05.000Z',
      },
    });
    renderApp(`/runs/${RUN_ID}`);

    expect(await screen.findByRole('status')).toHaveTextContent('awaiting approval');
    expect(await screen.findByText(/Waiting for a person to approve/)).toHaveTextContent(
      'record_trade with {"symbol":"KO","quantity":10}: It moves money (paper money): a person decides.',
    );
    expect(screen.getByRole('button', { name: 'CANCEL' })).toBeInTheDocument();
  });
});
