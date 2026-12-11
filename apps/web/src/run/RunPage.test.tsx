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

  describe('a paused run', () => {
    const paused = () =>
      run({
        status: 'awaiting_approval',
        pendingApproval: {
          callId: 'call_1',
          tool: 'place_paper_order',
          arguments: { symbol: 'KO', side: 'buy', quantity: 10 },
          rule: 'money-needs-approval',
          reason: 'It moves money (paper money): a person decides',
          requestedAt: '2026-12-10T09:30:05.000Z',
        },
      });

    const approvals = () =>
      fetch.mock.calls
        .map(([request]) => request)
        .filter((request) => new URL(request.url).pathname === `/api/runs/${RUN_ID}/approval`);

    beforeEach(() => {
      current = paused();
      fetch.mockImplementation((request) =>
        Promise.resolve(
          isRunsList(request)
            ? json({ items: [] })
            : request.method === 'POST'
              ? json({ ...current, status: 'queued', pendingApproval: undefined })
              : json(current),
        ),
      );
    });

    it('shows the call in words, with why it waits, and can still be cancelled', async () => {
      renderApp(`/runs/${RUN_ID}`);

      expect(await screen.findByRole('status')).toHaveTextContent('awaiting approval');
      const card = await screen.findByRole('region', { name: 'Approval' });
      expect(screen.getByText('AGENT · AWAITING APPROVAL · 0 STEPS')).toBeInTheDocument();
      expect(card).toHaveTextContent('Buy 10 KO');
      expect(card).toHaveTextContent('It moves money (paper money): a person decides.');
      expect(card).toHaveTextContent(
        'rulemoney-needs-approvaltoolplace_paper_ordersymbolKOsidebuyquantity10',
      );
      expect(screen.getByRole('button', { name: 'CANCEL' })).toBeInTheDocument();
    });

    it('approves the call, and the run carries on', async () => {
      renderApp(`/runs/${RUN_ID}`);

      await userEvent.click(await screen.findByRole('button', { name: 'APPROVE' }));

      const [request] = approvals();
      expect(await found(request, 'an approval').json()).toEqual({ decision: 'approve' });
      expect(await screen.findByRole('status')).toHaveTextContent('queued');
      expect(screen.queryByRole('region', { name: 'Approval' })).not.toBeInTheDocument();
    });

    it('denies the call with a note for the agent', async () => {
      renderApp(`/runs/${RUN_ID}`);

      await userEvent.type(
        await screen.findByLabelText('Note for the agent (optional)'),
        '  Not today  ',
      );
      await userEvent.click(screen.getByRole('button', { name: 'DENY' }));

      const [request] = approvals();
      expect(await found(request, 'an approval').json()).toEqual({
        decision: 'deny',
        note: 'Not today',
      });
    });

    it('says so when someone else decided first', async () => {
      fetch.mockImplementation((request) =>
        Promise.resolve(
          request.method === 'POST'
            ? json(
                {
                  title: 'Conflict',
                  status: 409,
                  detail: `Run ${RUN_ID} is queued, not waiting for an approval`,
                },
                409,
              )
            : isRunsList(request)
              ? json({ items: [] })
              : json(current),
        ),
      );
      renderApp(`/runs/${RUN_ID}`);

      await userEvent.click(await screen.findByRole('button', { name: 'APPROVE' }));

      expect(await screen.findByRole('alert')).toHaveTextContent('not waiting for an approval');
      expect(screen.getByRole('button', { name: 'APPROVE' })).toBeEnabled(); // free to try again
    });
  });
});
