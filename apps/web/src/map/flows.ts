import type { RunEvent } from '../api/types';
import { FINAL_EVENTS, processOf } from '../events/events';

export type NodeId = 'browser' | 'api' | 'gateway' | 'ollama' | 'postgres' | 'sandbox';
export type EdgeId =
  'browser-api' | 'api-gateway' | 'gateway-ollama' | 'api-postgres' | 'api-sandbox';

/** What a packet carries: model traffic, a tool call, or a save and its SSE message. */
export type Traffic = 'model' | 'tool' | 'data';

/** One packet along one wire; `back` runs it from the edge's second node to its first. */
export interface Hop {
  edge: EdgeId;
  back: boolean;
  traffic: Traffic;
}

/** Where a tool does its work: the sandbox runs the model's Python, the rest read Postgres. */
export function toolTarget(tool: string): 'postgres' | 'sandbox' {
  return tool === 'run_python' ? 'sandbox' : 'postgres';
}

const SAVED: Hop[] = [
  { edge: 'api-postgres', back: false, traffic: 'data' }, // the event is saved...
  { edge: 'browser-api', back: true, traffic: 'data' }, // ...and the stream sends it
];

/**
 * The packets one event stands for, in order: what really travelled between the services for it.
 * Every event is a save in Postgres and a message on the browser's stream; a started event also
 * sends the work out, and a result brings it back.
 */
export function hops(event: RunEvent): Hop[] {
  switch (event.type) {
    case 'run.created':
      return [{ edge: 'browser-api', back: false, traffic: 'data' }, ...SAVED];
    case 'model.started':
      return [
        ...SAVED,
        { edge: 'api-gateway', back: false, traffic: 'model' },
        { edge: 'gateway-ollama', back: false, traffic: 'model' },
      ];
    case 'model.replied':
      return [
        { edge: 'gateway-ollama', back: true, traffic: 'model' },
        { edge: 'api-gateway', back: true, traffic: 'model' },
        ...SAVED,
      ];
    case 'tool.started':
      return [
        ...SAVED,
        { edge: `api-${toolTarget(event.data.tool)}`, back: false, traffic: 'tool' },
      ];
    case 'tool.finished':
      // A denied call never reached its tool: nothing comes back from it.
      if (event.data.status === 'DENIED') return SAVED;
      return [
        { edge: `api-${toolTarget(event.data.tool)}`, back: true, traffic: 'tool' },
        ...SAVED,
      ];
    case 'approval.requested': // the run pauses: nothing goes out until a person decides
    case 'approval.decided':
    case 'run.finished':
    case 'run.cancelled':
    case 'run.failed':
      return SAVED;
  }
}

export interface MapState {
  /** Nodes doing work right now. */
  busy: ReadonlySet<NodeId>;
  /** The model is generating (between model.started and model.replied). */
  thinking: boolean;
  /** The process doing the run's pieces, from the last started event. */
  process?: string;
  /** The last time another process took the run over: which one died, which one carried on. */
  takeover?: { from: string; to: string };
  /** The last started piece's try. */
  attempt: number;
  /** The model's name, once it has replied. */
  model?: string;
  finished: boolean;
}

/** The map after `events`: who is busy, which process works the run, and whether it changed. */
export function mapState(events: readonly RunEvent[]): MapState {
  let modelOpen = false;
  let tool: string | undefined;
  let process: string | undefined;
  let takeover: MapState['takeover'];
  let attempt = 1;
  let model: string | undefined;
  let finished = false;

  for (const event of events) {
    switch (event.type) {
      case 'model.started':
      case 'tool.started': {
        const next = processOf(event.data.worker);
        if (process !== undefined && next !== process) takeover = { from: process, to: next };
        process = next;
        attempt = event.data.attempt;
        modelOpen = event.type === 'model.started';
        tool = event.type === 'tool.started' ? event.data.tool : undefined;
        break;
      }
      case 'model.replied':
        modelOpen = false;
        model = event.data.model;
        break;
      case 'tool.finished':
        tool = undefined;
        break;
      default:
        finished ||= FINAL_EVENTS.has(event.type);
    }
  }

  const busy = new Set<NodeId>();
  if (!finished) {
    busy.add('api');
    if (modelOpen) {
      busy.add('gateway');
      busy.add('ollama');
    }
    if (tool !== undefined) busy.add(toolTarget(tool));
  }
  return {
    busy,
    thinking: modelOpen && !finished,
    attempt,
    finished,
    ...(process === undefined ? {} : { process }),
    ...(takeover === undefined ? {} : { takeover }),
    ...(model === undefined ? {} : { model }),
  };
}
