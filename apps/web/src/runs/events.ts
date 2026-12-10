import type { RunEvent, RunEventType } from '../api/types';

/** Every event type in the contract; EventSource needs one listener per named event. */
export const EVENT_TYPES: readonly RunEventType[] = [
  'run.created',
  'model.started',
  'model.replied',
  'tool.started',
  'tool.finished',
  'run.finished',
  'run.cancelled',
  'run.failed',
];

/** After one of these, the run sends nothing more. */
export const FINAL_EVENTS: ReadonlySet<RunEventType> = new Set([
  'run.finished',
  'run.cancelled',
  'run.failed',
]);

/** Events in order, each once: a reconnect can deliver an event the client already has. */
export function merge(known: readonly RunEvent[], incoming: readonly RunEvent[]): RunEvent[] {
  const bySeq = new Map(known.map((event) => [event.seq, event]));
  for (const event of incoming) bySeq.set(event.seq, event);
  return [...bySeq.values()].sort((a, b) => a.seq - b.seq);
}

export type Tone = 'info' | 'start' | 'model' | 'tool' | 'ok' | 'bad';

/** The process part of a worker id (`97327-a1b2c3d4` → `97327`). */
export function processOf(worker: string): string {
  return worker.split('-')[0] ?? worker;
}

function attemptNote(attempt: number): string {
  return attempt > 1 ? ` · attempt ${attempt}` : '';
}

/** One line of the event feed: what happened, in figures. */
export function describe(event: RunEvent): { title: string; detail: string; tone: Tone } {
  switch (event.type) {
    case 'run.created':
      return {
        title: 'run.created',
        detail: `prompt ${event.data.promptId} · ${event.data.tools} tools`,
        tone: 'info',
      };
    case 'model.started':
      return {
        title: 'model.started',
        detail: `step ${event.data.step} · pid ${processOf(event.data.worker)}${attemptNote(event.data.attempt)}`,
        tone: event.data.attempt > 1 ? 'bad' : 'start',
      };
    case 'tool.started':
      return {
        title: 'tool.started',
        detail: `${event.data.tool} · pid ${processOf(event.data.worker)}${attemptNote(event.data.attempt)}`,
        tone: event.data.attempt > 1 ? 'bad' : 'start',
      };
    case 'model.replied': {
      const d = event.data;
      const calls = d.toolCalls === 1 ? '1 tool call' : `${d.toolCalls} tool calls`;
      return {
        title: 'model.replied',
        detail: `step ${d.step} · ${d.finishReason} · ${calls} · ${d.promptTokens} + ${d.completionTokens} tokens · ${d.ms} ms`,
        tone: 'model',
      };
    }
    case 'tool.finished': {
      const d = event.data;
      return {
        title: 'tool.finished',
        detail:
          d.rule === undefined
            ? `${d.tool} · ${d.status} · ${d.ms} ms`
            : `${d.tool} · ${d.status} by ${d.rule}`,
        tone: d.status === 'SUCCEEDED' ? 'tool' : 'bad',
      };
    }
    case 'run.finished': {
      const d = event.data;
      const reason = d.reason === undefined ? '' : ` (${d.reason})`;
      return {
        title: 'run.finished',
        detail: `${d.status}${reason} · ${d.steps} steps · ${d.tokens} tokens · active ${seconds(d.activeMs)}`,
        tone: d.status === 'answered' ? 'ok' : 'bad',
      };
    }
    case 'run.cancelled':
      return { title: 'run.cancelled', detail: 'stopped on request', tone: 'bad' };
    case 'run.failed':
      return {
        title: 'run.failed',
        detail: `${event.data.reason} · ${event.data.attempts} attempts`,
        tone: 'bad',
      };
  }
}

/** Steps and tokens so far, from the model's replies. */
export function totals(events: readonly RunEvent[]): { steps: number; tokens: number } {
  let steps = 0;
  let tokens = 0;
  for (const event of events) {
    if (event.type === 'model.replied') {
      steps += 1;
      tokens += event.data.promptTokens + event.data.completionTokens;
    }
  }
  return { steps, tokens };
}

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

export function seconds(ms: number): string {
  return `${(ms / 1000).toFixed(1)} s`;
}
