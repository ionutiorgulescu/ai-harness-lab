import type { RunEvent, RunEventType } from '../api/types';

/** Every event type in the contract; EventSource needs one listener per named event. */
export const EVENT_TYPES: readonly RunEventType[] = [
  'run.created',
  'model.started',
  'model.replied',
  'tool.started',
  'tool.finished',
  'approval.requested',
  'approval.decided',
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

/** The process part of a worker id (`97327-a1b2c3d4` → `97327`). */
export function processOf(worker: string): string {
  return worker.split('-')[0] ?? worker;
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
