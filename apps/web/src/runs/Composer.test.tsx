import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { FakeEventSource, run } from '../test/fixtures';
import { found, isRunsList, json, pageRequests, renderApp } from '../test/render';

describe('the question box', () => {
  const fetch = vi.fn<(request: Request) => Promise<Response>>();

  beforeEach(() => {
    vi.stubGlobal('fetch', fetch);
    vi.stubGlobal('EventSource', FakeEventSource);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    fetch.mockReset();
  });

  it('asks nothing when the box is empty, and says why', async () => {
    renderApp('/');
    await userEvent.type(screen.getByLabelText('Your question'), '   {Enter}');

    expect(screen.getByRole('alert')).toHaveTextContent('Type a question first');
    expect(pageRequests(fetch.mock.calls)).toEqual([]);
  });

  it('posts the question with an idempotency key on Enter, then opens the run', async () => {
    fetch.mockImplementation((request) =>
      Promise.resolve(
        isRunsList(request)
          ? json({ items: [] })
          : request.method === 'POST'
            ? json(run({ status: 'queued' }), 202)
            : json(run()),
      ),
    );
    renderApp('/');

    await userEvent.type(screen.getByLabelText('Your question'), '  KO in 2022?  {Enter}');

    const post = found(pageRequests(fetch.mock.calls)[0], 'a request');
    expect(post.method).toBe('POST');
    expect(new URL(post.url).pathname).toBe('/api/runs');
    expect(await post.clone().json()).toEqual({ question: 'KO in 2022?' });
    expect(post.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    // The run page has opened: its question is in the header.
    expect(
      await screen.findByRole('heading', { level: 1, name: run().question }),
    ).toBeInTheDocument();
  });

  it('adds a line with Shift+Enter instead of asking', async () => {
    renderApp('/');
    const box = screen.getByLabelText('Your question');
    await userEvent.type(box, 'one{Shift>}{Enter}{/Shift}two');

    expect(box).toHaveValue('one\ntwo');
    expect(pageRequests(fetch.mock.calls)).toEqual([]);
  });

  it("shows the API's problem detail when the question is refused", async () => {
    fetch.mockImplementation(() =>
      Promise.resolve(
        json({ title: 'Bad Request', status: 400, detail: 'question: must not be blank' }, 400),
      ),
    );
    renderApp('/');

    await userEvent.type(screen.getByLabelText('Your question'), 'x{Enter}');

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent('question: must not be blank');
    });
  });
});
