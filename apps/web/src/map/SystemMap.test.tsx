import { act, render, renderHook, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { EVENTS, KILLED } from '../test/fixtures';
import { found } from '../test/render';
import { SystemMap } from './SystemMap';
import { REPLAY_SPEED, useReplay } from './useReplay';

const node = (container: HTMLElement, id: string) =>
  found(container.querySelector<SVGGElement>(`[data-node="${id}"]`) ?? undefined, `node ${id}`);

describe('SystemMap', () => {
  it('lights the nodes doing the work', () => {
    const { container } = render(<SystemMap events={EVENTS.slice(0, 2)} />);

    expect(node(container, 'ollama').dataset.thinking).toBe('true');
    expect(node(container, 'gateway').dataset.busy).toBe('true');
    expect(node(container, 'postgres').dataset.busy).toBe('false');
    expect(screen.getByText('worker pid 97327')).toBeInTheDocument();
    expect(screen.getByRole('img')).toHaveAccessibleName('Busy: api, gateway, ollama.');
  });

  it('says when another process took the run over', () => {
    render(<SystemMap events={KILLED} />);

    expect(screen.getByText('worker pid 97404')).toBeInTheDocument();
    expect(screen.getByText('took over from 97327 · attempt 2')).toBeInTheDocument();
  });
});

describe('useReplay', () => {
  beforeEach(() => {
    vi.useFakeTimers({ now: Date.parse('2026-12-10T10:00:00Z') });
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it(`plays a finished run's events at their pace, ${REPLAY_SPEED}× faster`, () => {
    const { result } = renderHook(() => useReplay(EVENTS));
    expect(result.current.events).toHaveLength(8);

    act(() => {
      result.current.start();
    });
    expect(result.current.replaying).toBe(true);
    expect(result.current.round).toBe(1);

    act(() => {
      vi.advanceTimersByTime(100); // 400 ms of the run: created and the first model call started
    });
    expect(result.current.events.map((e) => e.type)).toEqual(['run.created', 'model.started']);

    act(() => {
      vi.advanceTimersByTime(1300); // 5.6 s of the run: the tool has finished, step 2 started
    });
    expect(result.current.events).toHaveLength(6);

    act(() => {
      vi.advanceTimersByTime(2000); // past the end
    });
    expect(result.current.replaying).toBe(false);
    expect(result.current.events).toHaveLength(8);
  });
});
