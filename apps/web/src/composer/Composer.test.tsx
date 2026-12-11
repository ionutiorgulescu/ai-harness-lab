import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { FakeEventSource, RUN_ID, run } from '../test/fixtures';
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

  it('keeps follow-ups in one conversation, and "+ new" starts another', async () => {
    const runs = new Map([[RUN_ID, run({ status: 'answered', question: 'Buy 10 KO.' })]]);
    const asked = ['11111111-1111-4111-8111-111111111111', '22222222-2222-4222-8222-222222222222'];
    fetch.mockImplementation(async (request) => {
      if (isRunsList(request)) return json({ items: [] });
      if (request.method === 'POST') {
        const { question } = (await request.clone().json()) as { question: string };
        const id = found(asked.shift(), 'an id for the new run');
        const created = run({ id, question, status: 'answered' });
        runs.set(id, created);
        return json(created, 202);
      }
      const id = new URL(request.url).pathname.split('/').at(-1) ?? '';
      return json(runs.get(id));
    });
    renderApp(`/runs/${RUN_ID}`);
    const questions = () =>
      within(screen.getByRole('region', { name: 'Conversation' }))
        .queryAllByText(/^(Buy|And) /)
        .map((element) => element.textContent);

    await waitFor(() => {
      expect(questions()).toEqual(['Buy 10 KO.']);
    });
    await userEvent.type(screen.getByLabelText('Your question'), 'And 5 PEP.{Enter}');
    await waitFor(() => {
      expect(questions()).toEqual(['Buy 10 KO.', 'And 5 PEP.']);
    });

    await userEvent.click(screen.getByRole('link', { name: '+ new' }));
    await userEvent.type(screen.getByLabelText('Your question'), 'Buy 10 MSFT.{Enter}');
    await waitFor(() => {
      expect(questions()).toEqual(['Buy 10 MSFT.']);
    });
  });
});
