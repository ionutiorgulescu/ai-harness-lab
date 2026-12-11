import type { RunEvent } from '../api/types';
import { seconds } from '../shared/format';

export type Lane = 'model' | 'tool' | 'save';

/** A bar on the timeline, in milliseconds from the run's creation. */
export interface Span {
  key: string;
  lane: Lane;
  from: number;
  to: number;
  label: string;
  /** done: it finished; open: still running; abandoned: its process died and it was redone. */
  state: 'done' | 'open' | 'abandoned';
}

/**
 * The timeline: each model call and tool call as a bar from its `started` event to its result,
 * and each save as a tick. A piece started again (another process took the run over) leaves its
 * first try as an abandoned bar. Runs saved before `started` events existed fall back to the
 * result's `ms`. Times come from the server, so a run opened later looks the same as one watched
 * live; `now` (epoch ms) extends the bars still open.
 */
export function spans(events: readonly RunEvent[], startedAt: string, now?: number): Span[] {
  const start = Date.parse(startedAt);
  const result: Span[] = [];
  const open = new Map<string, Span>();
  const begin = (id: string, span: Span) => {
    const earlier = open.get(id);
    if (earlier) result.push({ ...earlier, to: span.from, state: 'abandoned' });
    open.set(id, span);
  };
  const end = (id: string, at: number, ms: number, span: Omit<Span, 'from' | 'to' | 'state'>) => {
    const started = open.get(id);
    open.delete(id);
    result.push({ ...span, from: started?.from ?? Math.max(0, at - ms), to: at, state: 'done' });
  };

  for (const event of events) {
    const at = Date.parse(event.createdAt) - start;
    const key = `e${event.seq}`;
    switch (event.type) {
      case 'model.started':
        begin(`m${event.data.step}`, {
          key,
          lane: 'model',
          from: at,
          to: at,
          label: `step ${event.data.step}`,
          state: 'open',
        });
        break;
      case 'model.replied':
        end(`m${event.data.step}`, at, event.data.ms, {
          key,
          lane: 'model',
          label: `step ${event.data.step} · ${seconds(event.data.ms)}`,
        });
        break;
      case 'tool.started':
        begin(`t${event.data.callId}`, {
          key,
          lane: 'tool',
          from: at,
          to: at,
          label: event.data.tool,
          state: 'open',
        });
        break;
      case 'tool.finished':
        end(`t${event.data.callId}`, at, event.data.ms, {
          key,
          lane: 'tool',
          label: `${event.data.tool} · ${event.data.ms} ms`,
        });
        break;
      default:
        break;
    }
    result.push({
      key: `s${event.seq}`,
      lane: 'save',
      from: at,
      to: at,
      label: event.type,
      state: 'done',
    });
  }
  for (const span of open.values()) {
    result.push(now === undefined ? span : { ...span, to: Math.max(span.from, now - start) });
  }
  return result;
}
