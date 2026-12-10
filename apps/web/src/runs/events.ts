import type { RunEvent, RunEventType } from '../api/types';

/** Every event type in the contract; EventSource needs one listener per named event. */
export const EVENT_TYPES: readonly RunEventType[] = [
  'run.created',
  'model.replied',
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

export type Tone = 'info' | 'model' | 'tool' | 'ok' | 'bad';

/** One line of the event feed: what happened, in figures. */
export function describe(event: RunEvent): { title: string; detail: string; tone: Tone } {
  switch (event.type) {
    case 'run.created':
      return {
        title: 'run.created',
        detail: `prompt ${event.data.promptId} · ${event.data.tools} tools`,
        tone: 'info',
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
        detail: `${d.tool} · ${d.status} · ${d.ms} ms`,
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
}

/**
 * The timeline: each model call and tool call as a bar ending when its event was saved (it lasted
 * `ms`), and each save as a tick. Times come from the server, so a run opened after it finished
 * looks the same as one watched live.
 */
export function spans(events: readonly RunEvent[], startedAt: string): Span[] {
  const start = Date.parse(startedAt);
  const result: Span[] = [];
  for (const event of events) {
    const at = Date.parse(event.createdAt) - start;
    if (event.type === 'model.replied') {
      const d = event.data;
      result.push({
        key: `m${event.seq}`,
        lane: 'model',
        from: Math.max(0, at - d.ms),
        to: at,
        label: `step ${d.step} · ${seconds(d.ms)}`,
      });
    } else if (event.type === 'tool.finished') {
      const d = event.data;
      result.push({
        key: `t${event.seq}`,
        lane: 'tool',
        from: Math.max(0, at - d.ms),
        to: at,
        label: `${d.tool} · ${d.ms} ms`,
      });
    }
    result.push({ key: `s${event.seq}`, lane: 'save', from: at, to: at, label: event.type });
  }
  return result;
}

export function seconds(ms: number): string {
  return `${(ms / 1000).toFixed(1)} s`;
}
